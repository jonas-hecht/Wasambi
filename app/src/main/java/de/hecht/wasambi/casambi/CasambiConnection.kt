/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package de.hecht.wasambi.casambi

import android.Manifest
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattConnectionSettings
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.util.Log
import androidx.annotation.RequiresPermission
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.util.UUID

/**
 * The unit continues a previous session that we don't know and therefore doesn't start a key exchange.
 *
 * Android keeps the link to a device open for about four seconds after the last app disconnected,
 * and reuses it if someone connects in the meantime. The unit doesn't notice any of this.
 */
class StaleLinkException : IOException("The unit still uses a previous session")

/**
 * An encrypted connection to a network via one of its units. Can only be used once.
 *
 * @param onActivity called on a Bluetooth thread whenever something arrives, before it's handled
 */
class CasambiConnection(
    private val device: BluetoothDevice,
    private val key: NetworkKey?,
    private val sessions: SessionStore,
    private val onActivity: () -> Unit = {},
) {
    /** Messages from the unit. Closed with an [IOException] when the connection is lost. */
    private val notifications = Channel<ByteArray>(Channel.UNLIMITED)

    private val operationLock = Mutex()
    @Volatile
    private var pendingOperation: CompletableDeferred<ByteArray>? = null

    private var session: Session? = null

    /** A packet that was received before the session was established. */
    private var firstPacket: ByteArray? = null
    private var nextPacket = FIRST_DATA_PACKET

    /** The packet numbers below this are marked as used in [sessions]. */
    private var reservedPackets = 0

    private class Session(
        val gatt: BluetoothGatt,
        val characteristic: BluetoothGattCharacteristic,
        val transportKey: ByteArray,
        val nonce: ByteArray,
    ) {
        val cipher = PacketCipher(transportKey)
    }

    /**
     * Connects and then reports unit states until the connection is lost or the coroutine is
     * cancelled.
     *
     * @param whenInReach whether to wait for the unit as long as it takes, which uses little power,
     *     instead of trying hard for a few seconds
     * @throws IOException when the connection failed or was lost
     */
    @RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
    suspend fun run(onConnected: () -> Unit, onReport: (UnitReport) -> Unit, whenInReach: Boolean = false) {
        val connected = CompletableDeferred<ByteArray>()
        pendingOperation = connected
        val settings = BluetoothGattConnectionSettings.Builder()
            .setTransport(BluetoothDevice.TRANSPORT_LE)
            .setAutoConnectEnabled(whenInReach)
            // We do this ourselves. Otherwise the result could get mixed up with other operations.
            .setAutomaticMtuEnabled(false)
            .build()
        val gatt = device.connectGatt(settings, Runnable::run, callback)
            ?: throw IOException("Bluetooth is not available")
        try {
            if (whenInReach) connected.await()
            val session = withTimeoutOrNull(CONNECT_TIMEOUT_MS) {
                connected.await()
                handshake(gatt)
            } ?: throw IOException("Timeout while connecting")
            this.session = session
            Log.i(TAG, "Connected to ${device.address}")
            onConnected()
            firstPacket?.let { handlePacket(session, it, onReport) }
            for (packet in notifications) {
                handlePacket(session, packet, onReport)
            }
        } finally {
            session = null
            gatt.disconnect()
            gatt.close()
        }
    }

    /** @throws IOException when there is no connection */
    @RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
    suspend fun send(operation: Operation) {
        operationLock.withLock {
            val session = session ?: throw IOException("Not connected")
            reservePackets(session, RESERVED_PACKETS)
            val number = nextPacket++
            write(session, number, byteArrayOf(PACKET_OPERATION) + operation.encode(origin = number))
        }
    }

    /**
     * A packet number must never be used twice with the same key. Reserving several of them at once
     * avoids writing to the storage for each packet.
     */
    private fun reservePackets(session: Session, count: Int) {
        if (nextPacket < reservedPackets) return
        reservedPackets = nextPacket + count
        sessions.save(device.address, SavedSession(session.transportKey, session.nonce, reservedPackets))
    }

    @RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
    private suspend fun handshake(gatt: BluetoothGatt): Session {
        gattOperation { gatt.requestMtu(MAX_MTU) }
        gattOperation { gatt.discoverServices() }
        val characteristic = gatt.getService(CasambiScanner.SERVICE_UUID)?.getCharacteristic(AUTH_UUID)
            ?: throw IOException("Not a Casambi Evolution device")

        val info = gattOperation { gatt.readCharacteristic(characteristic) }
        if (info.size < 23 || info[0] != PACKET_DEVICE_INFO) throw IOException("Unexpected device info")
        Log.d(TAG, "Device speaks protocol version ${info[1]}")
        val nonce = info.copyOfRange(7, 23)

        gatt.setCharacteristicNotification(characteristic, true)
        val descriptor = characteristic.getDescriptor(CLIENT_CONFIGURATION_UUID)
            ?: throw IOException("Device doesn't support notifications")
        gattOperation {
            gatt.writeDescriptor(descriptor, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) ==
                BluetoothStatusCodes.SUCCESS
        }

        // The device starts the key exchange as soon as notifications are enabled.
        val devicePublicKey = notifications.receive()
        if (devicePublicKey.firstOrNull() != PACKET_PUBLIC_KEY || devicePublicKey.size !in PUBLIC_KEY_PACKET_SIZES) {
            return resumeSession(gatt, characteristic, devicePublicKey) ?: throw StaleLinkException()
        }
        val keyExchange = KeyExchange()
        val transportKey = keyExchange.deriveTransportKey(devicePublicKey.copyOfRange(1, 65))
        write(gatt, characteristic, byteArrayOf(PACKET_PUBLIC_KEY) + keyExchange.publicKey + 1)
        if (notifications.receive().firstOrNull() != PACKET_KEY_EXCHANGED) throw IOException("Key exchange failed")

        val session = Session(gatt, characteristic, transportKey, nonce)
        if (key != null) {
            val digest = MessageDigest.getInstance("SHA-256").run {
                update(key.bytes)
                update(nonce)
                digest(transportKey)
            }
            write(session, AUTH_PACKET, byteArrayOf(PACKET_AUTHENTICATE, key.id.toByte()) + digest)
            try {
                open(session, notifications.receive())
            } catch (e: GeneralSecurityException) {
                throw IOException("Authentication failed", e)
            }
        }
        reservePackets(session, 0)
        return session
    }

    /** Continues our previous session if [packet] belongs to it. */
    private fun resumeSession(
        gatt: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        packet: ByteArray,
    ): Session? {
        val saved = sessions.load(device.address) ?: return null
        val session = Session(gatt, characteristic, saved.transportKey, saved.nonce)
        try {
            open(session, packet)
        } catch (_: GeneralSecurityException) {
            return null
        }
        Log.i(TAG, "Resuming the previous session")
        firstPacket = packet
        nextPacket = saved.nextPacket
        return session
    }

    private fun handlePacket(session: Session, packet: ByteArray, onReport: (UnitReport) -> Unit) {
        val data = try {
            open(session, packet)
        } catch (e: GeneralSecurityException) {
            Log.w(TAG, "Ignoring invalid packet", e)
            return
        }
        when (data.firstOrNull()) {
            PACKET_UNIT_STATES -> UnitReport.parseAll(data.copyOfRange(1, data.size)).forEach {
                Log.d(TAG, "Unit ${it.unitId}: online=${it.online} on=${it.on} state=${it.state.toHexString()}")
                onReport(it)
            }
            else -> Log.d(TAG, "Ignoring packet of type ${data.firstOrNull()}")
        }
    }

    private fun open(session: Session, packet: ByteArray): ByteArray {
        if (packet.size < 4) throw GeneralSecurityException("Packet too short")
        return session.cipher.open(packet, packet.copyOf(4) + session.nonce.copyOfRange(4, 16))
    }

    @RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
    private suspend fun write(session: Session, counter: Int, packet: ByteArray) {
        val header = counter.toLittleEndian(4)
        val nonce = session.nonce.copyOf(4) + header + session.nonce.copyOfRange(8, 16)
        write(session.gatt, session.characteristic, session.cipher.seal(header + packet, nonce))
    }

    @RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
    private suspend fun write(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, data: ByteArray) {
        gattOperation {
            gatt.writeCharacteristic(characteristic, data, characteristic.writeType) == BluetoothStatusCodes.SUCCESS
        }
    }

    /** Starts a GATT operation and waits for its result. Only one may be active at a time. */
    private suspend fun gattOperation(start: () -> Boolean): ByteArray {
        val result = CompletableDeferred<ByteArray>()
        pendingOperation = result
        if (!start()) throw IOException("Bluetooth operation was rejected")
        return result.await()
    }

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            onActivity()
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                complete(status)
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                val error = IOException("Connection lost (status $status)")
                notifications.close(error)
                pendingOperation?.completeExceptionally(error)
            }
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) = complete(status)

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) = complete(status)

        override fun onCharacteristicRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
            status: Int,
        ) = complete(status, value)

        override fun onCharacteristicWrite(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int,
        ) = complete(status)

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) =
            complete(status)

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
        ) {
            onActivity()
            notifications.trySend(value)
        }

        private fun complete(status: Int, value: ByteArray = ByteArray(0)) {
            if (status == BluetoothGatt.GATT_SUCCESS) {
                pendingOperation?.complete(value)
            } else {
                pendingOperation?.completeExceptionally(IOException("Bluetooth operation failed (status $status)"))
            }
        }
    }

    private companion object {
        const val TAG = "CasambiConnection"
        const val CONNECT_TIMEOUT_MS = 20_000L
        const val MAX_MTU = 517

        const val PACKET_DEVICE_INFO: Byte = 1
        const val PACKET_PUBLIC_KEY: Byte = 2
        const val PACKET_KEY_EXCHANGED: Byte = 3
        const val PACKET_AUTHENTICATE: Byte = 4
        const val PACKET_UNIT_STATES: Byte = 6
        const val PACKET_OPERATION: Byte = 7

        const val AUTH_PACKET = 1
        const val FIRST_DATA_PACKET = 2

        /** Units ignore packets if they miss too many before: 100 are fine, 200 are not. */
        const val RESERVED_PACKETS = 20

        /** Type, two coordinates and possibly flags. */
        val PUBLIC_KEY_PACKET_SIZES = 65..66

        val AUTH_UUID: UUID = UUID.fromString("c9ffde48-ca5a-0001-ab83-8f519b482f77")
        val CLIENT_CONFIGURATION_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }
}
