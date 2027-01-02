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
import com.health.openscale.core.data.Bpm
import com.health.openscale.core.data.Kg
import com.health.openscale.core.data.MeasurementType
import com.health.openscale.core.data.MeasurementTypeIcon
import com.health.openscale.core.data.Percent
import com.health.openscale.core.service.ScannedDeviceInfo
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.math.BigDecimal
import java.nio.ByteBuffer
import java.util.Date
import java.util.UUID
import kotlin.time.Duration.Companion.milliseconds

/**
 * Withings Body Cardio (WBS04).
 *
 * After a weigh-in the scale connects to its paired phone over Bluetooth Classic and looks for
 * [sppServerUuid]. It cannot reach openScale while the Withings app offers the same service.
 *
 * Protocol, worked out from an HCI capture (big-endian). The scale opens with a bare `01 00`, then:
 *
 *     01 01 | len16 | 01 | cmd16 | bodyLen16 | fields: type16, len16, data
 *
 * The session is hello, list mode 0 (what is stored), list mode 1 (the readings), goodbye. The
 * Withings app also sends list mode 2 after reading. That probably erases the readings, so it is
 * deliberately not sent: they stay available to the Withings app. The price is that the scale
 * repeats them in every session, hence [KEY_LAST_SEEN].
 *
 * A reading is a record (`0116`, ending in its time) followed by its values (`0117`). The heart
 * rate comes in a second record with the same time.
 */
class WithingsBodyCardioHandler : ScaleDeviceHandler(), SppServerScale {
    companion object {
        /** Shared identity with QN/KeepS3/Picooc, so histories stay continuous. */
        val TOTAL_MUSCLE = MeasurementType.devicePercent(
            "total_muscle", R.string.measurement_type_total_muscle,
            icon = MeasurementTypeIcon.IC_M_WORKOUT, color = 0xFF2E7D32.toInt()
        )

        private val SUPPORT = DeviceSupport(
            id = "withings.body_cardio",
            displayName = "Withings Body Cardio (WBS04)",
            capabilities = setOf(DeviceCapability.HISTORY_READ, DeviceCapability.BODY_COMPOSITION),
            implemented = setOf(DeviceCapability.HISTORY_READ, DeviceCapability.BODY_COMPOSITION),
            linkMode = LinkMode.CLASSIC_SPP,
            measurementTypes = listOf(TOTAL_MUSCLE),
        )

        private const val CMD_HELLO = 0x0101
        private const val CMD_LIST = 0x010F
        private const val CMD_GOODBYE = 0x0110

        private const val FIELD_END = 0x0100
        private const val FIELD_LIST_MODE = 0x0114
        private const val FIELD_RECORD = 0x0116
        private const val FIELD_VALUE = 0x0117

        // Value types; all but the heart rate are masses in kg.
        private const val VALUE_WEIGHT = 1
        private const val VALUE_FAT = 8
        private const val VALUE_HEART_RATE = 11
        private const val VALUE_MUSCLE = 76
        private const val VALUE_WATER = 77
        private const val VALUE_BONE = 88

        /** App type and version as the Withings app reports them; the values' meaning is a guess. */
        private val HELLO_BODY = byteArrayOf(
            0x01, 0x2A, 0, 6, 0x01, 0x01, 0x0C, 0x13, 0x9D.toByte(), 0x84.toByte(),
            0x09, 0x28, 0, 2, 0, 0x25,
        )

        /** The event stream to the app holds few unread events, so a long history is paced. */
        private const val PUBLISH_GAP_MS = 50L

        private const val KEY_LAST_SEEN = "last_seen_epoch_s"
    }

    override val models = listOf(SUPPORT)

    override val sppServerUuid: UUID = UUID.fromString("00000001-e1ba-dfb7-c7f0-da2b149de289")

    /** Offered while the display says "start app", after holding the button for about 3 seconds. */
    override val sppPairingUuid: UUID = UUID.fromString("00000000-deca-fade-deca-deafdecacaff")

    override fun supportFor(device: ScannedDeviceInfo): DeviceSupport? =
        SUPPORT.takeIf { device.name.trim().startsWith("Body Cardio", ignoreCase = true) }

    private val stream = ByteArrayOutputStream()
    /** Values by type for each reading, keyed by its time in epoch seconds. */
    private val readings = sortedMapOf<Long, MutableMap<Int, Float>>()
    private var recordTime = 0L

    override fun onConnected(user: ScaleUser) {
        stream.reset()
        readings.clear()
        recordTime = 0L
    }

    override fun onNotification(characteristic: UUID, data: ByteArray, user: ScaleUser) {
        stream.write(data)
        val bytes = stream.toByteArray()
        var pos = 0
        while (bytes.size - pos >= 2) {
            if (bytes[pos].toInt() == 1 && bytes[pos + 1].toInt() == 0) {
                pos += 2
                send(CMD_HELLO, HELLO_BODY)
                continue
            }
            if (bytes[pos].toInt() != 1 || bytes[pos + 1].toInt() != 1) return abort("unexpected frame start")
            if (bytes.size - pos < 4) break
            val length = ByteBuffer.wrap(bytes, pos + 2, 2).short.toInt() and 0xFFFF
            if (bytes.size - pos - 4 < length) break
            val frame = bytes.copyOfRange(pos + 4, pos + 4 + length)
            pos += 4 + length
            val fields = fieldsOf(frame) ?: return abort("malformed frame")
            onFrame(ByteBuffer.wrap(frame, 1, 2).short.toInt() and 0xFFFF, fields)
        }
        stream.reset()
        stream.write(bytes, pos, bytes.size - pos)
    }

    private fun abort(reason: String) {
        logW("Ending session: $reason")
        stream.reset()
        requestDisconnect()
    }

    private fun fieldsOf(frame: ByteArray): List<Pair<Int, ByteArray>>? {
        if (frame.size < 5) return null
        val buffer = ByteBuffer.wrap(frame, 3, frame.size - 3)
        if ((buffer.short.toInt() and 0xFFFF) != buffer.remaining()) return null
        val fields = mutableListOf<Pair<Int, ByteArray>>()
        while (buffer.hasRemaining()) {
            if (buffer.remaining() < 4) return null
            val type = buffer.short.toInt() and 0xFFFF
            val size = buffer.short.toInt() and 0xFFFF
            if (buffer.remaining() < size) return null
            fields += type to ByteArray(size).also(buffer::get)
        }
        return fields
    }

    private fun onFrame(command: Int, fields: List<Pair<Int, ByteArray>>) {
        logD("Frame ${"%04x".format(command)} with fields ${fields.joinToString { "%04x(%d)".format(it.first, it.second.size) }}")
        when (command) {
            CMD_HELLO -> requestList(0)
            CMD_LIST -> {
                val mode = fields.firstOrNull { it.first == FIELD_LIST_MODE }?.second?.firstOrNull()?.toInt()
                if (mode == 0) {
                    requestList(1)
                } else {
                    collect(fields)
                    if (fields.any { it.first == FIELD_END }) publishNewThenLeave()
                }
            }
            CMD_GOODBYE -> requestDisconnect()
            else -> logD("Ignoring command ${"%04x".format(command)}")
        }
    }

    private fun collect(fields: List<Pair<Int, ByteArray>>) {
        for ((type, data) in fields) {
            if (type == FIELD_RECORD && data.size >= 4) {
                recordTime = ByteBuffer.wrap(data, data.size - 4, 4).int.toLong() and 0xFFFFFFFFL
            } else if (type == FIELD_VALUE && data.size == 8 && recordTime > 0) {
                val buffer = ByteBuffer.wrap(data)
                val mantissa = buffer.int
                val kind = buffer.short.toInt()
                val exponent = buffer.short.toInt()
                if (exponent in -6..3) {
                    readings.getOrPut(recordTime) { mutableMapOf() }[kind] =
                        BigDecimal.valueOf(mantissa.toLong()).scaleByPowerOfTen(exponent).toFloat()
                }
            }
        }
    }

    private fun publishNewThenLeave() {
        val key = "$KEY_LAST_SEEN/$address"
        val lastSeen = settingsGetString(key)?.toLongOrNull() ?: 0L
        val fresh = readings.filterKeys { it > lastSeen }.mapNotNull { (time, values) -> measurementOf(time, values) }
        logI("${readings.size} stored readings, ${fresh.size} new")
        readings.clear()
        scope.launch {
            for (measurement in fresh) {
                publish(measurement)
                settingsPutString(key, (measurement.dateTime!!.time / 1000).toString())
                delay(PUBLISH_GAP_MS.milliseconds)
            }
            send(CMD_GOODBYE, ByteArray(0))
        }
    }

    /** Null without a weight, which the other values are relative to. */
    private fun measurementOf(epochSeconds: Long, values: Map<Int, Float>): ScaleMeasurement? {
        val weight = values[VALUE_WEIGHT]?.takeIf { it > 0f } ?: return null
        fun percent(type: Int) = values[type]?.let { Percent(it / weight * 100f) }
        return ScaleMeasurement().apply {
            dateTime = Date(epochSeconds * 1000)
            this[MeasurementType.WEIGHT] = Kg(weight)
            percent(VALUE_FAT)?.let { this[MeasurementType.BODY_FAT] = it }
            percent(VALUE_WATER)?.let { this[MeasurementType.WATER] = it }
            percent(VALUE_MUSCLE)?.let { this[TOTAL_MUSCLE] = it }
            values[VALUE_BONE]?.let { this[MeasurementType.BONE] = Kg(it) }
            values[VALUE_HEART_RATE]?.let { this[MeasurementType.HEART_RATE] = Bpm(it.toInt()) }
        }
    }

    private fun requestList(mode: Int) = send(CMD_LIST, byteArrayOf(0x01, 0x14, 0, 2, mode.toByte(), 0))

    private fun send(command: Int, body: ByteArray) {
        val frame = ByteBuffer.allocate(9 + body.size)
            .putShort(0x0101).putShort((5 + body.size).toShort())
            .put(1).putShort(command.toShort()).putShort(body.size.toShort()).put(body)
        writeTo(CLASSIC_DATA_UUID, CLASSIC_DATA_UUID, frame.array())
    }
}
