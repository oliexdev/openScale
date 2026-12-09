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

/**
 * Broadcast protocol used by the BENBO AM-D6 body fat scale (advertised as
 * `Bb-AM-D6-4`). Reverse-engineered from the vendor's Scalefit app and from the
 * public description of the same 0x10FFC0 frame family; not a vendor spec.
 *
 * Android exposes the manufacturer payload *after* the two-byte company id, so
 * the indices below start at the 0xC0 feature byte:
 *
 * ```
 * [0]     0xC0 feature byte
 * [1]     measurement counter / packet id
 * [2..3]  weight, big-endian u16
 * [4..5]  impedance, big-endian u16, 0.1 ohm resolution
 * [6..7]  reserved (zero in the public capture)
 * [8]     attributes: bit0 stable, bits1..2 resolution, bits3..4 unit
 * [9..14] advertiser MAC in the same order as the address string
 * ```
 *
 * Resolution: 0 -> /10, 1 -> /1, 2 -> /100. Unit: 0 kg, 1 jin, 2 lb, 3 st+lb.
 * The scale only advertises while somebody is standing on it.
 */
object BenboAmD6Lib {

    const val MANUFACTURER_ID = 0xFF10

    private const val FEATURE_C0 = 0xC0
    private const val FRAME_SIZE = 15
    private const val ATTRIB_INDEX = 8

    private const val RES_KG = 0
    private const val RES_JIN = 1
    private const val RES_LB = 2

    private const val UNIT_KG = 0
    private const val UNIT_JIN = 1
    private const val UNIT_LB = 2
    private const val UNIT_STLB = 3

    data class Frame(
        val counter: Int,
        val weightKg: Float,
        val impedanceOhm: Float,
        val stable: Boolean,
    )

    /** Parse a manufacturer payload; returns null for anything not matching the AM-D6 layout. */
    fun parse(payload: ByteArray): Frame? {
        if (payload.size < FRAME_SIZE) return null
        if (u8(payload[0]) != FEATURE_C0) return null

        val attrib = u8(payload[ATTRIB_INDEX])
        val stable = (attrib and 0x01) != 0

        val divider = when ((attrib shr 1) and 0x03) {
            RES_KG -> 10f
            RES_JIN -> 1f
            RES_LB -> 100f
            else -> 10f
        }

        val rawWeight = u16be(payload[2], payload[3])
        val weightKg = when ((attrib shr 3) and 0x03) {
            UNIT_KG -> rawWeight / divider
            UNIT_JIN -> rawWeight / divider / 2f
            UNIT_LB -> rawWeight / divider / 2.204623f
            UNIT_STLB -> {
                val stones = u8(payload[2])
                val pounds = u8(payload[3]) / divider
                stones * 6.350293f + pounds * 0.453592f
            }
            else -> return null
        }
        if (weightKg <= 0f || weightKg > 350f) return null

        return Frame(
            counter = u8(payload[1]),
            weightKg = weightKg,
            impedanceOhm = u16be(payload[4], payload[5]) / 10f,
            stable = stable,
        )
    }

    private fun u8(byte: Byte): Int = byte.toInt() and 0xFF

    private fun u16be(msb: Byte, lsb: Byte): Int = (u8(msb) shl 8) or u8(lsb)
}
