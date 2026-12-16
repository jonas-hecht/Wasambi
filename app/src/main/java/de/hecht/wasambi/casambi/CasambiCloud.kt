/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package de.hecht.wasambi.casambi

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

class WrongPasswordException : IOException("The password was rejected")

class CloudNetwork(val id: String, val name: String?)

/**
 * The part of the Casambi cloud that the official app uses, too. Its only purpose is to exchange
 * the network password for the network's configuration and encryption key.
 */
object CasambiCloud {
    private const val BASE_URL = "https://api.casambi.com"
    private const val DEVICE_NAME = "Wasambi"
    private const val TIMEOUT_MS = 15_000

    /** Looks up the network with the given Bluetooth [address], null if it's unknown. */
    suspend fun findNetwork(address: String): CloudNetwork? {
        val uuid = address.replace(":", "").lowercase()
        val response = request("GET", "/network/uuid/$uuid")
        if (response.status == HttpURLConnection.HTTP_NOT_FOUND) return null
        return response.json().let { CloudNetwork(it.getString("id"), it.optString("name").ifEmpty { null }) }
    }

    /** @return a session token for [fetchNetwork] */
    suspend fun logIn(networkId: String, password: String): String {
        val body = JSONObject().put("password", password).put("deviceName", DEVICE_NAME)
        val response = request("POST", "/network/$networkId/session", body)
        if (response.status == HttpURLConnection.HTTP_UNAUTHORIZED ||
            response.status == HttpURLConnection.HTTP_FORBIDDEN
        ) {
            throw WrongPasswordException()
        }
        return response.json().getString("session")
    }

    suspend fun fetchNetwork(networkId: String, session: String): JSONObject {
        val body = JSONObject()
            .put("formatVersion", 1)
            .put("deviceName", DEVICE_NAME)
            .put("revision", 0)
        return request("PUT", "/network/$networkId/", body, session).json().getJSONObject("network")
    }

    /** @return null if the fixture is unknown */
    suspend fun fetchFixture(id: Int): JSONObject? {
        val response = request("GET", "/fixture/$id")
        return if (response.status == HttpURLConnection.HTTP_NOT_FOUND) null else response.json()
    }

    private class Response(val status: Int, val body: String) {
        fun json(): JSONObject {
            if (status != HttpURLConnection.HTTP_OK) throw IOException("Casambi cloud returned status $status")
            return JSONObject(body)
        }
    }

    private suspend fun request(
        method: String,
        path: String,
        body: JSONObject? = null,
        session: String? = null,
    ): Response = withContext(Dispatchers.IO) {
        val connection = URL(BASE_URL + path).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = method
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            session?.let { connection.setRequestProperty("X-Casambi-Session", it) }
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.outputStream.use { it.write(body.toString().toByteArray()) }
            }
            val status = connection.responseCode
            val stream = if (status < 400) connection.inputStream else connection.errorStream
            Response(status, stream?.bufferedReader()?.use { it.readText() }.orEmpty())
        } finally {
            connection.disconnect()
        }
    }
}
