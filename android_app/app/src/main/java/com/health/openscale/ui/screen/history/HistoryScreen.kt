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
package com.health.openscale.ui.screen.history

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.health.openscale.R
import com.health.openscale.core.data.AggregationLevel
import com.health.openscale.core.data.InputFieldType
import com.health.openscale.core.data.MeasurementType
import com.health.openscale.core.data.SmoothingLevel
import com.health.openscale.core.data.TimeRangeFilter
import com.health.openscale.core.facade.SettingsPreferenceKeys.HISTORY_SCREEN_CONTEXT
import com.health.openscale.core.model.AggregatedMeasurement
import com.health.openscale.core.model.UserEvaluationContext
import com.health.openscale.core.service.TrendPoint
import com.health.openscale.core.service.projected
import com.health.openscale.core.service.smoothed
import com.health.openscale.core.utils.LocaleUtils
import com.health.openscale.ui.navigation.Routes
import com.health.openscale.ui.screen.components.AppPage
import com.health.openscale.ui.screen.components.ChartSeries
import com.health.openscale.ui.screen.components.DisplayOption
import com.health.openscale.ui.screen.components.DisplayOptionsAction
import com.health.openscale.ui.screen.components.EmptyMessage
import com.health.openscale.ui.screen.components.GroupRow
import com.health.openscale.ui.screen.components.GroupedRowSpacing
import com.health.openscale.ui.screen.components.HeaderSubtitle
import com.health.openscale.ui.screen.components.LineChart
import com.health.openscale.ui.screen.components.OptionSheet
import com.health.openscale.ui.screen.components.PagePadding
import com.health.openscale.ui.screen.components.SectionTitle
import com.health.openscale.ui.screen.components.SectionTitleStyle
import com.health.openscale.ui.screen.components.SegmentedChoice
import com.health.openscale.ui.screen.components.TypeIcon
import com.health.openscale.ui.screen.components.ValueWithMark
import com.health.openscale.ui.screen.components.WindowLayout
import com.health.openscale.ui.screen.components.groupedRowShape
import com.health.openscale.ui.screen.components.rangeTitle
import com.health.openscale.ui.screen.components.rememberPageData
import com.health.openscale.ui.screen.components.windowLayout
import com.health.openscale.ui.shared.SharedViewModel
import com.health.openscale.ui.shared.SharedViewModel.UiState
import com.health.openscale.ui.theme.lineColor
import kotlinx.coroutines.launch

/** One value picked for the page: its type and its readings in the shown period, oldest first. */
private class HistoryValue(val type: MeasurementType, items: List<AggregatedMeasurement>) {
    val points: List<TrendPoint> = items.mapNotNull { item ->
        item.numberOf(type)?.let { TrendPoint(item.measurement.timestamp, it) }
    }.sortedBy { it.time }
    val change: Float? = if (points.size > 1) points.last().value - points.first().value else null

    /** An average counts as often as it has measurements, so that grouping hardly changes the result. */
    val average: Float? = items.filter { it.numberOf(type) != null }.takeIf { it.isNotEmpty() }?.let { measured ->
        (measured.sumOf { it.numberOf(type)!!.toDouble() * it.aggregatedFromCount } / measured.sumOf { it.aggregatedFromCount }).toFloat()
    }
}

private fun AggregatedMeasurement.numberOf(type: MeasurementType): Float? =
    enriched.measurementWithValues.valueOf(type.id)?.number

/** What the chart draws besides the curve; the user's saved choice. */
private data class ChartOptions(
    val showDots: Boolean,
    val showGoal: Boolean,
    val showNormalRange: Boolean,
    val smoothing: SmoothingLevel,
    val projectionDays: Int,
)

/**
 * The course of one value, or of two for comparison, as a chart and as a list.
 *
 * @param startMillis together with [endMillis] a fixed period: the readings behind an average the
 *   user tapped. Without them the page follows its saved time range.
 * @param onBack null when the page stands beside another one.
 */
@Composable
fun HistoryScreen(
    navController: NavController,
    sharedViewModel: SharedViewModel,
    initialTypeId: Int?,
    onBack: (() -> Unit)?,
    startMillis: Long? = null,
    endMillis: Long? = null,
) {
    val isFixedPeriod = startMillis != null && endMillis != null
    val (filter, state) = rememberPageData(HISTORY_SCREEN_CONTEXT, sharedViewModel, startMillis, endMillis)
    val types by sharedViewModel.measurementTypes.collectAsState()
    val userContext by sharedViewModel.userEvaluationContext.collectAsState()

    val selectableTypes = remember(types) {
        types.filter { it.isActiveNumber }
    }
    var typeId by rememberSaveable { mutableStateOf(initialTypeId) }
    var comparedTypeId by rememberSaveable { mutableStateOf<Int?>(null) }
    var pickedSlot by remember { mutableStateOf<Int?>(null) }
    var selectedTime by rememberSaveable(filter) { mutableStateOf<Long?>(null) }

    val type = selectableTypes.find { it.id == typeId }
        ?: selectableTypes.find { it.key == MeasurementType.WEIGHT }
        ?: selectableTypes.firstOrNull()
    val items = (state as? UiState.Success)?.data.orEmpty()
    val values = remember(items, type, comparedTypeId, selectableTypes) {
        listOfNotNull(type, selectableTypes.find { it.id == comparedTypeId && it != type }).map { HistoryValue(it, items) }
    }

    // Derived values follow another one, so their curve would say the same twice.
    val suggestions = remember(items, type, selectableTypes) {
        selectableTypes
            .filter { it != type && !it.isDerived && items.asSequence().filter { item -> item.numberOf(it) != null }.take(2).count() == 2 }
            .sortedByDescending { it.isPinned }
            .take(3)
    }

    AppPage(
        title = stringResource(R.string.route_title_history),
        subtitle = { HeaderSubtitle(filter.rangeTitle()) },
        onBack = onBack,
        actions = { if (!isFixedPeriod) HistoryOptions(sharedViewModel, isComparing = values.size > 1) },
    ) {
        if (state is UiState.Loading || type == null) return@AppPage
        val shownItems = remember(items, values) {
            items.filter { item -> values.any { item.numberOf(it.type) != null } }
        }
        val selected = shownItems.find { it.measurement.timestamp == selectedTime }

        val layout = windowLayout()
        val cards = @Composable {
            ValueCards(
                values = values,
                shown = selected ?: shownItems.firstOrNull(),
                level = filter.level,
                userContext = userContext,
                sharedViewModel = sharedViewModel,
                suggestions = suggestions.takeIf { selectableTypes.size > 1 },
                onPick = { pickedSlot = it },
                onCompare = { comparedTypeId = it.id },
                onEndComparison = { comparedTypeId = null },
            )
        }
        val chart = @Composable {
            HistoryChart(
                values = values,
                newest = shownItems.first(),
                canProject = filter.range != TimeRangeFilter.CUSTOM,
                selectedTime = selected?.measurement?.timestamp,
                onSelect = { selectedTime = it },
                level = filter.level,
                userContext = userContext,
                sharedViewModel = sharedViewModel,
                height = if (layout == WindowLayout.TWO_PANES) 256.dp else 184.dp,
            )
        }
        val rows: LazyListScope.() -> Unit = {
            historyRows(
                items = shownItems,
                values = values,
                level = filter.level,
                selected = selected,
                userContext = userContext,
                sharedViewModel = sharedViewModel,
                onOpen = { item ->
                    if (filter.level == AggregationLevel.NONE) {
                        navController.navigate(Routes.measurement(item.measurement.id))
                    } else {
                        val period = filter.shownPeriodOf(item)
                        navController.navigate(Routes.history(type.id, period.first, period.last))
                    }
                },
            )
        }

        if (layout == WindowLayout.SINGLE || onBack == null || shownItems.isEmpty()) {
            HistoryList(Modifier.fillMaxSize()) {
                item(key = "values") { HistoryItem(cards) }
                if (shownItems.isEmpty()) {
                    item(key = "empty") { EmptyMessage(stringResource(R.string.history_no_data)) }
                } else {
                    item(key = "chart") { HistoryItem(chart) }
                    rows()
                }
            }
        } else {
            Row(Modifier.fillMaxSize()) {
                Column(
                    Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(start = PagePadding, top = 8.dp, bottom = 32.dp)
                ) {
                    cards()
                    chart()
                }
                HistoryList(Modifier.weight(1f).fillMaxHeight(), rows)
            }
        }
    }

    pickedSlot?.let { slot ->
        OptionSheet(
            title = stringResource(if (slot == 0) R.string.history_choose_value else R.string.history_choose_second_value),
            options = if (slot == 0) selectableTypes else selectableTypes - listOfNotNull(type).toSet(),
            selected = values.getOrNull(slot)?.type,
            onSelect = { picked ->
                when {
                    slot == 1 -> comparedTypeId = picked.id
                    picked.id == comparedTypeId -> {
                        comparedTypeId = type?.id
                        typeId = picked.id
                    }
                    else -> typeId = picked.id
                }
            },
            onDismiss = { pickedSlot = null },
            label = { it.getDisplayName(LocalContext.current) },
            leading = { TypeIcon(it) },
        )
    }
}

@Composable
private fun RowScope.HistoryOptions(sharedViewModel: SharedViewModel, isComparing: Boolean) {
    val scope = rememberCoroutineScope()
    val options = rememberChartOptions(sharedViewModel)
    DisplayOptionsAction(HISTORY_SCREEN_CONTEXT, sharedViewModel) {
        DisplayOption(stringResource(R.string.display_in_chart)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ChartChip(R.string.display_data_points, options.showDots) {
                    scope.launch { sharedViewModel.setShowChartDataPoints(it) }
                }
                // Both belong to one value scale and would say nothing about the second curve.
                if (!isComparing) {
                    ChartChip(R.string.measurement_type_label_goal, options.showGoal) {
                        scope.launch { sharedViewModel.setShowChartGoalLines(it) }
                    }
                    ChartChip(R.string.display_normal_range, options.showNormalRange) {
                        scope.launch { sharedViewModel.setShowChartNormalRange(it) }
                    }
                }
            }
        }
        DisplayOption(stringResource(R.string.display_smoothing)) {
            SegmentedChoice(
                options = SmoothingLevel.entries,
                selected = options.smoothing,
                onSelect = { scope.launch { sharedViewModel.setChartSmoothing(it) } },
                label = { stringResource(it.displayNameResId) },
            )
        }
        DisplayOption(stringResource(R.string.display_projection)) {
            SegmentedChoice(
                options = listOf(0, 30, 90),
                selected = options.projectionDays,
                onSelect = { scope.launch { sharedViewModel.setChartProjectionDays(it) } },
                label = {
                    stringResource(
                        when (it) {
                            0 -> R.string.switch_off
                            30 -> R.string.projection_1_month
                            else -> R.string.projection_3_months
                        }
                    )
                },
            )
        }
    }
}

@Composable
private fun ChartChip(labelResId: Int, selected: Boolean, onChange: (Boolean) -> Unit) {
    FilterChip(
        selected = selected,
        onClick = { onChange(!selected) },
        label = { Text(stringResource(labelResId)) },
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier.height(40.dp),
    )
}

@Composable
private fun rememberChartOptions(sharedViewModel: SharedViewModel): ChartOptions {
    val showDots by sharedViewModel.showChartDataPoints.collectAsState(false)
    val showGoal by sharedViewModel.showChartGoalLines.collectAsState(false)
    val showNormalRange by sharedViewModel.showChartNormalRange.collectAsState(false)
    val smoothing by sharedViewModel.chartSmoothing.collectAsState(SmoothingLevel.NONE)
    val projectionDays by sharedViewModel.chartProjectionDays.collectAsState(0)
    return ChartOptions(showDots, showGoal, showNormalRange, smoothing, projectionDays)
}

@Composable
private fun HistoryList(modifier: Modifier, content: LazyListScope.() -> Unit) {
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(top = 8.dp, bottom = 32.dp),
        verticalArrangement = GroupedRowSpacing,
        horizontalAlignment = Alignment.CenterHorizontally,
        content = content,
    )
}

/** An entry of the list; on wide windows it stays narrow enough to read, but the chart gets some more room than a form. */
@Composable
private fun HistoryItem(content: @Composable () -> Unit) {
    Box(Modifier.widthIn(max = 760.dp).fillMaxWidth().padding(horizontal = PagePadding)) { content() }
}

/** @param suggestions what the free place beside a single value offers to compare; null without that place. */
@Composable
private fun ValueCards(
    values: List<HistoryValue>,
    shown: AggregatedMeasurement?,
    level: AggregationLevel,
    userContext: UserEvaluationContext?,
    sharedViewModel: SharedViewModel,
    suggestions: List<MeasurementType>?,
    onPick: (slot: Int) -> Unit,
    onCompare: (MeasurementType) -> Unit,
    onEndComparison: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        values.forEachIndexed { slot, value ->
            val shownValue = shown?.enriched?.measurementWithValues?.valueOf(value.type.id)
            Surface(
                onClick = { onPick(slot) },
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier.weight(1f).fillMaxHeight(),
            ) {
                Column(Modifier.padding(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TypeIcon(value.type, size = 36.dp)
                        Text(
                            text = value.type.getDisplayName(LocalContext.current),
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(start = 8.dp).weight(1f, fill = false),
                        )
                        if (slot == 0) {
                            Icon(Icons.Default.ExpandMore, contentDescription = null, modifier = Modifier.size(20.dp))
                        } else {
                            IconButton(onClick = onEndComparison, modifier = Modifier.size(36.dp)) {
                                Icon(Icons.Default.Close, stringResource(R.string.history_end_comparison), Modifier.size(20.dp))
                            }
                        }
                    }
                    ValueWithMark(
                        text = shownValue?.number?.let {
                            LocaleUtils.formatMeasurement(it, value.type.unit, computed = shown.isAggregated)
                        } ?: "–",
                        check = shownValue?.let {
                            sharedViewModel.checkValue(it, shown.enriched.measurementWithValues, userContext)
                        },
                        style = MaterialTheme.typography.headlineLarge.copy(fontSize = if (values.size > 1) 28.sp else 32.sp),
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    Text(
                        text = shown?.periodText(level) ?: stringResource(R.string.history_not_measured),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    PeriodSummary(value, level, Modifier.padding(top = 8.dp))
                }
            }
        }
        if (values.size == 1 && suggestions != null) {
            CompareSlot(suggestions, onCompare, onOpenAll = { onPick(1) }, Modifier.weight(1f).fillMaxHeight())
        }
    }
}

/** The free place for a second value: some to pick right away, and all others behind the plus. */
@Composable
private fun CompareSlot(
    suggestions: List<MeasurementType>,
    onCompare: (MeasurementType) -> Unit,
    onOpenAll: () -> Unit,
    modifier: Modifier,
) {
    val outline = MaterialTheme.colorScheme.outlineVariant
    Surface(onClick = onOpenAll, shape = RoundedCornerShape(20.dp), color = Color.Transparent, modifier = modifier) {
        Column(
            modifier = Modifier
                .drawBehind {
                    drawRoundRect(
                        color = outline,
                        topLeft = Offset(1.dp.toPx(), 1.dp.toPx()),
                        size = Size(size.width - 2.dp.toPx(), size.height - 2.dp.toPx()),
                        cornerRadius = CornerRadius(19.dp.toPx()),
                        style = Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 6.dp.toPx()))),
                    )
                }
                .padding(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        ) {
            Text(
                text = stringResource(R.string.history_compare),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            (suggestions + null).chunked(2).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { type ->
                        if (type != null) {
                            val name = type.getDisplayName(LocalContext.current)
                            Box(
                                Modifier
                                    .clip(CircleShape)
                                    .clickable(role = Role.Button) { onCompare(type) }
                                    .semantics { contentDescription = name }
                            ) { TypeIcon(type, size = 48.dp) }
                        } else {
                            Box(
                                modifier = Modifier.size(48.dp).background(MaterialTheme.colorScheme.secondaryContainer, CircleShape),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Default.Add, contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** What the shown period tells about a value; a single reading has nothing to add. */
@Composable
private fun PeriodSummary(value: HistoryValue, level: AggregationLevel, modifier: Modifier) {
    val change = value.change ?: return
    val average = value.average ?: return
    val unit = value.type.unit
    val isAverage = level != AggregationLevel.NONE
    Column(modifier) {
        listOf(
            R.string.history_change to LocaleUtils.formatChange(change, unit, computed = isAverage),
            R.string.statistics_label_average to LocaleUtils.formatMeasurement(average, unit, computed = true),
            R.string.statistics_label_min to LocaleUtils.formatMeasurement(value.points.minOf { it.value }, unit, computed = isAverage),
            R.string.statistics_label_max to LocaleUtils.formatMeasurement(value.points.maxOf { it.value }, unit, computed = isAverage),
        ).forEach { (labelResId, text) ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(labelResId),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = text,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    textAlign = TextAlign.End,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun HistoryChart(
    values: List<HistoryValue>,
    newest: AggregatedMeasurement,
    canProject: Boolean,
    selectedTime: Long?,
    onSelect: (Long?) -> Unit,
    level: AggregationLevel,
    userContext: UserEvaluationContext?,
    sharedViewModel: SharedViewModel,
    height: Dp,
) {
    val context = LocalContext.current
    val options = rememberChartOptions(sharedViewModel)
    val goals by remember(newest.measurement.userId) {
        sharedViewModel.getAllGoalsForUser(newest.measurement.userId)
    }.collectAsState(emptyList())
    val single = values.singleOrNull()?.type
    val goal = goals.find { it.measurementTypeId == single?.id }?.goalValue.takeIf { options.showGoal }
    val normalRange = remember(single, newest, userContext, options.showNormalRange) {
        single?.takeIf { options.showNormalRange }
            ?.let { newest.enriched.measurementWithValues.valueOf(it.id) }
            ?.let { sharedViewModel.checkValue(it, newest.enriched.measurementWithValues, userContext) }
            ?.evaluation
            ?.takeUnless { it.lowLimit.isNaN() || it.highLimit.isNaN() }
            ?.let { it.lowLimit..it.highLimit }
    }

    val colors = MaterialTheme.colorScheme
    val projectionLabel = stringResource(R.string.projection_label)
    val series = remember(values, options, goal, normalRange, selectedTime == null, canProject, colors) {
        values.map { value ->
            val line = value.points.smoothed(options.smoothing)
            val projection = if (canProject && selectedTime == null) line.projected(options.projectionDays) else null
            ChartSeries(
                points = line,
                measured = if (options.showDots) value.points else emptyList(),
                color = colors.lineColor(value.type.color),
                projection = projection,
                projectionLabel = projection?.let {
                    projectionLabel.format(LocaleUtils.formatMeasurement(it.value, value.type.unit, computed = true))
                }.orEmpty(),
                goal = goal,
                normalRange = normalRange,
                format = { LocaleUtils.formatValueWithoutUnit(it.toString(), value.type.unit) },
            )
        }
    }

    Column(Modifier.padding(top = 12.dp)) {
        LineChart(
            series = series,
            selectedTime = selectedTime,
            onSelect = onSelect,
            formatDate = { LocaleUtils.formatCompactDate(LocaleUtils.toLocalDate(it)) },
            contentDescription = stringResource(
                R.string.history_chart_desc,
                values.joinToString { it.type.getDisplayName(context) },
            ),
            height = height,
        )
        if (normalRange != null && single != null) NormalRangeLegend(normalRange, single)
    }
}

@Composable
private fun NormalRangeLegend(range: ClosedFloatingPointRange<Float>, type: MeasurementType) {
    val high = LocaleUtils.formatMeasurement(range.endInclusive, type.unit)
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    Text(
        text = if (range.start <= 0f) stringResource(R.string.normal_range_up_to, high)
        else stringResource(
            R.string.normal_range_between,
            LocaleUtils.formatValueWithoutUnit(range.start.toString(), type.unit),
            high,
        ),
        style = MaterialTheme.typography.bodyMedium,
        color = color,
        modifier = Modifier.padding(top = 8.dp),
    )
}

private fun LazyListScope.historyRows(
    items: List<AggregatedMeasurement>,
    values: List<HistoryValue>,
    level: AggregationLevel,
    selected: AggregatedMeasurement?,
    userContext: UserEvaluationContext?,
    sharedViewModel: SharedViewModel,
    onOpen: (AggregatedMeasurement) -> Unit,
) {
    val groups = if (level == AggregationLevel.NONE) {
        items.groupBy { LocaleUtils.toLocalDate(it.measurement.timestamp).withDayOfMonth(1) }.values.toList()
    } else {
        listOf(items)
    }
    groups.forEachIndexed { groupIndex, group ->
        item(key = "header-$groupIndex") {
            HistoryItem { GroupHeader(group, values, level, showNames = groupIndex == 0) }
        }
        itemsIndexed(group, key = { _, item -> "${item.measurement.id}-${item.periodKey}" }) { index, item ->
            HistoryItem {
                HistoryRow(
                    item = item,
                    values = values,
                    level = level,
                    index = index,
                    count = group.size,
                    isSelected = item === selected,
                    userContext = userContext,
                    sharedViewModel = sharedViewModel,
                    onClick = { onOpen(item) },
                )
            }
        }
    }
}

@Composable
private fun GroupHeader(
    group: List<AggregatedMeasurement>,
    values: List<HistoryValue>,
    level: AggregationLevel,
    showNames: Boolean,
) {
    val single = values.singleOrNull()?.type
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 20.dp, bottom = 10.dp, end = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SectionTitle(
            text = if (level == AggregationLevel.NONE) {
                LocaleUtils.toLocalDate(group.first().measurement.timestamp).format(LocaleUtils.dateFormatter("MMMy"))
            } else {
                stringResource(level.displayNameResId)
            },
            style = SectionTitleStyle.LARGE,
            modifier = Modifier.weight(1f),
        )
        val style = MaterialTheme.typography.bodyMedium
        val color = MaterialTheme.colorScheme.onSurfaceVariant
        if (single == null) {
            if (showNames) values.forEach {
                Text(
                    text = it.type.getDisplayName(LocalContext.current),
                    style = style,
                    color = color,
                    textAlign = TextAlign.End,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.width(ComparedValueWidth).padding(end = 18.dp),
                )
            }
        } else if (level == AggregationLevel.NONE && group.size > 1) {
            val average = remember(group, single) { group.mapNotNull { it.numberOf(single) }.average().toFloat() }
            Text(
                text = stringResource(R.string.history_average, LocaleUtils.formatMeasurement(average, single.unit, computed = true)),
                style = style,
                color = color,
                modifier = Modifier.padding(end = 18.dp),
            )
        }
    }
}

private val ComparedValueWidth = 116.dp

@Composable
private fun HistoryRow(
    item: AggregatedMeasurement,
    values: List<HistoryValue>,
    level: AggregationLevel,
    index: Int,
    count: Int,
    isSelected: Boolean,
    userContext: UserEvaluationContext?,
    sharedViewModel: SharedViewModel,
    onClick: () -> Unit,
) {
    val measurement = item.enriched.measurementWithValues
    GroupRow(shape = groupedRowShape(index, count), selected = isSelected, onClick = onClick) {
        if (level == AggregationLevel.NONE) DayOfMonth(item.measurement.timestamp)
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (level != AggregationLevel.NONE) {
                Text(item.periodText(level), style = MaterialTheme.typography.bodyLarge)
            } else {
                if (measurement.values.any { it.type.inputType == InputFieldType.IMAGE && it.value.textValue != null }) {
                    Icon(
                        Icons.Outlined.PhotoCamera,
                        contentDescription = stringResource(R.string.measurement_type_photo),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
                val comment = measurement.values.find { it.type.key == MeasurementType.COMMENT }?.value?.textValue
                if (!comment.isNullOrBlank()) {
                    Text(
                        text = comment,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        values.forEach { value ->
            val entry = item.enriched.valuesWithTrend.find { it.currentValue.type.id == value.type.id }
            val number = entry?.currentValue?.number
            Column(
                horizontalAlignment = Alignment.End,
                modifier = if (values.size > 1) Modifier.width(ComparedValueWidth - 16.dp) else Modifier,
            ) {
                ValueWithMark(
                    text = number?.let { LocaleUtils.formatMeasurement(it, value.type.unit, computed = item.isAggregated) } ?: "–",
                    check = entry?.let { sharedViewModel.checkValue(it.currentValue, measurement, userContext) },
                )
                val hint = when {
                    entry == null -> null
                    entry.currentValue.value.inherited && !item.isAggregated -> stringResource(R.string.value_inherited)
                    else -> entry.difference?.let { LocaleUtils.formatChange(it, value.type.unit, computed = item.isAggregated) }
                }
                if (hint != null) {
                    Text(
                        text = hint,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(end = 18.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun DayOfMonth(timestamp: Long) {
    val date = LocaleUtils.toLocalDate(timestamp)
    Column(Modifier.widthIn(min = 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(date.dayOfMonth.toString(), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Medium)
        Text(
            text = date.format(LocaleUtils.dateFormatter("EEE")),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** When the reading was taken, or the period it is the average of. */
@Composable
private fun AggregatedMeasurement.periodText(level: AggregationLevel): String =
    if (level == AggregationLevel.NONE) LocaleUtils.formatMoment(measurement.timestamp)
    else level.periodLabel(measurement.timestamp, stringResource(R.string.calendar_week_abbrev))
