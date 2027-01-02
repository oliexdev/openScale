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
package com.health.openscale.core.bluetooth.scales

import com.google.common.truth.Truth.assertThat
import com.health.openscale.core.bluetooth.libs.OmronBodyCompositionLib
import com.health.openscale.R
import com.health.openscale.core.bluetooth.BluetoothEvent.UserInteractionType
import com.health.openscale.core.bluetooth.ScaleCatalog.hex
import com.health.openscale.core.bluetooth.data.ScaleMeasurement
import com.health.openscale.core.bluetooth.data.ScaleUser
import com.health.openscale.core.bluetooth.libs.OmronWlpFrame
import com.health.openscale.core.data.MeasurementType
import com.health.openscale.core.service.ScannedDeviceInfo
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import java.math.BigInteger
import java.util.UUID
import org.bouncycastle.asn1.sec.SECNamedCurves
import org.bouncycastle.crypto.InvalidCipherTextException
import org.bouncycastle.crypto.engines.AESEngine
import org.bouncycastle.crypto.macs.CMac
import org.bouncycastle.crypto.modes.CCMBlockCipher
import org.bouncycastle.crypto.params.AEADParameters
import org.bouncycastle.crypto.params.KeyParameter
import org.junit.Test

/**
 * Model-recognition tests for [OmronWlcHandler].
 *
 * Omron devices advertise as `BLEsmart_<group><model><mac>`; the two hex fields are the device
 * group and model ids from the vendor app's own device table. Once bonded, Android reports the
 * plain GAP name instead, so both forms have to resolve to the same record layout.
 */
class OmronWlcHandlerTest {

    @Test
    fun `recognises the HBF-702T variants from their advertised ids`() {
        // Japan, KRD-703T and Asia-Pacific trims — all 48-byte records.
        for (name in listOf(
            "BLEsmart_0001000C0080E1A2B3C4",
            "BLEsmart_000100110080E1A2B3C4",
            "BLEsmart_0001040C0080E1A2B3C4"
        )) {
            val model = OmronWlcHandler.modelFor(name)
            assertThat(model).isNotNull()
            assertThat(model!!.second).isEqualTo(OmronBodyCompositionLib.PROFILE_HBF_702T)
        }
    }

    @Test
    fun `recognises the 32 byte HBF siblings and their body age variants`() {
        val withBodyAge = listOf(
            "BLEsmart_000100090080E1A2B3C4", // HBF-227T
            "BLEsmart_0001000B0080E1A2B3C4", // HBF-228T
            "BLEsmart_0001000D0080E1A2B3C4", // HBF-230T
            "BLEsmart_000104080080E1A2B3C4"  // HBF-222T Asia-Pacific
        )
        for (name in withBodyAge) {
            assertThat(OmronWlcHandler.modelFor(name)?.second)
                .isEqualTo(OmronBodyCompositionLib.PROFILE_HBF_32)
        }

        val withoutBodyAge = listOf(
            "BLEsmart_000101100080E1A2B3C4", // BCM-500
            "BLEsmart_000102080080E1A2B3C4"  // VIVA
        )
        for (name in withoutBodyAge) {
            assertThat(OmronWlcHandler.modelFor(name)?.second)
                .isEqualTo(OmronBodyCompositionLib.PROFILE_HBF_32_NO_BODY_AGE)
        }
    }

    @Test
    fun `matching is case insensitive`() {
        assertThat(OmronWlcHandler.modelFor("blesmart_0001040c0080e1a2b3c4")?.first)
            .isEqualTo("Omron HBF-702T")
        assertThat(OmronWlcHandler.modelFor("hbf-702t")?.first).isEqualTo("Omron HBF-702T")
    }

    @Test
    fun `falls back to the GAP name reported once the scale is bonded`() {
        assertThat(OmronWlcHandler.modelFor("HBF-702T")?.second)
            .isEqualTo(OmronBodyCompositionLib.PROFILE_HBF_702T)
        assertThat(OmronWlcHandler.modelFor("KRD-703T")?.second)
            .isEqualTo(OmronBodyCompositionLib.PROFILE_HBF_702T)
        assertThat(OmronWlcHandler.modelFor("HBF-228T")?.second)
            .isEqualTo(OmronBodyCompositionLib.PROFILE_HBF_32)
    }

    @Test
    fun `does not claim other Omron devices`() {
        // Blood pressure monitors advertise in group 0 and speak a different record format.
        assertThat(OmronWlcHandler.modelFor("BLEsmart_000002210080E1A2B3C4")).isNull()
        assertThat(OmronWlcHandler.modelFor("HEM-7322T")).isNull()
    }

    @Test
    fun `does not claim unrelated or malformed names`() {
        assertThat(OmronWlcHandler.modelFor("")).isNull()
        assertThat(OmronWlcHandler.modelFor("MI SCALE")).isNull()
        assertThat(OmronWlcHandler.modelFor("BLEsmart_")).isNull()
        assertThat(OmronWlcHandler.modelFor("BLEsmart_00010")).isNull()
        assertThat(OmronWlcHandler.modelFor("BLEsmart_zzzzzzzz0080E1A2")).isNull()
    }

    // --- HN-300T2 --------------------------------------------------------------------------

    @Test
    fun `recognises the HN-300T2 from its advertised id`() {
        val model = OmronWlcHandler().supportFor(scanned("BLEsmart_000104120080E1A2B3C4"))
        assertThat(model?.id).isEqualTo("omron.hn-300t2")
    }

    @Test
    fun `HN-300T2 session reads the untransferred records of slot 0`() {
        val handler = OmronWlcHandler()
        handler.select(handler.supportFor(scanned("BLEsmart_000104120080E1A2B3C4"))!!)
        handler.target("DE:AD:BE:EF:00:01")
        val wire = Wire()
        val calls = Calls()
        handler.attach(wire, calls, NoSettings(), Users(), TestScope(StandardTestDispatcher()))

        handler.handleConnected(ScaleUser(id = 3))
        val token = wire.writes.single { it.first == OmronWlcHandler.CHR_UNLOCK }.second.copyOfRange(1, 5)
        handler.handleNotification(OmronWlcHandler.CHR_UNLOCK, hex("91 00") + token + ByteArray(58))
        assertThat(wire.writes.last().second).isEqualTo(OmronWlpFrame.startTransmission())

        // Frames from a weigh-in capture, one channel each.
        handler.handleNotification(rx, hex("08 80 00 00 00 10 00 98"))
        assertThat(wire.writes.last().second).isEqualTo(OmronWlpFrame.readEeprom(0x01A0, 8))
        // Write pointer 0x13 (newest record 18), one record untransferred.
        handler.handleNotification(rx, hex("14 81 00 01 a0 0c 13 00 00 00 01 00 00 00 00 13 00 00 00 39"))
        assertThat(wire.writes.last().second).isEqualTo(OmronWlpFrame.readEeprom(0x02C0 + 18 * 16, 16))
        handler.handleNotification(rx, hex("18 81 00 03 e0 10 06 40 1a 0b 04 03 11 22 00 00 00 00 00 00 00 00 00 09"))
        assertThat(wire.writes.last().second).isEqualTo(OmronWlpFrame.endTransmission())

        val m = calls.published.single()
        assertThat(m.userId).isEqualTo(3)
        assertThat(m[MeasurementType.WEIGHT]!!.value).isWithin(1e-4f).of(80.0f)
        assertThat(wire.writes.filter { it.first == OmronWlcHandler.CHR_TX[0] }).isNotEmpty()
        assertThat(wire.writes.none { it.first in OmronWlcHandler.CHR_TX.drop(1) }).isTrue()
    }

    @Test
    fun `HN-300T2 session fails on a wrong token echo`() {
        val handler = OmronWlcHandler()
        handler.select(handler.supportFor(scanned("BLEsmart_000104120080E1A2B3C4"))!!)
        handler.target("DE:AD:BE:EF:00:01")
        val wire = Wire()
        val calls = Calls()
        handler.attach(wire, calls, NoSettings(), Users(), TestScope(StandardTestDispatcher()))

        handler.handleConnected(ScaleUser(id = 3))
        handler.handleNotification(OmronWlcHandler.CHR_UNLOCK, hex("91 00 00 00 00 00"))

        assertThat(calls.errors).containsExactly(R.string.bt_error_omron_session_failed)
        assertThat(wire.disconnects).isEqualTo(1)
    }

    // --- VIVA 360+ -------------------------------------------------------------------------

    @Test
    fun `recognises the VIVA 360+ without confusing it with the VIVA`() {
        assertThat(OmronWlcHandler().supportFor(scanned("VIVA 360+_"))?.id).isEqualTo("omron.viva-360")
        assertThat(OmronWlcHandler.modelFor("VIVA 360+_")?.second)
            .isEqualTo(OmronBodyCompositionLib.PROFILE_VIVA_360)
        assertThat(OmronWlcHandler().supportFor(scanned("VIVA"))?.id).isEqualTo("omron.viva")
    }

    @Test
    fun `VIVA 360+ pairs, offers the user slots and reads the chosen ring`() = runTest {
        val settings = MemorySettings()
        val s = SecureScale(settings)
        s.connect()
        s.serve()

        assertThat(s.calls.errors).isEmpty()
        assertThat(s.reads.first()).isEqualTo(0x0120)
        assertThat(s.reads).containsAtLeast(s.newest, s.newest + 32)
        assertThat(s.calls.published).isEmpty()

        s.reads.clear()
        s.handler.onUserInteractionFeedback(UserInteractionType.CHOOSE_USER, 3, 1)
        s.serve()
        assertThat(s.reads.first()).isEqualTo(0x09C0)
        assertThat(s.reads.filter { it >= 0x0240 }.max()).isEqualTo(0x1140 - 32)
        assertThat(s.wire.disconnects).isEqualTo(1)
        // The profile, the index and the settings of user 2; the records are left alone.
        assertThat(s.writes).containsExactly(0x01B0 + 64, 0x01B0, 0x01B0 + 24).inOrder()
        assertThat(s.memory[0x01B0 + 40]).isEqualTo(0x02.toByte())

        val m = s.calls.published.single()
        assertThat(m[MeasurementType.WEIGHT]!!.value).isWithin(1e-4f).of(72.4f)
        assertThat(m[MeasurementType.WATER]!!.value).isWithin(1e-4f).of(55.6f)
        assertThat(m[MeasurementType.BONE]!!.value).isWithin(1e-4f).of(2.9f)
        assertThat(m[OmronWlcHandler.SUBCUTANEOUS_FAT]!!.value).isWithin(1e-4f).of(16.2f)
        assertThat(m[OmronWlcHandler.MUSCLE_LEGS]!!.value).isWithin(1e-4f).of(48.7f)
        assertThat(m[OmronWlcHandler.SUBCUTANEOUS_FAT_ARMS]!!.value).isWithin(1e-4f).of(25.1f)

        // The next connection resumes with the stored key and the chosen slot.
        val again = SecureScale(settings, key = s.key)
        again.connect()
        again.serve()
        assertThat(again.pairings).isEqualTo(0)
        assertThat(again.calls.published).hasSize(1)
        assertThat(again.writes).isEmpty()
    }

    @Test
    fun `VIVA 360+ settings that do not check out are not written`() = runTest {
        val settings = MemorySettings()
        val s = SecureScale(settings)
        s.memory[0x0120 + 46] = 0x55
        s.pair()
        assertThat(s.writes).isEmpty()
        assertThat(s.calls.published).hasSize(1)
        assertThat(s.calls.warnings).containsExactly(R.string.bt_error_omron_pairing_incomplete)
        assertThat(s.wire.disconnects).isEqualTo(1)

        // The key was not stored, so the next connection pairs again.
        val again = SecureScale(settings)
        again.connect()
        again.serve()
        assertThat(again.pairings).isEqualTo(1)
    }

    @Test
    fun `VIVA 360+ settings that were read incompletely are not written`() = runTest {
        // The profile of user 2 comes back with 16 of 32 bytes, whether the scale says so or not.
        for (declared in listOf(32, 16)) {
            val settings = MemorySettings()
            val s = SecureScale(settings, shortRead = 0x0120 + 64, shortReadDeclares = declared)
            s.pair()
            assertThat(s.reads).contains(0x0120 + 64)
            assertThat(s.writes).isEmpty()
            assertThat(s.calls.published).hasSize(1)
            assertThat(s.calls.warnings).containsExactly(R.string.bt_error_omron_pairing_incomplete)
            assertThat(s.wire.disconnects).isEqualTo(1)

            // The scale would still take the key, but it was not stored.
            val again = SecureScale(settings, key = s.key)
            again.connect()
            again.serve()
            assertThat(again.pairings).isEqualTo(1)
        }
    }

    @Test
    fun `VIVA 360+ does not store the key when a settings write is refused`() = runTest {
        val s = SecureScale(MemorySettings(), writeResult = 1)
        s.pair()
        assertThat(s.writes).hasSize(1)
        assertThat(s.calls.warnings).containsExactly(R.string.bt_error_omron_pairing_incomplete)
        assertThat(s.wire.disconnects).isEqualTo(1)
    }

    @Test
    fun `VIVA 360+ pairs again when the scale has dropped the stored key`() = runTest {
        val settings = MemorySettings()
        SecureScale(settings).pair()

        val s = SecureScale(settings)
        s.connect()
        s.serve()
        assertThat(s.pairings).isEqualTo(1)
        assertThat(s.calls.errors).isEmpty()
        assertThat(s.reads).isNotEmpty()
    }

    @Test
    fun `VIVA 360+ pairs again after the scale hung up on the stored key`() = runTest {
        val settings = MemorySettings()
        SecureScale(settings).pair()

        // The scale holds another key, for example after pairing with the vendor app.
        val rejected = SecureScale(settings, key = ByteArray(16) { 9 })
        rejected.connect()
        rejected.serve()
        assertThat(rejected.pairings).isEqualTo(0)
        assertThat(rejected.calls.warnings).containsExactly(R.string.bt_error_omron_secure_key_rejected)

        val s = SecureScale(settings)
        s.connect()
        s.serve()
        assertThat(s.pairings).isEqualTo(1)
        assertThat(s.calls.errors).isEmpty()
        assertThat(s.reads).isNotEmpty()
    }

    @Test
    fun `VIVA 360+ keeps the stored key when the link drops before it is used`() = runTest {
        val settings = MemorySettings()
        val first = SecureScale(settings).apply { pair() }

        SecureScale(settings, key = first.key).run {
            connect()
            handler.handleDisconnected()
            assertThat(calls.warnings).containsExactly(R.string.bt_error_omron_secure_disconnected)
        }

        val s = SecureScale(settings, key = first.key)
        s.connect()
        s.serve()
        assertThat(s.pairings).isEqualTo(0)
        assertThat(s.reads).isNotEmpty()
    }

    @Test
    fun `VIVA 360+ reports a refused pairing`() {
        val s = SecureScale(MemorySettings(), pairingMode = false)
        s.connect()
        s.serve()
        assertThat(s.calls.errors).containsExactly(R.string.bt_error_omron_secure_refused)
        assertThat(s.wire.disconnects).isEqualTo(1)
    }

    @Test
    fun `VIVA 360+ reports a scale that stays silent only once`() {
        val s = SecureScale(MemorySettings())
        s.connect()
        s.scope.testScheduler.advanceTimeBy(20_000)
        s.handler.handleDisconnected()
        assertThat(s.calls.warnings).containsExactly(R.string.bt_error_omron_secure_timeout)
        assertThat(s.wire.disconnects).isEqualTo(1)
    }

    /** The scale's side of the encrypted session, on top of a memory image with one record. */
    private inner class SecureScale(
        settings: ScaleDeviceHandler.DriverSettings,
        var key: ByteArray? = null,
        private val pairingMode: Boolean = true,
        private val writeResult: Byte = 0,
        /** Address of a read that is answered with 16 bytes only, and the size that answer declares. */
        private val shortRead: Int? = null,
        private val shortReadDeclares: Int = 32
    ) {
        val handler = OmronWlcHandler()
        val wire = Wire()
        val calls = Calls()
        val scope = TestScope(StandardTestDispatcher())
        val reads = mutableListOf<Int>()
        val writes = mutableListOf<Int>()
        var pairings = 0

        // One record, the newest of user 2 (index 4); everything else is erased.
        val newest = 0x09C0 + 4 * 64
        val memory = ByteArray(0x2040) { 0xFF.toByte() }.also {
            viva360Record.copyInto(it, newest)
            ByteArray(112).copyInto(it, 0x0120)
            hex("80 05 80 80 80 01 80 80").copyInto(it, 0x0120)
            hex("1a 03 11 07 2d 0c 6e ff").copyInto(it, 0x0120 + 24)
        }

        private var handled = 0
        private var pending = 2
        private var sessionKey = ByteArray(0)
        private var tail = ByteArray(0)
        private var counter = 0

        init {
            handler.select(handler.supportFor(scanned("VIVA 360+_"))!!)
            handler.target("DE:AD:BE:EF:00:01")
            handler.attach(wire, calls, settings, Users(), scope)
        }

        fun connect() {
            handler.handleConnected(ScaleUser(id = 3))
            scope.testScheduler.advanceTimeBy(OmronWlcHandler.SECURE_SETTLE_MS + 1)
        }

        /** A first connection that is completed for user 2. */
        suspend fun pair() {
            connect()
            serve()
            handler.onUserInteractionFeedback(UserInteractionType.CHOOSE_USER, 3, 1)
            serve()
        }

        /** Answers requests until the handler has nothing more to ask. */
        fun serve() {
            while (true) {
                if (handled == wire.writes.size) scope.testScheduler.advanceTimeBy(OmronWlcHandler.AUTHORISATION_RETRY_MS + 1)
                if (handled == wire.writes.size) return
                val (channel, data) = wire.writes[handled++]
                if (channel == OmronWlcHandler.CHR_UNLOCK) {
                    val answer = control(data)
                    if (answer == null) {
                        handler.handleDisconnected()
                        return
                    }
                    handler.handleNotification(channel, answer)
                } else {
                    assertThat(channel).isEqualTo(OmronWlcHandler.CHR_TX[0])
                    handler.handleNotification(rx, seal(command(open(data))))
                }
            }
        }

        /** The answer to a control request, or null if the scale hangs up instead. */
        private fun control(data: ByteArray): ByteArray? = when {
            data[0] == 0x11.toByte() -> hex("91 00") + data.copyOfRange(1, 5)
            data[0] == 0x70.toByte() && data[1] == 0x01.toByte() -> if (pairingMode) pair(data) else hex("FF 26")
            data[0] == 0x70.toByte() && data[1] == 0x05.toByte() -> key?.let { startEncryption(it, data) } ?: hex("FF 21")
            data[0] == 0x70.toByte() && data[1] == 0x06.toByte() -> {
                val proof = try {
                    ccm(false, 0, 0x80, data.copyOfRange(2, data.size))
                } catch (e: InvalidCipherTextException) {
                    null
                }
                proof?.let {
                    assertThat(it.copyOf(16)).isEqualTo(ByteArray(16) { 7 })
                    hex("F0 86") + ccm(true, 0, 0, appChallenge + ByteArray(20))
                }
            }
            else -> {
                assertThat(open(data)).isEqualTo(hex("20 01") + ByteArray(18))
                seal(hex("A0 01 00") + byteArrayOf(if (pending-- > 0) 0 else 1))
            }
        }

        private var appChallenge = ByteArray(0)

        private fun pair(data: ByteArray): ByteArray {
            pairings++
            val curve = SECNamedCurves.getByName("secp256r1")
            val secret = BigInteger("123456789abcdef", 16)
            fun number(from: Int) = BigInteger(1, data.copyOfRange(from, from + 32).reversedArray())
            fun bytes(n: BigInteger) = ByteArray(32) { n.shiftRight(8 * (31 - it)).toByte() }
            val public = curve.g.multiply(secret).normalize()
            val shared = curve.curve.validatePoint(number(25), number(57)).multiply(secret).normalize()
            val salt = ByteArray(7) { 5 }
            val challenge = ByteArray(16) { 6 }
            val macKey = cmac(hex("6c888391aaf5a53860370bdb5a6083be"), bytes(shared.affineXCoord.toBigInteger()))
            key = cmac(
                macKey,
                hex("01 62 74 6c 65") + data.copyOfRange(9, 25) + challenge + data.copyOfRange(2, 9) + salt + hex("01 00")
            )
            return hex("F0 81") + salt + challenge +
                bytes(public.affineXCoord.toBigInteger()).reversedArray() +
                bytes(public.affineYCoord.toBigInteger()).reversedArray()
        }

        private fun startEncryption(key: ByteArray, data: ByteArray): ByteArray {
            val salt = ByteArray(28) { (it + 1).toByte() }
            appChallenge = data.copyOfRange(2, 18)
            sessionKey = cmac(key, salt.copyOf(8) + data.copyOfRange(18, 26))
            tail = salt.copyOfRange(8, 12) + data.copyOfRange(26, 30)
            return hex("F0 85") + ByteArray(16) { 7 } + salt
        }

        private fun command(request: ByteArray): ByteArray {
            val address = ((request[3].toInt() and 0xFF) shl 8) or (request[4].toInt() and 0xFF)
            if (request[2] == 0xC0.toByte()) {
                assertThat(request.size).isEqualTo(request[5] + 8)
                writes += address
                request.copyOfRange(6, 6 + request[5]).copyInto(memory, address)
                val body = hex("08 81 c0") + request.copyOfRange(3, 6) + writeResult
                return body + OmronWlpFrame.bcc(body)
            }
            val payload = if (request[1].toInt() == 0x01) {
                reads += address
                memory.copyOfRange(address, address + if (address == shortRead) 16 else request[5].toInt())
            } else {
                ByteArray(0)
            }
            val body = byteArrayOf(
                (payload.size + 8).toByte(), (request[1].toInt() or 0x80).toByte(), 0, request[3], request[4],
                (if (address == shortRead) shortReadDeclares else payload.size).toByte()
            ) + payload + 0
            return body + OmronWlpFrame.bcc(body)
        }

        private fun open(data: ByteArray): ByteArray {
            assertThat(data[0]).isEqualTo(0xC0.toByte())
            val number = (data[1].toInt() and 0xFF) or ((data[2].toInt() and 0xFF) shl 8)
            return ccm(false, number, 0x80, data.copyOfRange(5, data.size))
        }

        private fun seal(plain: ByteArray): ByteArray {
            counter++
            return byteArrayOf(0xC0.toByte(), counter.toByte(), (counter shr 8).toByte(), 0, 0) + ccm(true, counter, 0, plain)
        }

        private fun ccm(encrypt: Boolean, number: Int, direction: Int, input: ByteArray): ByteArray {
            val count = byteArrayOf(number.toByte(), (number shr 8).toByte(), 0, 0)
            val cipher = CCMBlockCipher.newInstance(AESEngine.newInstance())
            cipher.init(encrypt, AEADParameters(KeyParameter(sessionKey), 64, count + direction.toByte() + tail, count))
            val out = ByteArray(cipher.getOutputSize(input.size))
            cipher.doFinal(out, cipher.processBytes(input, 0, input.size, out, 0))
            return out
        }

        private fun cmac(key: ByteArray, message: ByteArray): ByteArray {
            val mac = CMac(AESEngine.newInstance())
            mac.init(KeyParameter(key))
            mac.update(message, 0, message.size)
            return ByteArray(16).also { mac.doFinal(it, 0) }
        }
    }

    private class MemorySettings : ScaleDeviceHandler.DriverSettings {
        private val values = mutableMapOf<String, Any>()
        override fun getInt(key: String, default: Int) = values[key] as? Int ?: default
        override fun putInt(key: String, value: Int) { values[key] = value }
        override fun getString(key: String, default: String?) = values[key] as? String ?: default
        override fun putString(key: String, value: String) { values[key] = value }
        override fun remove(key: String) { values.remove(key) }
    }

    /** The record of `OmronBodyCompositionLibTest`: 72.40 kg on 2026-03-17 07:45:12. */
    private val viva360Record = hex(
        "80 5a d1 3a 02 5f 38 01 6d 3b 23 80 cc 89 32 1a " +
            "1c 0c 50 14 00 00 00 00 00 00 80 5a 00 00 09 00 " +
            "69 09 f8 0c e7 05 a2 08 fb 00 8f 00 e5 00 aa 00 " +
            "12 06 e2 00 2c 0a 1d 01 00 00 00 00 00 00 00 00"
    )

    private val rx = OmronWlcHandler.CHR_RX[0]

    private fun scanned(name: String) = ScannedDeviceInfo(name, "DE:AD:BE:EF:00:01", 0, emptyList(), null)

    private class Wire : ScaleDeviceHandler.Transport {
        val writes = mutableListOf<Pair<UUID, ByteArray>>()
        var disconnects = 0
        override fun setNotifyOn(service: UUID, characteristic: UUID) = Unit
        override fun write(service: UUID, characteristic: UUID, payload: ByteArray, withResponse: Boolean) {
            writes += characteristic to payload
        }
        override fun read(service: UUID, characteristic: UUID) = Unit
        override fun disconnect() { disconnects++ }
        override fun hasCharacteristic(service: UUID, characteristic: UUID) = true
    }

    private class Calls : ScaleDeviceHandler.Callbacks {
        val published = mutableListOf<ScaleMeasurement>()
        val errors = mutableListOf<Int>()
        val warnings = mutableListOf<Int>()
        override fun onWarn(resId: Int, vararg args: Any) { warnings += resId }
        override fun onPublish(measurement: ScaleMeasurement) { published += measurement.snapshot() }
        override fun onError(resId: Int, t: Throwable?, vararg args: Any) { errors += resId }
        override fun resolveString(resId: Int, vararg args: Any) = "res:$resId"
    }

    private class NoSettings : ScaleDeviceHandler.DriverSettings {
        override fun getInt(key: String, default: Int) = default
        override fun putInt(key: String, value: Int) = Unit
        override fun getString(key: String, default: String?) = default
        override fun putString(key: String, value: String) = Unit
        override fun remove(key: String) = Unit
    }

    private class Users : ScaleDeviceHandler.DataProvider {
        override fun currentUser() = ScaleUser(id = 3)
        override fun usersForDevice() = listOf(ScaleUser(id = 3))
        override fun lastMeasurementFor(userId: Int): ScaleMeasurement? = null
    }
}
