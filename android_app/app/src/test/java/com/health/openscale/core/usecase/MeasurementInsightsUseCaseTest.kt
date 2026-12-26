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
package com.health.openscale.core.usecase

import com.google.common.truth.Truth.assertThat
import com.health.openscale.core.data.InputFieldType
import com.health.openscale.core.data.MeasurementType
import com.health.openscale.core.data.UnitType
import com.health.openscale.core.model.BodyCompositionChange.Finding
import com.health.openscale.core.model.MeasurementInsight
import com.health.openscale.core.model.MeasurementWithValues
import com.health.openscale.core.model.Pace
import com.health.openscale.core.model.Record
import com.health.openscale.testutil.Fixtures
import java.time.LocalDate
import java.time.Month
import java.time.YearMonth
import java.time.ZoneId
import kotlin.math.PI
import kotlin.math.cos
import org.junit.Test

/** Tests what [MeasurementInsightsUseCase] finds in made-up histories, and what it keeps quiet about. */
class MeasurementInsightsUseCaseTest {

    private val useCase = MeasurementInsightsUseCase()
    private val weight = Fixtures.type(id = 1, identity = MeasurementType.WEIGHT.identity).copy(unit = UnitType.KG)
    private val fat = Fixtures.type(id = 2, identity = MeasurementType.BODY_FAT.identity).copy(unit = UnitType.PERCENT)
    private val muscle = Fixtures.type(id = 3, identity = MeasurementType.MUSCLE.identity).copy(unit = UnitType.PERCENT)
    private val visceralFat = Fixtures.type(id = 4, inputType = InputFieldType.INT).copy(unit = UnitType.KCAL)

    private val firstDay = LocalDate.of(2025, 1, 1)

    /** Small, regular ups and downs, as every scale shows them. */
    private fun jitter(day: Int) = if (day % 2 == 0) 0.1f else -0.1f

    private fun day(index: Int, vararg values: Pair<MeasurementType, Float>): MeasurementWithValues =
        Fixtures.mwv(
            measurementId = index + 1,
            timestamp = firstDay.plusDays(index.toLong()).atTime(8, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(),
            values = values.map { (type, value) -> Fixtures.valueWithType(type, value, index + 1) },
        )

    private fun weights(days: Int, value: (Int) -> Float) = (0 until days).map { day(it, weight to value(it)) }

    private fun insights(measurements: List<MeasurementWithValues>, goal: Float? = null): MeasurementInsight =
        useCase.compute(measurements, weight, goalValue = goal)

    @Test
    fun tooFewReadings_tellNothing() {
        assertThat(insights(emptyList())).isEqualTo(MeasurementInsight(weight))
        assertThat(insights(weights(4) { 80f - it })).isEqualTo(MeasurementInsight(weight))
    }

    @Test
    fun aSteadyLoss_isReportedPerMonth() {
        val development = insights(weights(90) { 80f - it * 0.05f + jitter(it) }).development!!

        assertThat(development.changePerMonth!!).isWithin(0.05f).of(-1.5f)
        assertThat(development.usualDeviation!!).isWithin(0.05f).of(0.2f)
        assertThat(development.trend).hasSize(90)
    }

    @Test
    fun ordinaryUpsAndDowns_areNoChange() {
        val insight = insights(weights(90) { 80f + jitter(it) })

        assertThat(insight.development!!.changePerMonth).isNull()
        assertThat(insight.pace).isNull()
        assertThat(insight.unusual).isEmpty()
    }

    @Test
    fun onlyThePeriodCounts_forTheDevelopment() {
        val history = weights(120) { if (it < 60) 90f - it * 0.1f else 70f }

        val development = useCase.compute(history, weight, startMillis = history[60].measurement.timestamp).development!!

        assertThat(development.readings).hasSize(60)
        assertThat(development.average).isWithin(1e-3f).of(70f)
    }

    @Test
    fun carriedOverValues_areNoReadings() {
        val history = weights(30) { 80f - it * 0.1f }.map { m ->
            m.copy(values = m.values.map { it.copy(value = it.value.copy(inherited = true)) })
        }

        assertThat(insights(history).development).isNull()
    }

    @Test
    fun aRecord_needsAGoalInItsDirection() {
        val history = weights(100) { 80f - it * 0.05f }

        assertThat(insights(history).development!!.record).isNull()
        assertThat(insights(history, goal = 70f).development!!.record).isEqualTo(Record(isLow = true, since = null))
        assertThat(insights(history, goal = 90f).development!!.record).isNull()
    }

    @Test
    fun aRecord_namesTheLastTimeItWasAsGood() {
        val history = weights(200) { if (it < 20) 74f else 80f - (it - 20) * 0.033f }

        val record = insights(history, goal = 70f).development!!.record!!

        assertThat(record.isLow).isTrue()
        assertThat(record.since).isEqualTo(firstDay.plusDays(19))
    }

    @Test
    fun aSlowerMonth_isComparedWithTheOneBefore() {
        val january = 31
        val pace = insights(weights(59) { if (it < january) 80f - it * 0.1f else 76.9f - (it - january) * 0.02f + jitter(it) }).pace!!

        assertThat(pace.months.map { it.month }).containsExactly(YearMonth.of(2025, 1), YearMonth.of(2025, 2)).inOrder()
        assertThat(pace.months.first().change).isWithin(0.05f).of(-3f)
        assertThat(pace.verdict).isEqualTo(Pace.Verdict.SlowerThan(YearMonth.of(2025, 1)))
    }

    @Test
    fun aTurnAround_isNamed() {
        val pace = insights(weights(59) { if (it < 31) 80f + it * 0.1f else 83.1f - (it - 31) * 0.1f }).pace!!

        assertThat(pace.verdict).isEqualTo(Pace.Verdict.DownAgain)
    }

    @Test
    fun aStandstillAfterALoss_isCountedInWeeks() {
        val pace = insights(weights(120) { if (it < 60) 90f - it * 0.1f else 84f + jitter(it) }).pace!!

        assertThat((pace.verdict as Pace.Verdict.Unchanged).weeks).isAtLeast(8)
    }

    @Test
    fun wholeNumbersThatHardlyMove_sayNothingAboutPace() {
        val history = (0 until 60).map { index ->
            day(index).copy(values = listOf(Fixtures.intValueWithType(visceralFat, if (index < 30) 8 else 9, index + 1)))
        }

        val insight = useCase.compute(history, visceralFat)

        assertThat(insight.development!!.usualDeviation).isNull()
        assertThat(insight.pace).isNull()
    }

    @Test
    fun bodyComposition_isComparedInKilograms() {
        // 80 kg with 25 % fat become 74 kg with 20 %: 5.2 kg of the 6 kg were fat.
        val history = (0..40).map {
            val share = it / 40f
            day(it, weight to 80f - 6 * share, fat to 25f - 5 * share, muscle to 40f + 3.2f * share)
        }

        val change = insights(history).bodyComposition!!

        assertThat(change.finding).isEqualTo(Finding.MOSTLY_FAT_LOST)
        assertThat(change.fatKg).isLessThan(-3.5f)
        assertThat(change.muscleKg).isWithin(0.5f).of(0f)
        assertThat(change.massUnit).isEqualTo(UnitType.KG)
        assertThat(useCase.compute(history.take(20), weight).bodyComposition).isNull()
    }

    @Test
    fun theRhythmOfTheYear_needsTwoYears() {
        fun seasonal(day: Int) = 80f + 1.5f * cos(2 * PI * day / 365).toFloat()

        val rhythm = insights(weights(800) { seasonal(it) }).yearRhythm!!

        assertThat(rhythm.highest).isAnyOf(Month.DECEMBER, Month.JANUARY)
        assertThat(rhythm.lowest).isAnyOf(Month.JUNE, Month.JULY)
        assertThat(insights(weights(700) { seasonal(it) }).yearRhythm).isNull()
        assertThat(insights(weights(800) { 80f + jitter(it) }).yearRhythm).isNull()
    }

    @Test
    fun anOutlier_isUnusual_butNotTheTrendAroundIt() {
        val history = weights(60) { 80f - it * 0.05f + jitter(it) + if (it == 40) 3f else 0f }

        val unusual = insights(history).unusual.single()

        assertThat(unusual.measurementId).isEqualTo(41)
        assertThat(unusual.deviation).isWithin(0.3f).of(3f)
    }
}
