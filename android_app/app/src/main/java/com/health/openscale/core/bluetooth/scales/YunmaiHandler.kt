/*
 * openScale
 * Copyright (C) 2025 olie.xdev <olie.xdeveloper@googlemail.com>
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
import com.health.openscale.core.data.MeasurementType
import com.health.openscale.core.bluetooth.data.ScaleMeasurement
import com.health.openscale.core.bluetooth.data.ScaleUser
import com.health.openscale.core.bluetooth.libs.YunmaiLib
import com.health.openscale.core.data.WeightUnit
import com.health.openscale.core.service.ScannedDeviceInfo
import com.health.openscale.core.utils.ConverterUtils
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import com.health.openscale.core.data.Kg
import com.health.openscale.core.data.Percent

/**
 * Yunmai (SE/Mini) – minimal, event-driven implementation.
 * The base class handles sequencing/IO; this class only knows packets & parsing.
 */
class YunmaiHandler : ScaleDeviceHandler() {

    companion object {
        // Known from reverse engineering:
        private val CAPABILITIES = setOf(
            DeviceCapability.BODY_COMPOSITION,
            DeviceCapability.TIME_SYNC,
            DeviceCapability.USER_SYNC,
            DeviceCapability.HISTORY_READ,
            DeviceCapability.UNIT_CONFIG
        )

        // TIME_SYNC / USER_SYNC / HISTORY_READ can be added as we implement them
        private val IMPLEMENTED = setOf(DeviceCapability.BODY_COMPOSITION)

        private val YUNMAI_MINI = DeviceSupport(
            id = "yunmai.mini",
            displayName = "Yunmai Mini",
            capabilities = CAPABILITIES,
            implemented = IMPLEMENTED,
            linkMode = LinkMode.CONNECT_GATT
        )

        private val YUNMAI_SE = DeviceSupport(
            id = "yunmai.se",
            displayName = "Yunmai SE",
            capabilities = CAPABILITIES,
            implemented = IMPLEMENTED,
            linkMode = LinkMode.CONNECT_GATT
        )
    }

    // Mini sends fat sometimes inline; SE usually needs calc
    private val isMini get() = model == YUNMAI_MINI

    // all write packet format must be;
    // 0D [packet_size] [packet_command] ... [xor]
    private enum class WritePacketCommand(val value: Int) {
        SET_USER(0x10),
        SET_TIME(0x11),
        GET_PROTOCOL_VERSION(0x13);
        //GET_TIME(0x17);

        fun toByte(): Byte = value.toByte()
    }

    // all response packet format must be;
    // 0D [protocol_version] [packet_size] [packet_type] ... [xor]
    private enum class ResponseType(val value: Int) {
        MEASURING(0x01),
        MEASURED(0x02);
        //PROTOCOL_VERSION(0x05),
        //CURRENT_USER(0x06),
        //DEVICE_TIME(0x17);

        fun toByte(): Byte = value.toByte()
    }

    private var lastMeasurement : ScaleMeasurement? = null

    override val models = listOf(YUNMAI_SE, YUNMAI_MINI)

    override fun supportFor(device: ScannedDeviceInfo): DeviceSupport? {
        val name = device.name
        return when {
            name.startsWith("YUNMAI-ISSE") -> YUNMAI_SE
            name.startsWith("YUNMAI-SIGNAL") || name.startsWith("YUNMAI-ISM") || name.startsWith("YUNMAI-ISC2P") || name == "YUNMAI-Scale-3" -> YUNMAI_MINI
            else -> null
        }
    }

    // GATT layout used by Yunmai SE/Mini
    private val SVC_MEAS: UUID = uuid16(0xFFE0)
    private val CHR_MEAS: UUID = uuid16(0xFFE4)
    private val SVC_CMD:  UUID = uuid16(0xFFE5)
    private val CHR_CMD:  UUID = uuid16(0xFFE9)

    override fun onConnected(user: ScaleUser) {
        // 1) Send user profile
        writeTo(SVC_CMD, CHR_CMD, buildUserPacket(user))

        // 2) Send current time (seconds since epoch, BE)
        writeTo(SVC_CMD, CHR_CMD, buildSetTimePacket())

        // 3) Enable notifications for measurement data
        setNotifyOn(SVC_MEAS, CHR_MEAS)

        // 4) Start measurement and ask user to step on scale
        writeTo(SVC_CMD, CHR_CMD, MAGIC_START)
        userInfo(R.string.bt_info_step_on_scale)
    }

    override fun onNotification(characteristic: UUID, data: ByteArray, user: ScaleUser) {
        if (characteristic != CHR_MEAS) return

        // Yunmai marks final frame with data[3] == 0x02
        if (data[3] != ResponseType.MEASURED.toByte()) {
            // live/unstable updates – ignore for now
            return
        }

        if (data.size < 18) {
            // logD("Unexpected short frame: ${data.size} bytes")
            return
        }

        val userId = ConverterUtils.fromUnsignedInt32Be(data, 9)
        if (userId != getUid16(user).toLong()) {
            // this case might need resend user data or simply reconnect to device
            logW("Target user changed")
            return
        }

        val measurement = parseFinal(user, data) ?: run {
            logW("Could not parse final Yunmai frame")
            return
        }

        if (lastMeasurement != null && isDuplicateMeasurement(measurement, lastMeasurement!!)) {
            logI("Duplicate measurement skipped: weight=${measurement[MeasurementType.WEIGHT]}kg, fat=${measurement[MeasurementType.BODY_FAT]}")
            return
        }

        publish(measurement) // base will take it from here
        lastMeasurement = measurement
        logI("Measurement published: weight=${measurement[MeasurementType.WEIGHT]} kg, fat=${measurement[MeasurementType.BODY_FAT]}")

        if (isMini && measurement[MeasurementType.BODY_FAT] == null) {
            userInfo(R.string.bt_info_weight_only_measured)
        }
    }

    // --- Packet builders ------------------------------------------------------

    private fun buildUserPacket(user: ScaleUser): ByteArray {
        // Yunmai expects: 0D 12 10 01 00 00  [uid_hi uid_lo] [height] [sex] [age] 55 5A 00 00 [unit] [activity] [xor]
        val uid16 = getUid16(user)
        val uidBe = ConverterUtils.toInt16Be(uid16)

        val sex: Byte = if (user.gender.isMale()) 0x01 else 0x02
        // Stones are sent as LB on the device; vendor app converts later.
        val unit: Byte = if (user.scaleUnit == WeightUnit.KG) 0x01 else 0x02
        val activity: Byte = YunmaiLib.toYunmaiActivityLevel(user.activityLevel).toByte()

        val payload = byteArrayOf(
            0x0D, 0x12, WritePacketCommand.SET_USER.toByte(), 0x01, 0x00, 0x00,
            uidBe[0], uidBe[1],
            user.bodyHeight.toInt().toByte(),
            sex,
            user.age.toByte(),
            0x55, 0x5A, 0x00, 0x00,
            unit, activity,
            0x00 // checksum placeholder
        )
        payload[payload.lastIndex] = xorChecksum(payload, start = 1, endExclusive = payload.lastIndex)
        return payload
    }

    private fun buildSetTimePacket(): ByteArray {
        // 0D 0D 11 [unix_time_be(4)] 00 00 00 00 00 [xor]
        val unixBe = ConverterUtils.toInt32Be(System.currentTimeMillis() / 1000L)
        val payload = byteArrayOf(
            0x0D, 0x0D, WritePacketCommand.SET_TIME.toByte(),
            unixBe[0], unixBe[1], unixBe[2], unixBe[3],
            0x00, 0x00, 0x00, 0x00, 0x00,
            0x00 // checksum placeholder
        )
        payload[payload.lastIndex] = xorChecksum(payload, start = 1, endExclusive = payload.lastIndex)
        return payload
    }

    private fun getUid16(user: ScaleUser): Int {
        // user id can conflict between multiple cellphones.
        // An app should generate randome value for this or a app should use random value during process.
        // if an app support fetching historical data from device, random value must be stored.
        return (user.id.takeIf { it > 0 } ?: 1) and 0xFFFF;
    }

    // --- Parser ---------------------------------------------------------------

    private fun parseFinal(user: ScaleUser, frame: ByteArray): ScaleMeasurement? {
        // Timestamp (BE u32) at offset 5; weight (BE u16)/100 at offset 13
        var tsMillis = ConverterUtils.fromUnsignedInt32Be(frame, 5) * 1000L
        val weightKg = ConverterUtils.fromUnsignedInt16Be(frame, 13) / 100.0f

        if (weightKg <= 0f || !weightKg.isFinite()) return null

        val earliestPlausibleTimestamp = 315532800000L // Corresponds to Jan 1, 1980 00:00:00 UTC

        if (tsMillis < earliestPlausibleTimestamp) {
            val invalidDateStr = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(tsMillis))
            logW("Implausible timestamp received from scale ($invalidDateStr), falling back to current system time.")
            tsMillis = System.currentTimeMillis()
        }

        val m = ScaleMeasurement().apply {
            dateTime = Date(tsMillis)
            this[MeasurementType.WEIGHT] = Kg(weightKg)
        }

        if (isMini) {
            // Mini: resistance at 15; sometimes fat included at 17
            val resistance = ConverterUtils.fromUnsignedInt16Be(frame, 15)

            // packet size depends of the device protocol version
            // - < 0x1e: expects 18 (only checked with 0x13);
            //     0D [protocol_version] 12 02 00 [unix_time_be(4)] [uid(4)] [weight(2)] [resistance(2)] [xor]
            // - 0x1e ~ 0x1f: expected 20 (ref: [conoro doc][1]);
            //     0D [protocol_version] 14 02 00 [unix_time_be(4)] [uid(4)] [weight(2)] [resistance(2)] [fat_percent(2)] [xor]
            // [1]: https://gist.github.com/conoro/f0c1d96c450a8f5cce70e2846c3686c4

            val protocolVer = frame[1].toInt() and 0xFF

            val sexInt = if (user.gender.isMale()) 1 else 0
            val yunmai = YunmaiLib(sexInt, user.bodyHeight, user.activityLevel)

            // Without a resistance the scale could not take a body composition reading (socks,
            // dry feet, not standing on all four electrodes). The fat field of 0x1E+ frames is then
            // usually 0 but has also been seen holding the previous weigh-in's value, and before
            // 0x1E a fat calculated from resistance 0 is made up. Publish the weight alone, the
            // way the vendor app keeps a "weight only" record.
            if (resistance == 0) {
                logI("No resistance in final frame (prot=$protocolVer): weight-only measurement")
                return m
            }

            val fatPct: Float = if (protocolVer >= 0x1E) {
                // Embedded fat percentage (BE u16)/100
                ConverterUtils.fromUnsignedInt16Be(frame, 17) / 100.0f
            } else {
                yunmai.getFat(user.age, weightKg, resistance)
            }

            if (fatPct > 0f && fatPct.isFinite()) {
                m[MeasurementType.BODY_FAT] = Percent(fatPct)
                m[MeasurementType.MUSCLE] = Percent(yunmai.getMuscle(fatPct))
                m[MeasurementType.WATER] = Percent(yunmai.getWater(fatPct))
                m[MeasurementType.BONE] = Kg(yunmai.getBoneMass((m[MeasurementType.MUSCLE]?.value ?: 0f), weightKg))
                m[MeasurementType.LBM] = Kg(yunmai.getLeanBodyMass(weightKg, fatPct))
                m[MeasurementType.VISCERAL_FAT] = yunmai.getVisceralFat(fatPct, user.age)
            } else {
                logW("Body fat is zero/invalid (prot=$protocolVer, R=$resistance)")
            }
        }

        return m
    }

    // --- Utils ----------------------------------------------------------------

    private fun xorChecksum(bytes: ByteArray, start: Int, endExclusive: Int): Byte {
        var acc = 0
        for (i in start until endExclusive) acc = acc xor (bytes[i].toInt() and 0xFF)
        return acc.toByte()
    }

    private fun isDuplicateMeasurement(new: ScaleMeasurement, existing: ScaleMeasurement): Boolean {
        val timeThresholdMs = 2000 // 2 sec tolerance
        val valueTolerance = 0.01  // 10 g tolerance

        val newTime = new.dateTime?.time ?: 0L
        val existingTime = existing.dateTime?.time ?: 0L
        val timeDiff = abs(newTime - existingTime)
        if (timeDiff > timeThresholdMs) return false

        if (abs((new[MeasurementType.WEIGHT]?.value ?: 0f) - (existing[MeasurementType.WEIGHT]?.value ?: 0f)) > valueTolerance) return false
        if (abs((new[MeasurementType.BODY_FAT]?.value ?: 0f) - (existing[MeasurementType.BODY_FAT]?.value ?: 0f)) > valueTolerance) return false
        if (abs((new[MeasurementType.WATER]?.value ?: 0f) - (existing[MeasurementType.WATER]?.value ?: 0f)) > valueTolerance) return false
        if (abs((new[MeasurementType.MUSCLE]?.value ?: 0f) - (existing[MeasurementType.MUSCLE]?.value ?: 0f)) > valueTolerance) return false
        if (abs((new[MeasurementType.BONE]?.value ?: 0f) - (existing[MeasurementType.BONE]?.value ?: 0f)) > valueTolerance) return false
        if (abs((new[MeasurementType.VISCERAL_FAT] ?: 0f) - (existing[MeasurementType.VISCERAL_FAT] ?: 0f)) > valueTolerance) return false

        return true
    }

    private val MAGIC_START = byteArrayOf(0x0D, 0x05, WritePacketCommand.GET_PROTOCOL_VERSION.toByte(), 0x00, 0x16)
}
