/*
 * openScale
 * Copyright (C) 2026 openScale contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */
package com.health.openscale.core.bluetooth.libs

import java.math.BigInteger
import java.security.SecureRandom
import org.bouncycastle.asn1.sec.SECNamedCurves
import org.bouncycastle.crypto.engines.AESEngine
import org.bouncycastle.crypto.macs.CMac
import org.bouncycastle.crypto.modes.CCMBlockCipher
import org.bouncycastle.crypto.params.AEADParameters
import org.bouncycastle.crypto.params.KeyParameter

/**
 * Encrypted session used by Omron's WLD4.0 devices on service 0xFE4A.
 *
 * A P-256 key exchange yields a long-term key, which both sides then prove to know while deriving
 * the session key. From there every [OmronWlpFrame] travels inside an AES-CCM envelope:
 * `C0 <counter, 4 bytes LE> <ciphertext> <tag, 8 bytes>`.
 *
 * ```
 *   app     70 01 <salt 7> <challenge 16> <public key 64>
 *   device  F0 81 <salt 7> <challenge 16> <public key 64>
 *   app     70 05 <challenge 16> <salt 28>
 *   device  F0 85 <challenge 16> <salt 28>
 *   app     70 06 <encrypted device challenge>
 *   device  F0 86 <encrypted app challenge>
 * ```
 * With a stored long-term key the first exchange is skipped. A refusal is `FF <code>`.
 *
 * Every method that takes device data returns null (or false) when that data is not acceptable.
 *
 * Ported from hass-omron (https://github.com/eigger/hass-omron), which is under the MIT License:
 *
 * Copyright (c) 2025 eigger
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy of this software and
 * associated documentation files (the "Software"), to deal in the Software without restriction,
 * including without limitation the rights to use, copy, modify, merge, publish, distribute,
 * sublicense, and/or sell copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all copies or
 * substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT
 * NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND
 * NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM,
 * DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
 *
 * @param storedKey long-term key of an earlier pairing, or null to pair.
 */
class OmronSecureSession(
    storedKey: ByteArray? = null,
    private val randomBytes: (Int) -> ByteArray = { size -> ByteArray(size).also { SecureRandom().nextBytes(it) } }
) {
    init {
        require(storedKey == null || storedKey.size == KEY_SIZE) { "key must be $KEY_SIZE bytes" }
    }

    /** Key to keep for the next connection; null until the pairing response has been processed. */
    var longTermKey: ByteArray? = storedKey
        private set

    private var privateKey = BigInteger.ZERO
    private var pairingSalt = ByteArray(0)
    private var pairingChallenge = ByteArray(0)

    private var challenge = ByteArray(0)
    private var salt = ByteArray(0)
    private var sessionKey: ByteArray? = null
    private var nonceTail = ByteArray(0)

    private var sentCounter = 0
    private var receivedCounter = 0L

    fun pairingRequest(): ByteArray {
        do {
            privateKey = BigInteger(1, randomBytes(COORDINATE_SIZE))
        } while (privateKey.signum() == 0 || privateKey >= CURVE.n)
        pairingSalt = randomBytes(PAIRING_SALT_SIZE)
        pairingChallenge = randomBytes(CHALLENGE_SIZE)

        val public = CURVE.g.multiply(privateKey).normalize()
        return byteArrayOf(REQUEST, 0x01) + pairingSalt + pairingChallenge +
            littleEndian(public.affineXCoord.toBigInteger()) + littleEndian(public.affineYCoord.toBigInteger())
    }

    /** Derives [longTermKey] from the device's answer to [pairingRequest]. */
    fun acceptPairing(response: ByteArray): Boolean {
        if (!isResponse(response, PAIRING_RESPONSE, PAIRING_RESPONSE_SIZE)) return false
        val peerSalt = response.copyOfRange(2, 9)
        val peerChallenge = response.copyOfRange(9, 25)
        val x = BigInteger(1, response.copyOfRange(25, 57).reversedArray())
        val y = BigInteger(1, response.copyOfRange(57, 89).reversedArray())
        // Throws for coordinates that are not on the curve.
        val peerPublic = runCatching { CURVE.curve.validatePoint(x, y) }.getOrNull() ?: return false
        val shared = peerPublic.multiply(privateKey).normalize()

        val macKey = cmac(PROTOCOL_SALT, bigEndian(shared.affineXCoord.toBigInteger()))
        longTermKey = cmac(
            macKey,
            byteArrayOf(0x01) + "btle".toByteArray(Charsets.US_ASCII) +
                pairingChallenge + peerChallenge + pairingSalt + peerSalt + byteArrayOf(0x01, 0x00)
        )
        return true
    }

    fun encryptionRequest(): ByteArray {
        challenge = randomBytes(CHALLENGE_SIZE)
        salt = randomBytes(SALT_SIZE)
        return byteArrayOf(REQUEST, 0x05) + challenge + salt + ByteArray(SALT_PADDING)
    }

    /** Derives the session key from the answer to [encryptionRequest] and proves we hold the key. */
    fun challengeRequest(response: ByteArray): ByteArray? {
        val key = longTermKey ?: return null
        if (!isResponse(response, ENCRYPTION_RESPONSE, ENCRYPTION_RESPONSE_SIZE)) return null
        val peerChallenge = response.copyOfRange(2, 18)
        val peerSalt = response.copyOfRange(18, 18 + SALT_SIZE)

        val session = cmac(key, peerSalt.copyOf(8) + salt.copyOf(8))
        sessionKey = session
        nonceTail = peerSalt.copyOfRange(8, 12) + salt.copyOfRange(8, 12)
        sentCounter = 0
        receivedCounter = 0

        val proof = peerChallenge + ByteArray(CHALLENGE_SIZE) + randomBytes(4)
        return byteArrayOf(REQUEST, 0x06) + ccm(session, true, FROM_APP, ByteArray(COUNTER_SIZE), proof)!!
    }

    /** True if the answer to [challengeRequest] proves that the device holds the same key. */
    fun acceptChallenge(response: ByteArray): Boolean {
        val key = sessionKey ?: return false
        if (!isResponse(response, CHALLENGE_RESPONSE, ENCRYPTION_RESPONSE_SIZE)) return false
        val proof = ccm(key, false, FROM_DEVICE, ByteArray(COUNTER_SIZE), response.copyOfRange(2, response.size))
        return proof != null && proof.copyOf(CHALLENGE_SIZE).contentEquals(challenge)
    }

    fun encrypt(plain: ByteArray): ByteArray {
        val key = checkNotNull(sessionKey) { "session not established" }
        sentCounter++
        val counter = ByteArray(COUNTER_SIZE) { (sentCounter ushr (8 * it)).toByte() }
        return byteArrayOf(ENVELOPE) + counter + ccm(key, true, FROM_APP, counter, plain)!!
    }

    fun decrypt(envelope: ByteArray): ByteArray? {
        val key = sessionKey ?: return null
        if (!isEnvelope(envelope)) return null
        val counter = envelope.copyOfRange(1, 1 + COUNTER_SIZE)
        val number = counter.foldIndexed(0L) { i, acc, b -> acc or ((b.toLong() and 0xFF) shl (8 * i)) }
        if (number <= receivedCounter) return null
        val plain = ccm(key, false, FROM_DEVICE, counter, envelope.copyOfRange(1 + COUNTER_SIZE, envelope.size))
        if (plain != null) receivedCounter = number
        return plain
    }

    /** AES-CCM with the counter as associated data; null if the tag does not match. */
    private fun ccm(key: ByteArray, encrypt: Boolean, direction: Byte, counter: ByteArray, input: ByteArray): ByteArray? =
        try {
            val cipher = CCMBlockCipher.newInstance(AESEngine.newInstance())
            val nonce = counter + byteArrayOf(direction) + nonceTail
            cipher.init(encrypt, AEADParameters(KeyParameter(key), TAG_BITS, nonce, counter))
            val out = ByteArray(cipher.getOutputSize(input.size))
            val written = cipher.processBytes(input, 0, input.size, out, 0)
            cipher.doFinal(out, written)
            out
        } catch (e: org.bouncycastle.crypto.InvalidCipherTextException) {
            null
        }

    companion object {
        const val KEY_SIZE = 16

        const val PAIRING_RESPONSE = 0x81
        const val ENCRYPTION_RESPONSE = 0x85
        const val CHALLENGE_RESPONSE = 0x86

        private const val REQUEST: Byte = 0x70
        private const val RESPONSE = 0xF0.toByte()
        private const val ENVELOPE = 0xC0.toByte()
        private const val REFUSAL = 0xFF.toByte()

        private const val FROM_APP = 0x80.toByte()
        private const val FROM_DEVICE: Byte = 0x00

        private const val COORDINATE_SIZE = 32
        private const val PAIRING_SALT_SIZE = 7
        private const val CHALLENGE_SIZE = 16
        private const val SALT_SIZE = 12
        private const val SALT_PADDING = 16
        private const val COUNTER_SIZE = 4
        private const val TAG_BITS = 64
        private const val PAIRING_RESPONSE_SIZE = 89
        private const val ENCRYPTION_RESPONSE_SIZE = 46

        private val CURVE by lazy { SECNamedCurves.getByName("secp256r1") }
        private val PROTOCOL_SALT = byteArrayOf(
            0x6C, 0x88.toByte(), 0x83.toByte(), 0x91.toByte(), 0xAA.toByte(), 0xF5.toByte(), 0xA5.toByte(), 0x38,
            0x60, 0x37, 0x0B, 0xDB.toByte(), 0x5A, 0x60, 0x83.toByte(), 0xBE.toByte()
        )

        fun isEnvelope(data: ByteArray): Boolean = data.size > 1 + COUNTER_SIZE + TAG_BITS / 8 && data[0] == ENVELOPE

        /** Error code of a refusal, or null if [data] is something else. */
        fun refusalCode(data: ByteArray): Int? =
            if (data.size >= 2 && data[0] == REFUSAL) data[1].toInt() and 0xFF else null

        fun isResponse(data: ByteArray, type: Int): Boolean =
            data.size >= 2 && data[0] == RESPONSE && data[1] == type.toByte()

        private fun isResponse(data: ByteArray, type: Int, size: Int) = data.size == size && isResponse(data, type)

        private fun cmac(key: ByteArray, message: ByteArray): ByteArray {
            val mac = CMac(AESEngine.newInstance())
            mac.init(KeyParameter(key))
            mac.update(message, 0, message.size)
            return ByteArray(mac.macSize).also { mac.doFinal(it, 0) }
        }

        private fun bigEndian(value: BigInteger): ByteArray {
            val bytes = value.toByteArray()
            return ByteArray(COORDINATE_SIZE) { bytes.getOrElse(bytes.size - COORDINATE_SIZE + it) { 0 } }
        }

        private fun littleEndian(value: BigInteger): ByteArray = bigEndian(value).reversedArray()
    }
}
