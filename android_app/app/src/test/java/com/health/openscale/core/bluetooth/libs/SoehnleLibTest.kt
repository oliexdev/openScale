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
package com.health.openscale.core.bluetooth.libs

import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test
import kotlin.math.abs
import com.google.common.truth.Truth.assertThat
import com.health.openscale.core.bluetooth.ScaleCatalog.hex
import java.util.Calendar

class SoehnleLibTest {

    private val EPS = 1e-3f

    // -------- Snapshot-Struktur --------
    private data class Snap(
        val isMale: Boolean,
        val age: Int,
        val h: Float,       // height (cm)
        val w: Float,       // weight (kg)
        val imp50: Float,   // 50 kHz impedance
        val imp5: Float,    // 5 kHz impedance
        val activity: Int,  // activityLevel (1..5)
        val bmi: Float,
        val fat: Float,
        val water: Float,
        val muscle: Float
    )

    // -------- Fixe Snapshots (deine Werte) --------
    private val FIXTURES: Map<String, Snap> = mapOf(
        "male_mid" to Snap(
            isMale = true, age = 30, h = 180f, w = 80f,
            imp50 = 500f, imp5 = 200f, activity = 3,
            bmi = 24.691359f, fat = 18.604935f, water = 54.8644f, muscle = 9.49897f
        ),
        "female_mid" to Snap(
            isMale = false, age = 28, h = 165f, w = 60f,
            imp50 = 520f, imp5 = 210f, activity = 4,
            bmi = 22.038567f, fat = 26.137234f, water = 56.005848f, muscle = 5.708269f
        ),
        "male_active5" to Snap(
            isMale = true, age = 35, h = 178f, w = 85f,
            imp50 = 480f, imp5 = 190f, activity = 5,
            bmi = 26.827421f, fat = 26.860249f, water = 55.484665f, muscle = 10.4964695f
        ),
        "female_low" to Snap(
            isMale = false, age = 45, h = 160f, w = 70f,
            imp50 = 700f, imp5 = 250f, activity = 1,
            bmi = 27.34375f, fat = 48.433907f, water = 38.981922f, muscle = 2.8784876f
        ),
    )

    // -------- Snapshot-Check --------
    @Test
    fun snapshots_match_expected_outputs() {
        require(FIXTURES.isNotEmpty()) { "No snapshots defined." }

        FIXTURES.forEach { (name, s) ->
            val lib = SoehnleLib(s.isMale, s.age, s.h, s.activity)

            assertWithMessage("$name:bmi")
                .that(lib.computeBodyMassIndex(s.w))
                .isWithin(EPS).of(s.bmi)

            assertWithMessage("$name:fat%")
                .that(lib.getFat(s.w, s.imp50))
                .isWithin(EPS).of(s.fat)

            assertWithMessage("$name:water%")
                .that(lib.getWater(s.w, s.imp50))
                .isWithin(EPS).of(s.water)

            assertWithMessage("$name:muscle%")
                .that(lib.getMuscle(s.w, s.imp50, s.imp5))
                .isWithin(EPS).of(s.muscle)
        }
    }

    // -------- Property-Tests --------

    @Test
    fun bmi_monotonic_with_weight() {
        val lib = SoehnleLib(true, 30, 180f, 3)
        val bmi1 = lib.computeBodyMassIndex(70f)
        val bmi2 = lib.computeBodyMassIndex(85f)
        assertWithMessage("BMI should increase when weight increases")
            .that(bmi2).isGreaterThan(bmi1)
    }

    @Test
    fun fat_increases_with_impedance50() {
        val lib = SoehnleLib(true,  35,  178f,  3)
        val w = 82f
        val low = lib.getFat(w, 300f)
        val high = lib.getFat(w, 600f)
        assertWithMessage("Fat% should increase with imp50 for same person/weight")
            .that(high).isGreaterThan(low)
    }

    @Test
    fun water_in_reasonable_range() {
        val lib = SoehnleLib( false,  29,  165f,  4)
        val water = lib.getWater(60f, 520f)
        assertInRange("Water%", water, 30f, 75f)
    }

    @Test
    fun muscle_in_reasonable_range() {
        val lib = SoehnleLib( true,  40,  182f,  5)
        val muscle = lib.getMuscle(90f, 500f, 220f)
        assertInRange("Muscle%", muscle, 0f, 70f)
    }

    @Test
    fun male_vs_female_fat_differs_same_inputs() {
        val age = 30; val h = 178f; val act = 3; val w = 75f; val imp50 = 500f
        val m = SoehnleLib(true, age, h, act).getFat(w, imp50)
        val f = SoehnleLib(false, age, h, act).getFat(w, imp50)
        assertWithMessage("Male vs Female fat% should differ")
            .that(abs(m - f)).isGreaterThan(0.1f)
    }

    // -------- Helper --------
    private fun assertInRange(label: String, value: Float, lo: Float, hi: Float) {
        assertWithMessage("$label lower bound ($lo)")
            .that(value).isAtLeast(lo)
        assertWithMessage("$label upper bound ($hi)")
            .that(value).isAtMost(hi)
    }

    // --- Live stream, user list and current time ---
    // Shape50 payloads use the captured layout with neutral values (80.0 kg, 400 / 380 Ohm);
    // the Shape200 frames are the ones from issue #487.


    @Test
    fun `decodes a settling frame`() {
        val f = SoehnleLiveFrame.parse(hex("30 01 00 03 20 00 00 00 00"))!!
        assertThat(f.userIndex).isEqualTo(1)
        assertThat(f.isFinal).isFalse()
        assertThat(f.weightKg).isWithin(0.001f).of(80.0f)
        assertThat(f.imp5).isEqualTo(0)
        assertThat(f.imp50).isEqualTo(0)
    }

    @Test
    fun `decodes the final frame of the Shape50`() {
        val f = SoehnleLiveFrame.parse(hex("30 02 11 03 20 01 90 01 7C"))!!
        assertThat(f.userIndex).isEqualTo(2)
        assertThat(f.status).isEqualTo(0x11)
        assertThat(f.isFinal).isTrue()
        assertThat(f.weightKg).isWithin(0.001f).of(80.0f)
        assertThat(f.imp5).isEqualTo(400)
        assertThat(f.imp50).isEqualTo(380)
    }

    @Test
    fun `treats the Shape200 final status as final`() {
        assertThat(SoehnleLiveFrame.parse(hex("30 01 00 05 69 00 00 00 00"))!!.isFinal).isFalse()
        val f = SoehnleLiveFrame.parse(hex("30 01 21 05 69 11 EF 01 9D"))!!
        assertThat(f.isFinal).isTrue()
        assertThat(f.weightKg).isWithin(0.001f).of(138.5f)
    }

    @Test
    fun `ignores history and user list frames`() {
        // 0x09 history frame (15 bytes) and 0x0C user list frame share the characteristic
        assertThat(SoehnleLiveFrame.parse(hex("09 01 07 E3 08 0D 09 04 33 05 AF 11 FD 15 DC"))).isNull()
        assertThat(SoehnleLiveFrame.parse(hex("0C 01 00 28 00 00 AA 00 00 03"))).isNull()
    }

    @Test
    fun `rejects flagged or missing impedances`() {
        assertThat(SoehnleLib.isValidImpedance(0x0172)).isTrue()
        assertThat(SoehnleLib.isValidImpedance(0x019D)).isTrue()
        assertThat(SoehnleLib.isValidImpedance(0x0000)).isFalse()
        assertThat(SoehnleLib.isValidImpedance(0x10A4)).isFalse()
        assertThat(SoehnleLib.isValidImpedance(0x15DC)).isFalse()
    }

    @Test
    fun `decodes user list entries`() {
        // Shape200 user list from issue #487: slot 1 registered, slot 2 free
        assertThat(SoehnleUserSlot.parse(hex("0C 01 01 29 00 00 C5 05 51 02")))
            .isEqualTo(SoehnleUserSlot(index = 1, registered = true))
        assertThat(SoehnleUserSlot.parse(hex("0C 02 00 28 00 00 AA 00 00 03")))
            .isEqualTo(SoehnleUserSlot(index = 2, registered = false))
        assertThat(SoehnleUserSlot.parse(hex("30 01 00 03 20 00 00 00 00"))).isNull()
    }

    @Test
    fun `current time uses the 10-byte layout the vendor app writes`() {
        // year LE, month, day, hours, minutes, seconds, day of week (Mon = 1),
        // fractions256 and adjust reason (left at zero)
        val payload = soehnleCurrentTime(2026, 3, 18, 7, 5, 9, Calendar.WEDNESDAY)
        assertThat(payload).isEqualTo(hex("EA 07 03 12 07 05 09 03 00 00"))
    }

    @Test
    fun `maps Sunday and Monday to the Bluetooth day of week`() {
        assertThat(soehnleCurrentTime(2026, 3, 22, 0, 0, 0, Calendar.SUNDAY)[7]).isEqualTo(7.toByte())
        assertThat(soehnleCurrentTime(2026, 3, 23, 0, 0, 0, Calendar.MONDAY)[7]).isEqualTo(1.toByte())
    }
}
