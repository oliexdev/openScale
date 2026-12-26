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
package com.health.openscale.core.service

import com.google.common.truth.Truth.assertThat
import com.health.openscale.core.data.SmoothingLevel
import com.health.openscale.core.data.Trend
import org.junit.Test

class TrendCalculatorTest {

    private val calc = TrendCalculator()

    @Test
    fun equalValues_areNone() {
        assertThat(calc.calculate(100f, 100f)).isEqualTo(Trend.NONE)
    }

    @Test
    fun increase_isUp() {
        assertThat(calc.calculate(101f, 100f)).isEqualTo(Trend.UP)
    }

    @Test
    fun decrease_isDown() {
        assertThat(calc.calculate(99f, 100f)).isEqualTo(Trend.DOWN)
    }

    @Test
    fun deltaWithinEpsilon_isNone() {
        assertThat(calc.calculate(100.05f, 100f, epsilon = 0.1f)).isEqualTo(Trend.NONE)
    }

    @Test
    fun deltaAboveEpsilon_isUp() {
        assertThat(calc.calculate(100.2f, 100f, epsilon = 0.1f)).isEqualTo(Trend.UP)
    }

    @Test
    fun deltaBelowNegativeEpsilon_isDown() {
        assertThat(calc.calculate(99.8f, 100f, epsilon = 0.1f)).isEqualTo(Trend.DOWN)
    }

    // --- trend line, projection and smoothing of a series ---

    /** One reading per day, the first one on day 0. */
    private fun daily(vararg values: Float) = values.mapIndexed { day, value -> TrendPoint(day * TrendLine.DAY_MILLIS, value) }

    @Test
    fun trendLine_followsAStraightSeries() {
        val line = TrendLine.through(daily(80f, 79f, 78f))!!

        assertThat(line.perDay).isWithin(1e-4).of(-1.0)
        assertThat(line.valueAt(3 * TrendLine.DAY_MILLIS)).isWithin(1e-3f).of(77f)
    }

    @Test
    fun trendLine_needsTwoPointsInTime() {
        assertThat(TrendLine.through(daily(80f))).isNull()
        assertThat(TrendLine.through(listOf(TrendPoint(5, 80f), TrendPoint(5, 81f)))).isNull()
    }

    @Test
    fun recentTrend_isNullWhenTheReadingsSpanLessThanAWeek() {
        val week = daily(*FloatArray(8) { 80f - it })

        assertThat(week.take(7).recentTrend(until = week.last().time)).isNull()
        assertThat(week.recentTrend(until = week.last().time)!!.perDay).isWithin(1e-4).of(-1.0)
    }

    @Test
    fun recentTrend_ignoresOlderReadings() {
        val readings = daily(*FloatArray(60) { if (it < 25) 100f else 80f })

        assertThat(readings.recentTrend(until = readings.last().time)!!.perDay).isWithin(1e-4).of(0.0)
    }

    @Test
    fun projected_continuesTheTrendFromTheLastReading() {
        val projected = daily(80f, 79.5f, 79f, 78.5f).projected(days = 10)!!

        assertThat(projected.time).isEqualTo(13 * TrendLine.DAY_MILLIS)
        assertThat(projected.value).isWithin(1e-2f).of(73.5f)
    }

    @Test
    fun projected_needsFourReadingsAndNeverGoesBelowZero() {
        assertThat(daily(3f, 2f, 1f).projected(days = 10)).isNull()
        assertThat(daily(4f, 3f, 2f, 1f).projected(days = 10)!!.value).isEqualTo(0f)
    }

    @Test
    fun smoothed_averagesNeighboursAndKeepsBothEnds() {
        val readings = daily(1f, 4f, 1f, 4f)

        assertThat(readings.smoothed(SmoothingLevel.NONE)).isEqualTo(readings)
        assertThat(readings.smoothed(SmoothingLevel.LIGHT).map { it.value }).containsExactly(1f, 2f, 3f, 4f).inOrder()
        assertThat(readings.smoothed(SmoothingLevel.LIGHT).map { it.time }).isEqualTo(readings.map { it.time })
    }
}
