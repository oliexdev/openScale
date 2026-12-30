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

import com.google.common.truth.Truth.assertThat
import com.health.openscale.core.bluetooth.ScaleCatalog.hex
import org.junit.Test

/**
 * One complete session with fixed random values. The expected bytes were computed with a separate
 * implementation (Node's crypto module), not with the class under test.
 */
class OmronSecureSessionTest {

    @Test
    fun `pairing produces the expected requests and key`() {
        val session = OmronSecureSession(randomBytes = fixedRandom())
        assertThat(session.pairingRequest()).isEqualTo(PAIRING_REQUEST)
        assertThat(session.acceptPairing(PAIRING_RESPONSE)).isTrue()
        assertThat(session.longTermKey).isEqualTo(KEY)
        assertThat(session.encryptionRequest()).isEqualTo(ENCRYPTION_REQUEST)
        assertThat(session.challengeRequest(ENCRYPTION_RESPONSE)).isEqualTo(CHALLENGE_REQUEST)
        assertThat(session.acceptChallenge(CHALLENGE_RESPONSE)).isTrue()
        assertThat(session.encrypt(OmronWlpFrame.startTransmission())).isEqualTo(SENT)
        assertThat(session.decrypt(RECEIVED)).isEqualTo(hex("08 80 00 00 00 10 00 98"))
    }

    @Test
    fun `a stored key resumes without pairing`() {
        val session = resumed()
        assertThat(session.acceptChallenge(CHALLENGE_RESPONSE)).isTrue()
        assertThat(session.decrypt(RECEIVED)).isNotNull()
    }

    @Test
    fun `a tampered or repeated envelope is rejected`() {
        val session = resumed()
        val tampered = RECEIVED.copyOf().also { it[7] = (it[7].toInt() xor 1).toByte() }
        assertThat(session.decrypt(tampered)).isNull()
        assertThat(session.decrypt(RECEIVED)).isNotNull()
        assertThat(session.decrypt(RECEIVED)).isNull()
        assertThat(session.decrypt(hex("C0 01"))).isNull()
    }

    @Test
    fun `a device without the key or off the curve is rejected`() {
        val tampered = CHALLENGE_RESPONSE.copyOf().also { it[5] = (it[5].toInt() xor 1).toByte() }
        assertThat(resumed().acceptChallenge(tampered)).isFalse()

        val offCurve = PAIRING_RESPONSE.copyOf().also { it[40] = (it[40].toInt() xor 1).toByte() }
        val session = OmronSecureSession(randomBytes = fixedRandom()).also { it.pairingRequest() }
        assertThat(session.acceptPairing(offCurve)).isFalse()
        assertThat(session.acceptPairing(PAIRING_RESPONSE.copyOf(50))).isFalse()
        assertThat(session.longTermKey).isNull()
    }

    @Test
    fun `reads the code of a refusal`() {
        assertThat(OmronSecureSession.refusalCode(hex("FF 26"))).isEqualTo(0x26)
        assertThat(OmronSecureSession.refusalCode(PAIRING_RESPONSE)).isNull()
    }

    private fun resumed() = OmronSecureSession(KEY, fixedRandom(from = 0x38)).also {
        assertThat(it.encryptionRequest()).isEqualTo(ENCRYPTION_REQUEST)
        assertThat(it.challengeRequest(ENCRYPTION_RESPONSE)).isEqualTo(CHALLENGE_REQUEST)
    }

    /** Counts up through the byte values, so every draw is distinct. */
    private fun fixedRandom(from: Int = 0x01): (Int) -> ByteArray {
        var next = from
        return { size -> ByteArray(size) { next++.toByte() } }
    }

    private companion object {
        val KEY = hex(
            "b3f36d2e4712d21ed144083b31f2e26e"
        )
        val PAIRING_REQUEST = hex(
            "70012122232425262728292a2b2c2d2e2f30313233343536375f03b4c3a6d05a" +
                "51ca5d37bf97e9c10ccdfd547fcafed304b996e3b96e3d5c5154939f7df1560a" +
                "ccb2538ce0570def2b5021a2025947a5f9fb18f3503abe3645"
        )
        val PAIRING_RESPONSE = hex(
            "f08191929394959697a1a2a3a4a5a6a7a8a9aaabacadaeafb0c14d61f4c210ad" +
                "6c0c20fc550bd7d1057f6463ffdb511e1f410004c2b91457bd193f145f2aa9cf" +
                "c16f0768826a529fa516a973d92442c07345f531f7628504e5"
        )
        val ENCRYPTION_REQUEST = hex(
            "700538393a3b3c3d3e3f404142434445464748494a4b4c4d4e4f505152530000" +
                "0000000000000000000000000000"
        )
        val ENCRYPTION_RESPONSE = hex(
            "f085b1b2b3b4b5b6b7b8b9babbbcbdbebfc0c1c2c3c4c5c6c7c8c9cacbcccdce" +
                "cfd0d1d2d3d4d5d6d7d8d9dadbdc"
        )
        val CHALLENGE_REQUEST = hex(
            "70068e03a20793a48f01b617830999d297641576de24a48fac62aa332fc217ac" +
                "42b5b8398510d72ac8514d437a15"
        )
        val CHALLENGE_RESPONSE = hex(
            "f086cc0139c4ffeab5fc469c8670cf24d54684ea066c87af5174979fedc66752" +
                "4a77363bfef200f80066b11c2492"
        )
        val SENT = hex(
            "c001000000fa1e2214a6f52e79e57ceba6c2f8824d"
        )
        val RECEIVED = hex(
            "c001000000c12023b98c6d0ba8d829cd70d4e9169b"
        )
    }
}
