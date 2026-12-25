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

import java.time.LocalDate

/**
 * Wire protocol of the RENPHO Elis Nova (model and BLE name R-MSB04, Chipsea chipset),
 * reverse-engineered from an Android HCI capture of the Renpho Health app (2026-12-19).
 *
 * It uses the same 0x1A10 service and frame format as the ES-CS20M
 * ([com.health.openscale.core.bluetooth.scales.ESCS20MHandler]) but a different command set:
 * 0x3x from the scale, 0xCx from the phone.
 *
 * GATT layout (service 0x1A10):
 *   0x2A10  NOTIFY    live weight (0x31)
 *   0x2A11  WRITE     commands from the phone
 *   0x2A12  INDICATE  events and results from the scale
 *
 * Frame: 55 AA [cmd] 00 [len] [payload: len bytes] [checksum = sum of all previous bytes & 0xFF]
 * Byte 0 of most payloads is a sequence number; an ack echoes it.
 *
 * Frames longer than 20 bytes are split in both directions into "AD id 01" + the first
 * 17 bytes, then "AF id 00" + the rest. The scale uses its sequence number as the id; the
 * app used its sequence number + 1. Whether the scale checks the id is unknown.
 *
 * Scale -> phone:
 *   0x31  live weight     01 00 00 [weight]
 *   0x35  final result    [seq] 11 05 01 00 00 [weight] [impedance] [fat] [bmi] [muscle] 00 08
 *   0x36  stored record   same as 0x35 (with 06 in place of 05) + [seconds since the weigh-in, u32]
 *                         sent for weigh-ins made while no phone was connected
 *   0x30, 0x37            events of unknown meaning; the app acks them
 *   0x32, 0x33, 0x38, 0x3A  acks for the phone's commands
 * Phone -> scale:
 *   0xC3  time sync       [seq] 57 02 01 [unix seconds, u32] 81 2C 00 02 00 02
 *   0xC2  user profile    [seq] [sex] [birth year u16] [month] [day] [height mm u16] 00 00
 *                         [reference weight] [mode] 01 05
 *                         sex 0x11 male / 0x21 female; mode 0xAA standard / 0x6A athlete
 *   0xC0, 0xC5, 0xC6, 0xC7  ack = scale cmd + 0x90, payload [seq] 01
 *
 * All u16/u32 values are big-endian. Weight is in 0.01 kg, impedance in Ω, fat and muscle in
 * 0.1 %, BMI in 0.1. The scale computes fat, BMI and muscle itself from the profile it was
 * last sent. The trailing 00 08, the 11 after the seq and the constants in 0xC3 are not
 * decoded.
 */
class RenphoElisNovaLib {

    sealed interface Message

    /** Weight while the user is standing on the scale (not yet final). */
    data class LiveWeight(val weightKg: Float) : Message

    /**
     * A finished weigh-in: [cmd] 0x35 (live) or 0x36 (stored). [secondsAgo] is set only for
     * stored records.
     */
    data class Result(
        val cmd: Int,
        val seq: Int,
        val weightKg: Float,
        val impedanceOhm: Int,
        val fatPercent: Float,
        val musclePercent: Float,
        val secondsAgo: Long?,
    ) : Message

    /** Any other valid frame from the scale. */
    data class Event(val cmd: Int, val seq: Int) : Message

    private var pendingFirstFragment: ByteArray? = null

    /**
     * Feed one notification/indication packet. Returns the decoded [Message], or null for the
     * first half of a split frame and for anything malformed.
     */
    fun feed(packet: ByteArray): Message? {
        val frame = reassemble(packet) ?: return null
        if (!isValid(frame)) return null
        val cmd = frame[2].u8()
        val payload = frame.copyOfRange(HEADER_SIZE, frame.size - 1)
        return when (cmd) {
            CMD_LIVE_WEIGHT -> if (payload.size >= 5) LiveWeight(u16(payload, 3) / 100f) else null
            CMD_RESULT, CMD_STORED_RESULT -> parseResult(cmd, payload)
            else -> Event(cmd, payload.firstOrNull()?.u8() ?: 0)
        }
    }

    private fun reassemble(packet: ByteArray): ByteArray? {
        if (packet.isEmpty()) return null
        return when (packet[0].u8()) {
            FRAG_FIRST -> {
                pendingFirstFragment = packet.copyOfRange(FRAG_PREFIX, packet.size)
                null
            }
            FRAG_CONT -> {
                val first = pendingFirstFragment ?: return null
                pendingFirstFragment = null
                first + packet.copyOfRange(FRAG_PREFIX, packet.size)
            }
            else -> packet
        }
    }

    private fun parseResult(cmd: Int, payload: ByteArray): Result? {
        val needed = if (cmd == CMD_STORED_RESULT) 22 else 18
        if (payload.size < needed) return null
        return Result(
            cmd = cmd,
            seq = payload[0].u8(),
            weightKg = u16(payload, 6) / 100f,
            impedanceOhm = u16(payload, 8),
            fatPercent = u16(payload, 10) / 10f,
            musclePercent = u16(payload, 14) / 10f,
            secondsAgo = if (cmd == CMD_STORED_RESULT) u32(payload, 18) else null,
        )
    }

    companion object {
        const val CMD_LIVE_WEIGHT = 0x31
        const val CMD_RESULT = 0x35
        const val CMD_STORED_RESULT = 0x36

        private const val CMD_TIME_SYNC = 0xC3
        private const val CMD_PROFILE = 0xC2
        private const val ACK_OFFSET = 0x90

        private const val HEADER_SIZE = 5
        private const val FRAG_FIRST = 0xAD
        private const val FRAG_CONT = 0xAF
        private const val FRAG_PREFIX = 3
        private const val MAX_PACKET = 20

        /** 0xC3: sets the scale's clock. */
        fun buildTimeSync(seq: Int, epochSeconds: Long): ByteArray {
            val t = epochSeconds.toInt()
            return buildFrame(
                CMD_TIME_SYNC,
                byteArrayOf(seq.toByte(), 0x57, 0x02, 0x01) + be32(t) +
                    byteArrayOf(0x81.toByte(), 0x2C, 0x00, 0x02, 0x00, 0x02),
            )
        }

        /** 0xC2: the profile the scale computes body composition from, split into packets. */
        fun buildProfile(
            seq: Int,
            isMale: Boolean,
            birthday: LocalDate,
            heightCm: Float,
            refWeightKg: Float,
            athlete: Boolean,
        ): List<ByteArray> {
            val heightMm = (heightCm * 10f).toInt().coerceIn(0, 0xFFFF)
            val weight = (refWeightKg * 100f).toInt().coerceIn(0, 0xFFFF)
            val payload = byteArrayOf(seq.toByte(), (if (isMale) 0x11 else 0x21).toByte()) +
                be16(birthday.year) +
                byteArrayOf(birthday.monthValue.toByte(), birthday.dayOfMonth.toByte()) +
                be16(heightMm) + byteArrayOf(0x00, 0x00) + be16(weight) +
                byteArrayOf((if (athlete) 0x6A else 0xAA).toByte(), 0x01, 0x05)
            return split(buildFrame(CMD_PROFILE, payload), fragmentId = seq + 1)
        }

        /** Ack for a scale frame [cmd] with sequence number [seq]. */
        fun buildAck(cmd: Int, seq: Int): ByteArray =
            buildFrame(cmd + ACK_OFFSET, byteArrayOf(seq.toByte(), 0x01))

        private fun buildFrame(cmd: Int, payload: ByteArray): ByteArray {
            val head = byteArrayOf(0x55, 0xAA.toByte(), cmd.toByte(), 0x00, payload.size.toByte())
            val body = head + payload
            return body + body.sum().toByte()
        }

        private fun split(frame: ByteArray, fragmentId: Int): List<ByteArray> {
            if (frame.size <= MAX_PACKET) return listOf(frame)
            val cut = MAX_PACKET - FRAG_PREFIX
            return listOf(
                byteArrayOf(FRAG_FIRST.toByte(), fragmentId.toByte(), 0x01) + frame.copyOfRange(0, cut),
                byteArrayOf(FRAG_CONT.toByte(), fragmentId.toByte(), 0x00) + frame.copyOfRange(cut, frame.size),
            )
        }

        private fun isValid(frame: ByteArray): Boolean =
            frame.size > HEADER_SIZE &&
                frame[0].u8() == 0x55 && frame[1].u8() == 0xAA &&
                frame.size == HEADER_SIZE + frame[4].u8() + 1 &&
                frame.copyOfRange(0, frame.size - 1).sum().toByte() == frame.last()

        private fun ByteArray.sum(): Int = fold(0) { acc, b -> acc + b.u8() }
        private fun Byte.u8(): Int = toInt() and 0xFF
        private fun u16(b: ByteArray, i: Int): Int = (b[i].u8() shl 8) or b[i + 1].u8()
        private fun u32(b: ByteArray, i: Int): Long =
            (u16(b, i).toLong() shl 16) or u16(b, i + 2).toLong()
        private fun be16(v: Int) = byteArrayOf((v ushr 8).toByte(), v.toByte())
        private fun be32(v: Int) = be16(v ushr 16) + be16(v)
    }
}
