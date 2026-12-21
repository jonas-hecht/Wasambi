/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package de.hecht.wasambi.hcl

import android.Manifest
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import androidx.annotation.RequiresPermission
import androidx.core.content.edit
import de.hecht.wasambi.LightId
import de.hecht.wasambi.NetworkManager
import de.hecht.wasambi.casambi.CasambiNetwork
import de.hecht.wasambi.casambi.Light
import de.hecht.wasambi.casambi.NetworkState
import de.hecht.wasambi.casambi.NetworkStatus
import de.hecht.wasambi.casambi.UnitState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Instant
import kotlin.math.abs
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Makes the lights for which the user enabled it follow the [Daylight] while they are on.
 *
 * The [DaylightService] stays connected to their networks, so that a light is adjusted as soon as
 * it's turned on, also with a switch. While the phone sleeps, the app wakes up every 15 minutes to
 * follow the daylight and to connect again if the connection was lost.
 *
 * If somebody else changes a light, it's paused until the light is turned off, so that nobody has
 * to fight against it. The network needs about 15 seconds to notice that a wall switch cut the
 * power of a light. If the light is back before that, it takes some seconds until we hear of it.
 * That only matters for paused lights, because all others come back with the right values.
 *
 * Must only be used on the main thread.
 */
class HclController(private val context: Context, private val networks: NetworkManager) {
    private val scope = MainScope()
    private val preferences = context.getSharedPreferences("hcl", Context.MODE_PRIVATE)
    val places = LocationStore(context)

    private val _enabled = MutableStateFlow(loadSet(KEY_ENABLED))
    val enabled: StateFlow<Set<LightId>> = _enabled.asStateFlow()

    private val _paused = MutableStateFlow(loadSet(KEY_PAUSED))
    val paused: StateFlow<Set<LightId>> = _paused.asStateFlow()

    /**
     * What we sent to each light last, to notice when somebody else changes it. A light that is
     * switched on with the wall switch gets these values back.
     */
    private val sent = mutableMapOf<LightId, Sent>()

    private class Sent(val target: LightTarget, val time: Long)

    /** Lights that were off when we last looked, and therefore are turned on when they're on again. */
    private val off = mutableSetOf<LightId>()

    /** The last known [Light.starts]. */
    private val starts = mutableMapOf<LightId, Int>()

    /**
     * Changes when the lights should be checked although nothing else changed. A timer doesn't do
     * because it stops while the phone sleeps.
     */
    private val refreshes = MutableStateFlow(0)

    init {
        for ((key, value) in preferences.all) {
            if (!key.startsWith(PREFIX_SENT) || value !is String) continue
            val (brightness, kelvin) = value.split(':')
            // The time is unknown after a restart, but it's long ago in any case.
            sent[LightId.parse(key.removePrefix(PREFIX_SENT))] = Sent(LightTarget(brightness.toFloat(), kelvin.toInt()), 0)
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun start() {
        // Android forgets alarms on a reboot or when the user stops the app, and an alarm may have
        // fired without scheduling the next one, e.g. because the app crashed.
        val due = preferences.getLong(KEY_REFRESH_DUE, 0)
        val now = SystemClock.elapsedRealtime()
        if (refreshIntent(PendingIntent.FLAG_NO_CREATE) == null || due < now || due > now + REFRESH_INTERVAL.inWholeMilliseconds) {
            scheduleRefresh()
        }
        DaylightService.start(context)
        val ticker = flow {
            while (true) {
                emit(Unit)
                delay(CHECK_INTERVAL)
            }
        }
        val states = networks.networks.flatMapLatest { networks ->
            if (networks.isEmpty()) return@flatMapLatest flowOf(emptyList())
            combine(networks.map { network -> network.state.map { network to it } }) { it.toList() }
        }
        scope.launch {
            combine(states, merge(ticker, refreshes), _enabled, _paused, places.saved) { states, _, _, _, _ -> states }
                .collect { states -> states.forEach { (network, state) -> adjust(network, state) } }
        }
    }

    fun isEnabled(light: LightId) = light in _enabled.value

    fun setEnabled(light: LightId, enabled: Boolean) {
        forget(light)
        _enabled.update { if (enabled) it + light else it - light }
        saveSet(KEY_ENABLED, _enabled.value)
        scheduleRefresh()
        DaylightService.start(context)
    }

    /** Stops adjusting the light until it's turned off, because the user changed it. */
    fun pause(light: LightId) {
        if (light !in _enabled.value || light in _paused.value) return
        Log.i(TAG, "Pausing $light")
        _paused.update { it + light }
        saveSet(KEY_PAUSED, _paused.value)
    }

    fun resume(light: LightId) = forget(light)

    /** What the light should look like now. */
    fun target(light: Light, now: Instant = Instant.now()): LightTarget {
        val target = Daylight.target(now, places.current().location)
        val range = light.unit.fixture.temperatureRange ?: return target
        return target.copy(kelvin = target.kelvin.coerceIn(range))
    }

    /**
     * How to turn on the light if it follows the daylight, or null if it doesn't. Turning on with
     * these values avoids a visible change right afterwards.
     */
    fun stateWhenTurnedOn(light: LightId): ((Light) -> UnitState)? {
        if (light !in _enabled.value || light in _paused.value) return null
        return { unit -> target(unit).also { remember(light, it) }.applyTo(unit.state) }
    }

    /** Adjusts the lights in the background, and connects to their networks if necessary. */
    @RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
    suspend fun refresh() {
        scheduleRefresh()
        coroutineScope {
            for (address in _enabled.value.map { it.network }.toSet()) {
                launch {
                    networks.withNetwork(address, REFRESH_TIMEOUT) { network ->
                        network.state.first { it.status == NetworkStatus.CONNECTED }
                        refreshes.update { it + 1 }
                        // adjust() runs on each state update. Give the lights time to report and to fade.
                        delay(REPORT_WAIT)
                        while (network.isTransitioning) delay(100)
                        delay(REPORT_WAIT)
                    }
                }
            }
        }
    }

    fun scheduleRefresh() {
        val alarmManager = context.getSystemService(AlarmManager::class.java)
        val intent = refreshIntent(PendingIntent.FLAG_UPDATE_CURRENT) ?: return
        if (_enabled.value.isEmpty()) {
            alarmManager.cancel(intent)
            intent.cancel()
        } else {
            // An inexact alarm may come up to 11 minutes late, which is too much around dawn.
            val due = SystemClock.elapsedRealtime() + REFRESH_INTERVAL.inWholeMilliseconds
            alarmManager.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, due, intent)
            preferences.edit { putLong(KEY_REFRESH_DUE, due) }
        }
    }

    private fun refreshIntent(flags: Int): PendingIntent? = PendingIntent.getBroadcast(
        context,
        0,
        Intent(context, HclReceiver::class.java),
        flags or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun adjust(network: CasambiNetwork, state: NetworkState) {
        if (state.status != NetworkStatus.CONNECTED) return
        for (light in state.lights) {
            val id = LightId(network.address, light.id)
            // During a ramp, the light may still report to be off, so don't look at it at all.
            if (id !in _enabled.value || !light.reported) continue
            val restarted = starts.put(id, light.starts).let { it != null && it != light.starts }
            if (light.hasNoPower || restarted) {
                // Like turning it off, this ends a pause.
                forget(id)
                if (off.add(id)) Log.i(TAG, "$id has no power or just got it back")
            }
            if (!light.online || network.isTransitioning(light.id)) continue
            if (!light.isOn) {
                // This ends a pause, and the light gets the right values when it's turned on again.
                forget(id)
                off += id
                continue
            }
            val turnedOn = off.remove(id)
            if (id in _paused.value) continue
            val last = sent[id]
            val brightness = light.state.brightness
            // Only the brightness tells, because some lights ignore and don't report the temperature.
            if (last != null && brightness != null &&
                SystemClock.elapsedRealtime() - last.time > SETTLE_MS &&
                abs(brightness - last.target.brightness) > TOLERANCE
            ) {
                Log.i(TAG, "$id was changed by somebody else")
                pause(id)
                continue
            }
            val target = target(light)
            if (last == null || last.target.differsFrom(target)) {
                Log.i(TAG, "Adjusting $id to $target")
                // A light that was turned on with a switch has its values from when it was turned off.
                network.fadeTo(light, target.applyTo(light.state), if (turnedOn) TURN_ON_FADE_DURATION else FADE_DURATION)
                remember(id, target)
            }
        }
    }

    private fun remember(light: LightId, target: LightTarget) {
        sent[light] = Sent(target, SystemClock.elapsedRealtime())
        preferences.edit { putString(PREFIX_SENT + light, "${target.brightness}:${target.kelvin}") }
    }

    private fun forget(light: LightId) {
        if (sent.remove(light) != null) preferences.edit { remove(PREFIX_SENT + light) }
        if (light in _paused.value) {
            _paused.update { it - light }
            saveSet(KEY_PAUSED, _paused.value)
        }
    }

    private fun loadSet(key: String): Set<LightId> =
        preferences.getStringSet(key, emptySet()).orEmpty().map(LightId::parse).toSet()

    private fun saveSet(key: String, lights: Set<LightId>) =
        preferences.edit { putStringSet(key, lights.map { it.toString() }.toSet()) }

    private fun LightTarget.differsFrom(other: LightTarget) =
        abs(brightness - other.brightness) >= 0.01f || abs(kelvin - other.kelvin) >= 30

    private fun LightTarget.applyTo(state: UnitState) = state.withBrightness(brightness).withTemperature(kelvin)

    private companion object {
        const val TAG = "HclController"
        const val KEY_ENABLED = "enabled"
        const val KEY_PAUSED = "paused"
        const val KEY_REFRESH_DUE = "refresh_due"
        const val PREFIX_SENT = "sent:"
        const val CHECK_INTERVAL = 60_000L
        val REFRESH_INTERVAL = 15.minutes
        val REFRESH_TIMEOUT = 30.seconds
        const val REPORT_WAIT = 1_500L
        val FADE_DURATION = 5.seconds
        val TURN_ON_FADE_DURATION = 500.milliseconds

        /** Reports lag behind what we sent, so they are only compared after a while. */
        const val SETTLE_MS = 10_000L

        /** More than rounding errors, which are 1/255. */
        const val TOLERANCE = 0.03f
    }
}
