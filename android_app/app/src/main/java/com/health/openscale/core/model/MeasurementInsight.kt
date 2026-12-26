/*
 * openScale
 * Copyright (C) 2026 olie.xdev <olie.xdeveloper@googlemail.com>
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
package com.health.openscale.core.model

import androidx.compose.runtime.Immutable
import com.health.openscale.core.data.MeasurementType
import com.health.openscale.core.data.UnitType
import com.health.openscale.core.service.TrendPoint
import java.time.LocalDate
import java.time.Month
import java.time.YearMonth

/**
 * What the readings of one type tell. A part is null when there are too few readings for it or
 * nothing worth saying.
 */
@Immutable
data class MeasurementInsight(
    val type: MeasurementType,
    val development: Development? = null,
    val pace: Pace? = null,
    val bodyComposition: BodyCompositionChange? = null,
    val yearRhythm: YearRhythm? = null,
    val unusual: List<UnusualMeasurement> = emptyList(),
)

/**
 * @property readings All readings of the period, oldest first.
 * @property trend The local trend at each of them.
 * @property usualDeviation How far readings normally lie from the trend, in either direction.
 * @property changePerMonth Null while the value is stable.
 */
@Immutable
data class Development(
    val readings: List<TrendPoint>,
    val trend: List<TrendPoint>,
    val usualDeviation: Float?,
    val average: Float,
    val changePerMonth: Float?,
    val record: Record?,
)

/**
 * The latest reading is the best one with regard to the user's goal.
 *
 * @property since When it was last as good; null = never before.
 */
@Immutable
data class Record(val isLow: Boolean, val since: LocalDate?)

/** How fast the value changed in each calendar month, oldest first. */
@Immutable
data class Pace(val months: List<Month>, val verdict: Verdict) {

    /** @property change Per 30 days, so a month that is still running compares fairly. */
    @Immutable
    data class Month(val month: YearMonth, val change: Float)

    @Immutable
    sealed interface Verdict {
        data class Unchanged(val weeks: Int) : Verdict
        data object Steady : Verdict
        data object DownAgain : Verdict
        data object UpAgain : Verdict
        data class SlowerThan(val month: YearMonth) : Verdict
        data class FasterThan(val month: YearMonth) : Verdict
        data class AsFastAs(val month: YearMonth) : Verdict
    }
}

/**
 * Change of fat and muscle mass over the period.
 *
 * @property massUnit The unit the user weighs in.
 */
@Immutable
data class BodyCompositionChange(
    val fatType: MeasurementType,
    val muscleType: MeasurementType,
    val fatKg: Float,
    val muscleKg: Float,
    val massUnit: UnitType,
    val finding: Finding,
) {
    enum class Finding {
        FAT_LOST_MUSCLE_GAINED,
        MOSTLY_FAT_LOST,
        FAT_AND_MUSCLE_LOST,
        FAT_AND_MUSCLE_GAINED,
        MOSTLY_FAT_GAINED,
        MUSCLE_GAINED,
        MOSTLY_MUSCLE_LOST,
    }
}

/** Average distance of each calendar month from the long-term trend. */
@Immutable
data class YearRhythm(val deviations: Map<Month, Float>) {
    val highest: Month get() = deviations.maxBy { it.value }.key
    val lowest: Month get() = deviations.minBy { it.value }.key
}

/** A reading far off the trend of the weeks around it. */
@Immutable
data class UnusualMeasurement(
    val measurementId: Int,
    val timestamp: Long,
    val deviation: Float,
    val comment: String?,
)
