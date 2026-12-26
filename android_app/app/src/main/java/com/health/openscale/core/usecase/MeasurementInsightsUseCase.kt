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

import com.health.openscale.core.data.MeasurementType
import com.health.openscale.core.data.UnitType
import com.health.openscale.core.model.BodyCompositionChange
import com.health.openscale.core.model.BodyCompositionChange.Finding
import com.health.openscale.core.model.Development
import com.health.openscale.core.model.MeasurementInsight
import com.health.openscale.core.model.MeasurementWithValues
import com.health.openscale.core.model.Pace
import com.health.openscale.core.model.Record
import com.health.openscale.core.model.UnusualMeasurement
import com.health.openscale.core.model.YearRhythm
import com.health.openscale.core.service.TrendLine
import com.health.openscale.core.service.TrendPoint
import com.health.openscale.core.utils.ConverterUtils
import com.health.openscale.core.utils.LocaleUtils
import java.time.Month
import java.time.YearMonth
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Finds what is worth saying about the readings of one type. Anything smaller than the usual ups
 * and downs around the trend counts as noise and is never reported as a change.
 */
@Singleton
class MeasurementInsightsUseCase @Inject constructor() {

    /**
     * @param measurements Full history of one user, in any order.
     * @param goalValue The user's goal for [type], if there is one.
     * @param startMillis with [endMillis] the period to look at (inclusive, null = open). Rare
     *   things, like records and the rhythm of the year, are always looked for in the full history.
     */
    fun compute(
        measurements: List<MeasurementWithValues>,
        type: MeasurementType,
        goalValue: Float? = null,
        startMillis: Long? = null,
        endMillis: Long? = null,
    ): MeasurementInsight {
        val sorted = measurements.sortedBy { it.measurement.timestamp }
        // Carried-over values were never measured and would look like a standstill.
        val measured = sorted.filter { m -> m.valueOf(type.id)?.let { it.number != null && !it.value.inherited } == true }
        val history = measured.map { TrendPoint(it.measurement.timestamp, it.valueOf(type.id)!!.number!!) }
        val period = (startMillis ?: Long.MIN_VALUE)..(endMillis ?: Long.MAX_VALUE)
        val deviations = history.deviationsFromTrend()

        return MeasurementInsight(
            type = type,
            unusual = if (history.isEmpty()) emptyList() else unusual(measured, deviations, minimum = abs(history.last().value) * 0.01f),
            yearRhythm = yearRhythm(history, noise = 3 * typicalDeviation(deviations.values)),
            bodyComposition = if (type.key !in compositionKeys) null
            else bodyComposition(sorted.filter { it.measurement.timestamp in period }),
        ).withDevelopment(history, history.filter { it.time in period }, goalValue)
    }

    private fun MeasurementInsight.withDevelopment(
        history: List<TrendPoint>,
        readings: List<TrendPoint>,
        goalValue: Float?,
    ): MeasurementInsight {
        val line = TrendLine.through(readings)
        if (readings.size < MIN_READINGS || line == null) return this

        val trend = readings.zip(readings.neighbours(TREND_REACH_DAYS)) { reading, around ->
            if (around.size < 4) null else TrendLine.through(around)?.let { reading.copy(value = it.valueAt(reading.time)) }
        }
        val residuals = readings.zip(trend).mapNotNull { (reading, local) -> local?.let { reading.value - it.value } }
        val spread = if (residuals.size < MIN_READINGS) null else sqrt(residuals.sumOf { (it * it).toDouble() } / residuals.size).toFloat()

        // Whole numbers that hardly move (visceral fat 8 or 9) say nothing about pace or fluctuation.
        val isCoarse = LocaleUtils.maxFractionFor(type.unit) == 0 && readings.maxOf { it.value } - readings.minOf { it.value } <= 3
        val resolution = if (type.unit == UnitType.ST) 0.1f / 14 else 0.1f
        val noise = max(spread ?: 0f, resolution / 2)
        val perMonth = (line.perDay * 30).toFloat()
        val total = line.perDay * readings.daysSpanned()
        val isStable = abs(perMonth) < resolution / 2 || abs(total) < 2 * noise

        return copy(
            development = Development(
                readings = readings,
                trend = trend.filterNotNull(),
                usualDeviation = spread?.let { it * 2 }?.takeIf { it >= resolution && !isCoarse },
                average = readings.map { it.value }.average().toFloat(),
                changePerMonth = perMonth.takeUnless { isStable },
                record = goalValue?.takeIf { readings.last() == history.last() }?.let { record(history, it) },
            ),
            pace = if (isCoarse) null else pace(readings, noise, isStable),
        )
    }

    /** Only the direction of the user's own goal makes a reading a record. */
    private fun record(history: List<TrendPoint>, goalValue: Float): Record? {
        if (history.daysSpanned() < 90) return null
        val latest = history.last()
        val isLow = goalValue < history.first().value
        val lastAsGood = history.dropLast(1).lastOrNull { if (isLow) it.value <= latest.value else it.value >= latest.value }
            ?: return Record(isLow, since = null)
        if (latest.time - lastAsGood.time <= 60 * TrendLine.DAY_MILLIS) return null
        return Record(isLow, LocaleUtils.toLocalDate(lastAsGood.time))
    }

    private fun pace(readings: List<TrendPoint>, noise: Float, isStable: Boolean): Pace? {
        val byMonth = readings.groupBy { YearMonth.from(LocaleUtils.toLocalDate(it.time)) }
        val running = byMonth.keys.max()
        val months = (0L..12L)
            .map { running.minusMonths(it) }
            .map { month ->
                val inMonth = byMonth[month].orEmpty()
                if (inMonth.size < 4 || inMonth.daysSpanned() < 14) null
                else TrendLine.through(inMonth)?.let { Pace.Month(month, (it.perDay * 30).toFloat()) }
            }
            // The running month may still be too short to tell; any other gap ends the series.
            .let { if (it.first() == null) it.drop(1) else it }
            .takeWhile { it != null }
            .filterNotNull()
            .reversed()
        if (months.size < 2) return null

        val unchangedWeeks = unchangedWeeks(readings, noise)
        if (isStable && unchangedWeeks > 0) return null
        val verdict = if (unchangedWeeks > 0) Pace.Verdict.Unchanged(unchangedWeeks) else compare(months, noise) ?: return null
        return Pace(months, verdict)
    }

    private fun compare(months: List<Pace.Month>, noise: Float): Pace.Verdict? {
        fun differ(a: Float, b: Float) = abs(a - b) >= 2 * noise
        fun isClear(change: Float) = abs(change) > 2 * noise
        val (last, previous) = months.reversed()
        val beforeThat = months.getOrNull(months.lastIndex - 2)
        val speed = abs(last.change)
        val previousSpeed = abs(previous.change)

        if (!isClear(last.change) && !isClear(previous.change)) return null
        if (last.change * previous.change < 0 && isClear(last.change) && isClear(previous.change)) {
            return if (last.change < 0) Pace.Verdict.DownAgain else Pace.Verdict.UpAgain
        }
        if (differ(speed, previousSpeed)) {
            return if (speed < previousSpeed) Pace.Verdict.SlowerThan(previous.month) else Pace.Verdict.FasterThan(previous.month)
        }
        if (beforeThat == null || !differ(beforeThat.change, last.change)) return Pace.Verdict.Steady

        // Two small steps in the same direction can still add up to a clear one.
        val firstSpeed = abs(beforeThat.change)
        val sameDirection = beforeThat.change * previous.change > 0 && previous.change * last.change > 0
        return when {
            sameDirection && firstSpeed > previousSpeed && previousSpeed > speed -> Pace.Verdict.SlowerThan(beforeThat.month)
            sameDirection && firstSpeed < previousSpeed && previousSpeed < speed -> Pace.Verdict.FasterThan(beforeThat.month)
            else -> Pace.Verdict.AsFastAs(previous.month)
        }
    }

    /** For how many weeks up to the latest reading the value has not left its usual ups and downs; 0 below four. */
    private fun unchangedWeeks(readings: List<TrendPoint>, noise: Float): Int {
        var unchanged = 0
        for (weeks in 4..(readings.daysSpanned() / 7).toInt()) {
            val days = weeks * 7
            val recent = readings.filter { it.time >= readings.last().time - days * TrendLine.DAY_MILLIS }
            if (recent.size < 4) continue
            val change = TrendLine.through(recent)?.let { it.perDay * days } ?: continue
            if (abs(change) > noise) break
            unchanged = weeks
        }
        return unchanged
    }

    /** First against last fifth of the period. Scales are imprecise here, so only clear changes count. */
    private fun bodyComposition(measurements: List<MeasurementWithValues>): BodyCompositionChange? {
        class Reading(val timestamp: Long, val fatKg: Float, val muscleKg: Float)

        val readings = measurements.mapNotNull { m ->
            Reading(
                timestamp = m.measurement.timestamp,
                fatKg = m.massKg(MeasurementType.BODY_FAT) ?: return@mapNotNull null,
                muscleKg = m.massKg(MeasurementType.MUSCLE) ?: return@mapNotNull null,
            )
        }
        if (readings.size < 8 || readings.last().timestamp - readings.first().timestamp < 28 * TrendLine.DAY_MILLIS) return null

        val fifth = max(3, (readings.size / 5f).roundToInt())
        fun change(mass: (Reading) -> Float) =
            (readings.takeLast(fifth).map(mass).average() - readings.take(fifth).map(mass).average()).toFloat()
        val fat = change { it.fatKg }
        val muscle = change { it.muscleKg }

        val finding = when {
            fat < -CLEAR_MASS_CHANGE_KG -> when {
                muscle > CLEAR_MASS_CHANGE_KG -> Finding.FAT_LOST_MUSCLE_GAINED
                abs(fat) > 2 * abs(muscle) -> Finding.MOSTLY_FAT_LOST
                else -> Finding.FAT_AND_MUSCLE_LOST
            }
            fat > CLEAR_MASS_CHANGE_KG ->
                if (muscle > CLEAR_MASS_CHANGE_KG) Finding.FAT_AND_MUSCLE_GAINED else Finding.MOSTLY_FAT_GAINED
            muscle > CLEAR_MASS_CHANGE_KG -> Finding.MUSCLE_GAINED
            muscle < -CLEAR_MASS_CHANGE_KG -> Finding.MOSTLY_MUSCLE_LOST
            else -> return null
        }
        val types = measurements.last { it.massKg(MeasurementType.BODY_FAT) != null && it.massKg(MeasurementType.MUSCLE) != null }.values.map { it.type }
        return BodyCompositionChange(
            fatType = types.first { it.key == MeasurementType.BODY_FAT },
            muscleType = types.first { it.key == MeasurementType.MUSCLE },
            fatKg = fat,
            muscleKg = muscle,
            massUnit = types.find { it.key == MeasurementType.WEIGHT }?.unit ?: UnitType.KG,
            finding = finding,
        )
    }

    /** Mass of a body component, which may be stored as a share of the weight. */
    private fun MeasurementWithValues.massKg(key: MeasurementType.Key<*>): Float? {
        fun measured(key: MeasurementType.Key<*>) = values.find { it.type.key == key && !it.value.inherited }
        val component = measured(key) ?: return null
        val number = component.number ?: return null
        if (component.type.unit != UnitType.PERCENT) {
            return ConverterUtils.convertFloatValueUnit(number, component.type.unit, UnitType.KG)
        }
        val weight = measured(MeasurementType.WEIGHT) ?: return null
        return weight.number?.let { ConverterUtils.convertFloatValueUnit(it, weight.type.unit, UnitType.KG) * number / 100 }
    }

    private fun yearRhythm(history: List<TrendPoint>, noise: Float): YearRhythm? {
        if (history.size <= 40 || history.daysSpanned() < 730) return null
        val distances = history.zip(history.neighbours(LONG_TREND_REACH_DAYS)) { reading, around ->
            LocaleUtils.toLocalDate(reading.time).month to reading.value - (TrendLine.through(around)?.valueAt(reading.time) ?: reading.value)
        }.groupBy({ it.first }, { it.second })
        val rhythm = YearRhythm(
            Month.entries.associateWith { month -> distances[month]?.takeIf { it.size > 2 }?.average()?.toFloat() ?: 0f }
        )
        val swing = rhythm.deviations.getValue(rhythm.highest) - rhythm.deviations.getValue(rhythm.lowest)
        return rhythm.takeIf { swing > max(noise, abs(history.last().value) * 0.008f) }
    }

    private fun unusual(
        measured: List<MeasurementWithValues>,
        deviations: Map<Long, Float>,
        minimum: Float,
    ): List<UnusualMeasurement> {
        val latest = measured.last().measurement.timestamp
        val recent = deviations.filterKeys { it > latest - 365 * TrendLine.DAY_MILLIS }
        val typical = typicalDeviation(recent.values)
        if (typical == 0f) return emptyList()
        val limit = max(3 * typical, minimum)
        return measured.asReversed().mapNotNull { m ->
            val deviation = recent[m.measurement.timestamp]?.takeIf { abs(it) > limit } ?: return@mapNotNull null
            UnusualMeasurement(
                measurementId = m.measurement.id,
                timestamp = m.measurement.timestamp,
                deviation = deviation,
                comment = m.values.find { it.type.key == MeasurementType.COMMENT }?.value?.textValue?.takeIf { it.isNotBlank() },
            )
        }.take(3)
    }

    /** Distance of each reading from the trend of the others around it, by timestamp. */
    private fun List<TrendPoint>.deviationsFromTrend(): Map<Long, Float> =
        zip(neighbours(UNUSUAL_REACH_DAYS)) { reading, around ->
            val others = around - reading
            if (others.size <= 5) null
            else TrendLine.through(others)?.let { reading.time to reading.value - it.valueAt(reading.time) }
        }.filterNotNull().toMap()

    /** Median based, so that an outlier cannot hide itself; 0 without enough readings. */
    private fun typicalDeviation(deviations: Collection<Float>): Float =
        if (deviations.size < 10) 0f else deviations.map { abs(it) }.sorted()[deviations.size / 2] * 1.4826f

    /** For each reading all within [reachDays] around it, itself included. */
    private fun List<TrendPoint>.neighbours(reachDays: Int): List<List<TrendPoint>> {
        val reach = reachDays * TrendLine.DAY_MILLIS
        var from = 0
        var to = 0
        return map { reading ->
            while (this[from].time < reading.time - reach) from++
            while (to < size && this[to].time <= reading.time + reach) to++
            subList(from, to)
        }
    }

    private fun List<TrendPoint>.daysSpanned(): Double =
        if (isEmpty()) 0.0 else (last().time - first().time).toDouble() / TrendLine.DAY_MILLIS

    companion object {
        const val MIN_READINGS = 5
        private const val TREND_REACH_DAYS = 21
        private const val UNUSUAL_REACH_DAYS = 30
        private const val LONG_TREND_REACH_DAYS = 270
        private const val CLEAR_MASS_CHANGE_KG = 0.5f

        /** Types for which the split into fat and muscle explains the change. */
        private val compositionKeys = setOf(
            MeasurementType.WEIGHT, MeasurementType.BODY_FAT, MeasurementType.MUSCLE, MeasurementType.LBM,
        )
    }
}
