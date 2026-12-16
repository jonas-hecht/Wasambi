/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package de.hecht.wasambi.schedule

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.util.AtomicFile
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONException
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.OutputStream
import java.time.Instant
import java.time.ZoneId

/** Stores the schedules and makes Android wake us up when the next one is due. */
class ScheduleStore(private val context: Context) {
    private val file = AtomicFile(File(context.noBackupFilesDir, "schedules.json"))

    private val _schedules = MutableStateFlow(load())
    val schedules: StateFlow<List<Schedule>> = _schedules.asStateFlow()

    /** Adds the schedule or replaces the one with the same id. */
    fun save(schedule: Schedule) = update { schedules ->
        if (schedules.any { it.id == schedule.id }) {
            schedules.map { if (it.id == schedule.id) schedule else it }
        } else {
            schedules + schedule
        }
    }

    fun delete(schedule: Schedule) = update { schedules -> schedules.filter { it.id != schedule.id } }

    /** Sets the alarm for the next event after [now]. Replaces the previous alarm. */
    fun setAlarm(now: Instant = Instant.now()) {
        val alarmManager = context.getSystemService(AlarmManager::class.java)
        val next = schedules.value.nextEventTime(now, ZoneId.systemDefault())
        val intent = Intent(context, ScheduleReceiver::class.java)
            .setAction(ScheduleReceiver.ACTION_RUN)
            .putExtra(ScheduleReceiver.EXTRA_TIME, next?.toEpochMilli())
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        Log.i(TAG, "Next event: $next")
        if (next == null) {
            alarmManager.cancel(pendingIntent)
        } else {
            alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.toEpochMilli(), pendingIntent)
        }
    }

    private fun update(transform: (List<Schedule>) -> List<Schedule>) {
        val schedules = transform(_schedules.value)
        file.tryWrite { it.write(JSONArray(schedules.map(Schedule::toJson)).toString().toByteArray()) }
        _schedules.value = schedules
        setAlarm()
    }

    private fun load(): List<Schedule> = try {
        val json = JSONArray(file.readFully().decodeToString())
        List(json.length()) { Schedule.fromJson(json.getJSONObject(it)) }
    } catch (_: FileNotFoundException) {
        emptyList()
    } catch (e: JSONException) {
        Log.e(TAG, "Can't read schedules", e)
        emptyList()
    }

    private companion object {
        const val TAG = "ScheduleStore"
    }
}

private fun AtomicFile.tryWrite(write: (OutputStream) -> Unit) {
    val stream = startWrite()
    try {
        write(stream)
        finishWrite(stream)
    } catch (e: IOException) {
        failWrite(stream)
        throw e
    }
}
