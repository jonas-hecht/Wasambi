/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package de.hecht.wasambi.casambi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class UnitStateTest {
    private val fixture = Fixture(
        stateLength = 6,
        controls = listOf(
            Control(ControlType.DIMMER, offset = 0, length = 8, default = 255),
            Control(ControlType.RGB, offset = 8, length = 18, default = 0),
            Control(ControlType.TEMPERATURE, offset = 26, length = 8, default = 0, min = 2200, max = 6500),
            Control(ControlType.COLORSOURCE, offset = 34, length = 2, default = 0),
            Control(ControlType.WHITE, offset = 36, length = 8, default = 0),
        ),
    )

    @Test
    fun `packs values into the right bits`() {
        val state = fixture.defaultState
            .withBrightness(128 / 255f)
            .withColor(HueSaturation(1 / 3f, 1f))
            .withWhite(0.2f)
        assertEquals("80ff55013403", state.bytes.toHexString())
    }

    @Test
    fun `reads back what was written`() {
        val state = fixture.defaultState
            .withBrightness(0.5f)
            .withColor(HueSaturation(0.7f, 0.4f))
            .withTemperature(4000)
        assertEquals(0.5f, state.brightness!!, 0.01f)
        assertEquals(0.7f, state.color!!.hue, 0.01f)
        assertEquals(0.4f, state.color!!.saturation, 0.01f)
        assertEquals(4000f, state.temperature!!.toFloat(), 20f)
        assertTrue(state.showsTemperature)
        assertFalse(state.withColor(HueSaturation(0f, 1f)).showsTemperature)
    }

    @Test
    fun `changing a control preserves bits that belong to no known control`() {
        val state = UnitState(fixture, "0000000000f0".hexToByteArray())
        assertEquals("ff00000000f0", state.withBrightness(1f).bytes.toHexString())
    }

    @Test
    fun `XY fixtures show the chosen hue`() {
        val xy = Fixture(4, listOf(Control(ControlType.XY, offset = 8, length = 22, default = 0)))
        for (hue in listOf(0f, 0.2f, 1 / 3f, 0.5f, 2 / 3f, 0.8f)) {
            val color = xy.defaultState.withColor(HueSaturation(hue, 0.8f)).color!!
            // 0 and 1 are the same hue.
            val distance = abs(color.hue - hue).let { minOf(it, 1 - it) }
            assertEquals(0f, distance, 0.02f)
            assertEquals(0.8f, color.saturation, 0.03f)
        }
    }

    @Test
    fun `sRGB red has the specified chromaticity`() {
        val (x, y) = ColorConversion.hueSaturationToXy(HueSaturation(0f, 1f))
        assertEquals(0.64f, x, 0.001f)
        assertEquals(0.33f, y, 0.001f)
    }
}
