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
package com.health.openscale.core.service

import androidx.annotation.VisibleForTesting
import com.health.openscale.core.data.ActivityLevel
import com.health.openscale.core.data.BmrFormulaOption
import com.health.openscale.core.data.GenderType
import com.health.openscale.core.data.MeasurementType
import com.health.openscale.core.data.MeasurementValue
import com.health.openscale.core.data.UnitType
import com.health.openscale.core.data.User
import com.health.openscale.core.database.MeasurementDao
import com.health.openscale.core.database.MeasurementTypeDao
import com.health.openscale.core.database.MeasurementValueDao
import com.health.openscale.core.database.UserDao
import com.health.openscale.core.utils.CalculationUtils
import com.health.openscale.core.utils.ConverterUtils
import com.health.openscale.core.utils.LogManager
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.first

/**
 * Computes and persists derived measurement values (BMI, WHR, WHtR, BMR, TDEE, fat caliper)
 * for a measurement. Extracted from [com.health.openscale.core.database.DatabaseRepository]
 * to keep the repository focused on persistence. Operates directly on the DAOs.
 */
@Singleton
class DerivedValuesCalculator @Inject constructor(
    private val userDao: UserDao,
    private val measurementDao: MeasurementDao,
    private val measurementTypeDao: MeasurementTypeDao,
    private val measurementValueDao: MeasurementValueDao
) {

    suspend fun recalculateDerivedValuesForMeasurement(measurementId: Int) {
        val measurement = measurementDao.getMeasurementById(measurementId) ?: return
        val user = userDao.getById(measurement.userId).first() ?: return
        val types = measurementTypeDao.getAll().first()
        val stored = measurementValueDao.getValuesForMeasurement(measurementId).first()

        derive(stored, types, user, measurement.timestamp).forEach { (key, value) ->
            val typeId = types.find { it.key == key }?.id ?: return@forEach
            val row = stored.find { it.typeId == typeId }
            when {
                value == null -> row?.let { measurementValueDao.deleteById(it.id) }
                row == null -> measurementValueDao.insert(
                    MeasurementValue(measurementId = measurementId, typeId = typeId, floatValue = value)
                )
                row.floatValue != value -> measurementValueDao.update(row.copy(floatValue = value))
            }
        }
        LogManager.d(TAG, "Recalculated derived values for measurement $measurementId.")
    }

    // --- Calculation helper functions (pure; in companion object, @VisibleForTesting for unit tests) ---
    companion object {
    private const val TAG = "DerivedValues"
    private const val CALC_PROCESS_TAG = "DerivedValuesProcess"

    /**
     * The values that follow from [values], rounded as they are stored; null if an input is missing.
     *
     * A BMR among [values] stays and is not part of the result: it was calculated with the chosen
     * formula when the measurement was saved (MeasurementTransformationUseCase). Mifflin-St Jeor
     * only fills in for rows that arrive without one, e.g. from a CSV import or the ContentProvider.
     */
    fun derive(
        values: List<MeasurementValue>,
        types: List<MeasurementType>,
        user: User,
        timestamp: Long,
    ): Map<MeasurementType.Key<*>, Float?> {
        fun input(key: MeasurementType.Key<*>, unit: UnitType): Float? {
            val type = types.find { it.key == key } ?: return null
            val value = values.find { it.typeId == type.id }?.floatValue ?: return null
            return ConverterUtils.convertFloatValueUnit(value, type.unit, unit)
        }

        val weightKg = input(MeasurementType.WEIGHT, UnitType.KG)
        val waistCm = input(MeasurementType.WAIST, UnitType.CM)
        val ageYears = CalculationUtils.ageOn(dateMillis = timestamp, birthDateMillis = user.birthDate)
        val givenBmr = input(MeasurementType.BMR, UnitType.KCAL)
        val bmr = givenBmr ?: processBmrCalculation(weightKg, user.heightCm, ageYears, user.gender)

        return buildMap {
            put(MeasurementType.BMI, processBmiCalculation(weightKg, user.heightCm))
            put(MeasurementType.WHR, processWhrCalculation(waistCm, input(MeasurementType.HIPS, UnitType.CM)))
            put(MeasurementType.WHTR, processWhtrCalculation(waistCm, user.heightCm))
            if (givenBmr == null && bmr != null) put(MeasurementType.BMR, bmr)
            put(MeasurementType.TDEE, processTDEECalculation(bmr, user.activityLevel))
            put(
                MeasurementType.CALIPER,
                processFatCaliperCalculation(
                    caliper1Cm = input(MeasurementType.CALIPER_1, UnitType.CM),
                    caliper2Cm = input(MeasurementType.CALIPER_2, UnitType.CM),
                    caliper3Cm = input(MeasurementType.CALIPER_3, UnitType.CM),
                    ageYears = ageYears,
                    gender = user.gender,
                )
            )
        }.mapValues { (_, value) -> value?.let { CalculationUtils.roundTo(it) } }
    }


    @VisibleForTesting
    internal fun processBmiCalculation(weightKg: Float?, heightCm: Float?): Float? {
        //LogManager.v(CALC_PROCESS_TAG, "Processing BMI: weight=$weightKg kg, height=$heightCm cm")
        return if (weightKg != null && weightKg > 0f && heightCm != null && heightCm > 0f) {
            val heightM = heightCm / 100f
            weightKg / (heightM * heightM)
        } else {
            //LogManager.d(CALC_PROCESS_TAG, "BMI calculation skipped: Missing or invalid weight/height.")
            null
        }
    }

    @VisibleForTesting
    internal fun processWhrCalculation(waistCm: Float?, hipsCm: Float?): Float? {
       // LogManager.v(CALC_PROCESS_TAG, "Processing WHR: waist=$waistCm cm, hips=$hipsCm cm")
        return if (waistCm != null && waistCm > 0f && hipsCm != null && hipsCm > 0f) {
            waistCm / hipsCm
        } else {
            //LogManager.d(CALC_PROCESS_TAG, "WHR calculation skipped: Missing or invalid waist/hips measurements.")
            null
        }
    }

    @VisibleForTesting
    internal fun processWhtrCalculation(waistCm: Float?, bodyHeightCm: Float?): Float? {
       // LogManager.v(CALC_PROCESS_TAG, "Processing WHTR: waist=$waistCm cm, bodyHeight=$bodyHeightCm cm")
        return if (waistCm != null && waistCm > 0f && bodyHeightCm != null && bodyHeightCm > 0f) {
            waistCm / bodyHeightCm
        } else {
            //LogManager.d(CALC_PROCESS_TAG, "WHTR calculation skipped: Missing or invalid waist/body height measurements.")
            null
        }
    }

    @VisibleForTesting
    internal fun processBmrCalculation(
        weightKg: Float?,
        heightCm: Float?,
        ageYears: Int,
        gender: GenderType,
        formula: BmrFormulaOption = BmrFormulaOption.MIFFLIN_ST_JEOR,
        lbmKg: Float? = null,
    ): Float? {
       // LogManager.v(CALC_PROCESS_TAG, "Processing BMR: weight=$weightKg kg, height=$heightCm cm, age=$ageYears, gender=$gender")

        if (weightKg == null || weightKg <= 0f ||
            heightCm == null || heightCm <= 0f ||
            ageYears !in 1..120
        ) {
            LogManager.d(CALC_PROCESS_TAG, "BMR calculation skipped: Missing/invalid weight, height or age ($ageYears).")
            return null
        }

        return when {
            // Without a lean body mass Katch-McArdle has nothing to work with; Mifflin-St Jeor steps in.
            formula == BmrFormulaOption.KATCH_MCARDLE && lbmKg != null && lbmKg > 0f -> 370.0f + 21.6f * lbmKg
            formula == BmrFormulaOption.HARRIS_BENEDICT_REVISED -> when (gender) {
                GenderType.MALE   -> 88.362f + (13.397f * weightKg) + (4.799f * heightCm) - (5.677f * ageYears)
                GenderType.FEMALE -> 447.593f + (9.247f * weightKg) + (3.098f * heightCm) - (4.330f * ageYears)
            }
            else -> when (gender) {
                GenderType.MALE   -> (10.0f * weightKg) + (6.25f * heightCm) - (5.0f * ageYears) + 5.0f
                GenderType.FEMALE -> (10.0f * weightKg) + (6.25f * heightCm) - (5.0f * ageYears) - 161.0f
            }
        }
    }

    @VisibleForTesting
    internal fun processTDEECalculation(bmr: Float?, activityLevel: ActivityLevel?): Float? {
       // LogManager.v(CALC_PROCESS_TAG, "Processing TDEE: BMR=$bmr, ActivityLevel=$activityLevel")
        if (bmr == null || bmr <= 0f || activityLevel == null) {
            LogManager.d(CALC_PROCESS_TAG, "TDEE calculation skipped: Missing or invalid BMR or activity level.")
            return null
        }

        val activityFactor = when (activityLevel) {
            ActivityLevel.SEDENTARY -> 1.2f
            ActivityLevel.MILD -> 1.375f
            ActivityLevel.MODERATE -> 1.55f
            ActivityLevel.HEAVY -> 1.725f
            ActivityLevel.EXTREME -> 1.9f
        }
        return bmr * activityFactor
    }


    @VisibleForTesting
    internal fun processFatCaliperCalculation(
        caliper1Cm: Float?,
        caliper2Cm: Float?,
        caliper3Cm: Float?,
        ageYears: Int,
        gender: GenderType
    ): Float? {
       // LogManager.v(CALC_PROCESS_TAG, "Processing Fat Caliper: c1=$caliper1Cm cm, c2=$caliper2Cm cm, c3=$caliper3Cm cm, age=$ageYears, gender=$gender")

        if (caliper1Cm == null || caliper1Cm <= 0f ||
            caliper2Cm == null || caliper2Cm <= 0f ||
            caliper3Cm == null || caliper3Cm <= 0f
        ) {
            //LogManager.d(CALC_PROCESS_TAG, "Fat Caliper calculation skipped: One or more caliper values are missing or zero.")
            return null
        }

        if (ageYears <= 0) {
            LogManager.w(CALC_PROCESS_TAG, "Fat Caliper calculation skipped: Invalid age ($ageYears).")
            return null
        }

        // Sum of skinfolds in millimeters
        val sumSkinfoldsMm = (caliper1Cm + caliper2Cm + caliper3Cm) * 10.0f
        // LogManager.v(CALC_PROCESS_TAG, "Sum of skinfolds (S): $sumSkinfoldsMm mm")

        // Choose constants based on gender
        val k0: Float
        val k1: Float
        val k2: Float
        val ka: Float

        when (gender) {
            GenderType.MALE -> {
                k0 = 1.10938f
                k1 = 0.0008267f
                k2 = 0.0000016f
                ka = 0.0002574f
            }
            GenderType.FEMALE -> {
                k0 = 1.0994921f
                k1 = 0.0009929f
                k2 = 0.0000023f
                ka = 0.0001392f
            }
        }

        val bodyDensity =
            k0 - (k1 * sumSkinfoldsMm) + (k2 * sumSkinfoldsMm * sumSkinfoldsMm) - (ka * ageYears)
        //LogManager.v(CALC_PROCESS_TAG, "Calculated Body Density (BD): $bodyDensity")

        if (bodyDensity <= 0f) {
            LogManager.w(CALC_PROCESS_TAG, "Invalid Body Density calculated: $bodyDensity.")
            return null
        }

        val fatPercentage = (4.95f / bodyDensity - 4.5f) * 100.0f
        //LogManager.v(CALC_PROCESS_TAG, "Calculated Fat Percentage from BD: $fatPercentage %")

        return fatPercentage.takeIf { it in 1.0f..70.0f } ?: run {
            //LogManager.w(CALC_PROCESS_TAG, "Calculated Fat Percentage ($fatPercentage%) is outside the expected physiological range (1–70%).")
            fatPercentage
        }
    }
    }
}
