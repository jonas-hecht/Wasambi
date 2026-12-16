/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package de.hecht.wasambi.casambi

import android.Manifest
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.ParcelUuid
import androidx.annotation.RequiresPermission
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import java.io.IOException
import java.util.UUID

object CasambiScanner {
    val SERVICE_UUID: UUID = UUID.fromString("0000fe4d-0000-1000-8000-00805f9b34fb")
    private const val MANUFACTURER_ID = 963

    /**
     * Scans for devices that accept connections. All units of a network share the address of the
     * network, therefore this finds networks and not individual units.
     */
    @RequiresPermission(Manifest.permission.BLUETOOTH_SCAN)
    fun scan(context: Context): Flow<BluetoothDevice> = callbackFlow {
        val scanner = context.getSystemService(BluetoothManager::class.java)?.adapter?.bluetoothLeScanner
            ?: throw IOException("Bluetooth is turned off")
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                if (result.scanRecord?.getManufacturerSpecificData(MANUFACTURER_ID) != null) {
                    trySend(result.device)
                }
            }

            override fun onScanFailed(errorCode: Int) {
                close(IOException("Bluetooth scan failed (error $errorCode)"))
            }
        }
        val filter = ScanFilter.Builder().setServiceUuid(ParcelUuid(SERVICE_UUID)).build()
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        scanner.startScan(listOf(filter), settings, callback)
        awaitClose { scanner.stopScan(callback) }
    }
}
