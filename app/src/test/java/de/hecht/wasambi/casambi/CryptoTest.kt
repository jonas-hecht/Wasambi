/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package de.hecht.wasambi.casambi

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.security.GeneralSecurityException

class CryptoTest {
    private val cipher = PacketCipher("2b7e151628aed2a6abf7158809cf4f3c".hexToByteArray())

    @Test
    fun `CMAC matches the test vectors of RFC 4493`() {
        val message = ("6bc1bee22e409f96e93d7e117393172aae2d8a571e03ac9c9eb76fac45af8e51" +
            "30c81c46a35ce411e5fbc1191a0a52eff69f2445df4f9b17ad2b417be66c3710").hexToByteArray()
        mapOf(
            0 to "bb1d6929e95937287fa37d129b756746",
            16 to "070a16b46b4d4144f79bdd9dd04a287c",
            40 to "dfa66747de9ae63030ca32611497c827",
            64 to "51f0bebf7e3b9d92fc49741779363cfe",
        ).forEach { (length, mac) ->
            assertEquals(mac, cipher.cmac(message.copyOf(length)).toHexString())
        }
    }

    @Test
    fun `sealed packets can be opened and keep their header`() {
        val nonce = ByteArray(16) { it.toByte() }
        for (size in listOf(1, 15, 16, 17, 40)) {
            val body = ByteArray(size) { (it * 3).toByte() }
            val sealed = cipher.seal(byteArrayOf(9, 0, 0, 0) + body, nonce)
            assertEquals(4 + size + 16, sealed.size)
            assertArrayEquals(byteArrayOf(9, 0, 0, 0), sealed.copyOf(4))
            assertArrayEquals(body, cipher.open(sealed, nonce))
        }
    }

    @Test
    fun `manipulated packets are rejected`() {
        val nonce = ByteArray(16)
        val sealed = cipher.seal(ByteArray(20), nonce)
        sealed[5] = (sealed[5] + 1).toByte()
        assertThrows(GeneralSecurityException::class.java) { cipher.open(sealed, nonce) }
    }

    @Test
    fun `both sides of a key exchange derive the same key`() {
        // Repeated, because coordinates with leading zeros need special care.
        repeat(300) {
            val a = KeyExchange()
            val b = KeyExchange()
            assertEquals(64, a.publicKey.size)
            assertArrayEquals(a.deriveTransportKey(b.publicKey), b.deriveTransportKey(a.publicKey))
        }
    }
}
