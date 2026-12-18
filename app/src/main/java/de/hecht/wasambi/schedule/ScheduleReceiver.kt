/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package de.hecht.wasambi.schedule

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import de.hecht.wasambi.LightId
import de.hecht.wasambi.SwitchCommand
import de.hecht.wasambi.SwitchService
import de.hecht.wasambi.wasambi
import java.time.Instant
import java.time.ZoneId

/** Runs due schedules, and updates the alarm when it was lost or the clock has changed. */
class ScheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val now = Instant.now()
        if (intent.action == ACTION_RUN) {
            val due = Instant.ofEpochMilli(intent.getLongExtra(EXTRA_TIME, now.toEpochMilli()))
            // The start of the time span is exclusive.
            val events = context.wasambi.schedules.schedules.value
                .latestEvents(due.minusMillis(1), maxOf(due, now), ZoneId.systemDefault())
            if (events.isNotEmpty()) {
                SwitchService.start(
                    context,
                    events.map {
                        SwitchCommand(
                            light = LightId(it.schedule.network, it.schedule.unitId),
                            on = it.on,
                            rampUp = it.schedule.rampUp.takeIf { _ -> it.on },
                        )
                    },
                )
            }
        }
        context.wasambi.schedules.setAlarm(now)
    }

    companion object {
        const val ACTION_RUN = "de.hecht.wasambi.RUN_SCHEDULES"
        const val EXTRA_TIME = "time"
    }
}
