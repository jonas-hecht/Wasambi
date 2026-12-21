/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package de.hecht.wasambi.hcl

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

class SunTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private val berlin = GeoLocation(52.52, 13.405)

    private fun at(time: String): Instant = LocalDateTime.parse(time).atZone(zone).toInstant()

    private fun assertClose(expected: String, actual: Instant?, minutes: Long = 3) {
        val difference = Duration.between(at(expected), actual).abs()
        assertTrue("expected $expected, was ${actual?.atZone(zone)}", difference.toMinutes() <= minutes)
    }

    // Reference times from timeanddate.com for Berlin. Sunrise and sunset include refraction and
    // the sun's radius, hence -0.833 degrees.
    @Test
    fun `finds sunrise and sunset in winter`() {
        val (rise, set) = Sun.crossings(LocalDate.of(2026, 12, 21), zone, berlin, -0.833)
        assertClose("2026-12-21T08:15", rise)
        assertClose("2026-12-21T15:54", set)
    }

    @Test
    fun `finds sunrise and sunset in summer`() {
        val (rise, set) = Sun.crossings(LocalDate.of(2026, 6, 21), zone, berlin, -0.833)
        assertClose("2026-06-21T04:43", rise)
        assertClose("2026-06-21T21:33", set)
    }

    @Test
    fun `finds civil dawn`() {
        val (dawn, dusk) = Sun.crossings(LocalDate.of(2026, 12, 21), zone, berlin, -6.0)
        assertClose("2026-12-21T07:33", dawn)
        assertClose("2026-12-21T16:36", dusk)
    }

    @Test
    fun `finds solar noon`() {
        assertClose("2026-12-21T12:04", Sun.solarNoon(LocalDate.of(2026, 12, 21), berlin), minutes = 1)
        assertClose("2026-06-21T13:08", Sun.solarNoon(LocalDate.of(2026, 6, 21), berlin), minutes = 1)
    }

    @Test
    fun `knows how high the sun gets`() {
        assertEquals(14.0, Sun.noonElevation(at("2026-12-21T12:00"), berlin), 0.2)
        assertEquals(60.9, Sun.noonElevation(at("2026-06-21T12:00"), berlin), 0.2)
    }
}
