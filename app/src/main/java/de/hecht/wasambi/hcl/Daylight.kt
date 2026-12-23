/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package de.hecht.wasambi.hcl

import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.roundToInt

/** [brightness] is in the range 0..1. */
data class LightTarget(val brightness: Float, val kelvin: Int)

/**
 * Human centric lighting: brightness and color temperature that support a normal sleep rhythm with a
 * bedtime around 22:00 to 23:00 instead of disturbing it.
 *
 * In the morning, the values depend on the elevation of the sun and not on the time of day. That way
 * they follow the seasons: on a winter morning, the light stays warm and dim until dawn, even if the
 * alarm clock rang long before. Then it rises to cool, bright light, which it reaches at the latest
 * at noon.
 *
 * In the afternoon and evening, the values follow the clock instead. Otherwise, the early sunset in
 * winter would make people sleepy in the late afternoon. From noon to [EVENING_START], the light only
 * declines slowly and stays fairly bright. Then it becomes warm and dimmer until [EVENING], and
 * reaches the night values at [NIGHT]. That follows the recommendation to keep the light warm and dim
 * in the last two to three hours before bedtime.
 *
 * The values are based on common practice (e.g. 2700 K to 5500 K in Home Assistant's Adaptive
 * Lighting) and on Brown et al., "Recommendations for daytime, evening, and nighttime indoor light
 * exposure", PLOS Biology 2022.
 */
object Daylight {
    /** Civil dawn: the sky starts to brighten. Before that, nothing changes. */
    const val DAWN_ELEVATION = -6.0

    /** Sunrise. */
    const val SUNRISE_ELEVATION = 0.0

    /** Above this, the light is at its brightest and coolest. Lower in winter, see [target]. */
    const val DAY_ELEVATION = 30.0

    /** The end of the slow decline that starts at noon, and the start of a faster one. */
    val EVENING_START: LocalTime = LocalTime.of(18, 0)

    /** Warm evening light. */
    val EVENING: LocalTime = LocalTime.of(20, 0)

    /** Night light, until dawn. */
    val NIGHT: LocalTime = LocalTime.of(22, 0)

    const val NIGHT_KELVIN = 2200
    const val SUNRISE_KELVIN = 2700
    const val EVENING_START_KELVIN = 4000
    const val EVENING_KELVIN = 2700
    const val DAY_KELVIN = 5500

    const val NIGHT_BRIGHTNESS = 0.4f
    const val SUNRISE_BRIGHTNESS = 0.7f
    const val EVENING_START_BRIGHTNESS = 0.9f
    const val EVENING_BRIGHTNESS = 0.7f
    const val DAY_BRIGHTNESS = 1f

    private val day = LightTarget(DAY_BRIGHTNESS, DAY_KELVIN)
    private val eveningStart = LightTarget(EVENING_START_BRIGHTNESS, EVENING_START_KELVIN)
    private val evening = LightTarget(EVENING_BRIGHTNESS, EVENING_KELVIN)
    private val night = LightTarget(NIGHT_BRIGHTNESS, NIGHT_KELVIN)

    fun target(time: Instant, location: GeoLocation, zone: ZoneId = ZoneId.systemDefault()): LightTarget {
        val localTime = time.atZone(zone)
        val noon = Sun.solarNoon(localTime.toLocalDate(), location)
        if (time <= noon) return morningTarget(time, location)
        // Usually the day values, but less near the poles in winter. Taking the lower values avoids a jump.
        val atNoon = morningTarget(noon, location)
        val byClock = afternoonTarget(localTime.toLocalTime(), noon.atZone(zone).toLocalTime())
        return LightTarget(
            brightness = minOf(atNoon.brightness, byClock.brightness),
            kelvin = minOf(atNoon.kelvin, byClock.kelvin),
        )
    }

    private fun morningTarget(time: Instant, location: GeoLocation): LightTarget {
        val elevation = Sun.elevation(time, location)
        // In winter, the sun stays low. The light still gets bright before noon then.
        val dayElevation = (Sun.noonElevation(time, location) - 1).coerceIn(SUNRISE_ELEVATION + 1, DAY_ELEVATION)
        return if (elevation < SUNRISE_ELEVATION) {
            val progress = smoothStep((elevation - DAWN_ELEVATION) / (SUNRISE_ELEVATION - DAWN_ELEVATION))
            lerp(night, LightTarget(SUNRISE_BRIGHTNESS, SUNRISE_KELVIN), progress)
        } else {
            val progress = smoothStep((elevation - SUNRISE_ELEVATION) / (dayElevation - SUNRISE_ELEVATION))
            lerp(LightTarget(SUNRISE_BRIGHTNESS, SUNRISE_KELVIN), day, progress)
        }
    }

    private fun afternoonTarget(time: LocalTime, noon: LocalTime): LightTarget = when {
        // Evenly, so that it's as slow as possible.
        time < EVENING_START -> lerp(day, eveningStart, fraction(time, noon, EVENING_START).toFloat())
        time < EVENING -> lerp(eveningStart, evening, smoothStep(fraction(time, EVENING_START, EVENING)))
        time < NIGHT -> lerp(evening, night, smoothStep(fraction(time, EVENING, NIGHT)))
        else -> night
    }

    private fun fraction(time: LocalTime, from: LocalTime, to: LocalTime): Double =
        (time.toSecondOfDay() - from.toSecondOfDay()).toDouble() / (to.toSecondOfDay() - from.toSecondOfDay())

    private fun lerp(from: LightTarget, to: LightTarget, fraction: Float) = LightTarget(
        brightness = from.brightness + (to.brightness - from.brightness) * fraction,
        kelvin = (from.kelvin + (to.kelvin - from.kelvin) * fraction).roundToInt(),
    )

    /** 0 below 0, 1 above 1 and a smooth S-curve in between, so that changes start and end gently. */
    private fun smoothStep(x: Double): Float {
        val t = x.coerceIn(0.0, 1.0)
        return (t * t * (3 - 2 * t)).toFloat()
    }

}
