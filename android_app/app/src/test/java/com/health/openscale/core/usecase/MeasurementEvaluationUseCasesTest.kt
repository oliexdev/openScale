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
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <https://www.gnu.org/licenses/>.
 */
package com.health.openscale.core.usecase

import com.google.common.truth.Truth.assertThat
import com.health.openscale.R
import com.health.openscale.core.bluetooth.ScaleRegistry
import com.health.openscale.core.bluetooth.scales.DeviceSupport
import com.health.openscale.core.bluetooth.scales.ScaleDeviceHandler
import com.health.openscale.core.data.Evaluation
import com.health.openscale.core.data.EvaluationChoice
import com.health.openscale.core.data.EvaluationState
import com.health.openscale.core.data.EvaluationReferenceTables
import com.health.openscale.core.data.EvaluationSubject
import com.health.openscale.core.data.GenderType
import com.health.openscale.core.data.InputFieldType
import com.health.openscale.core.data.Measurement
import com.health.openscale.core.data.MeasurementSource
import com.health.openscale.core.data.MeasurementType
import com.health.openscale.core.data.MeasurementValue
import com.health.openscale.core.data.UnitType
import com.health.openscale.core.data.bands
import com.health.openscale.core.data.formula
import com.health.openscale.core.data.validRange
import com.health.openscale.core.model.MeasurementValueWithType
import com.health.openscale.core.model.MeasurementWithValues
import com.health.openscale.core.model.UserEvaluationContext
import com.health.openscale.core.service.ScannedDeviceInfo
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/**
 * Which normal and valid range applies to a value (user > scale > app) and how it is
 * evaluated: band selection, formulas, unit conversion, results in the type's own unit.
 */
class MeasurementEvaluationUseCasesTest {

    private class FakeScale(vararg types: MeasurementType.Key<*>) : ScaleDeviceHandler() {
        override val models = listOf(
            DeviceSupport(
                id = "test.scale", displayName = "Test", capabilities = emptySet(), implemented = emptySet(),
                measurementTypes = types.toList(),
            )
        )
        override fun supportFor(device: ScannedDeviceInfo): DeviceSupport? = null
    }

    private val scaleFat = MeasurementType.BODY_FAT.refine(
        validRange = validRange(5f..50f),
        evaluation = bands(UnitType.PERCENT) { any(0..120, 30f, 40f) },
    )
    private val useCases = MeasurementEvaluationUseCases(ScaleRegistry(listOf(FakeScale(scaleFat))))

    private val measuredAt = LocalDate.of(2025, 6, 1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private fun person(gender: GenderType = GenderType.MALE, age: Int = 30, heightCm: Float = 180f) = UserEvaluationContext(
        gender = gender,
        heightCm = heightCm,
        birthDateMillis = LocalDate.of(2025 - age, 1, 1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli(),
    )

    private var nextId = 1
    private fun type(key: MeasurementType.Key<*>, unit: UnitType = key.defaultUnit, override: Evaluation.Bands? = null) =
        type(key, unit, override?.let(EvaluationChoice::Custom))

    private fun type(key: MeasurementType.Key<*>, unit: UnitType, choice: EvaluationChoice?) =
        MeasurementType(id = nextId++, identity = key.identity, unit = unit, inputType = key.inputType, evaluationOverride = choice)

    private fun measurement(source: MeasurementSource = MeasurementSource.Manual, vararg values: Pair<MeasurementType, Float>) =
        MeasurementWithValues(
            measurement = Measurement(id = 1, userId = 1, timestamp = measuredAt, source = source),
            values = values.map { (t, v) ->
                MeasurementValueWithType(
                    MeasurementValue(measurementId = 1, typeId = t.id,
                        floatValue = v.takeIf { t.inputType == InputFieldType.FLOAT },
                        intValue = v.toInt().takeIf { t.inputType == InputFieldType.INT }),
                    t,
                )
            },
        )

    private fun eval(type: MeasurementType, value: Float, ctx: UserEvaluationContext = person(), m: MeasurementWithValues = measurement()) =
        useCases.evaluate(type, value, ctx, m)

    // ---- app reference ranges (same results as before the generic evaluator) -------------------

    @Test
    fun `bmi band boundaries are inclusive`() {
        val bmi = type(MeasurementType.BMI)
        assertThat(eval(bmi, 18.4f)!!.state).isEqualTo(EvaluationState.LOW)
        assertThat(eval(bmi, 18.5f)!!.state).isEqualTo(EvaluationState.NORMAL)
        assertThat(eval(bmi, 25.0f)!!.state).isEqualTo(EvaluationState.NORMAL)
        assertThat(eval(bmi, 25.1f)!!.state).isEqualTo(EvaluationState.HIGH)
        val r = eval(bmi, 22f)!!
        assertThat(r.lowLimit).isWithin(1e-3f).of(18.5f)
        assertThat(r.highLimit).isWithin(1e-3f).of(25f)
    }

    @Test
    fun `child bands differ from adult ones and ages without a band are undefined`() {
        val bmi = type(MeasurementType.BMI)
        assertThat(eval(bmi, 17f, person(age = 5))!!.state).isEqualTo(EvaluationState.HIGH)
        val r = eval(bmi, 20f, person(age = 4))!!
        assertThat(r.state).isEqualTo(EvaluationState.UNDEFINED)
        assertThat(r.lowLimit.isNaN()).isTrue()
    }

    @Test
    fun `lower bmi limit of children is the 15th percentile for both sexes`() {
        val bmi = type(MeasurementType.BMI)
        // WHO 2007, 10 years 0 months, P15: boys 14.875, girls 14.782
        assertThat(eval(bmi, 15f, person(age = 10))!!.state).isEqualTo(EvaluationState.NORMAL)
        assertThat(eval(bmi, 14.8f, person(age = 10))!!.state).isEqualTo(EvaluationState.LOW)
        assertThat(eval(bmi, 15f, person(GenderType.FEMALE, age = 10))!!.state).isEqualTo(EvaluationState.NORMAL)
    }

    @Test
    fun `gender selects its own band`() {
        val fat = type(MeasurementType.BODY_FAT)
        assertThat(eval(fat, 17f, person(GenderType.MALE, 25))!!.state).isEqualTo(EvaluationState.NORMAL)
        assertThat(eval(fat, 17f, person(GenderType.FEMALE, 25))!!.state).isEqualTo(EvaluationState.LOW)
        val whr = type(MeasurementType.WHR)
        assertThat(eval(whr, 0.87f, person(GenderType.MALE, 40))!!.state).isEqualTo(EvaluationState.NORMAL)
        assertThat(eval(whr, 0.87f, person(GenderType.FEMALE, 40))!!.state).isEqualTo(EvaluationState.HIGH)
    }

    @Test
    fun `Gallagher equations reproduce the paper's tables 4 and 5`() {
        fun range(f: Evaluation.Formula, g: GenderType, age: Int) = f.range(EvaluationSubject(age, g, 170f))!!
        // (age, women low..high, men low..high) at BMI 18.5..25 as printed; the printed equation gives
        // up to 0.53 more than its own table (women 50 y: 34.53 vs 34), hence the tolerance
        val table4 = listOf(Triple(30, 21f to 33f, 8f to 20f), Triple(50, 23f to 34f, 11f to 22f), Triple(70, 24f to 36f, 13f to 25f))
        val table5 = listOf(Triple(30, 25f to 35f, 13f to 23f), Triple(50, 25f to 35f, 13f to 24f), Triple(70, 25f to 36f, 14f to 24f))
        listOf(EvaluationReferenceTables.bodyFat to table4, EvaluationReferenceTables.bodyFatAsian to table5).forEach { (f, table) ->
            table.forEach { (age, women, men) ->
                listOf(GenderType.FEMALE to women, GenderType.MALE to men).forEach { (g, expected) ->
                    val r = range(f, g, age)
                    assertThat(r.start).isWithin(0.6f).of(expected.first)
                    assertThat(r.endInclusive).isWithin(0.6f).of(expected.second)
                }
            }
        }
        assertThat(EvaluationReferenceTables.bodyFat.range(EvaluationSubject(17, GenderType.MALE, 170f))).isNull()
    }

    @Test
    fun `types without an evaluation are not evaluated`() {
        assertThat(eval(type(MeasurementType.BONE), 3f)).isNull()
        assertThat(eval(type(MeasurementType.HIPS), 100f)).isNull()
    }

    // ---- weight: formula by default, own bands replace it ----------------------------------------

    @Test
    fun `weight is judged against the normal BMI range at the user's height`() {
        // 180 cm male, 30 years: h^2 = 3.24, BMI 18.5..25 → 59.9 .. 81.0 kg
        val weight = type(MeasurementType.WEIGHT)
        assertThat(eval(weight, 70f)!!.state).isEqualTo(EvaluationState.NORMAL)
        assertThat(eval(weight, 59f)!!.state).isEqualTo(EvaluationState.LOW)
        assertThat(eval(weight, 85f)!!.state).isEqualTo(EvaluationState.HIGH)
    }

    @Test
    fun `weight limits come back in the user's unit`() {
        val r = eval(type(MeasurementType.WEIGHT, UnitType.LB), 154.3f)!!
        assertThat(r.state).isEqualTo(EvaluationState.NORMAL)
        assertThat(r.lowLimit).isWithin(0.1f).of(132.1f)   // 59.9 kg
        assertThat(r.highLimit).isWithin(0.1f).of(178.6f)  // 81.0 kg
    }

    @Test
    fun `own kg bands replace the weight formula`() {
        val own = bands(UnitType.KG) { any(18..99, 50f, 60f) }
        val weight = type(MeasurementType.WEIGHT, override = own)
        assertThat(eval(weight, 70f)!!.state).isEqualTo(EvaluationState.HIGH)
        assertThat(eval(type(MeasurementType.WEIGHT, override = null), 70f)!!.state).isEqualTo(EvaluationState.NORMAL)
    }

    // ---- composition stored as a mass ------------------------------------------------------------

    @Test
    fun `fat stored in kg is compared as a percentage of the measured weight`() {
        val weight = type(MeasurementType.WEIGHT)
        val fatKg = type(MeasurementType.BODY_FAT, UnitType.KG)
        // 13.5 kg of 90 kg = 15 % → normal for a 30-year-old man (Gallagher: 8.24..19.61 %)
        val m = measurement(MeasurementSource.Manual, weight to 90f, fatKg to 13.5f)
        val r = useCases.evaluate(fatKg, 13.5f, person(), m)!!
        assertThat(r.state).isEqualTo(EvaluationState.NORMAL)
        assertThat(r.lowLimit).isWithin(0.01f).of(7.42f)   // 8.24 % of 90 kg
        assertThat(r.highLimit).isWithin(0.01f).of(17.65f) // 19.61 % of 90 kg
    }

    @Test
    fun `fat stored in kg without a weight is undefined`() {
        val fatKg = type(MeasurementType.BODY_FAT, UnitType.KG)
        assertThat(eval(fatKg, 13.5f)!!.state).isEqualTo(EvaluationState.UNDEFINED)
    }

    // ---- layers ---------------------------------------------------------------------------------

    @Test
    fun `the measuring scale's bands win over the app's, the user's over both`() {
        val fat = type(MeasurementType.BODY_FAT)
        val fromScale = measurement(MeasurementSource.Ble("test.scale"))
        assertThat(eval(fat, 35f, m = measurement())!!.state).isEqualTo(EvaluationState.HIGH)
        assertThat(eval(fat, 35f, m = fromScale)!!.state).isEqualTo(EvaluationState.NORMAL)

        val own = type(MeasurementType.BODY_FAT, override = bands(UnitType.PERCENT) { any(0..120, 10f, 20f) })
        assertThat(eval(own, 35f, m = fromScale)!!.state).isEqualTo(EvaluationState.HIGH)
    }

    @Test
    fun `another scale or an unknown one does not change anything`() {
        val fat = type(MeasurementType.BODY_FAT)
        assertThat(eval(fat, 35f, m = measurement(MeasurementSource.Ble("other.scale")))!!.state)
            .isEqualTo(EvaluationState.HIGH)
    }

    @Test
    fun `device types are only defined with the scale that declares them`() {
        val shift = MeasurementType.devicePercent(
            "test.shift", R.string.measurement_type_body_fat,
            validRange = validRange(-10f..10f),
            evaluation = bands(UnitType.PERCENT) { any(0..120, -3f, 3f) },
        )
        val useCases = MeasurementEvaluationUseCases(ScaleRegistry(listOf(FakeScale(shift))))
        val row = MeasurementType(id = 99, identity = shift.identity, unit = UnitType.PERCENT)
        val fromScale = measurement(MeasurementSource.Ble("test.scale"))

        assertThat(useCases.evaluate(row, -5f, person(), fromScale)!!.state).isEqualTo(EvaluationState.LOW)
        assertThat(useCases.isPlausible(row, -5f, fromScale.measurement.source, null)).isTrue()

        val manual = measurement(MeasurementSource.Csv)
        assertThat(useCases.evaluate(row, -5f, person(), manual)).isNull()
        assertThat(useCases.isPlausible(row, -500f, MeasurementSource.Csv, null)).isTrue()
    }

    // ---- formulas -------------------------------------------------------------------------------

    @Test
    fun `a formula reads other values of the measurement in their wire unit`() {
        val byWeight = MeasurementType.BODY_FAT.refine(
            evaluation = formula(UnitType.PERCENT, R.string.eval_formula_weight_bmi) { s ->
                val kg = s[MeasurementType.WEIGHT] ?: return@formula null
                if (kg > 100f) 25f..35f else 10f..20f
            },
        )
        val useCases = MeasurementEvaluationUseCases(ScaleRegistry(listOf(FakeScale(byWeight))))
        val weightLb = type(MeasurementType.WEIGHT, UnitType.LB)
        val fat = type(MeasurementType.BODY_FAT)

        val heavy = measurement(MeasurementSource.Ble("test.scale"), weightLb to 242.5f, fat to 30f) // 110 kg
        assertThat(useCases.evaluate(fat, 30f, person(), heavy)!!.state).isEqualTo(EvaluationState.NORMAL)

        val light = measurement(MeasurementSource.Ble("test.scale"), weightLb to 176.4f, fat to 30f) // 80 kg
        assertThat(useCases.evaluate(fat, 30f, person(), light)!!.state).isEqualTo(EvaluationState.HIGH)

        val noWeight = measurement(MeasurementSource.Ble("test.scale"), fat to 30f)
        assertThat(useCases.evaluate(fat, 30f, person(), noWeight)!!.state).isEqualTo(EvaluationState.UNDEFINED)
    }

    // ---- valid ranges ---------------------------------------------------------------------------

    @Test
    fun `valid range comes from the scale, else from the key`() {
        val fromScale = MeasurementSource.Ble("test.scale")
        assertThat(useCases.validRangeFor(MeasurementType.BODY_FAT, fromScale)).isEqualTo(scaleFat.validRange)
        assertThat(useCases.validRangeFor(MeasurementType.BODY_FAT, MeasurementSource.Manual))
            .isEqualTo(MeasurementType.BODY_FAT.validRange)
    }

    @Test
    fun `plausibility is checked in the type's unit`() {
        val fat = type(MeasurementType.BODY_FAT)
        assertThat(useCases.isPlausible(fat, 80f, MeasurementSource.Manual, null)).isFalse()
        assertThat(useCases.isPlausible(fat, 30f, MeasurementSource.Manual, null)).isTrue()
        assertThat(useCases.isPlausible(fat, 55f, MeasurementSource.Ble("test.scale"), null)).isFalse()

        // 80 kg of 100 kg = 80 % → implausible; without a weight it cannot be checked
        val fatKg = type(MeasurementType.BODY_FAT, UnitType.KG)
        assertThat(useCases.isPlausible(fatKg, 80f, MeasurementSource.Manual, 100f)).isFalse()
        assertThat(useCases.isPlausible(fatKg, 80f, MeasurementSource.Manual, null)).isTrue()

        val weight = type(MeasurementType.WEIGHT)
        assertThat(useCases.isPlausible(weight, 0f, MeasurementSource.Manual, null)).isFalse()
        assertThat(useCases.isPlausible(weight, -1f, MeasurementSource.Manual, null)).isFalse()
    }

    @Test
    fun `an unknown picked option falls back to the default`() {
        val picked = type(MeasurementType.WEIGHT, UnitType.KG, EvaluationChoice.Predefined("removed_formula"))
        assertThat(eval(picked, 70f)!!.state).isEqualTo(EvaluationState.NORMAL)
    }

    @Test
    fun `picked weight formulas apply their own BMI range`() {
        val ageAdjusted = type(MeasurementType.WEIGHT, UnitType.KG, EvaluationChoice.Predefined("bmi_age_nrc"))
        // 50 years: BMI 22..27 → 71.3 .. 87.5 kg
        assertThat(eval(ageAdjusted, 70f, person(age = 50))!!.state).isEqualTo(EvaluationState.LOW)
        assertThat(eval(ageAdjusted, 70f, person(age = 17))!!.state).isEqualTo(EvaluationState.UNDEFINED)

        val asian = type(MeasurementType.WEIGHT, UnitType.KG, EvaluationChoice.Predefined("bmi_asian_who"))
        // BMI 18.5..23 → 59.9 .. 74.5 kg
        assertThat(eval(asian, 76f)!!.state).isEqualTo(EvaluationState.HIGH)
    }

    @Test
    fun `bmi offers the same formulas as weight`() {
        val asian = type(MeasurementType.BMI, UnitType.NONE, EvaluationChoice.Predefined("bmi_asian_who"))
        assertThat(eval(asian, 24f)!!.state).isEqualTo(EvaluationState.HIGH)
        assertThat(eval(type(MeasurementType.BMI), 24f)!!.state).isEqualTo(EvaluationState.NORMAL)
        assertThat(MeasurementType.BMI.evaluationOptions.map { it.id })
            .containsExactlyElementsIn(MeasurementType.WEIGHT.evaluationOptions.map { it.id })
    }

    @Test
    fun `picking none turns the default off`() {
        val weight = type(MeasurementType.WEIGHT, UnitType.KG, EvaluationChoice.None)
        assertThat(eval(weight, 200f)).isNull()
        assertThat(useCases.isEvaluated(weight, MeasurementSource.Manual)).isFalse()
        assertThat(useCases.normalRangeOf(weight, person(), measurement())).isNull()
    }

    @Test
    fun `the normal range comes in the unit of the type`() {
        // BMI 18.5..25 at 180 cm → 59.9 .. 81 kg
        val pounds = useCases.normalRangeOf(type(MeasurementType.WEIGHT, UnitType.LB), person(), measurement())!!
        assertThat(pounds.start).isWithin(0.2f).of(132.1f)
        assertThat(pounds.endInclusive).isWithin(0.2f).of(178.6f)

        val adultsOnly = type(MeasurementType.WEIGHT, UnitType.KG, EvaluationChoice.Predefined("bmi_age_nrc"))
        assertThat(useCases.normalRangeOf(adultsOnly, person(age = 17), measurement())).isNull()
        assertThat(useCases.isEvaluated(adultsOnly, MeasurementSource.Manual)).isTrue()
    }
}
