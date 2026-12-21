/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package de.hecht.wasambi

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.util.Log
import androidx.annotation.RequiresPermission
import de.hecht.wasambi.casambi.UnitState
import de.hecht.wasambi.casambi.Light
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
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * Knows the networks in reach and decides when to be connected to them: while the user interface is
 * visible, while a schedule or the widget switches a light, and to the networks that are [kept].
 * Must only be used on the main thread.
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

    private val searching = MutableStateFlow(false)
    private val kept = MutableStateFlow(emptySet<String>())

    /** Whether somebody waits for a connection right now. */
    private val urgent = MutableStateFlow(false)

    /** Lets the app handle what arrives while the phone sleeps. */
    private val wakeLock = TimedWakeLock(context, "Wasambi:network")

    /**
     * How many screens are visible. A new screen may become visible before the previous one is
     * hidden, for example when a notification is tapped.
     */
    private var users = 0
    private var pendingStop: Job? = null
    private var runningCommands = 0
    private val connections = mutableMapOf<String, Job>()

    /** Searches for networks and connects to them until some time after each call has been followed by [stop]. */
    @RequiresPermission(allOf = [Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT])
    fun start() {
        users++
        pendingStop?.cancel()
        searching.value = true
        updateUrgency()
    }

    init {
        @SuppressLint("MissingPermission") // Nothing is kept or searched without it.
        scope.launch {
            combine(observeBluetooth(), searching, kept, ::Triple).collectLatest { (enabled, searching, kept) ->
                _bluetoothEnabled.value = enabled
                if (!enabled) return@collectLatest closeConnections()
                closeUnusedConnections()
                kept.forEach { address -> connect(adapter!!.getRemoteDevice(address)) }
                if (searching) search()
            }
        }
    }

    /**
     * Stays connected to these networks, if they are known, until this is called again. When a
     * network is out of reach, it's connected to as soon as it's in reach again.
     */
    @RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
    fun keep(addresses: Set<String>) {
        kept.value = addresses.filterTo(mutableSetOf()) { BluetoothAdapter.checkBluetoothAddress(it) }
    }

    /**
     * Connecting again takes several seconds, so stay connected for a moment in case the user only
     * had a quick look at another app or rotated the phone.
     */
    fun stop() {
        users--
        if (users > 0) return
        pendingStop?.cancel()
        pendingStop = scope.launch {
            delay(STOP_DELAY_MS)
            searching.value = false
            updateUrgency()
        }
    }

    /**
     * Switches a light of a known network, whether the user interface is visible or not.
     *
     * @return whether the light is on now, or null if it couldn't be switched
     */
    @RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
    suspend fun switchLight(command: SwitchCommand, onState: ((Light) -> UnitState)? = null): Boolean? {
        val (address, unitId) = command.light
        // Nobody wants to wait for long after pressing a button.
        val timeout = if (command.on == null) TOGGLE_TIMEOUT_MS else SCHEDULE_TIMEOUT_MS
        return withNetwork(address, timeout.milliseconds + (command.rampUp ?: Duration.ZERO)) { network ->
            network.switchLight(unitId, command.on, command.rampUp, onState)
        }
    }

    /**
     * Connects to a known network, whether the user interface is visible or not, and stays
     * connected while [block] runs.
     *
     * @return null if [block] didn't finish within [timeout] or Bluetooth is off
     */
    @RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
    suspend fun <T : Any> withNetwork(address: String, timeout: Duration, block: suspend (CasambiNetwork) -> T): T? {
        if (adapter?.isEnabled != true || store.load(address) == null) return null
        runningCommands++
        updateUrgency()
        try {
            val network = connect(adapter.getRemoteDevice(address))
            return withTimeoutOrNull(timeout) { block(network) }
        } finally {
            runningCommands--
            updateUrgency()
            closeUnusedConnections()
        }
    }

    suspend fun lightName(light: LightId): String? =
        store.load(light.network)?.units?.find { it.id == light.unitId }?.name

    /** The names of all lights in networks that the user has logged in to, whether in reach or not. */
    suspend fun knownLights(): List<Pair<LightId, String>> = store.loadAll().flatMap { (address, config) ->
        config.units.filter { it.fixture.isLight }.map { LightId(address, it.id) to it.name }
    }

    private fun updateUrgency() {
        urgent.value = searching.value || runningCommands > 0
    }

    private fun closeUnusedConnections() {
        if (urgent.value) return
        val unused = connections.keys - kept.value
        unused.forEach { connections.remove(it)?.cancel() }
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
            ?: CasambiNetwork(address, store, sessions, scope, urgent, ::onActivity)
                .also { new -> _networks.update { it + new } }
        if (address !in connections) connections[address] = scope.launch { network.run(device) }
        return network
    }

    /** Called on a Bluetooth thread. A light may have been switched, and HCL may need to adjust it. */
    private fun onActivity() {
        if (!urgent.value) wakeLock.hold(ACTIVITY_WAKE_LOCK)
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

        const val SCHEDULE_TIMEOUT_MS = 60_000L
        const val TOGGLE_TIMEOUT_MS = 15_000L

        /** Enough to adjust a light that was turned on, or to connect again after the connection was lost. */
        val ACTIVITY_WAKE_LOCK = 10.seconds
    }
}
