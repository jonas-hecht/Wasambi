/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package de.hecht.wasambi.casambi

import java.nio.ByteBuffer

enum class OpCode(val value: Int) {
    SetLevel(1),
    SetState(48),
}

/** A command for a single unit. */
class Operation(val unitId: Int, val opCode: OpCode, val payload: ByteArray) {

    fun encode(origin: Int): ByteArray = ByteBuffer.allocate(9 + payload.size)
        .putShort((LIFETIME shl 11 or payload.size).toShort())
        .put(opCode.value.toByte())
        .putShort(origin.toShort())
        .putShort((unitId shl 8 or TARGET_UNIT).toShort())
        .putShort(0)
        .put(payload)
        .array()

    companion object {
        private const val LIFETIME = 5
        private const val TARGET_UNIT = 1

        fun setState(unitId: Int, state: UnitState) = Operation(unitId, OpCode.SetState, state.bytes)

        fun turnOff(unitId: Int) = setLevel(unitId, 0)

        /** @param level 0 to 255 */
        fun setLevel(unitId: Int, level: Int) = Operation(unitId, OpCode.SetLevel, byteArrayOf(level.toByte()))

        /** Level 255 with the "restore last level" flag. */
        fun turnOn(unitId: Int) = Operation(unitId, OpCode.SetLevel, byteArrayOf(0xFF.toByte(), 5))
    }
}

/** What a unit reports about itself. */
class UnitReport(val unitId: Int, val online: Boolean, val on: Boolean, val state: ByteArray) {
    companion object {
        /** Parses a unit state packet, which contains reports of one or more units. */
        fun parseAll(data: ByteArray): List<UnitReport> {
            val reports = mutableListOf<UnitReport>()
            var pos = 0
            while (pos + 4 <= data.size) {
                val unitId = data[pos].toInt() and 0xFF
                val flags = data[pos + 1].toInt() and 0xFF
                val stateLength = (data[pos + 2].toInt() shr 4 and 0xF) + 1
                // Flags 4, 8 and 16 each announce an additional byte of unknown meaning.
                val start = pos + 3 + (flags shr 2 and 7).countOneBits()
                val end = start + stateLength
                if (end > data.size) break
                reports += UnitReport(
                    unitId = unitId,
                    online = flags and 2 != 0,
                    on = flags and 1 != 0,
                    state = data.copyOfRange(start, end),
                )
                pos = end + (flags shr 6 and 3)
            }
            return reports
        }
    }
}
