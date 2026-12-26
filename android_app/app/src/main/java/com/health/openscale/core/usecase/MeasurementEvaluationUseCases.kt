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

import com.health.openscale.core.bluetooth.ScaleRegistry
import com.health.openscale.core.data.Evaluation
import com.health.openscale.core.data.EvaluationChoice
import com.health.openscale.core.data.EvaluationState
import com.health.openscale.core.data.EvaluationSubject
import com.health.openscale.core.data.MeasurementSource
import com.health.openscale.core.data.MeasurementType
import com.health.openscale.core.data.UnitType
import com.health.openscale.core.data.ValidRange
import com.health.openscale.core.model.MeasurementWithValues
import com.health.openscale.core.model.UserEvaluationContext
import com.health.openscale.core.utils.CalculationUtils
import com.health.openscale.core.utils.ConverterUtils
import com.health.openscale.core.utils.LocaleUtils
import javax.inject.Inject
import javax.inject.Singleton

/** Value and normal range in the type's unit; limits are NaN when [state] is UNDEFINED. */
data class MeasurementEvaluationResult(
    val value: Float,
    val lowLimit: Float,
    val highLimit: Float,
    val state: EvaluationState
)

/** Plausible bounds in the type's unit; null bounds are open, [minExclusive] excludes [min] itself. */
data class PlausibleRange(val min: Float?, val max: Float?, val minExclusive: Boolean) {
    operator fun contains(value: Float): Boolean =
        value.isFinite() &&
            (min == null || if (minExclusive) value > min else value >= min) &&
            (max == null || value <= max)

    fun format(unit: UnitType): String {
        fun f(v: Float) = LocaleUtils.formatValueForDisplay(v.toString(), unit, includeSign = v < 0f)
        return when {
            min != null && max != null -> "${f(min)} – ${f(max)}"
            min != null -> (if (minExclusive) "> " else "≥ ") + f(min)
            max != null -> "≤ " + f(max)
            else -> ""
        }
    }
}

/**
 * Resolves which valid range and normal range apply to a value and evaluates it.
 *
 * Layers, highest first: the user's choice ([MeasurementType.evaluationOverride]), the key
 * the scale that took the measurement declares for the type ([ScaleRegistry.typeFor]), the
 * predefined key. Device (`ble.*`) and user types without that scale have neither.
 */
@Singleton
class MeasurementEvaluationUseCases @Inject constructor(
    private val registry: ScaleRegistry,
) {

    private fun keyFor(identity: String, fallback: MeasurementType.Key<*>?, source: MeasurementSource?): MeasurementType.Key<*>? =
        (source as? MeasurementSource.Ble)?.let { registry.typeFor(it.scaleId, identity) } ?: fallback

    private fun keyFor(type: MeasurementType, source: MeasurementSource?) = keyFor(type.identity, type.key, source)

    private fun evaluationFor(type: MeasurementType, source: MeasurementSource?): Evaluation =
        when (val choice = type.evaluationOverride) {
            EvaluationChoice.None -> Evaluation.None
            is EvaluationChoice.Custom -> choice.bands
            is EvaluationChoice.Predefined -> type.key?.evaluationOptions?.find { it.id == choice.id }?.formula
            null -> null
        } ?: keyFor(type, source)?.evaluation ?: Evaluation.None

    /** The valid range, in wire unit, of values a handler wrote through [key] for a measurement from [source]. */
    fun validRangeFor(key: MeasurementType.Key<*>, source: MeasurementSource?): ValidRange =
        ((source as? MeasurementSource.Ble)?.let { registry.typeFor(it.scaleId, key.identity) } ?: key).validRange

    /**
     * The plausible range of [type] in its own unit, or null if any value is plausible or
     * the range cannot be converted (a mass needs [weightKg] to become a percentage).
     */
    fun plausibleRangeFor(type: MeasurementType, source: MeasurementSource?, weightKg: Float?): PlausibleRange? {
        val key = keyFor(type, source) ?: return null
        val range = key.validRange
        if (range == ValidRange.ANY) return null
        val min = range.min?.let { convert(it, key.wireUnit, type.unit, weightKg) ?: return null }
        val max = range.max?.let { convert(it, key.wireUnit, type.unit, weightKg) ?: return null }
        return PlausibleRange(min, max, range.minExclusive)
    }

    fun plausibleRangeFor(type: MeasurementType, measurement: MeasurementWithValues): PlausibleRange? =
        plausibleRangeFor(type, measurement.measurement.source, weightKgOf(measurement))

    fun isPlausible(type: MeasurementType, value: Float, source: MeasurementSource?, weightKg: Float?): Boolean {
        if (!value.isFinite()) return false
        return value in (plausibleRangeFor(type, source, weightKg) ?: return true)
    }

    /**
     * Evaluates [value], given in [type]'s unit, against the normal range that applies to it
     * in [measurement]. Null if the type is not evaluated; UNDEFINED if no range applies to
     * this person (no band for the age, a value a formula needs is missing, or a mass cannot
     * be compared with percentages because the weight is unknown).
     */
    fun evaluate(
        type: MeasurementType,
        value: Float,
        userEvaluationContext: UserEvaluationContext,
        measurement: MeasurementWithValues,
        weightKg: Float? = weightKgOf(measurement),
    ): MeasurementEvaluationResult? {
        if (!value.isFinite()) return null
        val source = measurement.measurement.source
        val evaluation = evaluationFor(type, source)
        if (evaluation == Evaluation.None) return null

        val undefined = MeasurementEvaluationResult(value, Float.NaN, Float.NaN, EvaluationState.UNDEFINED)
        val limits = limitsOf(evaluation, userEvaluationContext, measurement, weightKg) ?: return undefined

        val compared = convert(value, type.unit, evaluation.unit, weightKg) ?: return undefined
        val low = convert(limits.start, evaluation.unit, type.unit, weightKg) ?: return undefined
        val high = convert(limits.endInclusive, evaluation.unit, type.unit, weightKg) ?: return undefined
        val state = when {
            compared < limits.start -> EvaluationState.LOW
            compared > limits.endInclusive -> EvaluationState.HIGH
            else -> EvaluationState.NORMAL
        }
        return MeasurementEvaluationResult(value, low, high, state)
    }

    fun isEvaluated(type: MeasurementType, source: MeasurementSource?): Boolean = evaluationFor(type, source) != Evaluation.None

    /** The normal range [evaluate] would use, in [type]'s unit; null if none applies to this person. */
    fun normalRangeOf(
        type: MeasurementType,
        userEvaluationContext: UserEvaluationContext,
        measurement: MeasurementWithValues,
    ): ClosedFloatingPointRange<Float>? {
        val weightKg = weightKgOf(measurement)
        val evaluation = evaluationFor(type, measurement.measurement.source)
        val limits = limitsOf(evaluation, userEvaluationContext, measurement, weightKg) ?: return null
        val low = convert(limits.start, evaluation.unit, type.unit, weightKg) ?: return null
        val high = convert(limits.endInclusive, evaluation.unit, type.unit, weightKg) ?: return null
        return low..high
    }

    /** Limits in the unit of [evaluation]. */
    private fun limitsOf(
        evaluation: Evaluation,
        context: UserEvaluationContext,
        measurement: MeasurementWithValues,
        weightKg: Float?,
    ): ClosedFloatingPointRange<Float>? {
        val ageYears = CalculationUtils.ageOn(measurement.measurement.timestamp, context.birthDateMillis)
        return when (evaluation) {
            is Evaluation.Bands -> evaluation.bandFor(ageYears, context.gender)?.let { it.low..it.high }
            is Evaluation.Formula -> evaluation.range(subjectOf(measurement, context, ageYears, weightKg))
            Evaluation.None -> null
        }
    }

    private fun subjectOf(
        measurement: MeasurementWithValues,
        context: UserEvaluationContext,
        ageYears: Int,
        weightKg: Float?,
    ): EvaluationSubject {
        val source = measurement.measurement.source
        val values = measurement.values.mapNotNull { v ->
            val raw = v.value.floatValue ?: v.value.intValue?.toFloat() ?: return@mapNotNull null
            val wire = keyFor(v.type, source)?.wireUnit ?: v.type.unit
            convert(raw, v.type.unit, wire, weightKg)?.let { v.type.identity to it }
        }.toMap()
        return EvaluationSubject(ageYears, context.gender, context.heightCm, values)
    }

    companion object {
        fun weightKgOf(measurement: MeasurementWithValues): Float? =
            measurement.values.firstOrNull { it.type.key == MeasurementType.WEIGHT }
                ?.let { v -> v.value.floatValue?.let { ConverterUtils.convertFloatValueUnit(it, v.type.unit, UnitType.KG) } }

        /**
         * Converts [value] between units; percent and mass via [weightKg]. Null if the units
         * do not convert or the weight is missing.
         */
        fun convert(value: Float, from: UnitType, to: UnitType, weightKg: Float?): Float? = when {
            from == to -> value
            from == UnitType.PERCENT && to.isWeightUnit() ->
                weightKg?.takeIf { it > 0f }?.let { ConverterUtils.convertFloatValueUnit(value / 100f * it, UnitType.KG, to) }
            from.isWeightUnit() && to == UnitType.PERCENT ->
                weightKg?.takeIf { it > 0f }?.let { ConverterUtils.convertFloatValueUnit(value, from, UnitType.KG) / it * 100f }
            to in from.convertibleUnits() -> ConverterUtils.convertFloatValueUnit(value, from, to)
            else -> null
        }
    }
}
