/*
 * openScale
 * Copyright (C) 2026 olie.xdev <olie.xdeveloper@googlemail.com>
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
import com.health.openscale.core.data.WeightUnit
import com.health.openscale.core.service.ScannedDeviceInfo
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID
import com.health.openscale.core.data.Kg

/**
 * Runstar R5 handler.
 *
 * Protocol derived from captured openScale session logs (two firmware variants exist):
 * - Service 0xFFB0
 * - Write characteristic 0xFFB1
 * - Notify characteristic 0xFFB2
 * - Initialization sequence matches the observed Runstar session exactly
 * - Variant A: 20-byte frames with a 0xA2 marker in byte 3, weight in bytes 6..8 and a
 *   mode in byte 4 (0x01 measuring, 0x02 stable). See PR #1337.
 * - The 20-byte `AC 27` protocol documented in [TaylorBIAHandler] is used by the FG2431WB
 *   and other units (issue #1443): `AC 27 <status> <weight:3> … <type @18> <checksum @19>`.
 *   Byte 2 bit 7 is set once the display locks, the weight is the 24-bit big-endian word in
 *   bytes 3..5 (minus 0x680000, grams). Byte 18 is the frame type: only 0xD5 is a live weight,
 *   a stored record (0xD8) shares the header but carries a timestamp there. Byte 19 holds the
 *   low five bits of the sum over bytes 2..18. Units that never lock their display are
 *   published once the same weight has repeated a few frames in a row.
 * - Captured BLE traffic exposed weight only; body-composition values were not observed on the
 *   accessible characteristics, so this handler intentionally implements weight-only support
 *
 * The scale appears to be related to other ICOMON-branded devices, but the payload layout
 * differs from the existing MGB handler, so it gets a dedicated implementation.
 */
class RunstarR5Handler : ScaleDeviceHandler() {
    companion object {
        private val RUNSTAR_R5 = DeviceSupport(
            id = "runstar.r5",
            displayName = "Runstar R5",
            capabilities = setOf(
                DeviceCapability.LIVE_WEIGHT_STREAM,
                DeviceCapability.BODY_COMPOSITION,
                DeviceCapability.TIME_SYNC,
                DeviceCapability.USER_SYNC,
                DeviceCapability.UNIT_CONFIG
            ),
            implemented = setOf(
                DeviceCapability.LIVE_WEIGHT_STREAM,
                DeviceCapability.TIME_SYNC,
                DeviceCapability.USER_SYNC,
                DeviceCapability.UNIT_CONFIG
            ),
            linkMode = LinkMode.CONNECT_GATT
        )

        private const val WEIGHT_RAW_BASE = 0x680000
        // Frames of the AC 27 layout arrive roughly four times a second, and the log prints
        // every frame twice (adapter + handler). In the #1443 capture the final weight
        // arrived 13 times in a row; no intermediate value repeated back to back. Units that
        // never lock their display are published once the same weight repeated this often.
        private const val CLASSIC_STABLE_REPEATS = 5
    }

    private val service = uuid16(0xFFB0)
    private val writeCharacteristic = uuid16(0xFFB1)
    private val notifyCharacteristic = uuid16(0xFFB2)

    private var lastPublishedWeightRaw: Int? = null
    private var lastPreviewWeightKg = -1f
    private var lastClassicRaw: Int? = null
    private var classicRepeatCount = 0

    override val models = listOf(RUNSTAR_R5)

    override fun supportFor(device: ScannedDeviceInfo): DeviceSupport? {
        val name = device.name.uppercase(Locale.US)
        // Match known advertising names only — not a "RUNSTAR-" prefix wildcard, which
        // would also swallow the incompatible R6 (see RunstarR6Handler).
        if (name != "RUNSTAR-R5" && name != "RUNSTAR-RX") return null

        return RUNSTAR_R5
    }

    override fun onConnected(user: ScaleUser) {
        lastPublishedWeightRaw = null
        lastPreviewWeightKg = -1f
        setNotifyOn(service, notifyCharacteristic)

        writeConfig(0xF7, 0x00, 0x00, 0x00)
        writeConfig(0xFA, 0x00, 0x00, 0x00)
        writeConfig(
            0xFB,
            if (user.gender.isMale()) 0x01 else 0x02,
            user.age.coerceAtLeast(0),
            user.bodyHeight.toInt().coerceAtLeast(0)
        )

        val now = Calendar.getInstance()
        writeConfig(
            0xFD,
            (now.get(Calendar.YEAR) - 2000).coerceIn(0, 99),
            now.get(Calendar.MONTH) + 1,
            now.get(Calendar.DAY_OF_MONTH)
        )
        writeConfig(
            0xFC,
            now.get(Calendar.HOUR_OF_DAY),
            now.get(Calendar.MINUTE),
            now.get(Calendar.SECOND)
        )
        writeConfig(0xFE, 0x06, unitCode(user.scaleUnit), 0x00)

        userInfo(R.string.bt_info_step_on_scale)
    }

    override fun onNotification(characteristic: UUID, data: ByteArray, user: ScaleUser) {
        if (characteristic != notifyCharacteristic) return

        // Variant A: 20-byte frames with a 0xA2 marker in byte 3 (firmware captured in PR #1337).
        if (data.size == 20 && data[3] == 0xA2.toByte()) {
            onMarkerFrame(data, user)
            return
        }

        // AC 27 layout (FG2431WB, issue #1443): live weight only (type 0xD5), checksum over
        // bytes 2..18 in the low five bits of byte 19.
        if (data.size == 20 &&
            data[0] == 0xAC.toByte() &&
            data[1] == 0x27.toByte() &&
            data[18] == 0xD5.toByte() &&
            isChecksumValid(data)
        ) {
            onClassicFrame(data, locked = (data[2].toInt() and 0x80) != 0, user)
            return
        }

        logD("Unhandled Runstar frame ${data.toHexPreview(20)}")
    }

    /** The scale keeps only the low five bits of the sum over bytes 2..18. */
    private fun isChecksumValid(data: ByteArray): Boolean =
        ((2..18).sumOf { data[it].toInt() and 0xFF } and 0x1F) == (data[19].toInt() and 0x1F)

    override fun onDisconnected() {
        lastClassicRaw = null
        classicRepeatCount = 0
    }

    private fun onMarkerFrame(data: ByteArray, user: ScaleUser) {
        val mode = data[4].toInt() and 0xFF
        val rawWeight = u24be(data, 6)
        val weightKg = decodeWeightKg(rawWeight)

        when (mode) {
            0x01 -> {
                if (kotlin.math.abs(weightKg - lastPreviewWeightKg) >= 0.05f) {
                    userInfo(R.string.bluetooth_scale_info_measuring_weight, weightKg)
                    lastPreviewWeightKg = weightKg
                }
                logD("Runstar measuring frame weight=$weightKg kg raw=$rawWeight")
            }

            0x02 -> publishFinal(rawWeight, weightKg)

            else -> logD("Runstar unknown frame mode=$mode ${data.toHexPreview(20)}")
        }
    }

    private fun onClassicFrame(data: ByteArray, locked: Boolean, user: ScaleUser) {
        val rawWeight = u24be(data, 3)
        // 0 kg means the scale is empty or still settling.
        if (rawWeight <= WEIGHT_RAW_BASE) {
            lastClassicRaw = null
            classicRepeatCount = 0
            return
        }

        if (rawWeight == lastClassicRaw) {
            classicRepeatCount++
        } else {
            lastClassicRaw = rawWeight
            classicRepeatCount = 1
        }

        val weightKg = decodeWeightKg(rawWeight)
        if (!locked && classicRepeatCount < CLASSIC_STABLE_REPEATS) {
            if (kotlin.math.abs(weightKg - lastPreviewWeightKg) >= 0.05f) {
                userInfo(R.string.bluetooth_scale_info_measuring_weight, weightKg)
                lastPreviewWeightKg = weightKg
            }
            logD("Runstar measuring frame weight=$weightKg kg raw=$rawWeight")
            return
        }

        publishFinal(rawWeight, weightKg)
    }

    private fun publishFinal(rawWeight: Int, weightKg: Float) {
        if (lastPublishedWeightRaw == rawWeight) return

        val measurement = ScaleMeasurement().apply {
            dateTime = Date()
            this[MeasurementType.WEIGHT] = Kg(weightKg)
        }
        publish(measurement)
        lastPublishedWeightRaw = rawWeight
        logI("Runstar final weight=$weightKg kg raw=$rawWeight")
        requestDisconnect()
    }

    private fun writeConfig(b2: Int, b3: Int, b4: Int, b5: Int) {
        val payload = byteArrayOf(
            0xAC.toByte(),
            0x02,
            (b2 and 0xFF).toByte(),
            (b3 and 0xFF).toByte(),
            (b4 and 0xFF).toByte(),
            (b5 and 0xFF).toByte(),
            0xCC.toByte(),
            0x00
        )

        val checksum =
            ((payload[2].toInt() and 0xFF) +
                (payload[3].toInt() and 0xFF) +
                (payload[4].toInt() and 0xFF) +
                (payload[5].toInt() and 0xFF) +
                (payload[6].toInt() and 0xFF)) and 0xFF
        payload[7] = checksum.toByte()

        writeTo(service, writeCharacteristic, payload, withResponse = true)
    }

    private fun unitCode(unit: WeightUnit): Int = when (unit) {
        WeightUnit.KG -> 0x00
        WeightUnit.LB -> 0x01
        WeightUnit.ST -> 0x02
    }

    private fun u24be(data: ByteArray, offset: Int): Int =
        ((data[offset].toInt() and 0xFF) shl 16) or
            ((data[offset + 1].toInt() and 0xFF) shl 8) or
            (data[offset + 2].toInt() and 0xFF)

    private fun decodeWeightKg(rawWeight: Int): Float {
        val shifted = rawWeight - WEIGHT_RAW_BASE
        return shifted.coerceAtLeast(0) / 1000.0f
    }
}
