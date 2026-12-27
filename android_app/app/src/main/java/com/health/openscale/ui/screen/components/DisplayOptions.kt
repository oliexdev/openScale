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
package com.health.openscale.ui.screen.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CalendarToday
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.health.openscale.R
import com.health.openscale.core.data.AggregationLevel
import com.health.openscale.core.data.MeasurementTypeIcon
import com.health.openscale.core.data.TimeRangeFilter
import com.health.openscale.core.model.AggregatedMeasurement
import com.health.openscale.core.utils.LocaleUtils
import com.health.openscale.ui.screen.dialog.DateInputDialog
import com.health.openscale.ui.shared.SharedViewModel
import com.health.openscale.ui.shared.SharedViewModel.PageFilter
import com.health.openscale.ui.shared.SharedViewModel.UiState
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.flow.flowOf

/**
 * What a page shows and the measurements for it: the period from [startMillis] to [endMillis], or
 * without one the time range saved for [pageContext].
 */
@Composable
fun rememberPageData(
    pageContext: String,
    sharedViewModel: SharedViewModel,
    startMillis: Long?,
    endMillis: Long?,
): Pair<PageFilter, UiState<List<AggregatedMeasurement>>> {
    val isFixedPeriod = startMillis != null && endMillis != null
    val period = PageFilter(startMillis = startMillis, endMillis = endMillis)
    val filter by remember(pageContext, period) {
        if (isFixedPeriod) flowOf(period) else sharedViewModel.pageFilter(pageContext)
    }.collectAsState(period)
    val state by remember(pageContext, period) {
        if (isFixedPeriod) sharedViewModel.drillDownFlow(startMillis, endMillis) else sharedViewModel.screenFlow(pageContext)
    }.collectAsStateWithLifecycle()
    return filter to state
}

/** Name of the time range for a page header: "3 months", "Since Sep 1, 2026", "Sep 1 – 30, 2026". */
@Composable
fun PageFilter.rangeTitle(): String = when {
    range != TimeRangeFilter.CUSTOM || startMillis == null -> stringResource(range.displayNameResId)
    endMillis != null -> LocaleUtils.formatPeriod(startMillis, endMillis)
    else -> stringResource(R.string.time_range_custom_since, LocaleUtils.toLocalDate(startMillis).format(LocaleUtils.dateFormatter("yMMMd")))
}

/** From the edge of the button to the lines of its icon, to line them up with other content. */
val DisplayOptionsInset = 15.dp

/** Button that opens the [DisplayOptionsSheet]. */
@Composable
fun DisplayOptionsAction(
    pageContext: String,
    sharedViewModel: SharedViewModel,
    showGrouping: Boolean = true,
    content: @Composable ColumnScope.() -> Unit = {},
) {
    var isOpen by remember { mutableStateOf(false) }
    HeaderAction(Icons.Outlined.Tune, stringResource(R.string.display_options), MaterialTheme.colorScheme.onSurfaceVariant) { isOpen = true }
    DisplayOptionsSheet(isOpen, onClose = { isOpen = false }, pageContext, sharedViewModel, showGrouping, content)
}

/**
 * Everything that changes how a page shows its data. Time range and grouping are the same on every
 * page and saved for each page on its own.
 *
 * @param content further options that only this page has.
 */
@Composable
fun DisplayOptionsSheet(
    isOpen: Boolean,
    onClose: () -> Unit,
    pageContext: String,
    sharedViewModel: SharedViewModel,
    showGrouping: Boolean = true,
    content: @Composable ColumnScope.() -> Unit = {},
) {
    var isPickingRange by remember { mutableStateOf(false) }
    val filter by remember(pageContext) { sharedViewModel.pageFilter(pageContext) }.collectAsState(PageFilter())
    if (isPickingRange) {
        CustomRangeSheet(
            filter = filter,
            onDismiss = { isPickingRange = false },
            onConfirm = { start, end -> sharedViewModel.setCustomTimeRange(pageContext, start, end) },
        )
    } else if (isOpen) {
        AppSheet(title = stringResource(R.string.display_options), onDismiss = onClose) {
            DisplayOption(stringResource(R.string.filter_section_time_range)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SegmentedChoice(
                        options = TimeRangeFilter.entries - TimeRangeFilter.CUSTOM,
                        selected = filter.range,
                        onSelect = { sharedViewModel.setTimeRange(pageContext, it) },
                        label = { stringResource(it.displayNameResId) },
                        modifier = Modifier.weight(1f),
                    )
                    IconToggleButton(
                        checked = filter.range == TimeRangeFilter.CUSTOM,
                        onCheckedChange = {
                            onClose()
                            isPickingRange = true
                        },
                        colors = IconButtonDefaults.iconToggleButtonColors(
                            checkedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                            checkedContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        ),
                        modifier = Modifier.background(MaterialTheme.colorScheme.surfaceContainer, CircleShape).size(48.dp),
                    ) {
                        Icon(Icons.Outlined.CalendarToday, stringResource(R.string.time_range_custom_title))
                    }
                }
            }
            if (showGrouping) {
                DisplayOption(stringResource(R.string.display_group_by)) {
                    SegmentedChoice(
                        options = AggregationLevel.entries,
                        selected = filter.level,
                        onSelect = { sharedViewModel.setAggregationLevel(pageContext, it) },
                        label = { stringResource(it.displayNameResId) },
                    )
                }
            }
            content()
        }
    }
}

/** A titled choice inside the display sheet. */
@Composable
fun DisplayOption(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
        content()
    }
}

@Composable
private fun CustomRangeSheet(
    filter: PageFilter,
    onDismiss: () -> Unit,
    onConfirm: (LocalDate, LocalDate?) -> Unit,
) {
    var start by remember {
        mutableStateOf(filter.startMillis?.let(LocaleUtils::toLocalDate) ?: LocalDate.now().minusDays(90))
    }
    var end by remember { mutableStateOf(filter.endMillis?.let(LocaleUtils::toLocalDate) ?: LocalDate.now()) }
    var isOpenEnd by remember { mutableStateOf(filter.endMillis == null) }
    var pickedField by remember { mutableStateOf<Int?>(null) }
    val formatter = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)

    AppSheet(title = stringResource(R.string.time_range_custom_title), onDismiss = onDismiss) {
        RowGroup {
            ValueRow(
                title = stringResource(R.string.time_range_from),
                value = start.format(formatter),
                onClick = { pickedField = R.string.time_range_from },
            )
            if (!isOpenEnd) {
                ValueRow(
                    title = stringResource(R.string.time_range_to),
                    value = end.format(formatter),
                    onClick = { pickedField = R.string.time_range_to },
                )
            }
            SwitchRow(stringResource(R.string.time_range_until_today), isOpenEnd, { isOpenEnd = it })
        }
        PrimaryButton(
            text = stringResource(R.string.time_range_show),
            onClick = {
                if (isOpenEnd) onConfirm(start, null) else onConfirm(minOf(start, end), maxOf(start, end))
                onDismiss()
            },
        )
    }

    pickedField?.let { field ->
        val isStart = field == R.string.time_range_from
        DateInputDialog(
            title = stringResource(field),
            initialTimestamp = LocaleUtils.startOfDay(if (isStart) start else end),
            measurementIcon = MeasurementTypeIcon.IC_DATE,
            iconBackgroundColor = MaterialTheme.colorScheme.secondaryContainer,
            onDismiss = { pickedField = null },
            onConfirm = {
                val date = LocaleUtils.toLocalDate(it)
                if (isStart) start = date else end = date
            },
        )
    }
}
