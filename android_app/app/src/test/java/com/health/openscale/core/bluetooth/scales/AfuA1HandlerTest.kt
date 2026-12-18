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
import com.health.openscale.core.bluetooth.ScaleCatalog.uuid16
import com.health.openscale.core.bluetooth.data.ScaleMeasurement
import com.health.openscale.core.bluetooth.data.ScaleUser
import com.health.openscale.core.data.GenderType
import com.health.openscale.core.data.Kg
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

    // Matches the real 21:53 weigh-in used for the body-composition cross-check:
    // male, 29 years old, 168 cm.
    private val user = ScaleUser(
        id = 7,
        birthday = Calendar.getInstance().apply { add(Calendar.YEAR, -29) }.time,
        bodyHeight = 168f,
        gender = GenderType.MALE,
    )

    private val service = uuid16(0xFFB0)
    private val writeChar = uuid16(0xFFB1)
    private val notify = uuid16(0xFFB2)

    // Locked weight frame: byte 2 = 0x80 (bit 7 set) -> stable.
    private val stableWeight = hex("AC 29 80 69 16 84 02 00 05 40 00 64 00 00 00 00 00 29 D5 0C") // 71.30 kg
    // Swinging frame: byte 2 = 0x00, byte 6 still 0x02 -> NOT stable.
    private val swingingWeight = hex("AC 29 00 69 1D 8C 02 00 05 40 00 64 00 00 00 00 00 29 D5 1B") // 73.10 kg
    // Real D6 capture from the 21:53 weigh-in: ADCs 444/390 Ohm, frame weight 71.30 kg.
    private val impedance = hex("AC 29 02 00 01 BC 01 86 01 80 69 16 84 00 00 00 00 29 D6 09")
    // Real 0 kg step-off frame from the capture (byte 2 = 0x00, byte 6 = 0x02).
    private val steppedOff = hex("AC 29 00 68 00 00 02 00 05 40 00 64 00 00 00 00 00 29 D5 11")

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
        // 0x69 - 0x68 = 1 -> (1 * 65536 + 0x1684) / 1000 = 71.30 kg.
        // byte 2 = 0x80 -> bit 7 set -> locked/stable.
        val frame = AfuA1Lib.parse(stableWeight)
        assertThat(frame).isInstanceOf(AfuA1Lib.Frame.Weight::class.java)
        val weight = frame as AfuA1Lib.Frame.Weight
        assertThat(weight.weightKg).isEqualTo(71.30f)
        assertThat(weight.stable).isTrue()
        assertThat(weight.wrapped).isTrue()
    }

    @Test
    fun parseWrappedWeight_swingingFrameIsNotStableEvenWithByteSixAt02() {
        // The bug the maintainer found: byte 6 stays 0x02 on every frame, so it
        // cannot signal stability. Only byte 2 bit 7 can. A swinging 73.1 kg
        // frame (byte 2 = 0x00) must be reported as not stable.
        val frame = AfuA1Lib.parse(swingingWeight)
        assertThat(frame).isInstanceOf(AfuA1Lib.Frame.Weight::class.java)
        val weight = frame as AfuA1Lib.Frame.Weight
        assertThat(weight.weightKg).isEqualTo(73.10f)
        assertThat(weight.stable).isFalse()
    }

    @Test
    fun parseWrappedWeight_acceptsShortLiveFrameWithoutOpcode() {
        // Live frames may be only 7 bytes long and carry no opcode at index 18.
        // byte 2 = 0x80 -> locked.
        val frame = AfuA1Lib.parse(hex("AC 29 80 69 16 84 02"))
        assertThat(frame).isInstanceOf(AfuA1Lib.Frame.Weight::class.java)
        val weight = frame as AfuA1Lib.Frame.Weight
        assertThat(weight.weightKg).isEqualTo(71.30f)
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

    @Test
    fun bodyFatPercent_matchesAfAppForRealWeighIn() {
        // Male, 29, 168 cm, 71.3 kg, 444 Ohm -> ~22.4%, matching the official
        // AFU app's 21.8% (0.6 pp difference). This is why BODY_COMPOSITION is
        // published again.
        val bodyFat = com.health.openscale.core.bluetooth.libs.AfuB1Lib.bodyFatPercent(
            71.3, 168.0, 29, 1, 444.0,
        )
        assertThat(bodyFat).isNotNull()
        assertThat(bodyFat!!).isWithin(0.15f).of(22.4f)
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
            service to notify
        )
        val write = setup.transport.writes.single()
        assertThat(write.service).isEqualTo(service)
        assertThat(write.characteristic).isEqualTo(writeChar)
        assertThat(write.payload).hasLength(20)
        assertThat(write.payload[0]).isEqualTo(0xAC.toByte())
        assertThat(write.payload[18]).isEqualTo(0xD0.toByte())
        assertThat(write.withResponse).isFalse()
    }

    @Test
    fun stableWeightPlusD6_publishesWeightImpedanceAndBodyComposition_andKeepsLinkAlive() {
        val setup = attached()

        setup.handler.handleNotification(notify, stableWeight)
        assertThat(setup.callbacks.published).isEmpty() // wait for D6

        setup.handler.handleNotification(notify, impedance)
        assertThat(setup.callbacks.published).hasSize(1)
        val measurement = setup.callbacks.published.single()
        assertThat(measurement.userId).isEqualTo(user.id)
        assertThat(measurement[MeasurementType.WEIGHT]!!.value).isWithin(0.001f).of(71.30f)
        assertThat(measurement[MeasurementType.IMPEDANCE]!!.value).isEqualTo(444f)
        // Body composition derived from the real 71.3 kg / 444 Ohm / male / 29 /
        // 168 cm capture matches the official AFU app (~22.4% vs 21.8%).
        assertThat(measurement[MeasurementType.BODY_FAT]!!.value).isWithin(0.15f).of(22.4f)
        assertThat(MeasurementType.WATER in measurement).isTrue()
        assertThat(MeasurementType.MUSCLE in measurement).isTrue()
        assertThat(MeasurementType.BONE in measurement).isTrue()
        assertThat(MeasurementType.LBM in measurement).isTrue()
        assertThat(MeasurementType.PROTEIN in measurement).isTrue()
        assertThat(MeasurementType.VISCERAL_FAT in measurement).isTrue()
        // Link is kept alive so a second person can step on without a 90 s reconnect.
        assertThat(setup.transport.disconnects).isEqualTo(0)
    }

    @Test
    fun stepOffBeforeD6_publishesWeightOnly() {
        val setup = attached()

        setup.handler.handleNotification(notify, stableWeight)
        setup.handler.handleNotification(notify, steppedOff)

        val measurement = setup.callbacks.published.single()
        assertThat(measurement[MeasurementType.WEIGHT]!!.value).isWithin(0.001f).of(71.30f)
        assertThat(MeasurementType.IMPEDANCE in measurement).isFalse()
        assertThat(MeasurementType.BODY_FAT in measurement).isFalse()
        assertThat(setup.transport.disconnects).isEqualTo(0)
    }

    @Test
    fun swingingFramesBeforeLock_areIgnored_onlyLockedWeightIsSaved() {
        // Real 21:53:48.896–51.289 frames: byte 2 = 0x00 while the reading swings
        // (72.5, 73.1, 70.1, ... kg) with byte 6 constantly 0x02. None of these may
        // be treated as a stable weight. Only the byte-2 = 0x80 frame at 21:53:51.409
        // (71.3 kg) locks in, and the following D6 supplies 444 Ohm.
        val setup = attached()

        val swings = listOf(
            "AC 29 00 69 1B 34 02 00 05 40 00 64 00 00 00 00 00 29 D5 01", // 72.50
            "AC 29 00 69 1D 8C 02 00 05 40 00 64 00 00 00 00 00 29 D5 1B", // 73.10
            "AC 29 00 69 11 D4 02 00 05 40 00 64 00 00 00 00 00 29 D5 17", // 70.10
            "AC 29 00 69 14 C2 02 00 05 40 00 64 00 00 00 00 00 29 D5 08", // 70.85
        )
        swings.forEach {
            setup.handler.handleNotification(notify, hex(it))
        }
        // No stable reading seen yet -> nothing published, no fallback arming.
        assertThat(setup.callbacks.published).isEmpty()

        setup.handler.handleNotification(notify, stableWeight) // 71.30 locked
        setup.handler.handleNotification(notify, impedance)   // 444 Ohm

        assertThat(setup.callbacks.published).hasSize(1)
        val m = setup.callbacks.published.single()
        assertThat(m[MeasurementType.WEIGHT]!!.value).isWithin(0.001f).of(71.30f)
        assertThat(m[MeasurementType.IMPEDANCE]!!.value).isEqualTo(444f)
        assertThat(m[MeasurementType.BODY_FAT]!!.value).isWithin(0.15f).of(22.4f)
    }

    @Test
    fun repeatedStableFrames_doNotPublishTwice() {
        val setup = attached()

        repeat(4) {
            setup.handler.handleNotification(notify, stableWeight)
        }
        setup.handler.handleNotification(notify, impedance)
        // The scale repeats D6 after the publish; nothing may be stored twice.
        setup.handler.handleNotification(notify, impedance)
        setup.handler.handleNotification(notify, stableWeight)

        assertThat(setup.callbacks.published).hasSize(1)
        assertThat(setup.transport.disconnects).isEqualTo(0)
    }

    @Test
    fun notificationsOnOtherCharacteristics_areIgnored() {
        val setup = attached()

        setup.handler.handleNotification(writeChar, stableWeight)

        assertThat(setup.callbacks.published).isEmpty()
        assertThat(setup.transport.disconnects).isEqualTo(0)
    }

    @Test
    fun secondWeighInOnOneLink_publishesBoth_toMatchingUsers() {
        // The maintainer's objection to keep-alive: a second person stepping on
        // within the idle window gets the first user's profile. Our fix attributes
        // every weigh-in by body weight, so both are stored correctly on ONE link.
        val user2 = ScaleUser(
            id = 9,
            birthday = Calendar.getInstance().apply { add(Calendar.YEAR, -40) }.time,
            bodyHeight = 175f,
            gender = GenderType.FEMALE,
        )
        val handler = AfuA1Handler()
        val transport = RecordingTransport()
        val callbacks = CapturingCallbacks()
        handler.attach(
            transport,
            callbacks,
            InMemorySettings(),
            FixedDataProvider(
                user,
                users = listOf(user, user2),
                lastWeights = mapOf(user.id to 71.3f, user2.id to 78.0f),
            ),
            CoroutineScope(Dispatchers.Unconfined),
        )
        handler.handleConnected(user)

        // Weigh-in 1: 71.30 kg -> belongs to user (last 71.3).
        handler.clock = { 1_000L }
        handler.handleNotification(notify, stableWeight)
        handler.handleNotification(notify, impedance)
        // Weigh-in 2: 78.15 kg -> belongs to user2 (last 78.0), no reconnect.
        val secondWeight = hex("AC 29 80 69 31 46 02 00 05 40 00 64 00 00 00 00 00 29 D5 09")
        handler.clock = { 6_000L } // gap > NEW_WEIGH_GAP_MS triggers re-arm
        handler.handleNotification(notify, secondWeight)
        handler.handleNotification(notify, impedance)

        assertThat(callbacks.published).hasSize(2)
        assertThat(callbacks.published[0].userId).isEqualTo(user.id)
        assertThat(callbacks.published[1].userId).isEqualTo(user2.id)
        assertThat(callbacks.published[1][MeasurementType.WEIGHT]!!.value).isWithin(0.001f).of(78.15f)
        // One link throughout: no disconnect between the two weigh-ins.
        assertThat(transport.disconnects).isEqualTo(0)
    }

    @Test
    fun userForWeight_fallsBackToConnectedWhenNoHistoryClose() {
        val setup = attached() // provider returns null history -> no close match
        assertThat(setup.handler.userForWeight(71.3f, user)).isEqualTo(user)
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

    private class FixedDataProvider(
        private val user: ScaleUser,
        private val users: List<ScaleUser> = listOf(user),
        private val lastWeights: Map<Int, Float> = emptyMap(),
    ) : ScaleDeviceHandler.DataProvider {
        override fun currentUser(): ScaleUser = user
        override fun usersForDevice(): List<ScaleUser> = users
        override fun lastMeasurementFor(userId: Int): ScaleMeasurement? =
            lastWeights[userId]?.let { w ->
                ScaleMeasurement().apply {
                    this[MeasurementType.WEIGHT] = Kg(w)
                }
            }
    }
}
