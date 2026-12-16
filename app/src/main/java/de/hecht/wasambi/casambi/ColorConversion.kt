/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package de.hecht.wasambi.casambi

import kotlin.math.abs
import kotlin.math.pow

/** Conversion between sRGB hues and CIE 1931 chromaticity coordinates (D65 white point). */
object ColorConversion {

    fun hueSaturationToXy(color: HueSaturation): Pair<Float, Float> {
        val (r, g, b) = toRgb(color).map(::toLinear)
        val x = 0.4124f * r + 0.3576f * g + 0.1805f * b
        val y = 0.2126f * r + 0.7152f * g + 0.0722f * b
        val z = 0.0193f * r + 0.1192f * g + 0.9505f * b
        val sum = x + y + z
        return x / sum to y / sum
    }

    fun xyToHueSaturation(x: Float, y: Float): HueSaturation {
        if (y <= 0f) return HueSaturation(0f, 0f)
        val bigX = x / y
        val bigZ = (1 - x - y) / y
        val linear = listOf(
            3.2406f * bigX - 1.5372f - 0.4986f * bigZ,
            -0.9689f * bigX + 1.8758f + 0.0415f * bigZ,
            0.0557f * bigX - 0.2040f + 1.0570f * bigZ,
        ).map { it.coerceAtLeast(0f) }
        val max = linear.max()
        if (max <= 0f) return HueSaturation(0f, 0f)
        val (r, g, b) = linear.map { toGamma(it / max) }
        return fromRgb(r, g, b)
    }

    private fun toRgb(color: HueSaturation): List<Float> = listOf(5, 3, 1).map { n ->
        val k = (n + color.hue * 6) % 6
        1 - color.saturation * minOf(k, 4 - k, 1f).coerceAtLeast(0f)
    }

    private fun fromRgb(r: Float, g: Float, b: Float): HueSaturation {
        val max = maxOf(r, g, b)
        val delta = max - minOf(r, g, b)
        if (abs(delta) < 1e-4f) return HueSaturation(0f, 0f)
        val sector = when (max) {
            r -> ((g - b) / delta + 6) % 6
            g -> (b - r) / delta + 2
            else -> (r - g) / delta + 4
        }
        return HueSaturation(sector / 6, delta / max)
    }

    private fun toLinear(value: Float): Float =
        if (value <= 0.04045f) value / 12.92f else ((value + 0.055f) / 1.055f).pow(2.4f)

    private fun toGamma(value: Float): Float =
        if (value <= 0.0031308f) value * 12.92f else 1.055f * value.pow(1 / 2.4f) - 0.055f
}
