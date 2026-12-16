/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package de.hecht.wasambi.casambi

import java.security.GeneralSecurityException
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

/**
 * The packet encryption of Casambi "Evolution" networks: AES-CTR with a little endian block
 * counter in the last four nonce bytes, followed by an AES-CMAC over header and ciphertext.
 */
class PacketCipher(key: ByteArray) {
    private val aes = Cipher.getInstance("AES/ECB/NoPadding").apply {
        init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"))
    }

    /** Leaves the first [HEADER_SIZE] bytes readable, encrypts the rest and appends the MAC. */
    fun seal(packet: ByteArray, nonce: ByteArray): ByteArray {
        val body = packet.copyOfRange(HEADER_SIZE, packet.size)
        val sealed = packet.copyOf(HEADER_SIZE) + applyKeystream(body, nonce)
        return sealed + cmac(sealed)
    }

    /** Verifies the MAC and returns the decrypted body without header and MAC. */
    fun open(packet: ByteArray, nonce: ByteArray): ByteArray {
        if (packet.size < HEADER_SIZE + BLOCK_SIZE) throw GeneralSecurityException("Packet too short")
        val sealed = packet.copyOf(packet.size - BLOCK_SIZE)
        val mac = packet.copyOfRange(sealed.size, packet.size)
        if (!MessageDigest.isEqual(mac, cmac(sealed))) throw GeneralSecurityException("Invalid MAC")
        return applyKeystream(sealed.copyOfRange(HEADER_SIZE, sealed.size), nonce)
    }

    private fun applyKeystream(data: ByteArray, nonce: ByteArray): ByteArray {
        require(nonce.size == BLOCK_SIZE)
        val result = data.copyOf()
        for (block in 0..(data.size - 1) / BLOCK_SIZE) {
            val keystream = aes.doFinal(nonce.copyOf(12) + block.toLittleEndian(4))
            val start = block * BLOCK_SIZE
            for (i in start until minOf(start + BLOCK_SIZE, data.size)) {
                result[i] = (data[i].toInt() xor keystream[i - start].toInt()).toByte()
            }
        }
        return result
    }

    /** AES-CMAC as specified in RFC 4493. */
    internal fun cmac(data: ByteArray): ByteArray {
        val complete = data.isNotEmpty() && data.size % BLOCK_SIZE == 0
        var subkey = double(aes.doFinal(ByteArray(BLOCK_SIZE)))
        if (!complete) subkey = double(subkey)

        val padded = if (complete) {
            data.copyOf()
        } else {
            data.copyOf((data.size / BLOCK_SIZE + 1) * BLOCK_SIZE).also { it[data.size] = 0x80.toByte() }
        }
        for (i in 0 until BLOCK_SIZE) {
            val pos = padded.size - BLOCK_SIZE + i
            padded[pos] = (padded[pos].toInt() xor subkey[i].toInt()).toByte()
        }

        var mac = ByteArray(BLOCK_SIZE)
        for (start in padded.indices step BLOCK_SIZE) {
            mac = aes.doFinal(ByteArray(BLOCK_SIZE) { (mac[it].toInt() xor padded[start + it].toInt()).toByte() })
        }
        return mac
    }

    /** Doubling in GF(2^128), used to derive the CMAC subkeys. */
    private fun double(block: ByteArray): ByteArray {
        val result = ByteArray(BLOCK_SIZE)
        var carry = 0
        for (i in BLOCK_SIZE - 1 downTo 0) {
            val shifted = (block[i].toInt() and 0xFF shl 1) or carry
            result[i] = shifted.toByte()
            carry = shifted shr 8
        }
        if (carry != 0) result[BLOCK_SIZE - 1] = (result[BLOCK_SIZE - 1].toInt() xor 0x87).toByte()
        return result
    }

    private companion object {
        const val HEADER_SIZE = 4
        const val BLOCK_SIZE = 16
    }
}

internal fun Int.toLittleEndian(size: Int) = ByteArray(size) { (this shr (8 * it)).toByte() }
