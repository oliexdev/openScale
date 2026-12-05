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

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class MeasurementSourceTest {

    @Test
    fun `every source survives encode and parse`() {
        val sources = listOf(
            MeasurementSource.Unknown,
            MeasurementSource.Manual,
            MeasurementSource.Csv,
            MeasurementSource.Demo,
            MeasurementSource.Ble("beurer.bf710"),
            MeasurementSource.Provider("com.health.openscale.sync", "health_connect"),
            MeasurementSource.Provider("com.example.app", null),
            MeasurementSource.Other("some:future-source"),
        )

        sources.forEach { assertThat(MeasurementSource.parse(it.encode())).isEqualTo(it) }
    }

    @Test
    fun `stored strings keep their format`() {
        assertThat(MeasurementSource.Ble("beurer.bf710").encode()).isEqualTo("ble:beurer.bf710")
        assertThat(MeasurementSource.Provider("com.x", "wger").encode()).isEqualTo("provider:com.x/wger")
        assertThat(MeasurementSource.parse("")).isEqualTo(MeasurementSource.Unknown)
        assertThat(MeasurementSource.parse("ble:")).isEqualTo(MeasurementSource.Other("ble:"))
    }
}
