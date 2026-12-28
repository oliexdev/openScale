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
import org.junit.Test
import com.health.openscale.core.bluetooth.ScaleCatalog.hex
import com.health.openscale.core.bluetooth.data.ScaleMeasurement
import com.health.openscale.core.bluetooth.data.ScaleUser
import com.health.openscale.core.data.MeasurementType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import java.util.Calendar
import java.util.UUID

/**
 * Unit tests for [VitafitVT701Handler] frame parsing and command building.
 *
 * Vectors are taken verbatim from the HCI snoop of a Vitafit-app weigh-in; the stable weight
 * frame was confirmed against the scale's displayed 85.00 kg reading.
 */
class VitafitVT701HandlerTest {


    @Test
    fun `extracts 85_00 kg from the real stable frame`() {
        val raw = VitafitVT701Handler.parseStableWeightRaw(hex("5a 0a 26 10 02 00 00 21 21 34 0a aa"))
        assertThat(raw).isEqualTo(8500)
        assertThat(raw!! / 100.0f).isWithin(1e-3f).of(85.00f)
    }

    @Test
    fun `ignores settling frames whose stability flag is not 0x02`() {
        // flag 0x01, still measuring (85.15 kg preview).
        assertThat(VitafitVT701Handler.parseStableWeightRaw(hex("5a 0a 26 10 01 00 00 21 21 43 7e aa")))
            .isNull()
    }

    @Test
    fun `extracts impedance from the type 0x11 frames of both weigh-ins`() {
        // 85.00 kg weigh-in: 01 89 = 393 Ohm.
        assertThat(VitafitVT701Handler.parseImpedanceOhm(hex("5a 0b 26 11 00 00 00 00 00 01 89 b4 aa")))
            .isEqualTo(393)
        // 84.95 kg weigh-in: 01 85 = 389 Ohm.
        assertThat(VitafitVT701Handler.parseImpedanceOhm(hex("5a 0b 26 11 00 00 00 00 00 01 85 b8 aa")))
            .isEqualTo(389)
    }

    @Test
    fun `does not confuse weight and impedance frame types`() {
        // A weight frame is not an impedance frame and vice versa.
        assertThat(VitafitVT701Handler.parseImpedanceOhm(hex("5a 0a 26 10 02 00 00 21 21 34 0a aa")))
            .isNull()
        assertThat(VitafitVT701Handler.parseStableWeightRaw(hex("5a 0b 26 11 00 00 00 00 00 01 89 b4 aa")))
            .isNull()
    }

    @Test
    fun `rejects malformed and bad-checksum frames`() {
        // corrupted checksum byte.
        assertThat(VitafitVT701Handler.parseStableWeightRaw(hex("5a 0a 26 10 02 00 00 21 21 34 ff aa")))
            .isNull()
        assertThat(VitafitVT701Handler.parseImpedanceOhm(hex("5a 0b 26 11 00 00 00 00 00 01 89 ff aa")))
            .isNull()
        // truncated.
        assertThat(VitafitVT701Handler.parseStableWeightRaw(ByteArray(5))).isNull()
    }

    @Test
    fun `builds the observed hello commands with correct length and checksum`() {
        assertThat(VitafitVT701Handler.buildCommand(0x33, byteArrayOf(0x00)))
            .isEqualTo(hex("a5 05 26 33 00 10 aa"))
        assertThat(VitafitVT701Handler.buildCommand(0x44, byteArrayOf()))
            .isEqualTo(hex("a5 04 26 44 66 aa"))
        assertThat(VitafitVT701Handler.buildCommand(0x17, byteArrayOf(0x01)))
            .isEqualTo(hex("a5 05 26 17 01 35 aa"))
    }

    @Test
    fun `extracts stable weight and impedance with alternate product ID`() {
        // Synthetic test vectors, not measurements from a user's log.
        assertThat(VitafitVT701Handler.parseStableWeightRaw(hex("5a 0a 00 10 02 00 00 00 1f 40 47 aa")))
            .isEqualTo(8000)
        assertThat(VitafitVT701Handler.parseImpedanceOhm(hex("5a 0b 00 11 00 00 00 00 00 01 f4 ef aa")))
            .isEqualTo(500)
    }

    @Test
    fun `alternate product ID does not bypass frame validation`() {
        // Wrong product ID with a recomputed checksum.
        assertThat(VitafitVT701Handler.parseStableWeightRaw(hex("5a 0a 01 10 02 00 00 00 1f 40 46 aa")))
            .isNull()
        // Valid alternate ID, but invalid checksum.
        assertThat(VitafitVT701Handler.parseStableWeightRaw(hex("5a 0a 00 10 02 00 00 00 1f 40 46 aa")))
            .isNull()
        assertThat(VitafitVT701Handler.parseImpedanceOhm(hex("5a 0b 00 11 00 00 00 00 00 01 f4 ee aa")))
            .isNull()
        // Valid checksum but settling, not stable.
        assertThat(VitafitVT701Handler.parseStableWeightRaw(hex("5a 0a 00 10 01 00 00 00 1f 40 44 aa")))
            .isNull()
        // Correct frame checksum but incorrect length or trailer.
        assertThat(VitafitVT701Handler.isValidScaleFrame(hex("5a 09 00 10 02 00 00 00 1f 40 44 aa")))
            .isFalse()
        assertThat(VitafitVT701Handler.isValidScaleFrame(hex("5a 0a 00 10 02 00 00 00 1f 40 47 ab")))
            .isFalse()
        assertThat(VitafitVT701Handler.parseImpedanceOhm(hex("5a 0b 00 11 00 00 00 00 00 00 00 1a aa")))
            .isNull()
    }

    @Test
    fun `builds acknowledgements for either supported product ID`() {
        assertThat(VitafitVT701Handler.buildCommand(0x10, byteArrayOf(0x02)))
            .isEqualTo(hex("a5 05 26 10 02 31 aa"))
        assertThat(VitafitVT701Handler.buildCommand(0x11, byteArrayOf(0x00)))
            .isEqualTo(hex("a5 05 26 11 00 32 aa"))
        assertThat(VitafitVT701Handler.buildCommand(0x10, byteArrayOf(0x02), 0x00))
            .isEqualTo(hex("a5 05 00 10 02 17 aa"))
        assertThat(VitafitVT701Handler.buildCommand(0x11, byteArrayOf(0x00), 0x00))
            .isEqualTo(hex("a5 05 00 11 00 14 aa"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rejects unsupported product ID when building commands`() {
        VitafitVT701Handler.buildCommand(0x10, byteArrayOf(0x02), 0x01)
    }


    @Test
    fun `both variants acknowledge and publish one complete measurement`() {
        val notify = UUID.fromString("0000fff1-0000-1000-8000-00805f9b34fb")
        for (productId in listOf(0x26, 0x00)) {
            val scope = CoroutineScope(Dispatchers.Unconfined + Job())
            try {
                val link = TestLink()
                val handler = VitafitVT701Handler()
                handler.select(handler.models.single())
                handler.attach(link, link, link, scope)
                handler.handleConnected(link.currentUser())
                // The hello commands remain unchanged for both variants.
                assertThat(link.writes).hasSize(3)
                assertThat(link.writes[0]).isEqualTo(hex("a5 05 26 33 00 10 aa"))
                assertThat(link.writes[1]).isEqualTo(hex("a5 04 26 44 66 aa"))
                assertThat(link.writes[2]).isEqualTo(hex("a5 05 26 17 01 35 aa"))

                // Synthetic data, with a matching checksum for each product ID.
                val weight = if (productId == 0x00) hex("5a 0a 00 10 02 00 00 00 1f 40 47 aa")
                    else hex("5a 0a 26 10 02 00 00 00 1f 40 61 aa")
                val impedance = if (productId == 0x00) hex("5a 0b 00 11 00 00 00 00 00 01 f4 ef aa")
                    else hex("5a 0b 26 11 00 00 00 00 00 01 f4 c9 aa")
                handler.handleNotification(notify, weight)
                assertThat(link.saved).isEmpty()
                handler.handleNotification(notify, impedance)
                handler.handleNotification(notify, impedance) // no duplicate publication
                assertThat(link.writes).hasSize(5)
                assertThat(link.writes[3]).isEqualTo(
                    if (productId == 0x00) hex("a5 05 00 10 02 17 aa") else hex("a5 05 26 10 02 31 aa")
                )
                assertThat(link.writes[4]).isEqualTo(
                    if (productId == 0x00) hex("a5 05 00 11 00 14 aa") else hex("a5 05 26 11 00 32 aa")
                )
                assertThat(link.saved).hasSize(1)
                assertThat(link.saved.single()[MeasurementType.WEIGHT]!!.value).isEqualTo(80f)
                assertThat(link.saved.single()[MeasurementType.IMPEDANCE]!!.value).isEqualTo(500f)
                assertThat(link.disconnected).isTrue()
            } finally {
                scope.cancel()
            }
        }
    }

    private class TestLink : ScaleDeviceHandler.Transport, ScaleDeviceHandler.Callbacks, ScaleDeviceHandler.DataProvider {
        private val user = ScaleUser(
            id = 1,
            bodyHeight = 180f,
            birthday = Calendar.getInstance().apply { add(Calendar.YEAR, -30) }.time,
        )
        val writes = mutableListOf<ByteArray>()
        val saved = mutableListOf<ScaleMeasurement>()
        var disconnected = false
        override fun setNotifyOn(service: UUID, characteristic: UUID) = Unit
        override fun write(service: UUID, characteristic: UUID, payload: ByteArray, withResponse: Boolean) {
            writes += payload.copyOf()
        }
        override fun read(service: UUID, characteristic: UUID) = Unit
        override fun disconnect() { disconnected = true }
        override fun hasCharacteristic(service: UUID, characteristic: UUID) = true
        override fun onPublish(measurement: ScaleMeasurement) { saved += measurement.snapshot() }
        override fun onError(resId: Int, t: Throwable?, vararg args: Any) { throw AssertionError(t) }
        override fun resolveString(resId: Int, vararg args: Any) = resId.toString()
        override fun currentUser() = user
        override fun usersForDevice() = listOf(user)
        override fun lastMeasurementFor(userId: Int): ScaleMeasurement? = null
    }

}
