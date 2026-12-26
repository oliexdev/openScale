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

import com.health.openscale.core.data.SmoothingLevel
import com.health.openscale.core.data.Trend
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs

/**
 * Provides utility to calculate a [Trend] based on two values.
 */
@Singleton
class TrendCalculator @Inject constructor() {

    /**
     * Compares the given values and returns a [Trend].
     *
     * @param current The current value.
     * @param previous The previous value to compare with.
     * @param epsilon Optional threshold below which the difference counts as stable.
     * @return [Trend.UP], [Trend.DOWN], or [Trend.NONE] if difference ≤ epsilon.
     */
    fun calculate(current: Float, previous: Float, epsilon: Float = 0.0f): Trend {
        val delta = current - previous
        return when {
            abs(delta) <= epsilon -> Trend.NONE
            delta > 0f -> Trend.UP
            else -> Trend.DOWN
        }
    }
}

/** One reading of a value on the time axis. */
data class TrendPoint(val time: Long, val value: Float)

/** Straight line through a series of readings (least squares). */
class TrendLine private constructor(
    private val meanTime: Double,
    private val meanValue: Double,
    private val perMilli: Double,
) {
    val perDay: Double get() = perMilli * DAY_MILLIS

    fun valueAt(time: Long): Float = (meanValue + perMilli * (time - meanTime)).toFloat()

    companion object {
        const val DAY_MILLIS = 24 * 60 * 60 * 1000L

        /** Null without two different points in time. */
        fun through(points: List<TrendPoint>): TrendLine? {
            if (points.size < 2) return null
            val meanTime = points.sumOf { it.time.toDouble() } / points.size
            val meanValue = points.sumOf { it.value.toDouble() } / points.size
            val spread = points.sumOf { (it.time - meanTime) * (it.time - meanTime) }
            if (spread == 0.0) return null
            val slope = points.sumOf { (it.time - meanTime) * (it.value - meanValue) } / spread
            return TrendLine(meanTime, meanValue, slope)
        }
    }
}

const val RECENT_TREND_DAYS = 30

/**
 * Trend of the last [RECENT_TREND_DAYS] days before [until], from readings in chronological order.
 * Null when they are too few or too close together to tell a direction from daily ups and downs.
 */
fun List<TrendPoint>.recentTrend(until: Long): TrendLine? {
    val recent = filter { it.time in until - RECENT_TREND_DAYS * TrendLine.DAY_MILLIS..until }
    if (recent.size < 3 || recent.last().time - recent.first().time < 7 * TrendLine.DAY_MILLIS) return null
    return TrendLine.through(recent)
}

/** Continues the straight trend of the last six weeks by [days]; null with fewer than four readings. */
fun List<TrendPoint>.projected(days: Int): TrendPoint? {
    if (days <= 0 || size < 4) return null
    val last = last()
    val basis = filter { it.time >= last.time - 42 * TrendLine.DAY_MILLIS }.takeIf { it.size >= 4 } ?: takeLast(4)
    val change = TrendLine.through(basis)?.let { it.perDay * days } ?: return null
    return TrendPoint(last.time + days * TrendLine.DAY_MILLIS, (last.value + change.toFloat()).coerceAtLeast(0f))
}

/** Averages every reading with its neighbours; towards the ends the window shrinks evenly. */
fun List<TrendPoint>.smoothed(level: SmoothingLevel): List<TrendPoint> = mapIndexed { index, point ->
    val reach = minOf(level.reach, index, lastIndex - index)
    if (reach == 0) point
    else point.copy(value = subList(index - reach, index + reach + 1).map { it.value }.average().toFloat())
}
