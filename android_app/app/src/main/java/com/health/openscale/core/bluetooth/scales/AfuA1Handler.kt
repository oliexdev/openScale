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

import com.health.openscale.R
import com.health.openscale.core.bluetooth.data.ScaleMeasurement
import com.health.openscale.core.bluetooth.data.ScaleUser
import com.health.openscale.core.data.GenderType
import com.health.openscale.core.data.Kg
import com.health.openscale.core.data.MeasurementType
import com.health.openscale.core.data.Ohm
import com.health.openscale.core.service.ScannedDeviceInfo
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Date
import java.util.TimeZone
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds

/**
 * Wire protocol of the AFU-WL-TZ-A1 body fat scale (FFB0 / FFB1 / FFB2).
 *
 * Reverse-engineered from the community clients WeighTrace and
 * smart-body-scale-android-miuix; not a vendor specification. Only fields that were
 * actually observed in those captures are decoded here:
 *
 * - Weight frames come in two shapes: a legacy `D5 ...` packet and a 20-byte
 *   `AC ... D5 <checksum>` packet. Both encode kg with 1/1000 resolution.
 * - Impedance frames (`D6`) carry one or more 16-bit big-endian ADC values. The
 *   physical meaning of the individual channels is not documented by the vendor,
 *   so [Frame.Impedance.primaryOhm] is simply the first channel in the human-scale
 *   range 100..1500 Ohm; the remaining channels are kept for logging only.
 * - No body-fat/water/muscle values are computed here. The scale does not send
 *   them in these frames, and the ADC-to-Ohm assumption still needs validation
 *   against real hardware before any derived body-composition value is published.
 *
 * This object deliberately has no Android dependencies so it can be unit-tested on
 * the JVM.
 */
internal object AfuA1Lib {

    private const val HEADER = 0xAC
    private const val OPCODE_WEIGHT = 0xD5
    private const val OPCODE_IMPEDANCE = 0xD6
    private const val OPCODE_HISTORY = 0xD8
    private const val OPCODE_SETTINGS = 0xDF

    private const val WRAPPED_FRAME_SIZE = 20
    private const val WRAPPED_OPCODE_INDEX = 18
    private const val MIN_ADC_OHM = 100
    private const val MAX_ADC_OHM = 1500

    /** The only quantities this protocol is known to report. */
    sealed class Frame {
        data class Weight(
            val weightKg: Float,
            /** 0x02..0x05 on the wrapped frame, bit 31 on the legacy frame. */
            val stable: Boolean,
            val wrapped: Boolean,
        ) : Frame()

        data class Impedance(
            /** All ADC channels as sent by the scale, in transmission order. */
            val adcs: List<Int>,
            /** Weight embedded in a D6 frame, when present. */
            val weightKg: Float?,
            /** First channel in 100..1500 Ohm, or null when none is plausible. */
            val primaryOhm: Float?,
        ) : Frame()

        data object History : Frame()
        data object Settings : Frame()
    }

    /**
     * Builds the 20-byte `AC 27 ... D0 <checksum>` profile command. The reference
     * clients send this once after subscribing to FFB2; without it the scale only
     * reports weight and never emits the D6 impedance frame.
     *
     * @param utcOffsetQuarterHours UTC offset in 15-minute units (e.g. 32 for UTC+08:00).
     * @param sex 1 = male, 2 = female (AFU convention, *not* the B1 handler's 1/0).
     */
    fun buildProfileCommand(
        epochSeconds: Long,
        utcOffsetQuarterHours: Int,
        heightCm: Int,
        ageYears: Int,
        sex: Int,
    ): ByteArray {
        val ts = epochSeconds.coerceIn(0L, 0xFFFF_FFFFL).toInt()
        val frame = byteArrayOf(
            HEADER.toByte(), 0x27,
            (ts ushr 24).toByte(), (ts ushr 16).toByte(), (ts ushr 8).toByte(), ts.toByte(),
            utcOffsetQuarterHours.toByte(),
            0x00, 0x01,
            heightCm.coerceIn(0, 255).toByte(),
            0x00, 0x00,
            ageYears.coerceIn(0, 255).toByte(),
            sex.coerceIn(1, 2).toByte(),
            0x00, 0x00, 0x03, 0x00,
            0xD0.toByte(),
        )
        // 19-byte body (indices 0..18) plus one checksum byte.
        require(frame.size == WRAPPED_FRAME_SIZE - 1)
        return frame + checksum(frame)
    }

    /** Low byte of the sum of bytes 2..18, as used by both AFU clients. */
    private fun checksum(frame: ByteArray): Byte {
        var sum = 0
        for (i in 2 until WRAPPED_OPCODE_INDEX + 1) {
            sum += u8(frame[i])
        }
        return (sum and 0xFF).toByte()
    }

    fun parse(data: ByteArray): Frame? {
        if (data.isEmpty()) return null
        return when (u8(data[0])) {
            HEADER -> parseWrapped(data)
            OPCODE_WEIGHT -> parseLegacyWeight(data)
            OPCODE_IMPEDANCE -> parseLegacyImpedance(data)
            OPCODE_HISTORY -> Frame.History
            OPCODE_SETTINGS -> Frame.Settings
            else -> null
        }
    }

    private fun parseWrapped(data: ByteArray): Frame? {
        // The scale also emits short live-weight notifications (7..8 bytes)
        // that have no opcode byte at index 18. Recognise them by the biased
        // weight high byte, exactly like the community clients do.
        if (data.size < 7) return null
        if (data.size < WRAPPED_FRAME_SIZE) {
            return if (u8(data[3]) in 0x68..0x6E) parseWrappedWeight(data) else null
        }
        return when (u8(data[WRAPPED_OPCODE_INDEX])) {
            OPCODE_WEIGHT -> parseWrappedWeight(data)
            OPCODE_IMPEDANCE -> parseWrappedImpedance(data)
            OPCODE_HISTORY -> Frame.History
            OPCODE_SETTINGS -> Frame.Settings
            else -> null
        }
    }

    /** `AC 27 02 69 40 82 02 ... D5 ..` -> 82.05 kg, stable. */
    private fun parseWrappedWeight(data: ByteArray): Frame.Weight? {
        if (data.size < 7) return null
        val high = u8(data[3])
        // AFU's high byte is biased by 0x68; this also keeps unrelated 0xAC frames out.
        if (high !in 0x68..0x6E) return null
        val raw = ((high - 0x68) shl 16) or (u8(data[4]) shl 8) or u8(data[5])
        val weightKg = raw / 1000.0f
        // 0 kg is meaningful: it is the frame the scale sends after step-off.
        if (weightKg > 350f) return null

        val status = u8(data[6])
        if (status > 0x05) return null
        return Frame.Weight(weightKg, stable = status in 0x02..0x05, wrapped = true)
    }

    /** Legacy frame: `D5 <32-bit little-endian payload>`; bit 31 = stable. */
    private fun parseLegacyWeight(data: ByteArray): Frame.Weight? {
        if (data.size < 5) return null
        val payload = u8(data[1]) or (u8(data[2]) shl 8) or
            (u8(data[3]) shl 16) or (u8(data[4]) shl 24)
        val weightKg = (payload and 0x0003_FFFF) / 1000.0f
        if (weightKg > 350f) return null
        return Frame.Weight(
            weightKg,
            stable = (payload and Int.MIN_VALUE) != 0,
            wrapped = false,
        )
    }

    /**
     * `AC 29 02 00 01 C3 01 9A ... D6 ..`: two channels, 451 and 410 Ohm,
     * with 88.80 kg encoded in bytes 9..12 (low 18 bits / 1000).
     */
    private fun parseWrappedImpedance(data: ByteArray): Frame.Impedance? {
        val count = u8(data[2])
        if (count <= 0 || 4 + count * 2 > data.size) return null
        val adcs = (0 until count).map { i ->
            (u8(data[4 + i * 2]) shl 8) or u8(data[5 + i * 2])
        }

        val weightKg = if (data.size >= 13) {
            val encoded = (u8(data[9]) shl 24) or (u8(data[10]) shl 16) or
                (u8(data[11]) shl 8) or u8(data[12])
            val kg = (encoded and 0x0003_FFFF) / 1000.0f
            if (kg in 1f..350f) kg else null
        } else {
            null
        }
        return Frame.Impedance(adcs, weightKg, primaryOhm(adcs))
    }

    /** Legacy frame: `D6 <16-bit big-endian ADC>`. */
    private fun parseLegacyImpedance(data: ByteArray): Frame.Impedance? {
        if (data.size < 3) return null
        val adc = (u8(data[1]) shl 8) or u8(data[2])
        return Frame.Impedance(listOf(adc), null, primaryOhm(listOf(adc)))
    }

    private fun primaryOhm(adcs: List<Int>): Float? =
        adcs.firstOrNull { it in MIN_ADC_OHM..MAX_ADC_OHM }?.toFloat()

    private fun u8(byte: Byte): Int = byte.toInt() and 0xFF
}

/**
 * Driver for the AFU-WL-TZ-A1 (Ant Afu A1) body fat scale.
 *
 * The scale streams weight on FFB2 after a profile command has been written to
 * FFB1, then sends a D6 impedance frame a few seconds after the weight locks.
 * Both are combined into one measurement. If the user steps off before the D6
 * frame arrives, the stable weight is published on its own.
 *
 * Only weight and the raw impedance are published. Body composition is deliberately
 * withheld until the ADC-to-Ohm assumption is confirmed with a real-device log and
 * a side-by-side comparison against the AFU app; until then no derived (and possibly
 * wrong) composition value is stored permanently. After publishing, the link is
 * released like the other GATT handlers do.
 */
class AfuA1Handler : ScaleDeviceHandler() {

    companion object {
        val SERVICE_UUID: UUID = uuid16Compat(0xFFB0)
        val WRITE_CHARACTERISTIC: UUID = uuid16Compat(0xFFB1)
        val NOTIFY_CHARACTERISTIC: UUID = uuid16Compat(0xFFB2)

        /** Give the scale this long to emit D6 after the weight locks. */
        private const val IMPEDANCE_WAIT_MS = 12_000L
        /** A reading at/below this value means the user stepped off. */
        private const val STEP_OFF_KG = 1.0f
        /** Repeated stable frames within this tolerance are the same weigh-in. */
        private const val STABLE_REPEAT_TOLERANCE_KG = 0.1f

        private val CAPABILITIES = setOf(
            DeviceCapability.LIVE_WEIGHT_STREAM,
            DeviceCapability.TIME_SYNC, // the D0 profile command carries the clock
        )

        private val SUPPORT = DeviceSupport(
            id = "afu.wl-tz-a1",
            displayName = "AFU-WL-TZ-A1",
            capabilities = CAPABILITIES,
            implemented = setOf(
                DeviceCapability.LIVE_WEIGHT_STREAM,
                DeviceCapability.TIME_SYNC,
            ),
            // The scale responds quickly; avoid the default 650 ms post-scan delay.
            tuningProfile = TuningProfile.Aggressive,
            linkMode = LinkMode.CONNECT_GATT,
        )

        private fun uuid16Compat(short: Int): UUID =
            UUID.fromString(String.format("0000%04x-0000-1000-8000-00805f9b34fb", short))
    }

    override val models = listOf(SUPPORT)

    // State is written from the GATT callback and read from the timeout coroutine.
    @Volatile
    private var stableWeightKg: Float? = null

    @Volatile
    private var pendingImpedanceOhm: Float? = null

    @Volatile
    private var published = false

    private var fallbackJob: Job? = null

    /**
     * Only the TZ-A1 variant is verified. Accept its exact name prefix outright,
     * and accept shorter `AFU-WL` names only when the subtype-7 service data or
     * the FFB0 service is actually advertised. An ad that merely lists *other*
     * service UUIDs must not reject the device: scan packets vary and rejecting
     * them made discovery noticeably slower in the field.
     */
    override fun supportFor(device: ScannedDeviceInfo): DeviceSupport? {
        val name = device.name.trim().uppercase()
        if (name.startsWith("AFU-WL-TZ-A1")) return SUPPORT
        if (!name.startsWith("AFU-WL")) return null
        if (uuid16Compat(0x27AC) in device.serviceData) return SUPPORT
        if (SERVICE_UUID in device.serviceUuids) return SUPPORT
        return null
    }

    override fun onConnected(user: ScaleUser) {
        resetSession()

        setNotifyOn(SERVICE_UUID, NOTIFY_CHARACTERISTIC)

        val now = System.currentTimeMillis()
        writeTo(
            SERVICE_UUID,
            WRITE_CHARACTERISTIC,
            AfuA1Lib.buildProfileCommand(
                epochSeconds = now / 1000L,
                utcOffsetQuarterHours = TimeZone.getDefault().getOffset(now) / 900_000,
                heightCm = if (user.bodyHeight > 0f) user.bodyHeight.roundToInt() else 170,
                ageYears = user.age.coerceIn(0, 255),
                sex = if (user.gender == GenderType.MALE) 1 else 2,
            ),
            withResponse = false,
        )
        userInfo(R.string.bt_info_step_on_scale)
    }

    override fun onDisconnected() {
        fallbackJob?.cancel()
        fallbackJob = null
    }

    override fun onNotification(characteristic: UUID, data: ByteArray, user: ScaleUser) {
        if (characteristic != NOTIFY_CHARACTERISTIC) {
            logD("ignoring notification on $characteristic ${data.toHexPreview(16)}")
            return
        }
        val frame = AfuA1Lib.parse(data)
        if (frame == null) {
            logD("not an AFU A1 frame ${data.toHexPreview(24)}")
            return
        }
        when (frame) {
            is AfuA1Lib.Frame.Weight -> onWeight(frame, user)
            is AfuA1Lib.Frame.Impedance -> onImpedance(frame, user)
            is AfuA1Lib.Frame.History -> logD("RX 0xD8 history frame ignored")
            is AfuA1Lib.Frame.Settings -> logD("RX 0xDF settings frame ignored")
        }
    }

    private fun onWeight(weight: AfuA1Lib.Frame.Weight, user: ScaleUser) {
        if (weight.weightKg <= STEP_OFF_KG) {
            if (stableWeightKg != null && !published) {
                logI("step-off before D6 — publishing stable weight only")
                publishNow(user)
            }
            return
        }

        if (!weight.stable) return

        val previous = stableWeightKg
        if (previous != null && abs(previous - weight.weightKg) < STABLE_REPEAT_TOLERANCE_KG) return

        stableWeightKg = weight.weightKg
        fallbackJob?.cancel()
        fallbackJob = scope.launch {
            delay(IMPEDANCE_WAIT_MS.milliseconds)
            if (!published) {
                logW("no D6 within ${IMPEDANCE_WAIT_MS}ms — publishing weight only")
                publishNow(currentAppUser())
            }
        }
        logI("RX weight ${weight.weightKg}kg stable=${weight.stable} wrapped=${weight.wrapped}")

        if (pendingImpedanceOhm != null) publishNow(user)
    }

    private fun onImpedance(frame: AfuA1Lib.Frame.Impedance, user: ScaleUser) {
        val ohm = frame.primaryOhm
        if (ohm == null) {
            logW("D6 carried no ADC in 100..1500 Ohm: ${frame.adcs}")
            return
        }
        pendingImpedanceOhm = ohm
        logI(
            "RX D6 ADCs=${frame.adcs} primary=${ohm}Ohm " +
                (frame.weightKg?.let { "frameWeight=${it}kg" } ?: "")
        )
        if (stableWeightKg != null && !published) publishNow(user)
    }

    private fun publishNow(user: ScaleUser) {
        if (published) return
        val weight = stableWeightKg ?: return
        published = true
        fallbackJob?.cancel()

        val measurement = ScaleMeasurement().apply {
            userId = user.id
            dateTime = Date()
            this[MeasurementType.WEIGHT] = Kg(weight)
            val ohm = pendingImpedanceOhm
            if (ohm != null && ohm > 0f) {
                // Raw impedance only. Derived body composition is withheld until the
                // ADC-to-Ohm assumption is validated against the AFU app on real hardware.
                this[MeasurementType.IMPEDANCE] = Ohm(ohm)
            }
        }
        logI(
            "publishing measurement: ${weight}kg" +
                (pendingImpedanceOhm?.let { ", impedance=${it}Ohm" } ?: "")
        )
        publish(measurement)
        requestDisconnect()
    }

    private fun resetSession() {
        fallbackJob?.cancel()
        fallbackJob = null
        stableWeightKg = null
        pendingImpedanceOhm = null
        published = false
    }
}
