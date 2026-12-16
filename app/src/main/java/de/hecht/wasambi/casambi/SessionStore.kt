/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package de.hecht.wasambi.casambi

import android.content.Context
import androidx.core.content.edit

/** What is needed to continue a session. [nextPacket] is higher than any packet number used so far. */
class SavedSession(val transportKey: ByteArray, val nonce: ByteArray, val nextPacket: Int)

/**
 * Remembers the last session with each network, even if Android kills the app.
 *
 * This is only useful for a few seconds, see [StaleLinkException].
 */
class SessionStore(context: Context) {
    private val preferences = context.getSharedPreferences("sessions", Context.MODE_PRIVATE)

    fun load(address: String): SavedSession? {
        val parts = preferences.getString(address, null)?.split(":") ?: return null
        return SavedSession(parts[0].hexToByteArray(), parts[1].hexToByteArray(), parts[2].toInt())
    }

    fun save(address: String, session: SavedSession) = preferences.edit {
        putString(
            address,
            "${session.transportKey.toHexString()}:${session.nonce.toHexString()}:${session.nextPacket}",
        )
    }

    fun forget(address: String) = preferences.edit { remove(address) }
}
