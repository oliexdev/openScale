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

/** Protocol tests for the 0x10FFC0 broadcast family used by the BENBO AM-D6. */
class BenboAmD6LibTest {

    // Public capture from the yoda1-scale issue: 19.91 kg, 500 ohm, stable, kg/0.01.
    private val captured = hex("C0 0A 07C7 1388 0000 25 E9CAE7DF2315")

    @Test
    fun parse_decodesPublicCapture() {
        val frame = BenboAmD6Lib.parse(captured)

        assertThat(frame).isNotNull()
        frame!!
        assertThat(frame.counter).isEqualTo(10)
        assertThat(frame.weightKg).isWithin(0.001f).of(19.91f)
        assertThat(frame.impedanceOhm).isWithin(0.001f).of(500f)
        assertThat(frame.stable).isTrue()
    }

    @Test
    fun parse_honoursJinUnitFlag() {
        val frame = BenboAmD6Lib.parse(hex("C0 0A 07C7 1388 0000 2D E9CAE7DF2315"))

        assertThat(frame).isNotNull()
        assertThat(frame!!.weightKg).isWithin(0.001f).of(9.955f)
    }

    @Test
    fun parse_honoursPoundUnitFlag() {
        val frame = BenboAmD6Lib.parse(hex("C0 0A 07C7 1388 0000 35 E9CAE7DF2315"))

        assertThat(frame).isNotNull()
        assertThat(frame!!.weightKg).isWithin(0.01f).of(9.03f)
    }

    @Test
    fun parse_rejectsUnstableShortAndForeignFrames() {
        assertThat(BenboAmD6Lib.parse(hex("C0 0A 07C7 1388 0000 24 E9CAE7DF2315"))!!.stable).isFalse()
        assertThat(BenboAmD6Lib.parse(hex("C0 0A 07C7"))).isNull()
        assertThat(BenboAmD6Lib.parse(hex("C1 0A 07C7 1388 0000 25 E9CAE7DF2315"))).isNull()
        assertThat(BenboAmD6Lib.parse(hex("C0 0A 0000 1388 0000 25 E9CAE7DF2315"))).isNull()
    }
}
