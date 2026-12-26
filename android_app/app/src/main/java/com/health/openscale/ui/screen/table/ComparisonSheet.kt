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
package com.health.openscale.ui.screen.table

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.health.openscale.R
import com.health.openscale.core.data.InputFieldType
import com.health.openscale.core.data.MeasurementType
import com.health.openscale.core.data.UnitType
import com.health.openscale.core.model.AggregatedMeasurement
import com.health.openscale.core.utils.LocaleUtils
import com.health.openscale.ui.components.ComparedImage
import com.health.openscale.ui.components.FullscreenImageComparisonViewer
import com.health.openscale.ui.components.MeasurementImageThumbnail
import com.health.openscale.ui.screen.components.AppSheet
import com.health.openscale.ui.screen.components.GroupRow
import com.health.openscale.ui.screen.components.RowGroup
import com.health.openscale.ui.screen.components.RowLabel
import com.health.openscale.ui.screen.components.SegmentedChoice
import com.health.openscale.ui.screen.components.TypeIcon
import com.health.openscale.ui.shared.SharedViewModel
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.temporal.ChronoUnit
import kotlin.math.abs

private enum class ChangeMode(val labelResId: Int) {
    ABSOLUTE(R.string.comparison_mode_absolute),
    PERCENT(R.string.comparison_mode_percent),
    PER_WEEK(R.string.comparison_mode_per_week),
}

private const val MISSING = "–"

/** Below this many days apart, a weekly rate is mostly noise. */
private const val MIN_DAYS_FOR_WEEKLY_RATE = 2

/** What changed between two rows of the table. */
@Composable
fun ComparisonSheet(
    older: AggregatedMeasurement,
    newer: AggregatedMeasurement,
    isAverage: Boolean,
    sharedViewModel: SharedViewModel,
    onDismiss: () -> Unit,
) {
    val types by sharedViewModel.measurementTypes.collectAsState()
    var mode by rememberSaveable { mutableStateOf(ChangeMode.ABSOLUTE) }
    val oldValues = older.enriched.measurementWithValues
    val newValues = newer.enriched.measurementWithValues
    val oldDate = LocaleUtils.toLocalDate(older.measurement.timestamp)
    val newDate = LocaleUtils.toLocalDate(newer.measurement.timestamp)
    val days = ChronoUnit.DAYS.between(oldDate, newDate).toInt()
    val dateFormat = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
    val measuredTypes = remember(types, older, newer) {
        types.filter { it.isEnabled && (oldValues.valueOf(it.id) != null || newValues.valueOf(it.id) != null) }
    }

    AppSheet(title = "${oldDate.format(dateFormat)} – ${newDate.format(dateFormat)}", onDismiss = onDismiss) {
        SegmentedChoice(
            options = ChangeMode.entries.filter { it != ChangeMode.PER_WEEK || days >= MIN_DAYS_FOR_WEEKLY_RATE },
            selected = mode,
            onSelect = { mode = it },
            label = { stringResource(it.labelResId) },
        )
        RowGroup {
            measuredTypes.forEach { type ->
                val oldValue = oldValues.valueOf(type.id)
                val newValue = newValues.valueOf(type.id)
                if (type.inputType == InputFieldType.IMAGE) {
                    PhotoRow(
                        type = type,
                        older = ComparedImage(sharedViewModel.imageFile(oldValue?.value?.textValue), oldDate.format(dateFormat)),
                        newer = ComparedImage(sharedViewModel.imageFile(newValue?.value?.textValue), newDate.format(dateFormat)),
                    )
                } else if (type.isNumeric()) {
                    NumberRow(type, oldValue?.number, newValue?.number, isAverage, mode, days)
                }
            }
        }
    }
}

@Composable
private fun NumberRow(type: MeasurementType, older: Float?, newer: Float?, isAverage: Boolean, mode: ChangeMode, days: Int) {
    fun text(value: Float?) = value?.let { LocaleUtils.formatMeasurement(it, type.unit, isAverage) } ?: MISSING
    GroupRow {
        TypeIcon(type)
        RowLabel(type.getDisplayName(LocalContext.current), "${text(older)} → ${text(newer)}")
        Text(
            text = if (older == null || newer == null) MISSING else change(
                older = LocaleUtils.roundMeasurement(older, type.unit, isAverage),
                newer = LocaleUtils.roundMeasurement(newer, type.unit, isAverage),
                unit = type.unit,
                mode = mode,
                days = days,
            ),
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Medium,
        )
    }
}

private fun change(older: Float, newer: Float, unit: UnitType, mode: ChangeMode, days: Int): String {
    val change = newer - older
    return when (mode) {
        ChangeMode.ABSOLUTE -> LocaleUtils.formatChange(change, unit)
        ChangeMode.PERCENT ->
            if (older == 0f) MISSING else LocaleUtils.formatChange(change / abs(older) * 100f, UnitType.PERCENT, computed = true)
        ChangeMode.PER_WEEK -> LocaleUtils.formatChange(change * 7 / days, unit)
    }
}

@Composable
private fun PhotoRow(type: MeasurementType, older: ComparedImage, newer: ComparedImage) {
    val name = type.getDisplayName(LocalContext.current)
    var isOpen by remember { mutableStateOf(false) }
    GroupRow(onClick = { isOpen = true }) {
        TypeIcon(type)
        RowLabel(name)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(older, newer).forEach { MeasurementImageThumbnail(it.file, it.label, Modifier.size(44.dp)) }
        }
    }
    if (isOpen) FullscreenImageComparisonViewer(older, newer, title = name, type = type, onDismiss = { isOpen = false })
}
