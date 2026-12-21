/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package de.hecht.wasambi.casambi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LightTest {
    private val fixture = Fixture(1, listOf(Control(ControlType.DIMMER, 0, 8, 0)))
    private val unknown = Light(UnitConfig(3, "Light", fixture), fixture.defaultState)
    private val on = unknown.update(report(155), expected = true)

    private fun report(level: Int, online: Boolean = true) =
        UnitReport(3, online, on = online, state = byteArrayOf(level.toByte()))

    @Test
    fun `has power until the network says otherwise`() {
        assertFalse(unknown.hasNoPower)
        assertFalse(on.hasNoPower)
        assertTrue(on.update(report(155, online = false), expected = false).hasNoPower)
    }

    @Test
    fun `starts when it's back online`() {
        val off = on.update(report(155, online = false), expected = false)
        assertEquals(on.starts, off.starts)
        assertEquals(on.starts + 1, off.update(report(155), expected = true).starts)
    }

    @Test
    fun `starts when it repeats its state for no reason`() {
        assertEquals(on.starts + 1, on.update(report(155), expected = false).starts)
    }

    @Test
    fun `doesn't start after a connection, a command or a change`() {
        assertEquals(unknown.starts, on.starts)
        assertEquals(on.starts, on.update(report(155), expected = true).starts)
        assertEquals(on.starts, on.update(report(100), expected = false).starts)
        val dimmedToZero = on.update(report(0), expected = false)
        assertEquals(on.starts, dimmedToZero.update(report(0), expected = false).starts)
    }
}
