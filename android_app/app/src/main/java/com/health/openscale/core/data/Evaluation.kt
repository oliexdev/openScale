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
package com.health.openscale.core.data

import androidx.annotation.StringRes
import com.health.openscale.R
import com.health.openscale.core.utils.LogManager
import org.json.JSONArray
import org.json.JSONObject

/**
 * One normal range for an age group and optionally one sex ([gender] null = both), in the
 * unit of the [Evaluation.Bands] it belongs to. Ages are inclusive.
 */
data class EvaluationBand(
    val ageMin: Int,
    val ageMax: Int,
    val low: Float,
    val high: Float,
    val gender: GenderType? = null,
)

/** The person evaluated, plus every value of the same measurement for [Evaluation.Formula]. */
class EvaluationSubject(
    val ageYears: Int,
    val gender: GenderType,
    val heightCm: Float,
    private val values: Map<String, Float> = emptyMap(),
) {
    /** Value of [key] in this measurement in the key's wire unit (kg, %, cm …), or null if not measured. */
    operator fun get(key: MeasurementType.Key<*>): Float? = values[key.identity]
}

/** How the normal range of a measurement type is determined. */
sealed interface Evaluation {
    /** Unit of the limits; values are converted into it before comparing. */
    val unit: UnitType

    /**
     * Normal ranges as data: the only kind a user can edit and the database can store. Either
     * all bands are for both sexes or all for one; per sex the ages follow without gaps.
     */
    data class Bands(override val unit: UnitType, val bands: List<EvaluationBand>) : Evaluation {
        fun bandFor(ageYears: Int, gender: GenderType): EvaluationBand? =
            bands.firstOrNull { (it.gender == null || it.gender == gender) && ageYears in it.ageMin..it.ageMax }

        fun problems(): List<String> = buildList {
            bands.forEachIndexed { i, b ->
                if (b.ageMin < 0 || b.ageMin > b.ageMax) add("band $i: age ${b.ageMin}..${b.ageMax}")
                if (!b.low.isFinite() || !b.high.isFinite() || b.low > b.high) add("band $i: limits ${b.low}..${b.high}")
            }
            if (bands.any { it.gender == null } && bands.any { it.gender != null }) add("bands for both sexes mixed with per-sex bands")
            bands.groupBy { it.gender }.forEach { (gender, group) ->
                val sorted = group.sortedBy { it.ageMin }
                sorted.zipWithNext().forEach { (a, b) ->
                    if (b.ageMin != a.ageMax + 1) add("ages ${a.ageMin}..${a.ageMax} / ${b.ageMin}..${b.ageMax} not adjacent (${gender ?: "all"})")
                }
            }
        }
    }

    /**
     * Normal range computed for each subject; code only (app, handler or its lib). Returns
     * null when it cannot be evaluated, e.g. a value it needs is missing.
     */
    class Formula(
        override val unit: UnitType,
        @param:StringRes val label: Int,
        @param:StringRes val description: Int?,
        val range: (EvaluationSubject) -> ClosedFloatingPointRange<Float>?,
    ) : Evaluation

    data object None : Evaluation {
        override val unit: UnitType = UnitType.NONE
    }
}

/** A formula a user can pick instead of the key's default; [id] is stored, keep it stable. */
data class EvaluationOption(val id: String, val formula: Evaluation.Formula)

/** What the user picked for a type; null on the type means the default of the scale or app. */
sealed interface EvaluationChoice {
    data class Predefined(val id: String) : EvaluationChoice
    data class Custom(val bands: Evaluation.Bands) : EvaluationChoice

    fun encode(): String = when (this) {
        is Predefined -> JSONObject().put("option", id).toString()
        is Custom -> JSONObject()
            .put("unit", bands.unit.name)
            .put("bands", JSONArray().apply {
                bands.bands.forEach { b ->
                    put(JSONObject().apply {
                        put("ageMin", b.ageMin)
                        put("ageMax", b.ageMax)
                        put("low", b.low.toDouble())
                        put("high", b.high.toDouble())
                        b.gender?.let { put("gender", it.name) }
                    })
                }
            })
            .toString()
    }

    companion object {
        /** Null for anything unreadable. */
        fun decode(json: String): EvaluationChoice? = runCatching {
            val obj = JSONObject(json)
            if (obj.has("option")) return@runCatching Predefined(obj.getString("option"))
            val array = obj.getJSONArray("bands")
            Custom(
                Evaluation.Bands(
                    UnitType.valueOf(obj.getString("unit")),
                    List(array.length()) { i ->
                        val b = array.getJSONObject(i)
                        EvaluationBand(
                            ageMin = b.getInt("ageMin"),
                            ageMax = b.getInt("ageMax"),
                            low = b.getDouble("low").toFloat(),
                            high = b.getDouble("high").toFloat(),
                            gender = if (b.has("gender")) GenderType.valueOf(b.getString("gender")) else null,
                        )
                    }
                )
            )
        }.onFailure { LogManager.w("EvaluationChoice", "Ignoring unreadable evaluation: $json", it) }
            .getOrNull()
    }
}

/**
 * Bounds a value must lie in to be plausible, in the key's wire unit. An unset bound is
 * open; [minExclusive] makes the lower bound itself invalid.
 */
data class ValidRange(val min: Float? = null, val max: Float? = null, val minExclusive: Boolean = false) {
    operator fun contains(value: Float): Boolean =
        value.isFinite() &&
            (min == null || if (minExclusive) value > min else value >= min) &&
            (max == null || value <= max)

    companion object {
        /** Only values above zero; the default for every key. */
        val POSITIVE = ValidRange(min = 0f, minExclusive = true)
        /** Above zero, at most 100; the default for percentages. */
        val PERCENT = ValidRange(min = 0f, max = 100f, minExclusive = true)
        val ANY = ValidRange()
    }
}

/** Builds [Evaluation.Bands], e.g. `bands(UnitType.PERCENT) { male(20..39, 8f, 19.9f); female(20..39, 21f, 32.9f) }`. */
fun bands(unit: UnitType, block: BandsBuilder.() -> Unit): Evaluation.Bands =
    Evaluation.Bands(unit, BandsBuilder().apply(block).bands.toList())

/** Builds an [Evaluation.Formula]; [range] gets the subject and returns the normal range in [unit]. */
fun formula(
    unit: UnitType,
    @StringRes label: Int,
    @StringRes description: Int? = null,
    range: (EvaluationSubject) -> ClosedFloatingPointRange<Float>?,
): Evaluation.Formula = Evaluation.Formula(unit, label, description, range)

/** A [ValidRange] from an inclusive range, in the key's wire unit. */
fun validRange(range: ClosedFloatingPointRange<Float>): ValidRange =
    ValidRange(range.start, range.endInclusive)

class BandsBuilder internal constructor() {
    internal val bands = mutableListOf<EvaluationBand>()

    fun male(ages: IntRange, low: Float, high: Float) = add(ages, low, high, GenderType.MALE)
    fun female(ages: IntRange, low: Float, high: Float) = add(ages, low, high, GenderType.FEMALE)
    /** A band for both sexes. */
    fun any(ages: IntRange, low: Float, high: Float) = add(ages, low, high, null)

    private fun add(ages: IntRange, low: Float, high: Float, gender: GenderType?) {
        bands += EvaluationBand(ages.first, ages.last, low, high, gender)
    }
}

/**
 * The app's reference ranges: the default [Evaluation] of the predefined measurement types.
 * Ages are inclusive; values are in the unit named by each [bands] call.
 */
object EvaluationReferenceTables {

    // Body Fat %
    val bodyFat = bands(UnitType.PERCENT) {
        male(10..14, 11f, 16f)
        male(15..19, 12f, 17f)
        male(20..29, 13f, 18f)
        male(30..39, 14f, 19f)
        male(40..49, 15f, 20f)
        male(50..59, 16f, 21f)
        male(60..69, 17f, 22f)
        male(70..1000, 18f, 23f)
        female(10..14, 16f, 21f)
        female(15..19, 17f, 22f)
        female(20..29, 18f, 23f)
        female(30..39, 19f, 24f)
        female(40..49, 20f, 25f)
        female(50..59, 21f, 26f)
        female(60..69, 22f, 27f)
        female(70..1000, 23f, 28f)
    }

    // Body Water %
    val water = bands(UnitType.PERCENT) {
        male(10..1000, 50f, 65f)
        female(10..1000, 45f, 60f)
    }

    // Muscle Mass %
    // Muscle Reference: "Skeletal muscle mass and distribution in 468 men and women aged 18–88 yr" by IAN JANSSEN, STEVEN B. HEYMSFIELD, ZIMIAN WANG, and ROBERT ROS in J Appl Physiol89: 81–88, 2000
    val muscle = bands(UnitType.PERCENT) {
        male(18..29, 37.9f, 46.7f)
        male(30..39, 34.1f, 44.1f)
        male(40..49, 33.1f, 41.1f)
        male(50..59, 31.7f, 38.5f)
        male(60..69, 29.9f, 37.7f)
        male(70..1000, 28.7f, 43.3f)
        female(18..29, 28.4f, 39.8f)
        female(30..39, 25.0f, 36.2f)
        female(40..49, 24.2f, 34.2f)
        female(50..59, 24.7f, 33.5f)
        female(60..69, 22.7f, 31.9f)
        female(70..1000, 25.5f, 34.9f)
    }

    // BMI
    //source for kids:
    //https://www.who.int/tools/growth-reference-data-for-5to19-years/indicators/bmi-for-age
    //since ageband does not allow for months, i took the lowest and highest value for that year
    //definition for adults:
    //https://www.cdc.gov/bmi/adult-calculator/bmi-categories.html
    val bmi = bands(UnitType.NONE) {
        male(5..5, 14.4f, 16.8f)
        male(6..6, 14.5f, 17.1f)
        male(7..7, 14.6f, 17.5f)
        male(8..8, 14.8f, 17.9f)
        male(9..9, 15.1f, 18.5f)
        male(10..10, 15.4f, 19.2f)
        male(11..11, 15.8f, 20f)
        male(12..12, 16.3f, 20.9f)
        male(13..13, 16.9f, 21.8f)
        male(14..14, 17.6f, 22.7f)
        male(15..15, 18.3f, 23.6f)
        male(16..16, 18.9f, 24.3f)
        male(17..17, 19.5f, 25f)
        male(18..18, 20f, 25.5f)
        male(19..64, 18.5f, 25f)
        male(65..120, 18.5f, 25f) //should be higher but is not defined
        female(5..5, 13.8f, 17.1f)
        female(6..6, 13.8f, 17.3f)
        female(7..7, 13.9f, 17.8f)
        female(8..8, 14.1f, 18.4f)
        female(9..9, 14.4f, 19.1f)
        female(10..10, 14.8f, 19.9f)
        female(11..11, 15.3f, 20.8f)
        female(12..12, 15.9f, 21.8f)
        female(13..13, 16.5f, 22.8f)
        female(14..14, 17.2f, 23.6f)
        female(15..15, 17.7f, 24.2f)
        female(16..16, 18.1f, 24.6f)
        female(17..17, 18.3f, 24.9f)
        female(18..64, 18.5f, 25f)
        female(65..120, 18.5f, 25f) //should be higher but is not defined
    }

    // WHtR
    val whtr = bands(UnitType.NONE) {
        any(15..40, 0.4f, 0.5f)
        any(41..42, 0.4f, 0.51f)
        any(43..44, 0.4f, 0.53f)
        any(45..46, 0.4f, 0.55f)
        any(47..48, 0.4f, 0.57f)
        any(49..50, 0.4f, 0.59f)
        any(51..90, 0.4f, 0.6f)
    }

    // WHR
    val whr = bands(UnitType.NONE) {
        male(18..90, 0.8f, 0.9f)
        female(18..90, 0.7f, 0.8f)
    }

    // Visceral Fat (index)
    val visceralFat = bands(UnitType.NONE) {
        any(18..90, 1f, 12f)
    }

    // Lean Body Mass (kg) – Italian reference P25–P75 (DOI: 10.26355/eurrev_201811_16415)
    val lbm = bands(UnitType.KG) {
        male(18..24, 52.90f, 62.70f)
        male(25..34, 53.10f, 64.80f)
        male(35..44, 53.83f, 65.60f)
        male(45..54, 53.60f, 65.20f)
        male(55..64, 51.63f, 61.10f)
        male(65..74, 48.48f, 58.20f)
        male(75..88, 43.35f, 60.23f)
        female(18..24, 34.30f, 41.90f)
        female(25..34, 35.20f, 43.70f)
        female(35..44, 35.60f, 47.10f)
        female(45..54, 36.10f, 44.90f)
        female(55..64, 35.15f, 43.95f)
        female(65..74, 34.10f, 42.05f)
        female(75..88, 33.80f, 40.40f)
    }

    // Waist circumference (cm)
    val waist = bands(UnitType.CM) {
        male(18..90, 0f, 94f)
        female(18..90, 0f, 80f)
    }

    /** Age-adjusted normal BMI, National Research Council 1989; defined from 19 years. */
    val bmiAgeAdjusted = formula(UnitType.NONE, R.string.eval_formula_age_bmi, R.string.eval_formula_age_bmi_desc) { s ->
        when (s.ageYears) {
            in 19..24 -> 19f..24f
            in 25..34 -> 20f..25f
            in 35..44 -> 21f..26f
            in 45..54 -> 22f..27f
            in 55..64 -> 23f..28f
            in 65..Int.MAX_VALUE -> 24f..29f
            else -> null
        }
    }

    /** Normal BMI for adult Asian populations, WHO expert consultation 2004. */
    val bmiAsian = formula(UnitType.NONE, R.string.eval_formula_asian_bmi, R.string.eval_formula_asian_bmi_desc) { s ->
        if (s.ageYears < 18) null else 18.5f..23f
    }

    val bmiOptions = listOf(
        EvaluationOption("bmi_age_nrc", bmiAgeAdjusted),
        EvaluationOption("bmi_asian_who", bmiAsian),
    )

    /** Weight range of a normal BMI by [bmi] at the user's height. */
    val weightByBmi = weightFrom(bmi, R.string.eval_formula_weight_bmi, R.string.eval_formula_weight_bmi_desc)

    /** The BMI options as weight ranges, under the same ids. */
    val weightOptions = bmiOptions.map { EvaluationOption(it.id, weightFrom(it.formula, it.formula.label, it.formula.description)) }

    private fun weightFrom(bmiEvaluation: Evaluation, @StringRes label: Int, @StringRes description: Int?) =
        formula(UnitType.KG, label, description) { s ->
            val h2 = (s.heightCm / 100f) * (s.heightCm / 100f)
            val range = when (bmiEvaluation) {
                is Evaluation.Bands -> bmiEvaluation.bandFor(s.ageYears, s.gender)?.let { it.low..it.high }
                is Evaluation.Formula -> bmiEvaluation.range(s)
                Evaluation.None -> null
            }
            if (h2 <= 0f || range == null) null else h2 * range.start..h2 * range.endInclusive
        }
}
