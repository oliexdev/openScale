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
package com.health.openscale.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.font.FontWeight

/** Material's type scale with the emphasized weights of Material 3 Expressive on headlines and titles. */
val AppTypography = Typography().run {
    copy(
        displayLarge   = displayLarge.copy(fontWeight = FontWeight.Bold),
        displayMedium  = displayMedium.copy(fontWeight = FontWeight.Bold),
        displaySmall   = displaySmall.copy(fontWeight = FontWeight.Bold),
        headlineLarge  = headlineLarge.copy(fontWeight = FontWeight.Bold),
        headlineMedium = headlineMedium.copy(fontWeight = FontWeight.Bold),
        headlineSmall  = headlineSmall.copy(fontWeight = FontWeight.Bold),
        titleLarge     = titleLarge.copy(fontWeight = FontWeight.Bold),
        titleMedium    = titleMedium.copy(fontWeight = FontWeight.SemiBold),
        titleSmall     = titleSmall.copy(fontWeight = FontWeight.SemiBold),
    )
}
