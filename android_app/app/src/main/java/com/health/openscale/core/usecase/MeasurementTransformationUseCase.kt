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

import com.health.openscale.core.data.BmrFormulaOption
import com.health.openscale.core.data.BodyFatFormulaOption
import com.health.openscale.core.data.BodyWaterFormulaOption
import com.health.openscale.core.data.FormulaOption
import com.health.openscale.core.data.GenderType
import com.health.openscale.core.data.InputFieldType
import com.health.openscale.core.data.LbmFormulaOption
import com.health.openscale.core.data.Measurement
import com.health.openscale.core.data.MeasurementType
import com.health.openscale.core.data.MeasurementValue
import com.health.openscale.core.data.SelectedFormulas
import com.health.openscale.core.data.UnitType
import com.health.openscale.core.data.User
import com.health.openscale.core.data.WeightUnit
import com.health.openscale.core.facade.SettingsFacade
import com.health.openscale.core.model.MeasurementWithValues
import com.health.openscale.core.service.DerivedValuesCalculator
import com.health.openscale.core.utils.CalculationUtils
import com.health.openscale.core.utils.ConverterUtils
import com.health.openscale.core.utils.LogManager
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.first

/** @property missing the values the formula would still need, if the weight is there. */
data class FormulaPreview(val option: FormulaOption, val value: Float?, val missing: List<MeasurementType.Key<*>>)

/**
 * A use case responsible for transforming raw incoming measurements based on
 * business logic like "Assisted Weighing" or "Smart User Assignment".
 * It prepares the data for the final save operation.
 */
@Singleton
class MeasurementTransformationUseCase @Inject constructor(
    private val settings: SettingsFacade,
    private val userUseCases: UserUseCases,
    private val query: MeasurementQueryUseCases
) {

    /**
     * The row id of the WEIGHT type. Resolved from the database — the pre-16 code compared
     * MeasurementValue.typeId against the enum's ordinal, which only worked because WEIGHT
     * happened to be seeded as row 1.
     */
    private suspend fun weightTypeId(): Int? =
        query.getAllMeasurementTypes().first().find { it.key == MeasurementType.WEIGHT }?.id

    /**
     * Transforms a measurement by applying "Assisted Weighing" logic.
     * It calculates the weight difference and returns the new list of values.
     *
     * @return A new list containing only the calculated difference value.
     */
    suspend fun applyAssistedWeighing(
        measurement: Measurement,
        totalWeightValues: List<MeasurementValue>,
        referenceUser: User
    ): List<MeasurementValue> {
        val weightTypeId = weightTypeId() ?: return totalWeightValues
        val totalWeight = totalWeightValues.find { it.typeId == weightTypeId }?.floatValue ?: 0f
        val lastReferenceWeight = query.getMeasurementsForUser(referenceUser.id).first()
            .firstNotNullOfOrNull { m -> m.values.find { v -> v.type.key == MeasurementType.WEIGHT }?.value?.floatValue } ?: 0f

        val diffWeight = totalWeight - lastReferenceWeight
        val diffWeightMeasurementValue = MeasurementValue(
            typeId = weightTypeId,
            floatValue = diffWeight,
            measurementId = measurement.id // placeholder
        )

        LogManager.i("MeasurementTransformation", "Assisted Weighing: Total=$totalWeight, Ref=$lastReferenceWeight, Diff=$diffWeight.")
        return listOf(diffWeightMeasurementValue)
    }

    /**
     * Transforms a standard measurement by applying "Smart User Assignment" logic if enabled.
     * It determines the correct user or decides to ignore the measurement.
     *
     * @return The (potentially modified) Measurement object, or null if the measurement should be ignored.
     */
    suspend fun applySmartUserAssignment(
        measurement: Measurement,
        values: List<MeasurementValue>
    ): Measurement? {
        val isSmartAssignment = settings.isSmartAssignmentEnabled.first()
        if (!isSmartAssignment) {
            return measurement
        }

        val newWeight = weightTypeId()?.let { id -> values.find { it.typeId == id } }?.floatValue
        if (newWeight == null) {
            return measurement // No weight to assign, save as is
        }

        // 1. Find candidates
        val allUsers = userUseCases.observeAllUsers().first()
        val userDiffs = allUsers.mapNotNull { user ->
            val lastWeight = query.getMeasurementsForUser(user.id).first()
                .firstNotNullOfOrNull { m -> m.values.find { v -> v.type.key == MeasurementType.WEIGHT }?.value?.floatValue }

            if (lastWeight != null && lastWeight > 0) {
                val diffPercent = (abs(newWeight - lastWeight) / lastWeight) * 100
                LogManager.d("SmartAssignment", "User ${user.name}: last weight=$lastWeight, new=$newWeight, diff=${diffPercent.roundToInt()}%")
                Triple(user, lastWeight, diffPercent)
            } else {
                null
            }
        }

        if (userDiffs.isEmpty()) {
            LogManager.i("SmartAssignment", "No users with previous weight found. Assigning to current user.")
            return measurement
        }

        // 2. Find best candidate
        val bestMatch = userDiffs.minByOrNull { it.third }!!

        // 3. Plausibility check
        val tolerancePercent = settings.smartAssignmentTolerancePercent.first()
        val ignoreOutsideTolerance = settings.smartAssignmentIgnoreOutsideTolerance.first()

        val winningUser: User? = if (bestMatch.third <= tolerancePercent) {
            bestMatch.first
        } else {
            if (ignoreOutsideTolerance) null else allUsers.find { it.id == measurement.userId }
        }

        // 4. Return result
        return if (winningUser != null) {
            LogManager.i("SmartAssignment", "Assigning measurement to ${winningUser.name}.")
            measurement.copy(userId = winningUser.id)
        } else {
            LogManager.i("SmartAssignment", "Ignoring measurement as no user is within tolerance.")
            null // Signal to ignore
        }
    }

    /**
     * Apply selected body-composition formulas for the given measurement.
     *
     * Rules:
     * - If a formula is OFF → leave values untouched (no overwrite, no insert).
     * - If a formula is ON  → overwrite existing value; insert a new value if missing.
     * - If computed result is null → do not insert; keep existing value as-is.
     *
     * No DB I/O here; caller persists via CRUD.
     */
    suspend fun applySelectedFormulasForMeasurement(
        measurement: Measurement,
        values: List<MeasurementValue>
    ): List<MeasurementValue> = applyFormulas(measurement, values, settings.selectedFormulas.first())

    private suspend fun applyFormulas(
        measurement: Measurement,
        values: List<MeasurementValue>,
        formulas: SelectedFormulas,
    ): List<MeasurementValue> {
        val (bfOpt, bwOpt, lbmOpt, bmrOpt) = formulas

        val user  = userUseCases.observeUserById(measurement.userId).first() ?: return values
        val types = query.getAllMeasurementTypes().first()
        val byKey = types.associateBy { it.key }

        // Anchor: weight (in kg)
        val weightType = byKey[MeasurementType.WEIGHT] ?: return values
        val weightVal  = values.find { it.typeId == weightType.id }?.floatValue ?: return values
        val weightKg   = when (weightType.unit) {
            UnitType.KG -> weightVal
            UnitType.LB -> ConverterUtils.toKilogram(weightVal, WeightUnit.LB)
            UnitType.ST -> ConverterUtils.toKilogram(weightVal, WeightUnit.ST)
            else        -> return values
        }

        val heightCm = user.heightCm.toDouble().takeIf { it > 0.0 } ?: return values
        val ageYears = CalculationUtils.ageOn(measurement.timestamp, user.birthDate)
        val isMale   = user.gender == GenderType.MALE

        // BMI (prefer provided, otherwise compute)
        val bmiType = byKey[MeasurementType.BMI]
        val bmiProvided = bmiType?.let { t -> values.find { it.typeId == t.id }?.floatValue }
        val bmi = bmiProvided?.toDouble() ?: run {
            val hM = heightCm / 100.0
            weightKg / (hM.pow(2.0))
        }

        val out = values.toMutableList()

        // Helper: overwrite existing or insert new value if missing (only if newValue != null)
        fun upsertFloat(type: MeasurementType, newValue: Float?) {
            if (newValue == null) return
            val idx = out.indexOfFirst { it.typeId == type.id }
            if (idx >= 0) {
                out[idx] = out[idx].copy(floatValue = newValue)
            } else {
                // Insert new row only when we have a concrete value
                out.add(
                    MeasurementValue(
                        id = 0,
                        measurementId = measurement.id, // 0 for new; CRUD layer will set final id
                        typeId = type.id,
                        floatValue = newValue
                    )
                )
            }
        }

        // --- BODY FAT (%)
        byKey[MeasurementType.BODY_FAT]?.let { type ->
            if (bfOpt != BodyFatFormulaOption.OFF) {
                val bf = when (bfOpt) {
                    BodyFatFormulaOption.US_NAVY -> {
                        val waistIn = values.find { it.typeId == byKey[MeasurementType.WAIST]?.id }?.let {
                            it.floatValue?.let { value ->
                                ConverterUtils.convertFloatValueUnit(value, byKey[MeasurementType.WAIST]!!.unit, UnitType.INCH)
                            }
                        }
                        val neckIn = values.find { it.typeId == byKey[MeasurementType.NECK]?.id }?.let {
                            it.floatValue?.let { value ->
                                ConverterUtils.convertFloatValueUnit(value, byKey[MeasurementType.NECK]!!.unit, UnitType.INCH)
                            }
                        }
                        val heightIn = (heightCm / 2.54).toFloat()

                        if (waistIn != null && waistIn > 0f && neckIn != null && neckIn > 0f && heightIn > 0f) {
                            if (isMale) {
                                val diff = waistIn - neckIn
                                if (diff > 0f) {
                                    86.010f * log10(diff) - 70.041f * log10(heightIn) + 36.76f
                                } else null
                            } else {
                                val hipsIn = values.find { it.typeId == byKey[MeasurementType.HIPS]?.id }?.let {
                                    it.floatValue?.let { value ->
                                        ConverterUtils.convertFloatValueUnit(value, byKey[MeasurementType.HIPS]!!.unit, UnitType.INCH)
                                    }
                                }
                                if (hipsIn != null && hipsIn > 0f) {
                                    val diff = waistIn + hipsIn - neckIn
                                    if (diff > 0f) {
                                        163.205f * log10(diff) - 97.684f * log10(heightIn) - 78.387f
                                    } else null
                                } else null
                            }
                        } else null
                    }
                    BodyFatFormulaOption.DEURENBERG_1991 ->
                        if (ageYears >= 16)
                            (1.2 * bmi) + (0.23 * ageYears) - (if (isMale) 16.2 else 5.4)
                        else
                            (1.51 * bmi) - (0.70 * ageYears) - (if (isMale) 3.6 else 0.0) + 1.4
                    BodyFatFormulaOption.DEURENBERG_1992 ->
                        if (ageYears >= 16)
                            (1.2 * bmi) + (0.23 * ageYears) - (10.8 * (if (isMale) 1 else 0)) - 5.4
                        else
                            (1.294 * bmi) + (0.20 * ageYears) - (11.4 * (if (isMale) 1 else 0)) - 8.0
                    BodyFatFormulaOption.EDDY_1976 ->
                        if (isMale) (1.281 * bmi) - 10.13 else (1.48 * bmi) - 7.0
                    BodyFatFormulaOption.GALLAGHER_2000_NON_ASIAN ->
                        64.5 - (848.0 / bmi) + (0.079 * ageYears) +
                            if (isMale) -16.4 + (0.05 * ageYears) + (39.0 / bmi) else 0.0
                    BodyFatFormulaOption.GALLAGHER_2000_ASIAN ->
                        if (isMale) 51.9 - (740.0 / bmi) + (0.029 * ageYears)
                        else         64.8 - (752.0 / bmi) + (0.016 * ageYears)
                    BodyFatFormulaOption.OFF -> null
                }?.toDouble()

                val newVal = bf?.toFloat()
                    ?.coerceIn(1.0f, 70.0f)
                    ?.let { CalculationUtils.roundTo(it) }

                upsertFloat(type, newVal)
            }
        }

        // --- BODY WATER (stored either as %, or mass depending on type.unit)
        byKey[MeasurementType.WATER]?.let { type ->
            if (bwOpt != BodyWaterFormulaOption.OFF) {
                val liters = when (bwOpt) {
                    BodyWaterFormulaOption.BEHNKE_1963 ->
                        0.72 * ((if (isMale) 0.204 else 0.18) * (heightCm * heightCm)) / 100.0
                    BodyWaterFormulaOption.DELWAIDE_CRENIER_1973 ->
                        0.72 * (-1.976 + 0.907 * weightKg)
                    BodyWaterFormulaOption.HUME_WEYERS_1971 ->
                        if (isMale) (0.194786 * heightCm) + (0.296785 * weightKg) - 14.012934
                        else         (0.34454  * heightCm) + (0.183809 * weightKg) - 35.270121
                    BodyWaterFormulaOption.LEE_SONG_KIM_2001 ->
                        if (isMale) -28.3497 + (0.243057 * heightCm) + (0.366248 * weightKg)
                        else        -26.6224 + (0.262513 * heightCm) + (0.232948 * weightKg)
                    BodyWaterFormulaOption.OFF -> null
                }?.coerceAtLeast(0.0)

                val newVal: Float? = liters?.let {
                    when (type.unit) {
                        UnitType.PERCENT -> {
                            val pct = (it / weightKg) * 100.0
                            CalculationUtils.roundTo(pct.toFloat().coerceIn(0f, 100f))
                        }
                        UnitType.KG -> CalculationUtils.roundTo(it.toFloat().coerceAtLeast(0f))
                        UnitType.LB -> CalculationUtils.roundTo(
                            ConverterUtils.fromKilogram(it.toFloat(), WeightUnit.LB)
                        )
                        UnitType.ST -> CalculationUtils.roundTo(
                            ConverterUtils.fromKilogram(it.toFloat(), WeightUnit.ST)
                        )
                        else -> {
                            // Default to percent if unit is unexpected
                            val pct = (it / weightKg) * 100.0
                            CalculationUtils.roundTo(pct.toFloat().coerceIn(0f, 100f))
                        }
                    }
                }

                upsertFloat(type, newVal)
            }
        }

        // --- LBM (mass)
        byKey[MeasurementType.LBM]?.let { type ->
            if (lbmOpt != LbmFormulaOption.OFF) {
                val lbmKg = when (lbmOpt) {
                    LbmFormulaOption.WEIGHT_MINUS_BODY_FAT -> {
                        val bfType = byKey[MeasurementType.BODY_FAT]
                        // Prefer freshly computed BF in 'out', fallback to original list
                        val bfPercent = out.firstOrNull { it.typeId == bfType?.id }?.floatValue
                            ?: values.firstOrNull { it.typeId == bfType?.id }?.floatValue
                        bfPercent?.let { weightKg * (1f - it / 100f) }?.toDouble()
                    }
                    LbmFormulaOption.BOER_1984 ->
                        if (isMale) (0.4071 * weightKg) + (0.267 * heightCm) - 19.2
                        else         (0.252  * weightKg) + (0.473 * heightCm) - 48.3
                    LbmFormulaOption.HUME_1966 ->
                        if (isMale) (0.32810 * weightKg) + (0.33929 * heightCm) - 29.5336
                        else         (0.29569 * weightKg) + (0.41813 * heightCm) - 43.2933
                    LbmFormulaOption.OFF -> null
                }?.coerceAtLeast(0.0)

                val newVal = lbmKg?.let {
                    when (type.unit) {
                        UnitType.KG -> CalculationUtils.roundTo(it.toFloat())
                        UnitType.LB -> CalculationUtils.roundTo(
                            ConverterUtils.fromKilogram(it.toFloat(), WeightUnit.LB)
                        )
                        UnitType.ST -> CalculationUtils.roundTo(
                            ConverterUtils.fromKilogram(it.toFloat(), WeightUnit.ST)
                        )
                        else -> CalculationUtils.roundTo(it.toFloat())
                    }
                }

                upsertFloat(type, newVal)
            }
        }

        // --- BMR (always calculated; after LBM so Katch-McArdle sees a formula-based LBM)
        byKey[MeasurementType.BMR]?.let { type ->
            val lbmType = byKey[MeasurementType.LBM]
            val lbmKg = lbmType?.let { t -> out.firstOrNull { it.typeId == t.id }?.floatValue }
                ?.let { ConverterUtils.convertFloatValueUnit(it, lbmType.unit, UnitType.KG) }
            val bmr = DerivedValuesCalculator.processBmrCalculation(
                weightKg = weightKg,
                heightCm = heightCm.toFloat(),
                ageYears = ageYears,
                gender = user.gender,
                formula = bmrOpt,
                lbmKg = lbmKg,
            )
            upsertFloat(type, bmr?.let { CalculationUtils.roundTo(it) })
        }

        return out
    }

    /** What each formula for [type] makes of the values of [measurement]; empty if it has no choice of formulas. */
    suspend fun previewFormulas(type: MeasurementType, measurement: MeasurementWithValues): List<FormulaPreview> {
        val formulas = settings.selectedFormulas.first()
        val selected = formulas.of(type.key) ?: return emptyList()
        val user = userUseCases.observeUserById(measurement.measurement.userId).first() ?: return emptyList()
        val values = measurement.values.map { it.value }
        val measuredKeys = measurement.values.filter { it.value.floatValue != null }.map { it.type.key }.toSet()

        return selected.alternatives.map { option ->
            val missing = inputsOf(option, user.gender).filter { it !in measuredKeys }
            val result = if (option.isOff) values
            else applyFormulas(measurement.measurement, values.filter { it.typeId != type.id }, formulas.with(option))
            FormulaPreview(
                option = option,
                value = result.find { it.typeId == type.id }?.floatValue?.takeIf { missing.isEmpty() },
                missing = missing.takeIf { MeasurementType.WEIGHT in measuredKeys }.orEmpty(),
            )
        }
    }

    /** What a formula needs beside the weight and the user's data. */
    private fun inputsOf(option: FormulaOption, gender: GenderType): List<MeasurementType.Key<*>> = when (option) {
        BodyFatFormulaOption.US_NAVY ->
            listOfNotNull(MeasurementType.WAIST, MeasurementType.HIPS.takeIf { gender == GenderType.FEMALE }, MeasurementType.NECK)
        LbmFormulaOption.WEIGHT_MINUS_BODY_FAT -> listOf(MeasurementType.BODY_FAT)
        BmrFormulaOption.KATCH_MCARDLE -> listOf(MeasurementType.LBM)
        else -> emptyList()
    }

    suspend fun selectFormula(option: FormulaOption) = settings.setSelectedFormula(option)

    /**
     * The calculated values (BMI, BMR, a body fat formula, …) that saving [measurement] would
     * bring, by type id. Nothing is stored.
     *
     * @param editedValues values that would be written; only they get the amputation correction.
     * @param storedValues values that stay as they are.
     */
    suspend fun previewCalculatedValues(
        measurement: Measurement,
        editedValues: List<MeasurementValue>,
        storedValues: List<MeasurementValue> = emptyList(),
    ): Map<Int, Float> {
        val user = userUseCases.observeUserById(measurement.userId).first() ?: return emptyMap()
        val types = query.getAllMeasurementTypes().first()
        val calculatedIds = types.filter { it.isDerived }.map { it.id }.toSet()
        val inputs = (applyAmputationCorrection(measurement, editedValues) + storedValues)
            .filter { it.typeId !in calculatedIds }

        val withFormulas = applySelectedFormulasForMeasurement(measurement, inputs)
        val derived = DerivedValuesCalculator.derive(withFormulas, types, user, measurement.timestamp)
        return buildMap {
            withFormulas.forEach { value ->
                value.floatValue?.takeIf { value.typeId in calculatedIds }?.let { put(value.typeId, it) }
            }
            types.forEach { type -> derived[type.key]?.let { put(type.id, it) } }
        }
    }

    /**
     * Fills the gaps in [measurement] from the chronologically preceding measurement of the same
     * user — the one and only inheritance rule in the app, used both when a scale delivers a
     * measurement and when the "new measurement" form is pre-filled.
     *
     * A scale only reports what it can weigh, so everything the user keeps by hand — waist, hips,
     * caliper values, custom types — would silently be absent on every sync. Those are taken from
     * the last measurement **before** [measurement]'s timestamp, so a historic entry read from the
     * scale's memory inherits the state of its own point in time and never that of a later one.
     *
     * Inherited are only **numeric** values (FLOAT/INT) that still carry information:
     * - Values already in [values] win — only missing types are filled.
     * - An empty predecessor (`null` or `0`) is dropped; `0` says nothing worth repeating.
     * - TEXT, DATE, TIME and USER are dropped: a comment or a date is written about *that* one
     *   weigh-in and would be wrong on the next.
     * - Derived types (BMI, BMR, …) are dropped — they are recomputed from the raw values.
     * - Internal (impedance) and disabled types are dropped: raw device input, stale the moment it
     *   is copied.
     *
     * The weight needs no special case: every scale reports one, so on the sync path it is already
     * in [values] and is left alone. Only the form pre-fill passes an empty [values] and therefore
     * gets the previous weight as its starting point.
     *
     * No DB writes here; the caller persists via CRUD.
     *
     * @return [values] plus the inherited ones, or [values] unchanged if there is nothing to inherit.
     */
    suspend fun applyValueInheritance(
        measurement: Measurement,
        values: List<MeasurementValue>
    ): List<MeasurementValue> {
        // History is ordered newest → oldest, so the first strictly older entry is the predecessor.
        val previous = query.getMeasurementsForUser(measurement.userId).first()
            .firstOrNull {
                it.measurement.id != measurement.id &&
                    it.measurement.timestamp < measurement.timestamp
            } ?: return values

        val presentTypeIds = values.map { it.typeId }.toSet()

        val carried = previous.values.mapNotNull { previousValue ->
            val type = previousValue.type
            if (type.id in presentTypeIds) return@mapNotNull null
            if (type.isDerived || type.isInternal || !type.isEnabled) return@mapNotNull null

            when (type.inputType) {
                InputFieldType.FLOAT -> previousValue.value.floatValue
                    ?.takeIf { it != 0f }
                    ?.let { MeasurementValue(measurementId = 0, typeId = type.id, floatValue = it, inherited = true) }
                InputFieldType.INT -> previousValue.value.intValue
                    ?.takeIf { it != 0 }
                    ?.let { MeasurementValue(measurementId = 0, typeId = type.id, intValue = it, inherited = true) }
                InputFieldType.TEXT, InputFieldType.DATE,
                InputFieldType.TIME, InputFieldType.USER, InputFieldType.IMAGE, InputFieldType.SOURCE -> null
            }
        }

        if (carried.isEmpty()) return values

        LogManager.i(
            "MeasurementTransformation",
            "Carry-over: inherited ${carried.size} value(s) from measurement ${previous.measurement.id}."
        )
        return values + carried
    }

    /**
     * Corrects the weight value in a list of measurements if the user has amputations.
     *
     * This function checks the user associated with the measurement. If amputations are
     * recorded, it finds the weight measurement, calculates the corrected weight,
     * and returns a new list of measurement values with the updated weight.
     *
     * @param measurement The measurement containing the user ID.
     * @param values The original list of measurement values.
     * @return A new list of measurement values with the corrected weight, or the original
     * list if no correction was needed.
     */
    suspend fun applyAmputationCorrection(
        measurement: Measurement,
        values: List<MeasurementValue>
    ): List<MeasurementValue> {
        val weightFraction = remainingWeightFraction(measurement.userId)
        if (weightFraction == 1f) return values

        val weightTypeId = weightTypeId() ?: return values
        return values.map { v ->
            if (v.typeId == weightTypeId) v.copy(floatValue = v.floatValue?.div(weightFraction)) else v
        }
    }

    /**
     * Converts the stored weight in [values] for a measurement that moves from one user to another:
     * the correction of [fromUserId] is taken out and the one of [toUserId] applied.
     *
     * @return the converted weight, or an empty list if it stays the same.
     */
    suspend fun transferAmputationCorrection(
        fromUserId: Int,
        toUserId: Int,
        values: List<MeasurementValue>
    ): List<MeasurementValue> {
        if (fromUserId == toUserId) return emptyList()
        val from = remainingWeightFraction(fromUserId)
        val to = remainingWeightFraction(toUserId)
        if (from == to) return emptyList()

        val weightTypeId = weightTypeId() ?: return emptyList()
        return values.filter { it.typeId == weightTypeId && it.floatValue != null }
            .map { it.copy(floatValue = it.floatValue!! * from / to) }
    }

    /** Share of the full body weight a scale sees for this user; 1 without amputations. */
    private suspend fun remainingWeightFraction(userId: Int): Float {
        val user = userUseCases.observeUserById(userId).first() ?: return 1f
        val missingPercent = user.amputations.values.sumOf { it.correctionValue.toDouble() }.toFloat()
        return if (missingPercent > 0f && missingPercent < 100f) (100f - missingPercent) / 100f else 1f
    }
}
