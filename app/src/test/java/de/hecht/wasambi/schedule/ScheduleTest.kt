/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package de.hecht.wasambi.schedule

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import kotlin.time.Duration.Companion.seconds

class ScheduleTest {
    private val zone = ZoneId.of("Europe/Berlin")

    // 2026-12-14 is a Monday.
    private val workdays = Schedule(
        network = "00:11:22:33:44:55",
        unitId = 1,
        days = setOf(DayOfWeek.MONDAY, DayOfWeek.FRIDAY),
        on = LocalTime.of(7, 0),
        off = LocalTime.of(22, 30),
    )
    private val overnight = workdays.copy(
        days = setOf(DayOfWeek.SUNDAY),
        on = LocalTime.of(23, 0),
        off = LocalTime.of(1, 0),
        id = "overnight",
    )

    private fun at(time: String): Instant = LocalDateTime.parse(time).atZone(zone).toInstant()

    private fun Schedule.next(after: String) = listOf(this).nextEventTime(at(after), zone)

    @Test
    fun `finds the next event`() {
        assertEquals(at("2026-12-14T07:00"), workdays.next("2026-12-14T06:59"))
        assertEquals(at("2026-12-14T22:30"), workdays.next("2026-12-14T07:00"))
        assertEquals(at("2026-12-18T07:00"), workdays.next("2026-12-14T22:30"))
        assertEquals(at("2026-12-21T07:00"), workdays.next("2026-12-18T22:30"))
    }

    @Test
    fun `turns off on the next day if necessary`() {
        assertEquals(at("2026-12-20T23:00"), overnight.next("2026-12-14T01:00"))
        assertEquals(at("2026-12-14T01:00"), overnight.next("2026-12-13T23:00"))
        assertEquals(at("2026-12-14T01:00"), overnight.next("2026-12-14T00:30"))
    }

    @Test
    fun `ignores deactivated schedules`() {
        assertNull(workdays.copy(enabled = false).next("2026-12-14T06:59"))
    }

    @Test
    fun `keeps the local time when daylight saving time ends`() {
        val daily = workdays.copy(days = DayOfWeek.entries.toSet())
        assertEquals(at("2026-10-25T07:00"), daily.next("2026-10-24T22:30"))
        assertEquals(33 * 3600L, at("2026-10-25T07:00").epochSecond - at("2026-10-23T23:00").epochSecond)
    }

    @Test
    fun `only runs the latest event of each light`() {
        val other = workdays.copy(unitId = 2, id = "other", on = LocalTime.of(8, 0))
        val events = listOf(workdays, overnight, other)
            .latestEvents(at("2026-12-13T22:00"), at("2026-12-14T08:00"), zone)
        assertEquals(
            setOf(Triple(1, true, at("2026-12-14T07:00")), Triple(2, true, at("2026-12-14T08:00"))),
            events.map { Triple(it.schedule.unitId, it.on, it.time) }.toSet(),
        )
    }

    @Test
    fun `survives being stored`() {
        assertEquals(workdays, Schedule.fromJson(JSONObject(workdays.toJson().toString())))
        val rampUp = workdays.copy(rampUp = 90.seconds)
        assertEquals(rampUp, Schedule.fromJson(JSONObject(rampUp.toJson().toString())))
    }

    @Test
    fun `reads schedules from before the ramp up existed`() {
        val json = JSONObject(workdays.toJson().toString())
        assertNull(json.opt("rampUp"))
        assertNull(Schedule.fromJson(json).rampUp)
    }
}
