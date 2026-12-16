/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package de.hecht.wasambi.casambi

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import java.io.File

/**
 * Keeps the configuration of known networks in the app's private storage, so that neither the
 * password nor an internet connection is needed after the first login.
 */
class NetworkStore(context: Context) {
    private val directory = File(context.noBackupFilesDir, "networks")

    /** The configurations of all known networks by address. */
    suspend fun loadAll(): Map<String, NetworkConfig> = withContext(Dispatchers.IO) {
        directory.listFiles().orEmpty()
            // "0123456789ab.json" belongs to the address "01:23:45:67:89:AB".
            .map { it.nameWithoutExtension.uppercase().chunked(2).joinToString(":") }
            .sorted()
            .mapNotNull { address -> load(address)?.let { address to it } }
            .toMap()
    }

    suspend fun load(address: String): NetworkConfig? = withContext(Dispatchers.IO) {
        val file = file(address)
        if (!file.exists()) return@withContext null
        try {
            parse(JSONObject(file.readText()))
        } catch (_: JSONException) {
            null
        }
    }

    /** Downloads the configuration of a network from the Casambi cloud and stores it. */
    suspend fun download(address: String, networkId: String, password: String): NetworkConfig {
        val session = CasambiCloud.logIn(networkId, password)
        val network = CasambiCloud.fetchNetwork(networkId, session)
        val fixtures = JSONObject()
        for (id in NetworkConfig.fixtureIds(network)) {
            CasambiCloud.fetchFixture(id)?.let { fixtures.put(id.toString(), it) }
        }
        val json = JSONObject().put("network", network).put("fixtures", fixtures)
        val config = parse(json)
        withContext(Dispatchers.IO) {
            directory.mkdirs()
            file(address).writeText(json.toString())
        }
        return config
    }

    suspend fun forget(address: String) = withContext(Dispatchers.IO) {
        file(address).delete()
    }

    private fun parse(json: JSONObject): NetworkConfig {
        val fixtures = json.getJSONObject("fixtures")
        return NetworkConfig.parse(
            network = json.getJSONObject("network"),
            fixtures = fixtures.keys().asSequence().associate { it.toInt() to fixtures.getJSONObject(it) },
        )
    }

    private fun file(address: String) = File(directory, address.replace(":", "").lowercase() + ".json")
}
