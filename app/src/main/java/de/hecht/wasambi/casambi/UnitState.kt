/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package de.hecht.wasambi.casambi

import kotlin.math.roundToInt

enum class ControlType { DIMMER, WHITE, RGB, ONOFF, TEMPERATURE, COLORSOURCE, XY, UNKNOWN }

/** Describes which bits of a unit's state hold the value of one control. */
data class Control(
    val type: ControlType,
    val offset: Int,
    val length: Int,
    val default: Int,
    val min: Int? = null,
    val max: Int? = null,
)

/** A kind of luminaire and the controls it has. */
data class Fixture(val stateLength: Int, val controls: List<Control>) {
    operator fun get(type: ControlType): Control? = controls.find { it.type == type }

    val isLight: Boolean
        get() = controls.any { it.type != ControlType.UNKNOWN }

    val supportsColor: Boolean
        get() = this[ControlType.RGB] != null || this[ControlType.XY] != null

    /** The supported color temperatures in Kelvin, if the fixture has tunable white. */
    val temperatureRange: IntRange?
        get() {
            val control = this[ControlType.TEMPERATURE] ?: return null
            val min = control.min ?: return null
            val max = control.max ?: return null
            return if (min < max) min..max else null
        }

    val defaultState: UnitState
        get() = controls.fold(UnitState(this, ByteArray(stateLength))) { state, control ->
            state.with(control, control.default)
        }
}

/** [hue] and [saturation] are in the range 0..1. */
data class HueSaturation(val hue: Float, val saturation: Float)

/**
 * An immutable unit state in its wire format.
 *
 * Changes only touch the bits of the changed control, so that values of controls which we don't
 * know survive a round trip.
 */
class UnitState(val fixture: Fixture, bytes: ByteArray) {
    val bytes: ByteArray = bytes.copyOf(fixture.stateLength)

    /** 0..1, or null if the unit can't be dimmed. */
    val brightness: Float?
        get() = fraction(ControlType.DIMMER)

    /** 0..1, or null if the unit has no separate white channel. */
    val white: Float?
        get() = fraction(ControlType.WHITE)

    val isSwitchedOn: Boolean?
        get() = fixture[ControlType.ONOFF]?.let { this[it] != 0 }

    val temperature: Int?
        get() {
            val range = fixture.temperatureRange ?: return null
            val fraction = fraction(ControlType.TEMPERATURE) ?: return null
            return range.first + (fraction * (range.last - range.first)).roundToInt()
        }

    val color: HueSaturation?
        get() {
            fixture[ControlType.RGB]?.let { control ->
                val saturationBits = control.saturationBits
                val value = this[control]
                return HueSaturation(
                    hue = (value ushr saturationBits).toFloat() / mask(control.length - saturationBits),
                    saturation = (value and mask(saturationBits)).toFloat() / mask(saturationBits),
                )
            }
            fixture[ControlType.XY]?.let { control ->
                val bits = control.length / 2
                val value = this[control]
                return ColorConversion.xyToHueSaturation(
                    x = (value ushr bits and mask(bits)).toFloat() / mask(bits),
                    y = (value and mask(bits)).toFloat() / mask(bits),
                )
            }
            return null
        }

    /** Whether the unit currently shows [temperature] instead of [color]. */
    val showsTemperature: Boolean
        get() = fixture[ControlType.COLORSOURCE]?.let { this[it] == SOURCE_TEMPERATURE }
            ?: !fixture.supportsColor

    fun withBrightness(value: Float) = withFraction(ControlType.DIMMER, value)

    /** [to] with brightness and temperature between this and [to]; [fraction] 0 is this. */
    fun interpolate(to: UnitState, fraction: Float): UnitState {
        var result = to
        val fromBrightness = brightness
        val toBrightness = to.brightness
        if (fromBrightness != null && toBrightness != null) {
            result = result.withBrightness(fromBrightness + (toBrightness - fromBrightness) * fraction)
        }
        val fromKelvin = temperature
        val toKelvin = to.temperature
        if (fromKelvin != null && toKelvin != null && showsTemperature) {
            result = result.withTemperature((fromKelvin + (toKelvin - fromKelvin) * fraction).roundToInt())
        }
        return result
    }

    fun withWhite(value: Float) = withFraction(ControlType.WHITE, value)

    fun withTemperature(kelvin: Int): UnitState {
        val range = fixture.temperatureRange ?: return this
        val fraction = (kelvin - range.first).toFloat() / (range.last - range.first)
        return withFraction(ControlType.TEMPERATURE, fraction).withSource(SOURCE_TEMPERATURE)
    }

    fun withColor(color: HueSaturation): UnitState {
        fixture[ControlType.RGB]?.let { control ->
            val saturationBits = control.saturationBits
            val hue = scale(color.hue, control.length - saturationBits)
            val saturation = scale(color.saturation, saturationBits)
            return with(control, hue shl saturationBits or saturation).withSource(SOURCE_RGB)
        }
        fixture[ControlType.XY]?.let { control ->
            val bits = control.length / 2
            val (x, y) = ColorConversion.hueSaturationToXy(color)
            return with(control, scale(x, bits) shl bits or scale(y, bits)).withSource(SOURCE_XY)
        }
        return this
    }

    private fun withSource(source: Int): UnitState =
        fixture[ControlType.COLORSOURCE]?.let { with(it, source) } ?: this

    private fun fraction(type: ControlType): Float? =
        fixture[type]?.let { this[it].toFloat() / mask(it.length) }

    private fun withFraction(type: ControlType, value: Float): UnitState =
        fixture[type]?.let { with(it, scale(value, it.length)) } ?: this

    private operator fun get(control: Control): Int {
        var value = 0
        for (i in 0 until control.length) {
            val bit = control.offset + i
            if (bit / 8 < bytes.size && bytes[bit / 8].toInt() ushr (bit % 8) and 1 == 1) {
                value = value or (1 shl i)
            }
        }
        return value
    }

    internal fun with(control: Control, value: Int): UnitState {
        val result = bytes.copyOf()
        for (i in 0 until control.length) {
            val bit = control.offset + i
            if (bit / 8 >= result.size) break
            val byte = result[bit / 8].toInt()
            val bitMask = 1 shl (bit % 8)
            result[bit / 8] =
                (if (value ushr i and 1 == 1) byte or bitMask else byte and bitMask.inv()).toByte()
        }
        return UnitState(fixture, result)
    }

    private companion object {
        const val SOURCE_TEMPERATURE = 0
        const val SOURCE_RGB = 1
        const val SOURCE_XY = 2

        /** RGB values are actually transmitted as hue and saturation, with 10 of 18 bits for hue. */
        val Control.saturationBits: Int
            get() = length - length * 10 / 18

        fun mask(bits: Int): Int = if (bits >= 32) -1 else (1 shl bits) - 1

        fun scale(fraction: Float, bits: Int): Int = (fraction.coerceIn(0f, 1f) * mask(bits)).roundToInt()
    }
}
