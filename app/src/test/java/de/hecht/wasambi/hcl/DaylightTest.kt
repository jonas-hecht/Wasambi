/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package de.hecht.wasambi.hcl

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class DaylightTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private val berlin = GeoLocation(52.52, 13.405)

    private fun target(time: String) =
        Daylight.target(LocalDateTime.parse(time).atZone(zone).toInstant(), berlin, zone)

    private val night = LightTarget(Daylight.NIGHT_BRIGHTNESS, Daylight.NIGHT_KELVIN)
    private val day = LightTarget(Daylight.DAY_BRIGHTNESS, Daylight.DAY_KELVIN)

    @Test
    fun `stays at night values on a dark winter morning`() {
        assertEquals(night, target("2026-12-21T03:00"))
        assertEquals(night, target("2026-12-21T07:00"))
        // Civil dawn is at 07:33.
        assertEquals(night, target("2026-12-21T07:30"))
    }

    @Test
    fun `rises earlier in summer`() {
        assertTrue(target("2026-06-21T07:00").kelvin > 4000)
        assertTrue(target("2026-12-21T09:00").kelvin < 4000)
    }

    @Test
    fun `reaches day values at noon in winter`() {
        assertEquals(day, target("2026-12-21T12:04"))
    }

    @Test
    fun `reaches day values in the morning in summer`() {
        assertEquals(day, target("2026-06-21T10:00"))
        assertEquals(day, target("2026-06-21T13:00"))
    }

    @Test
    fun `stays bright after an early sunset`() {
        // The sun sets at 15:54.
        val afterSunset = target("2026-12-21T17:00")
        assertTrue(afterSunset.kelvin > Daylight.EVENING_START_KELVIN)
        assertTrue(afterSunset.brightness > Daylight.EVENING_START_BRIGHTNESS)
    }

    @Test
    fun `declines slowly in the afternoon`() {
        val eveningStart = LightTarget(Daylight.EVENING_START_BRIGHTNESS, Daylight.EVENING_START_KELVIN)
        for (date in listOf("2026-12-21", "2026-06-21")) {
            val hourly = (14..18).map { target("${date}T$it:00") }
            hourly.zipWithNext { earlier, later ->
                assertTrue(earlier.kelvin - later.kelvin in 200..350)
                assertTrue(earlier.brightness - later.brightness in 0.01f..0.03f)
            }
            assertEquals(eveningStart, hourly.last())
        }
    }

    @Test
    fun `is warm in the evening and dim at night`() {
        val evening = LightTarget(Daylight.EVENING_BRIGHTNESS, Daylight.EVENING_KELVIN)
        for (day in listOf("2026-12-21", "2026-06-21")) {
            assertEquals(evening, target("${day}T20:00"))
            assertEquals(night, target("${day}T22:00"))
            assertEquals(night, target("${day}T23:30"))
            val windingDown = target("${day}T19:00")
            assertTrue(windingDown.kelvin in Daylight.EVENING_KELVIN..Daylight.EVENING_START_KELVIN)
        }
    }

    @Test
    fun `changes steadily`() {
        for (date in listOf("2026-03-21", "2026-06-21", "2026-12-21")) assertSteady(date)
    }

    private fun assertSteady(date: String) {
        var time = LocalDateTime.parse("${date}T00:00").atZone(zone).toInstant()
        var previous = Daylight.target(time, berlin, zone)
        repeat(24 * 60) {
            time = time.plusSeconds(60)
            val current = Daylight.target(time, berlin, zone)
            assertTrue("jump at $time", kotlin.math.abs(current.kelvin - previous.kelvin) <= 40)
            assertTrue("jump at $time", kotlin.math.abs(current.brightness - previous.brightness) <= 0.02f)
            previous = current
        }
    }
}
