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
import com.health.openscale.core.bluetooth.ScaleCatalog.hex
import com.health.openscale.core.bluetooth.data.ScaleMeasurement
import com.health.openscale.core.bluetooth.data.ScaleUser
import com.health.openscale.core.bluetooth.libs.OmronWlpFrame
import com.health.openscale.core.data.MeasurementType
import com.health.openscale.core.service.ScannedDeviceInfo
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import java.util.UUID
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
