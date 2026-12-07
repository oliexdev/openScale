/*
 * openScale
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
package com.health.openscale.ui.screen.components

import java.time.LocalDate
import java.time.temporal.ChronoField
import kotlin.math.ceil
import kotlin.math.floor

internal enum class ChartDateScale(
    val labelPattern: String,
    private val shortestUnitDays: Int,
) {
    DAY("d MMM", 1),
    MONTH("MMM yy", 28),
    YEAR("uuuu", 365);

    fun fittingTickDays(
        visibleDays: ClosedFloatingPointRange<Double>,
        dataDays: ClosedFloatingPointRange<Double>,
        estimatedGapDays: Double,
        labelWidthDays: (Double) -> Double,
    ): List<Double> {
        var minimumGapDays = estimatedGapDays
        while (true) {
            val ticks = tickDays(visibleDays, dataDays, minimumGapDays)
            val widths = ticks.map(labelWidthDays)
            val widest = widths.maxOrNull() ?: return emptyList()

            // A wider label can change the calendar interval and put different dates on the axis.
            if (widest > minimumGapDays) {
                minimumGapDays = widest
                continue
            }

            return ticks.filterIndexed { index, day ->
                val halfWidth = widths[index] / 2
                day - halfWidth >= visibleDays.start && day + halfWidth <= visibleDays.endInclusive
            }
        }
    }

    fun tickDays(
        visibleDays: ClosedFloatingPointRange<Double>,
        dataDays: ClosedFloatingPointRange<Double>,
        minimumGapDays: Double,
    ): List<Double> {
        val start = maxOf(visibleDays.start, dataDays.start)
        val end = minOf(visibleDays.endInclusive, dataDays.endInclusive)
        if (start > end) return emptyList()

        val gap = minimumGapDays.coerceAtMost(dataDays.endInclusive - dataDays.start + 1)
        val step = ceil(gap / shortestUnitDays).toLong().coerceAtLeast(1)
        val firstDay = ceil(start).toLong()
        val lastDay = floor(end).toLong()
        val firstIndex = unitIndex(LocalDate.ofEpochDay(firstDay))
        val alignedIndex = firstIndex - Math.floorMod(firstIndex, step)

        val ticks = generateSequence(alignedIndex) { it + step }
            .map(::epochDay)
            .takeWhile { it <= lastDay }
            .filter { it >= firstDay }
            .map(Long::toDouble)
            .toList()

        return ticks.ifEmpty { listOf((start + end) / 2) }
    }

    private fun unitIndex(date: LocalDate): Long = when (this) {
        DAY -> date.toEpochDay()
        MONTH -> date.getLong(ChronoField.PROLEPTIC_MONTH)
        YEAR -> date.year.toLong()
    }

    private fun epochDay(index: Long): Long = when (this) {
        DAY -> index
        MONTH -> LocalDate.of(0, 1, 1).plusMonths(index).toEpochDay()
        YEAR -> LocalDate.of(index.toInt(), 1, 1).toEpochDay()
    }
}

internal fun chartDateScale(visibleSpanDays: Double): ChartDateScale = when {
    visibleSpanDays >= 2 * 365 -> ChartDateScale.YEAR
    visibleSpanDays >= 90 -> ChartDateScale.MONTH
    else -> ChartDateScale.DAY
}
