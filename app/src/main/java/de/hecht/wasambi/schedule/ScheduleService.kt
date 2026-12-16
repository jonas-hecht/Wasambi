/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package de.hecht.wasambi.schedule

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import de.hecht.wasambi.MainActivity
import de.hecht.wasambi.R
import de.hecht.wasambi.wasambi
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId

/** Switches lights while the app is in the background. */
class ScheduleService : Service() {
    private val scope = MainScope()
    private var running = 0

    override fun onBind(intent: Intent): IBinder? = null

    @SuppressLint("MissingPermission") // start() checks it.
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notification = Notification.Builder(this, createChannel(CHANNEL_RUNNING))
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.schedule_running))
            .build()
        startForeground(NOTIFICATION_RUNNING, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)

        val from = Instant.ofEpochMilli(intent?.getLongExtra(EXTRA_FROM, 0) ?: 0)
        val until = Instant.ofEpochMilli(intent?.getLongExtra(EXTRA_UNTIL, 0) ?: 0)
        val events = wasambi.schedules.schedules.value
            .latestEvents(from.minusMillis(1), until, ZoneId.systemDefault())
        running++
        scope.launch {
            events.map { event -> launch { run(event) } }.forEach { it.join() }
            running--
            if (running == 0) {
                wakeLock(this@ScheduleService).run { if (isHeld) release() }
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    @SuppressLint("MissingPermission") // start() checks it.
    private suspend fun run(event: ScheduleEvent) {
        val (network, unitId) = event.schedule
        val success = wasambi.networks.switchLight(network, unitId, event.on)
        Log.i(TAG, "Turning unit $unitId ${if (event.on) "on" else "off"}: success=$success")
        // One notification per light, which disappears as soon as a later event succeeds.
        val notificationTag = "$network/$unitId"
        val notificationManager = getSystemService(NotificationManager::class.java)
        if (success) {
            notificationManager.cancel(notificationTag, NOTIFICATION_FAILED)
        } else {
            val name = wasambi.networks.lightName(network, unitId) ?: getString(R.string.unknown_light)
            val notification = Notification.Builder(this, createChannel(CHANNEL_FAILED))
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(
                    getString(if (event.on) R.string.schedule_on_failed else R.string.schedule_off_failed, name),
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
            notificationManager.notify(notificationTag, NOTIFICATION_FAILED, notification)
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
        private const val TAG = "ScheduleService"
        private const val EXTRA_FROM = "from"
        private const val EXTRA_UNTIL = "until"
        private const val CHANNEL_RUNNING = "running"
        private const val CHANNEL_FAILED = "failed"
        private const val NOTIFICATION_RUNNING = 1
        private const val NOTIFICATION_FAILED = 2
        private const val WAKE_LOCK_TIMEOUT_MS = 120_000L

        private var wakeLock: PowerManager.WakeLock? = null

        private fun wakeLock(context: Context): PowerManager.WakeLock = wakeLock
            ?: context.getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Wasambi:schedule")
                .apply { setReferenceCounted(false) }
                .also { wakeLock = it }

        /** Runs everything that is scheduled in the given time span, including its boundaries. */
        fun start(context: Context, from: Instant, until: Instant) {
            if (context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                Log.w(TAG, "Bluetooth permission is missing")
                return
            }
            // Otherwise the phone may fall asleep before the light is switched.
            wakeLock(context.applicationContext).acquire(WAKE_LOCK_TIMEOUT_MS)
            context.startForegroundService(
                Intent(context, ScheduleService::class.java)
                    .putExtra(EXTRA_FROM, from.toEpochMilli())
                    .putExtra(EXTRA_UNTIL, until.toEpochMilli()),
            )
        }
    }
}
