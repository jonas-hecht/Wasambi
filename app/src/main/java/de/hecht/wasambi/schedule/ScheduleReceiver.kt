/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package de.hecht.wasambi.schedule

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import de.hecht.wasambi.wasambi
import java.time.Instant

/** Runs due schedules, and updates the alarm when it was lost or the clock has changed. */
class ScheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val now = Instant.now()
        if (intent.action == ACTION_RUN) {
            val due = Instant.ofEpochMilli(intent.getLongExtra(EXTRA_TIME, now.toEpochMilli()))
            ScheduleService.start(context, due, maxOf(due, now))
        }
        context.wasambi.schedules.setAlarm(now)
    }

    companion object {
        const val ACTION_RUN = "de.hecht.wasambi.RUN_SCHEDULES"
        const val EXTRA_TIME = "time"
    }
}
