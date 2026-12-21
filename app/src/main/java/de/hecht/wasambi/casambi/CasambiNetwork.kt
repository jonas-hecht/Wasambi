/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package de.hecht.wasambi.casambi

import android.Manifest
import android.bluetooth.BluetoothDevice
import android.util.Log
import androidx.annotation.RequiresPermission
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.mapNotNull
import java.io.IOException
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * @param reported whether the network told us about the light since we connected. Before that,
 *     [online] doesn't mean anything.
 * @param starts changes whenever the light seems to get power again, see [hasStarted]
 */
data class Light(
    val unit: UnitConfig,
    val state: UnitState,
    val online: Boolean = false,
    private val on: Boolean = false,
    val reported: Boolean = false,
    val starts: Int = 0,
) {
    val id: Int get() = unit.id
    val name: String get() = unit.name

    val isOn: Boolean
        get() = on && state.isSwitchedOn != false && state.brightness != 0f

    /** Whether the network can't reach the light, most likely because a wall switch cut its power. */
    val hasNoPower: Boolean
        get() = reported && !online

    /**
     * Whether [report] means that a wall switch just gave the light its power back. The network
     * needs a while to notice that a light is gone. If it comes back before that, the only sign is
     * that it reports the same state again, which lights otherwise only do after a command.
     *
     * @param expected whether the light may report for another reason, e.g. a command
     */
    fun hasStarted(report: UnitReport, expected: Boolean): Boolean =
        reported && report.online && (!online || !expected && isOn && report.on && report.state.contentEquals(state.bytes))

    fun update(report: UnitReport, expected: Boolean): Light = copy(
        state = UnitState(unit.fixture, report.state),
        online = report.online,
        on = report.on,
        reported = true,
        starts = if (hasStarted(report, expected)) starts + 1 else starts,
    )
}

enum class NetworkStatus { LOADING, UNREGISTERED, PASSWORD_REQUIRED, LOGGING_IN, CONNECTING, CONNECTED }

enum class LoginError { WRONG_PASSWORD, NOT_REACHABLE }

data class NetworkState(
    val name: String? = null,
    val status: NetworkStatus = NetworkStatus.LOADING,
    val loginError: LoginError? = null,
    val lights: List<Light> = emptyList(),
)

/**
 * A Casambi network in reach and the lights in it. Must only be used on the main thread.
 *
 * @param urgent whether somebody needs the connection soon. Otherwise, after a failed attempt, the
 *     next one waits until the network is in reach, which uses little power, but may take a while.
 * @param onActivity see [CasambiConnection]
 */
class CasambiNetwork(
    val address: String,
    private val store: NetworkStore,
    private val sessions: SessionStore,
    private val scope: CoroutineScope,
    private val urgent: StateFlow<Boolean> = MutableStateFlow(true),
    private val onActivity: () -> Unit = {},
) {
    private val _state = MutableStateFlow(NetworkState())
    val state: StateFlow<NetworkState> = _state.asStateFlow()

    private var password = CompletableDeferred<String>()

    /** The latest command for each unit that hasn't been sent yet. */
    private val pendingOperations = LinkedHashMap<Int, Operation>()
    private val operationsAvailable = Channel<Unit>(Channel.CONFLATED)

    /** Units that the user is changing right now and the last report that we ignored for them. */
    private val held = mutableMapOf<Int, Hold>()

    private class Hold(val job: Job, var report: UnitReport?)

    /** When the last command was sent to each unit, and when we connected. */
    private val commandTimes = mutableMapOf<Int, TimeSource.Monotonic.ValueTimeMark>()
    private var connectedTime = TimeSource.Monotonic.markNow()

    /** Units that change gradually right now, see [rampUp] and [fadeTo]. */
    private val transitions = mutableMapOf<Int, Job>()

    val isTransitioning: Boolean
        get() = transitions.isNotEmpty()

    fun isTransitioning(unitId: Int) = unitId in transitions

    /** Keeps a connection to the network until cancelled. */
    @RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
    suspend fun run(device: BluetoothDevice) {
        val config = store.load(address) ?: logIn() ?: return
        _state.value = NetworkState(
            name = config.name,
            status = NetworkStatus.CONNECTING,
            lights = config.units.filter { it.fixture.isLight }.map { Light(it, it.fixture.defaultState) },
        )
        var staleLinks = 0
        var failures = 0
        while (true) {
            var retryDelay = RECONNECT_DELAY_MS
            try {
                if (failures > 0 && !urgent.value) {
                    waitInReach(device, config) {
                        staleLinks = 0
                        failures = 0
                    }
                } else {
                    connect(device, config) {
                        staleLinks = 0
                        failures = 0
                    }
                }
                failures++
            } catch (_: StaleLinkException) {
                // Connecting again too early would keep the link alive forever.
                staleLinks++
                retryDelay = LINK_TIMEOUT_MS * staleLinks
                Log.i(TAG, "Waiting $retryDelay ms for the previous link to $address to close")
            } catch (e: IOException) {
                Log.w(TAG, "No connection to $address", e)
                failures++
            } finally {
                pendingOperations.clear()
                _state.update { state ->
                    state.copy(
                        status = NetworkStatus.CONNECTING,
                        lights = state.lights.map { it.copy(online = false, reported = false) },
                    )
                }
            }
            delay(retryDelay)
        }
    }

    /**
     * Connects as soon as the network is in reach, unless the connection becomes [urgent] before.
     * Then this returns, so that the caller tries hard instead.
     */
    @RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
    private suspend fun waitInReach(device: BluetoothDevice, config: NetworkConfig, onConnected: () -> Unit) =
        coroutineScope {
            Log.i(TAG, "Waiting for $address to be in reach")
            lateinit var watcher: Job
            val attempt = launch {
                connect(device, config, whenInReach = true) {
                    watcher.cancel()
                    onConnected()
                }
            }
            watcher = launch {
                urgent.first { it }
                attempt.cancel()
            }
            attempt.join()
            watcher.cancel()
        }

    @RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
    private suspend fun connect(
        device: BluetoothDevice,
        config: NetworkConfig,
        whenInReach: Boolean = false,
        onConnected: () -> Unit,
    ) = coroutineScope {
        val connection = CasambiConnection(device, config.key, sessions, onActivity)
        val sender = launch(start = CoroutineStart.LAZY) { sendOperations(connection) }
        try {
            connection.run(
                onConnected = {
                    connectedTime = TimeSource.Monotonic.markNow()
                    _state.update { it.copy(status = NetworkStatus.CONNECTED) }
                    sender.start()
                    onConnected()
                },
                onReport = ::onReport,
                whenInReach = whenInReach,
            )
        } finally {
            sender.cancel()
        }
    }

    /** @return null if the cloud doesn't know this network */
    private suspend fun logIn(): NetworkConfig? {
        _state.value = NetworkState()
        var network = try {
            CasambiCloud.findNetwork(address) ?: return unregistered()
        } catch (_: IOException) {
            null
        }
        var error: LoginError? = null
        while (true) {
            password = CompletableDeferred()
            _state.value = NetworkState(network?.name, NetworkStatus.PASSWORD_REQUIRED, error)
            val password = password.await()
            _state.value = NetworkState(network?.name, NetworkStatus.LOGGING_IN)
            error = try {
                network = network ?: CasambiCloud.findNetwork(address) ?: return unregistered()
                return store.download(address, network.id, password)
            } catch (_: WrongPasswordException) {
                LoginError.WRONG_PASSWORD
            } catch (e: IOException) {
                Log.w(TAG, "Login failed", e)
                LoginError.NOT_REACHABLE
            }
        }
    }

    private fun unregistered(): NetworkConfig? {
        _state.value = NetworkState(status = NetworkStatus.UNREGISTERED)
        return null
    }

    fun submitPassword(value: String) {
        password.complete(value)
    }

    fun setPower(light: Light, on: Boolean) {
        transitions.remove(light.id)?.cancel()
        val fixture = light.unit.fixture
        val switch = fixture[ControlType.ONOFF]
        if (fixture[ControlType.DIMMER] == null && switch != null) {
            setState(light, light.state.with(switch, if (on) 1 else 0))
        } else {
            held.remove(light.id)?.job?.cancel()
            enqueue(if (on) Operation.turnOn(light.id) else Operation.turnOff(light.id))
        }
    }

    /** Applies [state] immediately in the UI and sends it to the unit as soon as possible. */
    fun setState(light: Light, state: UnitState) {
        transitions.remove(light.id)?.cancel()
        updateLight(light.id) { it.copy(state = state, on = true) }
        hold(light.id)
        enqueue(Operation.setState(light.id, state))
    }

    /**
     * Waits for a connection and switches the light until it reports the desired state.
     *
     * @param on null to toggle the light
     * @param rampUp see [Schedule.rampUp][de.hecht.wasambi.schedule.Schedule.rampUp]
     * @param onState the state to turn the light on with instead of its last one
     * @return whether the light is on now
     */
    suspend fun switchLight(
        unitId: Int,
        on: Boolean?,
        rampUp: Duration? = null,
        onState: ((Light) -> UnitState)? = null,
    ): Boolean {
        var target = on
        while (true) {
            val light = reachableLight(unitId)
            // The state that the light had before we tried to switch it for the first time counts.
            val desired = target ?: !light.isOn
            target = desired
            if (light.isOn == desired) return desired
            val newState = if (desired) onState?.invoke(light) else null
            if (desired && rampUp != null && light.state.brightness != null) return rampUp(unitId, rampUp, newState)
            if (newState != null) setState(light, newState) else setPower(light, desired)
            withTimeoutOrNull(CONFIRMATION_TIMEOUT_MS) { state.first { it.light(unitId)?.isOn == desired } }
        }
    }

    /**
     * Raises the brightness evenly from 0 to 100 %, or to the brightness of [target]. Stops if
     * somebody else switches the light in the meantime, because they probably want something else.
     *
     * @param target the state to end with, or null to keep everything but the brightness
     * @return whether the light is on afterwards
     */
    private suspend fun rampUp(unitId: Int, duration: Duration, target: UnitState?): Boolean {
        val targetLevel = target?.brightness?.let { (it * MAX_LEVEL).roundToInt() } ?: MAX_LEVEL
        val ramp = scope.launch {
            val start = TimeSource.Monotonic.markNow()
            // There is no point in sending the same level twice.
            val interval = maxOf(RAMP_INTERVAL, duration / targetLevel.coerceAtLeast(1))
            var sentLevel = 0
            var wasOn = false
            var finalAttempts = 0
            while (true) {
                // If the connection is lost, the brightness jumps to where it should be by now.
                val light = reachableLight(unitId)
                val reportedLevel = (light.state.brightness ?: 0f) * MAX_LEVEL
                if (wasOn && !light.isOn || light.isOn && reportedLevel > sentLevel + RAMP_TOLERANCE) {
                    Log.i(TAG, "Unit $unitId was switched by somebody else while ramping up")
                    break
                }
                wasOn = wasOn || light.isOn
                val progress = (start.elapsedNow() / duration).coerceAtMost(1.0)
                if (progress == 1.0) {
                    // The last level may have been lost on the way.
                    val reached = light.isOn && abs(reportedLevel - targetLevel) <= 1
                    if (reached || finalAttempts++ == FINAL_ATTEMPTS) break
                }
                sentLevel = (progress * targetLevel).roundToInt().coerceAtLeast(1)
                enqueue(
                    if (target == null) {
                        Operation.setLevel(unitId, sentLevel)
                    } else {
                        Operation.setState(unitId, target.withBrightness(sentLevel.toFloat() / MAX_LEVEL))
                    },
                )
                delay(if (progress == 1.0) CONFIRMATION_TIMEOUT_MS.milliseconds else interval)
            }
        }
        transitions.put(unitId, ramp)?.cancel()
        try {
            ramp.join()
        } finally {
            ramp.cancel()
            transitions.remove(unitId, ramp)
        }
        return state.value.light(unitId)?.isOn == true
    }

    /**
     * Changes the light to [target] smoothly. Stops when the user changes it. Repeats the last step
     * if it gets lost, for example because the light has just got power and isn't ready yet.
     */
    fun fadeTo(light: Light, target: UnitState, duration: Duration) {
        val from = light.state
        val steps = (duration / RAMP_INTERVAL).toInt().coerceAtLeast(1)
        val fade = scope.launch {
            for (step in 1..steps) {
                enqueue(Operation.setState(light.id, from.interpolate(target, step.toFloat() / steps)))
                if (step < steps) delay(RAMP_INTERVAL)
            }
            val brightness = target.brightness ?: return@launch
            repeat(FINAL_ATTEMPTS) {
                delay(FADE_CONFIRMATION)
                val current = state.value.light(light.id)?.takeIf { it.online && it.isOn } ?: return@launch
                if (abs((current.state.brightness ?: return@launch) - brightness) * MAX_LEVEL < 2) return@launch
                Log.i(TAG, "Unit ${light.id} missed a command")
                enqueue(Operation.setState(light.id, target))
            }
        }
        transitions.put(light.id, fade)?.cancel()
        fade.invokeOnCompletion { transitions.remove(light.id, fade) }
    }

    /** Waits until the light can be switched. */
    private suspend fun reachableLight(unitId: Int): Light = state
        .mapNotNull { state -> state.light(unitId)?.takeIf { state.status == NetworkStatus.CONNECTED && it.online } }
        .first()

    private fun NetworkState.light(id: Int): Light? = lights.find { it.id == id }

    private fun enqueue(operation: Operation) {
        pendingOperations[operation.unitId] = operation
        commandTimes[operation.unitId] = TimeSource.Monotonic.markNow()
        operationsAvailable.trySend(Unit)
    }

    @RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
    private suspend fun sendOperations(connection: CasambiConnection) {
        for (signal in operationsAvailable) {
            while (pendingOperations.isNotEmpty()) {
                val operation = pendingOperations.remove(pendingOperations.keys.first()) ?: break
                try {
                    connection.send(operation)
                } catch (e: IOException) {
                    Log.w(TAG, "Failed to send operation", e)
                }
                // Dragging a slider would flood the mesh network otherwise.
                delay(SEND_INTERVAL_MS)
            }
        }
    }

    /**
     * Ignores reports of a unit for a moment after the user changed it. They lag behind and would
     * make the controls jump. The last one is applied afterwards.
     */
    private fun hold(unitId: Int) {
        val previous = held.remove(unitId)
        previous?.job?.cancel()
        val job = scope.launch {
            delay(HOLD_MS)
            held.remove(unitId)?.report?.let(::applyReport)
        }
        held[unitId] = Hold(job, previous?.report)
    }

    private fun onReport(report: UnitReport) {
        val hold = held[report.unitId]
        if (hold != null) hold.report = report else applyReport(report)
    }

    private fun applyReport(report: UnitReport) {
        val lastReason = maxOf(connectedTime, commandTimes[report.unitId] ?: connectedTime)
        updateLight(report.unitId) { it.update(report, expected = lastReason.elapsedNow() < REPORT_DELAY) }
    }

    private fun updateLight(id: Int, transform: (Light) -> Light) = _state.update { state ->
        state.copy(lights = state.lights.map { if (it.id == id) transform(it) else it })
    }

    private companion object {
        const val TAG = "CasambiNetwork"
        const val RECONNECT_DELAY_MS = 1_000L

        /** Android closes unused links after 4 seconds. */
        const val LINK_TIMEOUT_MS = 4_500L

        const val SEND_INTERVAL_MS = 100L
        const val HOLD_MS = 1_000L
        const val CONFIRMATION_TIMEOUT_MS = 3_000L

        const val MAX_LEVEL = 255
        val RAMP_INTERVAL = 250.milliseconds

        /** How much brighter than requested a light may report to be before we assume somebody else changed it. */
        const val RAMP_TOLERANCE = 13
        const val FINAL_ATTEMPTS = 3

        /** Lights report about 0.1 seconds after they received a command. */
        val FADE_CONFIRMATION = 1.seconds

        /** Reports that arrive later have nothing to do with a command or a new connection. */
        val REPORT_DELAY = 5.seconds
    }
}
