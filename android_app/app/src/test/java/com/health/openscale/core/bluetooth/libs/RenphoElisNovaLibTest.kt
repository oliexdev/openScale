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

import com.google.common.truth.Truth.assertThat
import com.health.openscale.core.bluetooth.ScaleCatalog.hex
import org.junit.Test
import java.time.LocalDate

/**
 * Unit tests for [RenphoElisNovaLib] — the RENPHO Elis Nova (R-MSB04) protocol.
 *
 * Frames use the byte layout of a real capture of the Renpho Health app, with synthetic
 * values and recomputed checksums: 75.50 kg (1D7E), 500 Ω (01F4), 23.4 % fat (00EA),
 * BMI 24.1 (00F1), 70.2 % muscle (02BE).
 */
class RenphoElisNovaLibTest {

    private val lib = RenphoElisNovaLib()

    @Test
    fun `live weight frame decodes kg`() {
        val m = lib.feed(hex("55 AA 31 00 05 01 00 00 1D 7E D1"))

        assertThat(m).isEqualTo(RenphoElisNovaLib.LiveWeight(75.50f))
    }

    @Test
    fun `fragmented live result reassembles and decodes`() {
        assertThat(lib.feed(hex("AD 03 01 55 AA 35 00 12 03 11 05 01 00 00 1D 7E 01 F4 00 EA"))).isNull()
        val m = lib.feed(hex("AF 03 00 00 F1 02 BE 00 08 93"))

        assertThat(m).isEqualTo(
            RenphoElisNovaLib.Result(
                cmd = 0x35, seq = 3, weightKg = 75.50f, impedanceOhm = 500,
                fatPercent = 23.4f, musclePercent = 70.2f, secondsAgo = null,
            ),
        )
    }

    @Test
    fun `stored record carries seconds since the weigh-in`() {
        lib.feed(hex("AD 02 01 55 AA 36 00 16 02 11 06 01 00 00 1D 7E 01 F4 00 EA"))
        val m = lib.feed(hex("AF 02 00 00 F1 02 BE 00 08 00 00 0E 10 B6"))

        assertThat(m).isInstanceOf(RenphoElisNovaLib.Result::class.java)
        assertThat((m as RenphoElisNovaLib.Result).secondsAgo).isEqualTo(3600L)
        assertThat(m.weightKg).isEqualTo(75.50f)
    }

    @Test
    fun `frame with a wrong checksum is ignored`() {
        assertThat(lib.feed(hex("55 AA 31 00 05 01 00 00 1D 7E D2"))).isNull()
    }

    @Test
    fun `profile command is split into two packets like the vendor app`() {
        // seq 4, female, born 1990-05-17, 165.0 cm, reference weight 75.50 kg, standard mode
        val packets = RenphoElisNovaLib.buildProfile(
            seq = 4, isMale = false, birthday = LocalDate.of(1990, 5, 17),
            heightCm = 165f, refWeightKg = 75.50f, athlete = false,
        )

        assertThat(packets).hasSize(2)
        assertThat(packets[0]).isEqualTo(hex("AD 05 01 55 AA C2 00 0F 04 21 07 C6 05 11 06 72 00 00 1D 7E"))
        assertThat(packets[1]).isEqualTo(hex("AF 05 00 AA 01 05 9B"))
    }

    @Test
    fun `ack echoes the scale's sequence number`() {
        // Byte-for-byte the app's reply to a 0x35 result with seq 3.
        assertThat(RenphoElisNovaLib.buildAck(cmd = 0x35, seq = 3)).isEqualTo(hex("55 AA C5 00 02 03 01 CA"))
    }
}
