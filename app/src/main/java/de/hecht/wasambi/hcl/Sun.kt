/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package de.hecht.wasambi.hcl

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sin

/** A place on earth in degrees, north and east being positive. */
data class GeoLocation(val latitude: Double, val longitude: Double)

/**
 * The position of the sun, after NOAA's "General Solar Position Calculations". Accurate to about a
 * minute, which is plenty for lights.
 */
object Sun {
    /** The angle between the horizon and the center of the sun in degrees, without refraction. */
    fun elevation(time: Instant, location: GeoLocation): Double {
        val utc = time.atOffset(ZoneOffset.UTC)
        val hours = utc.hour + utc.minute / 60.0 + utc.second / 3600.0
        val gamma = fractionalYear(utc.toLocalDate(), hours)
        val trueSolarMinutes = hours * 60 + equationOfTime(gamma) + 4 * location.longitude
        val hourAngle = Math.toRadians(trueSolarMinutes / 4 - 180)
        val latitude = Math.toRadians(location.latitude)
        val declination = declination(gamma)
        val cosZenith = sin(latitude) * sin(declination) + cos(latitude) * cos(declination) * cos(hourAngle)
        return 90 - Math.toDegrees(acos(cosZenith.coerceIn(-1.0, 1.0)))
    }

    /** The highest elevation that the sun reaches on the day of [time]. */
    fun noonElevation(time: Instant, location: GeoLocation): Double {
        val gamma = fractionalYear(time.atOffset(ZoneOffset.UTC).toLocalDate(), 12.0)
        return 90 - abs(location.latitude - Math.toDegrees(declination(gamma)))
    }

    /** When the sun is highest on [date], which is a day in the UTC calendar. */
    fun solarNoon(date: LocalDate, location: GeoLocation): Instant {
        val gamma = fractionalYear(date, 12.0)
        val minutes = 720 - 4 * location.longitude - equationOfTime(gamma)
        return date.atStartOfDay(ZoneOffset.UTC).toInstant().plusSeconds((minutes * 60).toLong())
    }

    /**
     * When the sun rises above and sinks below [elevation] on [date], to the minute. Either may be
     * null near the poles.
     */
    fun crossings(date: LocalDate, zone: ZoneId, location: GeoLocation, elevation: Double): Pair<Instant?, Instant?> {
        val start = date.atStartOfDay(zone).toInstant()
        val minutes = Duration.between(start, date.plusDays(1).atStartOfDay(zone).toInstant()).toMinutes()
        val above = (0..minutes).map { elevation(start.plusSeconds(it * 60), location) >= elevation }
        val rise = (1..minutes.toInt()).firstOrNull { above[it] && !above[it - 1] }
        val set = (1..minutes.toInt()).lastOrNull { !above[it] && above[it - 1] }
        return rise?.let { start.plusSeconds(it * 60L) } to set?.let { start.plusSeconds(it * 60L) }
    }

    private fun fractionalYear(date: LocalDate, hours: Double): Double =
        2 * PI / date.lengthOfYear() * (date.dayOfYear - 1 + (hours - 12) / 24)

    /** How many minutes a sundial is ahead of the mean solar time. */
    private fun equationOfTime(gamma: Double): Double = 229.18 * (
        0.000075 + 0.001868 * cos(gamma) - 0.032077 * sin(gamma) -
            0.014615 * cos(2 * gamma) - 0.040849 * sin(2 * gamma)
        )

    private fun declination(gamma: Double): Double =
        0.006918 - 0.399912 * cos(gamma) + 0.070257 * sin(gamma) - 0.006758 * cos(2 * gamma) +
            0.000907 * sin(2 * gamma) - 0.002697 * cos(3 * gamma) + 0.00148 * sin(3 * gamma)
}
