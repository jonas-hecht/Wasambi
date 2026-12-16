/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package de.hecht.wasambi.casambi

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class NetworkConfigTest {
    @Test
    fun `parses units, fixtures and the most privileged key`() {
        val network = JSONObject(
            """{
                "name": "Home", "protocolVersion": 10,
                "keyStore": {"keys": [
                    {"id": 0, "type": 1, "role": 1, "name": "visitor", "key": "00"},
                    {"id": 1, "type": 1, "role": 3, "name": "manager", "key": "0aff"}
                ]},
                "units": [
                    {"type": 7, "deviceID": 3, "name": "Desk "},
                    {"type": 8, "deviceID": 4, "name": "Unknown fixture"}
                ]
            }""",
        )
        val fixture = JSONObject(
            """{"stateLength": 2, "controls": [
                {"type": "Dimmer", "offset": 0, "length": 8, "default": 255, "readonly": false},
                {"type": "Temperature", "offset": 8, "length": 8, "default": 0, "min": 2700, "max": 6500},
                {"type": "Brandnew", "offset": 16, "length": 1, "default": 0}
            ]}""",
        )

        val config = NetworkConfig.parse(network, mapOf(7 to fixture))

        assertEquals("Home", config.name)
        assertEquals(1, config.key?.id)
        assertEquals("0aff", config.key?.bytes?.toHexString())
        assertEquals(listOf("Desk"), config.units.map { it.name })
        assertEquals(2700..6500, config.units.single().fixture.temperatureRange)
        assertEquals(ControlType.UNKNOWN, config.units.single().fixture.controls.last().type)
    }
}
