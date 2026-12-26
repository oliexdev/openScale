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
package com.health.openscale.core.utils

import java.time.Period
import java.time.ZoneId

object CalculationUtils {
    fun ageOn(dateMillis: Long, birthDateMillis: Long, zone: ZoneId = ZoneId.systemDefault()): Int {
        val birth = LocaleUtils.fromStoredDate(birthDateMillis, zone)
        val onDate = LocaleUtils.toLocalDate(dateMillis, zone)
        return Period.between(birth, onDate).years.coerceAtLeast(0)
    }

    /**
     * Rounds a float value to two decimal places.
     */
    fun roundTo(value: Float): Float {
        return (value * 100).toInt() / 100.0f
    }
}
