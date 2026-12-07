package com.health.openscale.ui.screen.components

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChartDateTicksTest {
    @Test
    fun wideDayLabelsHaveRoomBetweenTicksAndAtBothEdges() {
        val data = day("2022-12-01")..day("2026-12-01")
        val visible = day("2026-10-03")..day("2026-11-30")
        // The sampled labels fit in seven days, but a two-digit November date needs more room.
        val width: (Double) -> Double = { if (it >= day("2026-11-10")) 8.8 else 7.0 }
        val ticks = ChartDateScale.DAY.fittingTickDays(visible, data, 7.0, width)

        val visibleTicks = ticks.filter { it in visible }
        assertTrue(visibleTicks.size >= 4)
        for ((first, second) in visibleTicks.zipWithNext()) {
            assertTrue(
                "There is too little space to draw both labels in full",
                second - first >= maxOf(width(first), width(second)),
            )
        }
        for (tick in visibleTicks) {
            assertTrue(
                "Label at ${LocalDate.ofEpochDay(tick.toLong())} crosses the viewport edge",
                tick - width(tick) / 2 >= visible.start && tick + width(tick) / 2 <= visible.endInclusive,
            )
        }
    }

    @Test
    fun scaleFollowsTheVisibleSpan() {
        assertEquals(ChartDateScale.YEAR, chartDateScale(730.0))
        assertEquals(ChartDateScale.MONTH, chartDateScale(729.0))
        assertEquals(ChartDateScale.MONTH, chartDateScale(90.0))
        assertEquals(ChartDateScale.DAY, chartDateScale(89.0))
    }

    @Test
    fun yearsUseJanuaryFirstEvenWhenMeasurementsStartInNovember() {
        val dates = day("2017-11-15")..day("2026-10-10")
        val ticks = ChartDateScale.YEAR.tickDays(dates, dates, minimumGapDays = 500.0)

        assertEquals(
            listOf("2018-01-01", "2020-01-01", "2022-01-01", "2024-01-01", "2026-01-01").map(::day),
            ticks,
        )
    }

    @Test
    fun monthsUseCalendarBoundariesAcrossFebruary() {
        val dates = day("2024-01-27")..day("2024-04-09")

        assertEquals(
            listOf("2024-02-01", "2024-03-01", "2024-04-01").map(::day),
            ChartDateScale.MONTH.tickDays(dates, dates, minimumGapDays = 20.0),
        )
    }

    @Test
    fun panningKeepsTheSameTickDatesWhereTheWindowsOverlap() {
        val data = day("2024-01-01")..day("2024-12-31")
        val first = day("2024-02-20")..day("2024-06-20")
        val second = day("2024-04-20")..day("2024-08-20")
        val overlap = second.start..first.endInclusive

        assertEquals(
            ChartDateScale.MONTH.tickDays(first, data, 25.0).filter { it in overlap },
            ChartDateScale.MONTH.tickDays(second, data, 25.0).filter { it in overlap },
        )
    }

    @Test
    fun aSingleVisibleDayKeepsALabel() {
        val single = day("2024-02-29")
        val data = day("2024-02-01")..day("2024-03-03")

        assertEquals(listOf(single), ChartDateScale.DAY.tickDays(single..single, data, 30.0))
        assertTrue(ChartDateScale.DAY.tickDays(day("2024-01-01")..day("2024-01-02"), data, 1.0).isEmpty())
    }

    private fun day(isoDate: String): Double = LocalDate.parse(isoDate).toEpochDay().toDouble()
}
