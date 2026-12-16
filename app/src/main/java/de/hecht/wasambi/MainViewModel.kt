/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package de.hecht.wasambi

import android.Manifest
import android.app.Application
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.util.Log
import androidx.annotation.RequiresPermission
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import de.hecht.wasambi.casambi.CasambiNetwork
import de.hecht.wasambi.casambi.CasambiScanner
import de.hecht.wasambi.casambi.NetworkStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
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
import java.io.IOException

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val store = NetworkStore(application)

    private val _bluetoothEnabled = MutableStateFlow(true)
    val bluetoothEnabled: StateFlow<Boolean> = _bluetoothEnabled.asStateFlow()

    private val _networks = MutableStateFlow(emptyList<CasambiNetwork>())
    val networks: StateFlow<List<CasambiNetwork>> = _networks.asStateFlow()

    private var session: Job? = null
    private var pendingStop: Job? = null
    private val connections = mutableMapOf<String, Job>()

    /** Searches for networks and connects to them until some time after [stop] is called. */
    @RequiresPermission(allOf = [Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT])
    fun start() {
        pendingStop?.cancel()
        if (session?.isActive == true) return
        session = viewModelScope.launch {
            observeBluetooth().collectLatest { enabled ->
                _bluetoothEnabled.value = enabled
                if (enabled) coroutineScope { search(this) }
            }
        }
    }

    /**
     * Connecting again takes several seconds, so stay connected for a moment in case the user only
     * had a quick look at another app or rotated the phone.
     */
    fun stop() {
        pendingStop?.cancel()
        pendingStop = viewModelScope.launch {
            delay(STOP_DELAY_MS)
            session?.cancel()
            session = null
        }
    }

    @RequiresPermission(allOf = [Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT])
    private suspend fun search(scope: CoroutineScope) {
        connections.clear()
        while (true) {
            try {
                CasambiScanner.scan(getApplication()).collect { connect(it, scope) }
            } catch (e: IOException) {
                Log.w(TAG, "Scan failed", e)
            }
            delay(SCAN_RETRY_DELAY_MS)
        }
    }

    @RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
    private fun connect(device: BluetoothDevice, scope: CoroutineScope) {
        val address = device.address
        if (address in connections) return
        val network = _networks.value.find { it.address == address }
            ?: CasambiNetwork(address, store, viewModelScope).also { new -> _networks.update { it + new } }
        connections[address] = scope.launch { network.run(device) }
    }

    /** Deletes the stored key, so that the password has to be entered again. */
    fun forget(network: CasambiNetwork) {
        viewModelScope.launch {
            store.forget(network.address)
            // The running scan finds it again.
            _networks.update { it - network }
            connections.remove(network.address)?.cancel()
        }
    }

    private fun observeBluetooth(): Flow<Boolean> = callbackFlow {
        val context: Context = getApplication()
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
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
        const val TAG = "MainViewModel"
        const val SCAN_RETRY_DELAY_MS = 5_000L

        /** Must be below the 10 seconds after which Android freezes apps in the background. */
        const val STOP_DELAY_MS = 5_000L
    }
}
