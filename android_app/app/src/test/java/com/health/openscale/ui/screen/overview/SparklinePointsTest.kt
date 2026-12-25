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
package com.health.openscale.ui.screen.overview

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class SparklinePointsTest {

    @Test
    fun `needs two different points in time`() {
        assertThat(sparklinePoints(emptyList())).isEmpty()
        assertThat(sparklinePoints(listOf(1L to 80f))).isEmpty()
        assertThat(sparklinePoints(listOf(1L to 80f, 1L to 81f))).isEmpty()
    }

    @Test
    fun `scales time and value, with the highest value on top`() {
        val points = sparklinePoints(listOf(0L to 80f, 25L to 82f, 100L to 81f))
        assertThat(points.map { it.x }).containsExactly(0f, 0.25f, 1f).inOrder()
        assertThat(points.map { it.y }).containsExactly(1f, 0f, 0.5f).inOrder()
    }

    @Test
    fun `constant values run through the middle`() {
        assertThat(sparklinePoints(listOf(0L to 80f, 1L to 80f)).map { it.y }).containsExactly(0.5f, 0.5f)
    }

    @Test
    fun `long histories are reduced and still end at the newest point`() {
        val points = sparklinePoints((0L..5000L).map { it to it.toFloat() }, maxPoints = 60)
        assertThat(points.size).isAtMost(60)
        assertThat(points.last().x).isEqualTo(1f)
        assertThat(points.map { it.x }).isInStrictOrder()
    }
}
