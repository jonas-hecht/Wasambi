/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package de.hecht.wasambi.hcl

import java.time.Instant
import kotlin.math.roundToInt

/** [brightness] is in the range 0..1. */
data class LightTarget(val brightness: Float, val kelvin: Int)

/**
 * Human centric lighting: brightness and color temperature that follow the daylight, so that the
 * light supports the circadian rhythm instead of disturbing it.
 *
 * The values depend on the elevation of the sun and not on the time of day. That way they follow
 * the seasons: on a winter morning, the light stays warm and dim until dawn, even if the alarm
 * clock rang long before. Then it rises to cool, bright light, which it reaches at the latest at
 * noon, and declines again towards dusk. The values are based on common practice (e.g. 2700 K to
 * 5500 K in Home Assistant's Adaptive Lighting) and on the recommendation to keep light in the
 * evening warm and dim (Brown et al., PLOS Biology 2022).
 */
object Daylight {
    /** Civil dawn and dusk: the sky starts to brighten. Before that, nothing changes. */
    const val DAWN_ELEVATION = -6.0

    /** Sunrise and sunset. */
    const val SUNRISE_ELEVATION = 0.0

    /** Above this, the light is at its brightest and coolest. Lower in winter, see [target]. */
    const val DAY_ELEVATION = 30.0

    const val NIGHT_KELVIN = 2200
    const val SUNRISE_KELVIN = 2700
    const val DAY_KELVIN = 5500

    const val NIGHT_BRIGHTNESS = 0.4f
    const val SUNRISE_BRIGHTNESS = 0.7f
    const val DAY_BRIGHTNESS = 1f

    fun target(time: Instant, location: GeoLocation): LightTarget {
        val elevation = Sun.elevation(time, location)
        // In winter, the sun stays low. The light still gets bright for a while around noon then.
        val dayElevation = (Sun.noonElevation(time, location) - 1).coerceIn(SUNRISE_ELEVATION + 1, DAY_ELEVATION)
        return if (elevation < SUNRISE_ELEVATION) {
            val progress = smoothStep((elevation - DAWN_ELEVATION) / (SUNRISE_ELEVATION - DAWN_ELEVATION))
            LightTarget(
                brightness = lerp(NIGHT_BRIGHTNESS, SUNRISE_BRIGHTNESS, progress),
                kelvin = lerp(NIGHT_KELVIN, SUNRISE_KELVIN, progress),
            )
        } else {
            val progress = smoothStep((elevation - SUNRISE_ELEVATION) / (dayElevation - SUNRISE_ELEVATION))
            LightTarget(
                brightness = lerp(SUNRISE_BRIGHTNESS, DAY_BRIGHTNESS, progress),
                kelvin = lerp(SUNRISE_KELVIN, DAY_KELVIN, progress),
            )
        }
    }

    /** 0 below 0, 1 above 1 and a smooth S-curve in between, so that changes start and end gently. */
    private fun smoothStep(x: Double): Float {
        val t = x.coerceIn(0.0, 1.0)
        return (t * t * (3 - 2 * t)).toFloat()
    }

    private fun lerp(from: Float, to: Float, fraction: Float) = from + (to - from) * fraction

    private fun lerp(from: Int, to: Int, fraction: Float) = (from + (to - from) * fraction).roundToInt()
}
