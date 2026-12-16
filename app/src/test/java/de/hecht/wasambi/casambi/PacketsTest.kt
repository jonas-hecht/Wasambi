/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package de.hecht.wasambi.casambi

import org.junit.Assert.assertEquals
import org.junit.Test

class PacketsTest {
    @Test
    fun `encodes operations`() {
        val operation = Operation(5, OpCode.SetState, byteArrayOf(1, 2, 3))
        assertEquals("2803" + "30" + "0001" + "0501" + "0000" + "010203", operation.encode(1).toHexString())
    }

    @Test
    fun `parses reports with optional bytes and padding`() {
        // Unit 5: on, online, two optional bytes, one byte of padding, two bytes of state
        // Unit 200: offline, one byte of state
        val reports = UnitReport.parseAll("054f10aabb010200c8000042".hexToByteArray())
        assertEquals(listOf(5, 200), reports.map { it.unitId })
        assertEquals(listOf(true, false), reports.map { it.online })
        assertEquals(listOf(true, false), reports.map { it.on })
        assertEquals(listOf("0102", "42"), reports.map { it.state.toHexString() })
    }

    @Test
    fun `ignores truncated reports`() {
        assertEquals(0, UnitReport.parseAll("0503f00102".hexToByteArray()).size)
    }
}
