/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package de.hecht.wasambi.casambi

import org.json.JSONArray
import org.json.JSONObject

/** The key that authenticates us to the units of a network. */
class NetworkKey(val id: Int, val bytes: ByteArray)

data class UnitConfig(val id: Int, val name: String, val fixture: Fixture)

/** Everything we need to know to control a network without asking the Casambi cloud again. */
class NetworkConfig(
    val name: String,
    val protocolVersion: Int,
    val key: NetworkKey?,
    val units: List<UnitConfig>,
) {
    companion object {
        /**
         * @param network the network description as delivered by the Casambi cloud
         * @param fixtures the fixture descriptions from the Casambi cloud by their id
         */
        fun parse(network: JSONObject, fixtures: Map<Int, JSONObject>) = NetworkConfig(
            name = network.getString("name"),
            protocolVersion = network.getInt("protocolVersion"),
            key = network.optJSONObject("keyStore")?.optJSONArray("keys")?.objects()
                ?.maxByOrNull { it.getInt("role") }
                ?.let { NetworkKey(it.getInt("id"), it.getString("key").hexToByteArray()) },
            units = network.getJSONArray("units").objects().mapNotNull { unit ->
                val fixture = fixtures[unit.getInt("type")] ?: return@mapNotNull null
                UnitConfig(
                    id = unit.getInt("deviceID"),
                    name = unit.getString("name").trim(),
                    fixture = parseFixture(fixture),
                )
            },
        )

        fun fixtureIds(network: JSONObject): Set<Int> =
            network.getJSONArray("units").objects().map { it.getInt("type") }.toSet()

        private fun parseFixture(json: JSONObject) = Fixture(
            stateLength = json.getInt("stateLength"),
            controls = json.getJSONArray("controls").objects().map { control ->
                Control(
                    type = ControlType.entries.find { it.name.equals(control.getString("type"), ignoreCase = true) }
                        ?: ControlType.UNKNOWN,
                    offset = control.getInt("offset"),
                    length = control.getInt("length"),
                    default = control.optInt("default"),
                    min = control.optionalInt("min"),
                    max = control.optionalInt("max"),
                )
            },
        )

        private fun JSONObject.optionalInt(name: String): Int? = if (isNull(name)) null else getInt(name)

        private fun JSONArray.objects(): List<JSONObject> = List(length()) { getJSONObject(it) }
    }
}
