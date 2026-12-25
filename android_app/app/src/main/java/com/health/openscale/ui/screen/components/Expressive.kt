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
package com.health.openscale.ui.screen.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.health.openscale.core.data.MeasurementType
import com.health.openscale.ui.components.RoundMeasurementIcon
import com.health.openscale.ui.theme.card
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Corners of row [index] in a group of [count] rows: rounded outside, tight where the rows touch. */
fun connectedRowShape(index: Int, count: Int): Shape {
    val top = if (index == 0) 28.dp else 6.dp
    val bottom = if (index == count - 1) 28.dp else 6.dp
    return RoundedCornerShape(top, top, bottom, bottom)
}

/**
 * Material's connected button group for a single choice, which is internal in the stable releases.
 * Nothing is marked when [selected] is not among the [options].
 */
@Composable
fun <T> ConnectedChoiceRow(
    options: List<Pair<T, String>>,
    selected: T?,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth().selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        options.forEachIndexed { index, (value, label) ->
            val isSelected = value == selected
            val start = if (index == 0) 24.dp else 8.dp
            val end = if (index == options.lastIndex) 24.dp else 8.dp
            Surface(
                selected = isSelected,
                onClick = { onSelect(value) },
                modifier = Modifier.weight(1f).semantics { role = Role.RadioButton },
                shape = if (isSelected) CircleShape else RoundedCornerShape(start, end, end, start),
                color = if (isSelected) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.surfaceContainerHighest,
                contentColor = if (isSelected) MaterialTheme.colorScheme.onPrimary
                else MaterialTheme.colorScheme.onSurfaceVariant,
            ) {
                Box(Modifier.heightIn(min = 44.dp).padding(horizontal = 6.dp), Alignment.Center) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** Figures side by side as one group, label above value. */
@Composable
fun StatTileRow(stats: List<Pair<String, String>>, modifier: Modifier = Modifier, container: Color = MaterialTheme.colorScheme.card) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        stats.forEachIndexed { index, (label, value) ->
            val start = if (index == 0) 20.dp else 6.dp
            val end = if (index == stats.lastIndex) 20.dp else 6.dp
            Column(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(start, end, end, start))
                    .background(container)
                    .padding(horizontal = 12.dp, vertical = 10.dp)
            ) {
                Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                Text(
                    text = value,
                    style = MaterialTheme.typography.titleMedium,
                    autoSize = TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = 16.sp),
                    maxLines = 1,
                )
            }
        }
    }
}

/**
 * The icon of a measurement type in a shape of its own. The user picks the type's colour, so both
 * tones are derived from it to stay readable on any theme.
 */
@Composable
fun MeasurementTypeIconBadge(type: MeasurementType, modifier: Modifier = Modifier, size: Dp = 24.dp) {
    val color = Color(type.color)
    RoundMeasurementIcon(
        icon = type.icon.resource,
        modifier = modifier,
        size = size,
        backgroundTint = color.copy(alpha = 0.3f).compositeOver(MaterialTheme.colorScheme.card),
        iconTint = lerp(color, MaterialTheme.colorScheme.onSurface, 0.65f),
        shape = expressiveShape(type.id),
    )
}

/** A stable shape per measurement type, so a type is not told apart by its colour alone. */
internal fun expressiveShape(typeId: Int): Shape = when (typeId.mod(6)) {
    0    -> cookieShape(lobes = 6, depth = 0.14f)
    1    -> cookieShape(lobes = 9, depth = 0.12f)
    2    -> cookieShape(lobes = 4, depth = 0.24f)
    3    -> cookieShape(lobes = 5, depth = 0.14f)
    4    -> cookieShape(lobes = 7, depth = 0.16f)
    else -> cookieShape(lobes = 8, depth = 0.24f)
}

/**
 * A round shape with soft [lobes], cut in by [depth] of the radius between them.
 * Stands in for Material's own MaterialShapes, which are internal in the stable releases.
 */
internal fun cookieShape(lobes: Int, depth: Float) = GenericShape { size, _ ->
    val steps = lobes * 16
    for (i in 0 until steps) {
        val angle  = 2 * PI * i / steps
        val radius = 0.5 * (1 - depth * (1 - cos(angle * lobes)) / 2)
        val x = (size.width * (0.5 + radius * sin(angle))).toFloat()
        val y = (size.height * (0.5 - radius * cos(angle))).toFloat()
        if (i == 0) moveTo(x, y) else lineTo(x, y)
    }
    close()
}
