/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package de.hecht.wasambi.schedule

import org.json.JSONArray
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID

/** Turns a light on at [on] and off at [off] on each of the [days]. */
data class Schedule(
    val network: String,
    val unitId: Int,
    val days: Set<DayOfWeek>,
    val on: LocalTime,
    val off: LocalTime,
    val enabled: Boolean = true,
    val id: String = UUID.randomUUID().toString(),
) {
    /** Whether the light is on past midnight. [days] are the days on which it's turned on then. */
    val endsOnNextDay: Boolean
        get() = off <= on

    /** When this schedule switches the light after [after], up to and including [until]. */
    fun events(after: Instant, until: Instant, zone: ZoneId): List<ScheduleEvent> {
        if (!enabled || until <= after) return emptyList()
        val lastDay = until.atZone(zone).toLocalDate()
        // The light could still be on since the previous day.
        return generateSequence(after.atZone(zone).toLocalDate().minusDays(1)) { it.plusDays(1) }
            .takeWhile { it <= lastDay }
            .filter { it.dayOfWeek in days }
            .flatMap { day ->
                val offDay = if (endsOnNextDay) day.plusDays(1) else day
                listOf(
                    ScheduleEvent(day.atTime(on).atZone(zone).toInstant(), this, on = true),
                    ScheduleEvent(offDay.atTime(off).atZone(zone).toInstant(), this, on = false),
                )
            }
            .filter { it.time > after && it.time <= until }
            .toList()
    }

    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("network", network)
        .put("unit", unitId)
        .put("days", JSONArray(days.sorted().map { it.value }))
        .put("on", on.toString())
        .put("off", off.toString())
        .put("enabled", enabled)

    companion object {
        fun fromJson(json: JSONObject): Schedule {
            val days = json.getJSONArray("days")
            return Schedule(
                id = json.getString("id"),
                network = json.getString("network"),
                unitId = json.getInt("unit"),
                days = List(days.length()) { DayOfWeek.of(days.getInt(it)) }.toSet(),
                on = LocalTime.parse(json.getString("on")),
                off = LocalTime.parse(json.getString("off")),
                enabled = json.getBoolean("enabled"),
            )
        }
    }
}

data class ScheduleEvent(val time: Instant, val schedule: Schedule, val on: Boolean)

/** The next time at which any of the schedules does something. */
fun List<Schedule>.nextEventTime(after: Instant, zone: ZoneId): Instant? =
    // A schedule repeats weekly and may end on the day after.
    flatMap { it.events(after, after + Duration.ofDays(9), zone) }.minOfOrNull { it.time }

/** The events of a time span, but only the last one for each light. */
fun List<Schedule>.latestEvents(after: Instant, until: Instant, zone: ZoneId): List<ScheduleEvent> =
    flatMap { it.events(after, until, zone) }
        .groupBy { it.schedule.network to it.schedule.unitId }
        .map { (_, events) -> events.maxBy { it.time } }
