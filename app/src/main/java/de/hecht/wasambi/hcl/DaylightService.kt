/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package de.hecht.wasambi.hcl

import android.Manifest
import android.annotation.SuppressLint
import android.app.ForegroundServiceStartNotAllowedException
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
import android.util.Log
import de.hecht.wasambi.MainActivity
import de.hecht.wasambi.R
import de.hecht.wasambi.TimedWakeLock
import de.hecht.wasambi.wasambi
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.minutes

/**
 * Stays connected to the networks with lights that follow the daylight, so that a light that is
 * turned on with a switch is adjusted right away, and not only at the next [HclController.refresh].
 */
class DaylightService : Service() {
    private val scope = MainScope()
    private var refresh: Job? = null

    override fun onBind(intent: Intent): IBinder? = null

    @SuppressLint("MissingPermission") // start() checks it.
    override fun onCreate() {
        super.onCreate()
        val hcl = wasambi.hcl
        scope.launch {
            hcl.enabled.collect { lights ->
                if (lights.isEmpty()) {
                    stopSelf()
                } else {
                    wasambi.networks.keep(lights.map { it.network }.toSet())
                }
            }
        }
    }

    @SuppressLint("MissingPermission") // start() checks it.
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notification = Notification.Builder(this, createChannel())
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.following_daylight))
            .setContentText(getString(R.string.following_daylight_text))
            .setContentIntent(
                PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE),
            )
            .build()
        startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        if (intent?.action == ACTION_REFRESH && refresh?.isActive != true) {
            refresh = scope.launch {
                try {
                    wasambi.hcl.refresh()
                } finally {
                    wakeLock(this@DaylightService).release()
                }
            }
        }
        return START_STICKY
    }

    private fun createChannel(): String {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.channel_daylight),
            NotificationManager.IMPORTANCE_MIN,
        )
        channel.description = getString(R.string.channel_daylight_description)
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        return CHANNEL_ID
    }

    @SuppressLint("MissingPermission") // Keeping nothing needs no permission.
    override fun onDestroy() {
        wasambi.networks.keep(emptySet())
        scope.cancel()
    }

    companion object {
        private const val TAG = "DaylightService"
        private const val CHANNEL_ID = "daylight"
        private const val NOTIFICATION_ID = 3
        private const val ACTION_REFRESH = "refresh"

        /** Enough to connect and to fade the lights. */
        private val REFRESH_WAKE_LOCK = 1.minutes

        private var wakeLock: TimedWakeLock? = null

        private fun wakeLock(context: Context): TimedWakeLock =
            wakeLock ?: TimedWakeLock(context.applicationContext, "Wasambi:daylight").also { wakeLock = it }

        /**
         * Starts the service if a light follows the daylight, and stops it otherwise.
         *
         * @param refresh whether to adjust the lights now
         * @return false if the app isn't allowed to use Bluetooth or to start the service now
         */
        fun start(context: Context, refresh: Boolean = false): Boolean {
            if (context.wasambi.hcl.enabled.value.isEmpty()) {
                context.stopService(Intent(context, DaylightService::class.java))
                return true
            }
            if (context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                Log.w(TAG, "Bluetooth permission is missing")
                return false
            }
            if (refresh) wakeLock(context).hold(REFRESH_WAKE_LOCK)
            try {
                context.startForegroundService(
                    Intent(context, DaylightService::class.java).setAction(if (refresh) ACTION_REFRESH else null),
                )
            } catch (e: ForegroundServiceStartNotAllowedException) {
                // Happens when the app is in the background and Android doesn't make an exception.
                Log.w(TAG, "Not allowed to start now", e)
                if (refresh) wakeLock(context).release()
                return false
            }
            return true
        }
    }
}
