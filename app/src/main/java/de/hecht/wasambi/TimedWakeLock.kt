/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package de.hecht.wasambi

import android.content.Context
import android.os.PowerManager
import android.os.SystemClock
import kotlin.time.Duration

/** Keeps the phone awake for a while. Can be used from any thread. */
class TimedWakeLock(context: Context, tag: String) {
    private val wakeLock = context.getSystemService(PowerManager::class.java)
        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, tag)
        .apply { setReferenceCounted(false) }
    private var until = 0L

    /** Keeps the phone awake for at least [duration], even if it was already kept awake before. */
    @Synchronized
    fun hold(duration: Duration) {
        val end = SystemClock.elapsedRealtime() + duration.inWholeMilliseconds
        if (end <= until) return
        until = end
        // This replaces the previous timeout.
        wakeLock.acquire(duration.inWholeMilliseconds)
    }

    @Synchronized
    fun release() {
        until = 0
        if (wakeLock.isHeld) wakeLock.release()
    }
}
