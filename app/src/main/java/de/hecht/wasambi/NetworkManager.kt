/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package de.hecht.wasambi

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.util.Log
import androidx.annotation.RequiresPermission
import de.hecht.wasambi.casambi.CasambiNetwork
import de.hecht.wasambi.casambi.CasambiScanner
import de.hecht.wasambi.casambi.NetworkStore
import de.hecht.wasambi.casambi.SessionStore
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException

/**
 * Knows the networks in reach and decides when to be connected to them: while the user interface is
 * visible and while a schedule switches a light. Must only be used on the main thread.
 */
class NetworkManager(private val context: Context) {
    private val scope = MainScope()
    private val store = NetworkStore(context)
    private val sessions = SessionStore(context)
    private val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter

    private val _bluetoothEnabled = MutableStateFlow(true)
    val bluetoothEnabled: StateFlow<Boolean> = _bluetoothEnabled.asStateFlow()

    private val _networks = MutableStateFlow(emptyList<CasambiNetwork>())
    val networks: StateFlow<List<CasambiNetwork>> = _networks.asStateFlow()

    private var search: Job? = null
    private var pendingStop: Job? = null
    private var scheduledCommands = 0
    private val connections = mutableMapOf<String, Job>()

    /** Searches for networks and connects to them until some time after [stop] is called. */
    @RequiresPermission(allOf = [Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT])
    fun start() {
        pendingStop?.cancel()
        if (search != null) return
        search = scope.launch {
            observeBluetooth().collectLatest { enabled ->
                _bluetoothEnabled.value = enabled
                if (enabled) search() else closeConnections()
            }
        }
    }

    /**
     * Connecting again takes several seconds, so stay connected for a moment in case the user only
     * had a quick look at another app or rotated the phone.
     */
    fun stop() {
        pendingStop?.cancel()
        pendingStop = scope.launch {
            delay(STOP_DELAY_MS)
            search?.cancel()
            search = null
            closeUnusedConnections()
        }
    }

    /**
     * Switches a light of a known network, whether the user interface is visible or not.
     *
     * @return whether the light confirmed it
     */
    @RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
    suspend fun switchLight(address: String, unitId: Int, on: Boolean): Boolean {
        if (adapter?.isEnabled != true || store.load(address) == null) return false
        scheduledCommands++
        try {
            val network = connect(adapter.getRemoteDevice(address))
            return withTimeoutOrNull(SWITCH_TIMEOUT_MS) { network.switchLight(unitId, on) } != null
        } finally {
            scheduledCommands--
            closeUnusedConnections()
        }
    }

    suspend fun lightName(address: String, unitId: Int): String? =
        store.load(address)?.units?.find { it.id == unitId }?.name

    private fun closeUnusedConnections() {
        if (search == null && scheduledCommands == 0) closeConnections()
    }

    private fun closeConnections() {
        connections.values.forEach { it.cancel() }
        connections.clear()
    }

    @RequiresPermission(allOf = [Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT])
    private suspend fun search() {
        while (true) {
            try {
                CasambiScanner.scan(context).collect { connect(it) }
            } catch (e: IOException) {
                Log.w(TAG, "Scan failed", e)
            }
            delay(SCAN_RETRY_DELAY_MS)
        }
    }

    @RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
    private fun connect(device: BluetoothDevice): CasambiNetwork {
        val address = device.address
        val network = _networks.value.find { it.address == address }
            ?: CasambiNetwork(address, store, sessions, scope).also { new -> _networks.update { it + new } }
        if (address !in connections) connections[address] = scope.launch { network.run(device) }
        return network
    }

    /** Deletes the stored key, so that the password has to be entered again. */
    fun forget(network: CasambiNetwork) {
        scope.launch {
            store.forget(network.address)
            sessions.forget(network.address)
            // The running scan finds it again.
            _networks.update { it - network }
            connections.remove(network.address)?.cancel()
        }
    }

    private fun observeBluetooth(): Flow<Boolean> = callbackFlow {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                trySend(adapter?.isEnabled == true)
            }
        }
        // Not exported receivers don't get this broadcast, because Bluetooth has its own UID.
        context.registerReceiver(
            receiver,
            IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED),
            Context.RECEIVER_EXPORTED,
        )
        trySend(adapter?.isEnabled == true)
        awaitClose { context.unregisterReceiver(receiver) }
    }.distinctUntilChanged()

    private companion object {
        const val TAG = "NetworkManager"
        const val SCAN_RETRY_DELAY_MS = 5_000L

        /** Must be below the 10 seconds after which Android freezes apps in the background. */
        const val STOP_DELAY_MS = 5_000L

        const val SWITCH_TIMEOUT_MS = 60_000L
    }
}
