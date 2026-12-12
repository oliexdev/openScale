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
import com.health.openscale.core.bluetooth.ScaleCatalog.hex
import com.health.openscale.core.bluetooth.data.ScaleMeasurement
import com.health.openscale.core.bluetooth.data.ScaleUser
import com.health.openscale.core.data.GenderType
import com.health.openscale.core.data.MeasurementType
import com.health.openscale.core.service.ScannedDeviceInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Test
import java.util.Calendar
import java.util.UUID

/**
 * Protocol and session-level tests for [AfuA1Handler] / [AfuA1Lib] without a real
 * Bluetooth stack. The D6 payload is a real capture published in the WeighTrace
 * protocol notes; the other frames are synthesised with the documented byte layout.
 */
class AfuA1HandlerTest {

    private val user = ScaleUser(
        id = 7,
        birthday = Calendar.getInstance().apply { add(Calendar.YEAR, -30) }.time,
        bodyHeight = 170f,
        gender = GenderType.MALE,
    )

    private val stableWeight = hex("AC 27 02 69 40 82 02 00 00 00 00 00 00 00 00 00 00 00 D5 00")
    private val impedance = hex("AC 29 02 00 01 C3 01 9A 01 80 69 5A E0 00 00 00 00 29 D6 04")
    private val steppedOff = hex("AC 27 02 68 00 00 00 00 00 00 00 00 00 00 00 00 00 00 D5 00")

    // ---- Protocol codec ([AfuA1Lib]) -------------------------------------------------------

    @Test
    fun buildProfileCommand_matchesReferenceLayout() {
        // AC 27 <unix seconds BE> <UTC offset / 900> 00 01 <height> 00 00
        //    <age> <sex> 00 00 03 00 D0 <sum of bytes 2..18>
        val command = AfuA1Lib.buildProfileCommand(
            epochSeconds = 1_700_000_000L,
            utcOffsetQuarterHours = 32, // UTC+08:00
            heightCm = 170,
            ageYears = 30,
            sex = 1,
        )
        assertThat(command).isEqualTo(
            hex("AC 27 65 53 F1 00 20 00 01 AA 00 00 1E 01 00 00 03 00 D0 66")
        )
    }

    @Test
    fun buildProfileCommand_femaleUsesSexTwoAndFixesChecksum() {
        val command = AfuA1Lib.buildProfileCommand(1_700_000_000L, 32, 170, 30, 2)
        assertThat(command[13]).isEqualTo(0x02.toByte())
        assertThat(command[19]).isEqualTo(command.drop(2).take(17).sum().toByte())
    }

    @Test
    fun parseWrappedWeight_decodesBiasedHighByteAndStableFlag() {
        // 0x69 - 0x68 = 1 -> (1 * 65536 + 0x4082) / 1000 = 82.05 kg, status 0x02.
        val frame = AfuA1Lib.parse(
            hex("AC 27 02 69 40 82 02 00 00 00 00 00 00 00 00 00 00 00 D5 00")
        )
        assertThat(frame).isInstanceOf(AfuA1Lib.Frame.Weight::class.java)
        val weight = frame as AfuA1Lib.Frame.Weight
        assertThat(weight.weightKg).isEqualTo(82.05f)
        assertThat(weight.stable).isTrue()
        assertThat(weight.wrapped).isTrue()
    }

    @Test
    fun parseWrappedWeight_acceptsShortLiveFrameWithoutOpcode() {
        // Live frames may be only 7 bytes long and carry no opcode at index 18.
        val frame = AfuA1Lib.parse(hex("AC 27 02 69 40 82 02"))
        assertThat(frame).isInstanceOf(AfuA1Lib.Frame.Weight::class.java)
        val weight = frame as AfuA1Lib.Frame.Weight
        assertThat(weight.weightKg).isEqualTo(82.05f)
        assertThat(weight.stable).isTrue()
    }

    @Test
    fun parseWrappedWeight_keepsZeroForStepOff() {
        val frame = AfuA1Lib.parse(
            hex("AC 27 02 68 00 00 00 00 00 00 00 00 00 00 00 00 00 00 D5 00")
        )
        assertThat(frame).isInstanceOf(AfuA1Lib.Frame.Weight::class.java)
        assertThat((frame as AfuA1Lib.Frame.Weight).weightKg).isEqualTo(0f)
    }

    @Test
    fun parseLegacyWeight_decodesLittleEndianPayloadAndStableBit() {
        // 0x80014082 -> low 18 bits 82050 -> 82.05 kg, bit 31 = stable.
        val frame = AfuA1Lib.parse(hex("D5 82 40 01 80"))
        assertThat(frame).isInstanceOf(AfuA1Lib.Frame.Weight::class.java)
        val weight = frame as AfuA1Lib.Frame.Weight
        assertThat(weight.weightKg).isEqualTo(82.05f)
        assertThat(weight.stable).isTrue()
        assertThat(weight.wrapped).isFalse()
    }

    @Test
    fun parseWrappedImpedance_decodesKnownCapture() {
        // AC 29 02 00 01 C3 01 9A 01 80 69 5A E0 00 00 00 00 29 D6 04
        // -> ADC1 451 Ohm, ADC2 410 Ohm, weight 0x15AE0 / 1000 = 88.80 kg.
        val frame = AfuA1Lib.parse(
            hex("AC 29 02 00 01 C3 01 9A 01 80 69 5A E0 00 00 00 00 29 D6 04")
        )
        assertThat(frame).isInstanceOf(AfuA1Lib.Frame.Impedance::class.java)
        val impedanceFrame = frame as AfuA1Lib.Frame.Impedance
        assertThat(impedanceFrame.adcs).containsExactly(451, 410).inOrder()
        assertThat(impedanceFrame.weightKg).isEqualTo(88.8f)
        assertThat(impedanceFrame.primaryOhm).isEqualTo(451f)
    }

    @Test
    fun parseLegacyImpedance_decodesBigEndianAdc() {
        val frame = AfuA1Lib.parse(hex("D6 01 C3"))
        assertThat(frame).isInstanceOf(AfuA1Lib.Frame.Impedance::class.java)
        val impedanceFrame = frame as AfuA1Lib.Frame.Impedance
        assertThat(impedanceFrame.adcs).containsExactly(451)
        assertThat(impedanceFrame.primaryOhm).isEqualTo(451f)
    }

    @Test
    fun parse_rejectsNonAfuFrames() {
        assertThat(AfuA1Lib.parse(byteArrayOf())).isNull()
        assertThat(AfuA1Lib.parse(hex("AC 29 02 00 01 C3"))).isNull() // too short
        assertThat(AfuA1Lib.parse(hex("AC 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 77 00"))).isNull()
        // 0xAC frame with a weight high byte outside the AFU bias range is not ours.
        assertThat(
            AfuA1Lib.parse(hex("AC 27 02 10 40 82 02 00 00 00 00 00 00 00 00 00 00 D5 00"))
        ).isNull()
    }

    @Test
    fun parse_recognisesHistoryAndSettingsOpcodes() {
        assertThat(AfuA1Lib.parse(hex("D8 01 02"))).isEqualTo(AfuA1Lib.Frame.History)
        assertThat(AfuA1Lib.parse(hex("DF 01 02"))).isEqualTo(AfuA1Lib.Frame.Settings)
    }

    // ---- Session behaviour ([AfuA1Handler]) ------------------------------------------------

    @Test
    fun supportFor_acceptsExactNameEvenWithUnrelatedServiceUuids() {
        val handler = AfuA1Handler()
        val unrelated = UUID.fromString("0000180f-0000-1000-8000-00805f9b34fb")
        val device = ScannedDeviceInfo(
            name = "AFU-WL-TZ-A1",
            address = "AA:BB:CC:DD:EE:FF",
            rssi = -50,
            serviceUuids = listOf(unrelated),
            manufacturerData = null,
        )
        assertThat(handler.supportFor(device)).isNotNull()
    }

    @Test
    fun supportFor_acceptsShortNameWithSubtypeServiceData() {
        val handler = AfuA1Handler()
        val subtype = UUID.fromString("000027ac-0000-1000-8000-00805f9b34fb")
        val device = ScannedDeviceInfo(
            name = "AFU-WL",
            address = "AA:BB:CC:DD:EE:FF",
            rssi = -50,
            serviceUuids = emptyList(),
            manufacturerData = null,
            serviceData = mapOf(subtype to byteArrayOf(0x01)),
        )
        assertThat(handler.supportFor(device)).isNotNull()
    }

    @Test
    fun onConnected_subscribesAndSendsProfileCommand() {
        val setup = attached()

        assertThat(setup.transport.notifications).containsExactly(
            AfuA1Handler.SERVICE_UUID to AfuA1Handler.NOTIFY_CHARACTERISTIC
        )
        val write = setup.transport.writes.single()
        assertThat(write.service).isEqualTo(AfuA1Handler.SERVICE_UUID)
        assertThat(write.characteristic).isEqualTo(AfuA1Handler.WRITE_CHARACTERISTIC)
        assertThat(write.payload).hasLength(20)
        assertThat(write.payload[0]).isEqualTo(0xAC.toByte())
        assertThat(write.payload[18]).isEqualTo(0xD0.toByte())
        assertThat(write.withResponse).isFalse()
    }

    @Test
    fun stableWeightPlusD6_publishesWeightAndImpedanceOnly_thenDisconnects() {
        val setup = attached()

        setup.handler.handleNotification(AfuA1Handler.NOTIFY_CHARACTERISTIC, stableWeight)
        assertThat(setup.callbacks.published).isEmpty() // wait for D6

        setup.handler.handleNotification(AfuA1Handler.NOTIFY_CHARACTERISTIC, impedance)
        assertThat(setup.callbacks.published).hasSize(1)
        val measurement = setup.callbacks.published.single()
        assertThat(measurement.userId).isEqualTo(user.id)
        assertThat(measurement[MeasurementType.WEIGHT]!!.value).isWithin(0.001f).of(82.05f)
        assertThat(measurement[MeasurementType.IMPEDANCE]!!.value).isEqualTo(451f)
        // No derived composition until the ADC-to-Ohm assumption is validated.
        assertThat(MeasurementType.BODY_FAT in measurement).isFalse()
        assertThat(MeasurementType.WATER in measurement).isFalse()
        assertThat(MeasurementType.MUSCLE in measurement).isFalse()
        assertThat(MeasurementType.BONE in measurement).isFalse()
        assertThat(MeasurementType.LBM in measurement).isFalse()
        // The link is released right after publishing, like the other GATT handlers.
        assertThat(setup.transport.disconnects).isEqualTo(1)
    }

    @Test
    fun stepOffBeforeD6_publishesWeightOnly() {
        val setup = attached()

        setup.handler.handleNotification(AfuA1Handler.NOTIFY_CHARACTERISTIC, stableWeight)
        setup.handler.handleNotification(AfuA1Handler.NOTIFY_CHARACTERISTIC, steppedOff)

        val measurement = setup.callbacks.published.single()
        assertThat(measurement[MeasurementType.WEIGHT]!!.value).isWithin(0.001f).of(82.05f)
        assertThat(MeasurementType.IMPEDANCE in measurement).isFalse()
        assertThat(MeasurementType.BODY_FAT in measurement).isFalse()
        assertThat(setup.transport.disconnects).isEqualTo(1)
    }

    @Test
    fun repeatedStableFrames_doNotPublishTwice() {
        val setup = attached()

        repeat(4) {
            setup.handler.handleNotification(AfuA1Handler.NOTIFY_CHARACTERISTIC, stableWeight)
        }
        setup.handler.handleNotification(AfuA1Handler.NOTIFY_CHARACTERISTIC, impedance)

        assertThat(setup.callbacks.published).hasSize(1)
        assertThat(setup.transport.disconnects).isEqualTo(1)
    }

    @Test
    fun notificationsOnOtherCharacteristics_areIgnored() {
        val setup = attached()

        setup.handler.handleNotification(AfuA1Handler.WRITE_CHARACTERISTIC, stableWeight)

        assertThat(setup.callbacks.published).isEmpty()
        assertThat(setup.transport.disconnects).isEqualTo(0)
    }

    private fun attached(): Setup {
        val handler = AfuA1Handler()
        val transport = RecordingTransport()
        val callbacks = CapturingCallbacks()
        handler.attach(
            transport,
            callbacks,
            InMemorySettings(),
            FixedDataProvider(user),
            CoroutineScope(Dispatchers.Unconfined),
        )
        handler.handleConnected(user)
        return Setup(handler, transport, callbacks)
    }

    private data class Setup(
        val handler: AfuA1Handler,
        val transport: RecordingTransport,
        val callbacks: CapturingCallbacks,
    )

    private data class Write(
        val service: UUID,
        val characteristic: UUID,
        val payload: ByteArray,
        val withResponse: Boolean,
    )

    private class RecordingTransport : ScaleDeviceHandler.Transport {
        val notifications = mutableListOf<Pair<UUID, UUID>>()
        val writes = mutableListOf<Write>()
        var disconnects = 0

        override fun setNotifyOn(service: UUID, characteristic: UUID) {
            notifications += service to characteristic
        }

        override fun write(service: UUID, characteristic: UUID, payload: ByteArray, withResponse: Boolean) {
            writes += Write(service, characteristic, payload, withResponse)
        }

        override fun read(service: UUID, characteristic: UUID) = Unit
        override fun disconnect() {
            disconnects++
        }
        override fun hasCharacteristic(service: UUID, characteristic: UUID) = false
    }

    private class CapturingCallbacks : ScaleDeviceHandler.Callbacks {
        val published = mutableListOf<ScaleMeasurement>()

        override fun onPublish(measurement: ScaleMeasurement) {
            published += measurement.snapshot()
        }

        override fun resolveString(resId: Int, vararg args: Any) = "res:$resId"
    }

    private class InMemorySettings : ScaleDeviceHandler.DriverSettings {
        override fun getInt(key: String, default: Int) = default
        override fun putInt(key: String, value: Int) = Unit
        override fun getString(key: String, default: String?) = default
        override fun putString(key: String, value: String) = Unit
        override fun remove(key: String) = Unit
    }

    private class FixedDataProvider(private val user: ScaleUser) : ScaleDeviceHandler.DataProvider {
        override fun currentUser(): ScaleUser = user
        override fun usersForDevice(): List<ScaleUser> = listOf(user)
        override fun lastMeasurementFor(userId: Int): ScaleMeasurement? = null
    }
}
