/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package de.hecht.wasambi

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.ForegroundServiceStartNotAllowedException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes

/**
 * Turns a light on or off, or toggles it if [on] is null.
 *
 * @param rampUp see [Schedule.rampUp][de.hecht.wasambi.schedule.Schedule.rampUp]
 */
data class SwitchCommand(val light: LightId, val on: Boolean?, val rampUp: Duration? = null)

/** Switches lights while the app is in the background. */
class SwitchService : Service() {
    private val scope = MainScope()
    private var running = 0

    override fun onBind(intent: Intent): IBinder? = null

    @SuppressLint("MissingPermission") // start() checks it.
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notification = Notification.Builder(this, createChannel(CHANNEL_RUNNING))
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.switching_lights))
            .build()
        startForeground(NOTIFICATION_RUNNING, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)

        val commands = intent?.let(::readCommands).orEmpty()
        val refreshDaylight = intent?.getBooleanExtra(EXTRA_REFRESH_DAYLIGHT, false) == true
        running++
        scope.launch {
            val jobs = commands.map { command -> launch { run(command) } }
            if (refreshDaylight) launch { wasambi.hcl.refresh() }.join()
            jobs.forEach { it.join() }
            running--
            if (running == 0) {
                releaseWakeLock()
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    @SuppressLint("MissingPermission") // start() checks it.
    private suspend fun run(command: SwitchCommand) {
        val onState = if (command.on != false) wasambi.hcl.stateWhenTurnedOn(command.light) else null
        val isOn = wasambi.networks.switchLight(command, onState)
        Log.i(TAG, "$command: on=$isOn")
        wasambi.widgets.onSwitched(command.light, isOn)
        // The user looks at the widget after toggling a light there, but not when a schedule runs.
        if (command.on != null) notifyAboutFailure(command.light, command.on, failed = isOn == null)
    }

    /** There is one notification per light, which disappears as soon as a later command succeeds. */
    private suspend fun notifyAboutFailure(light: LightId, on: Boolean, failed: Boolean) {
        val notificationManager = getSystemService(NotificationManager::class.java)
        if (!failed) {
            notificationManager.cancel(light.toString(), NOTIFICATION_FAILED)
        } else {
            val name = wasambi.networks.lightName(light) ?: getString(R.string.unknown_light)
            val notification = Notification.Builder(this, createChannel(CHANNEL_FAILED))
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(
                    getString(if (on) R.string.schedule_on_failed else R.string.schedule_off_failed, name),
                )
                .setContentText(getString(R.string.schedule_failed_reason))
                .setContentIntent(
                    PendingIntent.getActivity(
                        this,
                        0,
                        Intent(this, MainActivity::class.java),
                        PendingIntent.FLAG_IMMUTABLE,
                    ),
                )
                .setAutoCancel(true)
                .build()
            notificationManager.notify(light.toString(), NOTIFICATION_FAILED, notification)
        }
    }

    private fun createChannel(id: String): String {
        val channel = when (id) {
            CHANNEL_RUNNING ->
                NotificationChannel(id, getString(R.string.channel_running), NotificationManager.IMPORTANCE_LOW)
            else ->
                NotificationChannel(id, getString(R.string.channel_failed), NotificationManager.IMPORTANCE_DEFAULT)
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        return id
    }

    override fun onDestroy() {
        scope.cancel()
    }

    companion object {
        private const val TAG = "SwitchService"
        private const val EXTRA_LIGHTS = "lights"
        private const val EXTRA_ACTIONS = "actions"
        private const val ACTION_OFF = 0
        private const val ACTION_ON = 1
        private const val ACTION_TOGGLE = 2
        private const val CHANNEL_RUNNING = "running"
        private const val CHANNEL_FAILED = "failed"
        private const val NOTIFICATION_RUNNING = 1
        private const val NOTIFICATION_FAILED = 2

        private const val EXTRA_RAMPS = "ramps"
        private const val EXTRA_REFRESH_DAYLIGHT = "refresh_daylight"

        /** Enough to connect and to ramp up a light. */
        private val WAKE_LOCK_TIMEOUT = 2.minutes

        private var wakeLock: PowerManager.WakeLock? = null
        private var wakeLockUntil = 0L

        /** Keeps the phone awake for at least [duration], even if it was already kept awake before. */
        private fun holdWakeLock(context: Context, duration: Duration) {
            val until = SystemClock.elapsedRealtime() + duration.inWholeMilliseconds
            if (until <= wakeLockUntil) return
            wakeLockUntil = until
            // This replaces the previous timeout.
            wakeLock(context).acquire(duration.inWholeMilliseconds)
        }

        private fun releaseWakeLock() {
            wakeLockUntil = 0
            wakeLock?.run { if (isHeld) release() }
        }

        private fun wakeLock(context: Context): PowerManager.WakeLock = wakeLock
            ?: context.getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Wasambi:switch")
                .apply { setReferenceCounted(false) }
                .also { wakeLock = it }

        /**
         * @param refreshDaylight whether to adjust the lights that follow the daylight
         * @return false if the app isn't allowed to use Bluetooth or to start the service now
         */
        fun start(
            context: Context,
            commands: List<SwitchCommand> = emptyList(),
            refreshDaylight: Boolean = false,
        ): Boolean {
            if (context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                Log.w(TAG, "Bluetooth permission is missing")
                return false
            }
            // Otherwise the phone may fall asleep before the light is switched.
            holdWakeLock(
                context.applicationContext,
                WAKE_LOCK_TIMEOUT + (commands.mapNotNull { it.rampUp }.maxOrNull() ?: Duration.ZERO),
            )
            try {
                context.startForegroundService(
                    Intent(context, SwitchService::class.java)
                        .putExtra(EXTRA_LIGHTS, commands.map { it.light.toString() }.toTypedArray())
                        .putExtra(
                            EXTRA_ACTIONS,
                            commands.map {
                                when (it.on) {
                                    true -> ACTION_ON
                                    false -> ACTION_OFF
                                    null -> ACTION_TOGGLE
                                }
                            }.toIntArray(),
                        )
                        .putExtra(EXTRA_RAMPS, commands.map { it.rampUp?.inWholeMilliseconds ?: 0 }.toLongArray())
                        .putExtra(EXTRA_REFRESH_DAYLIGHT, refreshDaylight),
                )
            } catch (e: ForegroundServiceStartNotAllowedException) {
                // Happens when the app is in the background and Android doesn't make an exception.
                Log.w(TAG, "Not allowed to switch lights now", e)
                releaseWakeLock()
                return false
            }
            return true
        }

        private fun readCommands(intent: Intent): List<SwitchCommand> {
            val lights = intent.getStringArrayExtra(EXTRA_LIGHTS).orEmpty()
            val actions = intent.getIntArrayExtra(EXTRA_ACTIONS) ?: return emptyList()
            val ramps = intent.getLongArrayExtra(EXTRA_RAMPS) ?: LongArray(lights.size)
            return lights.indices.map { i ->
                val (light, action) = lights[i] to actions[i]
                SwitchCommand(
                    light = LightId.parse(light),
                    on = when (action) {
                        ACTION_ON -> true
                        ACTION_OFF -> false
                        else -> null
                    },
                    rampUp = ramps[i].takeIf { it > 0 }?.milliseconds,
                )
            }
        }
    }
}
