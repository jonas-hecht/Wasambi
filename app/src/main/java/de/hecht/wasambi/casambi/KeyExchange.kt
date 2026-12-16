/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package de.hecht.wasambi.casambi

import java.math.BigInteger
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import javax.crypto.KeyAgreement
import kotlin.experimental.xor

/** Our half of the ECDH (P-256) exchange. Casambi transmits coordinates in little endian. */
class KeyExchange {
    private val keyPair = KeyPairGenerator.getInstance("EC")
        .apply { initialize(ECGenParameterSpec(CURVE)) }
        .generateKeyPair()

    /** The X and Y coordinates of our public key, 32 bytes each. */
    val publicKey: ByteArray = (keyPair.public as ECPublicKey).w.let {
        it.affineX.toCoordinate() + it.affineY.toCoordinate()
    }

    /** Derives the key that encrypts this connection from the [devicePublicKey] (X and Y). */
    fun deriveTransportKey(devicePublicKey: ByteArray): ByteArray {
        require(devicePublicKey.size == 2 * COORDINATE_SIZE)
        val point = ECPoint(
            BigInteger(1, devicePublicKey.copyOfRange(0, COORDINATE_SIZE).reversedArray()),
            BigInteger(1, devicePublicKey.copyOfRange(COORDINATE_SIZE, 2 * COORDINATE_SIZE).reversedArray()),
        )
        val parameters = AlgorithmParameters.getInstance("EC")
            .apply { init(ECGenParameterSpec(CURVE)) }
            .getParameterSpec(ECParameterSpec::class.java)
        val deviceKey = KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(point, parameters))

        val secret = KeyAgreement.getInstance("ECDH").run {
            init(keyPair.private)
            doPhase(deviceKey, true)
            generateSecret()
        }
        val digest = MessageDigest.getInstance("SHA-256").digest(secret.reversedArray())
        return ByteArray(16) { digest[it] xor digest[it + 16] }
    }

    private fun BigInteger.toCoordinate(): ByteArray =
        toByteArray().reversedArray().copyOf(COORDINATE_SIZE)

    private companion object {
        const val CURVE = "secp256r1"
        const val COORDINATE_SIZE = 32
    }
}
