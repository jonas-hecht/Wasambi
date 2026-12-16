/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package de.hecht.wasambi

/** Identifies a light across all networks. */
data class LightId(val network: String, val unitId: Int) {
    override fun toString() = "$network/$unitId"

    companion object {
        fun parse(value: String) = LightId(value.substringBeforeLast('/'), value.substringAfterLast('/').toInt())
    }
}
