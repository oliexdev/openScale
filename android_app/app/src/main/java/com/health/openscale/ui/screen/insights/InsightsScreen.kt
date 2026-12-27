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
package com.health.openscale.ui.screen.insights

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.health.openscale.R
import com.health.openscale.core.data.MeasurementType
import com.health.openscale.core.data.UnitType
import com.health.openscale.core.facade.SettingsPreferenceKeys.INSIGHTS_SCREEN_CONTEXT
import com.health.openscale.core.model.BodyCompositionChange
import com.health.openscale.core.model.BodyCompositionChange.Finding
import com.health.openscale.core.model.Development
import com.health.openscale.core.model.MeasurementInsight
import com.health.openscale.core.model.Pace
import com.health.openscale.core.model.Record
import com.health.openscale.core.model.UnusualMeasurement
import com.health.openscale.core.model.YearRhythm
import com.health.openscale.core.utils.ConverterUtils
import com.health.openscale.core.utils.LocaleUtils
import com.health.openscale.ui.navigation.Routes
import com.health.openscale.ui.screen.components.AppPage
import com.health.openscale.ui.screen.components.ChartSeries
import com.health.openscale.ui.screen.components.DisplayOptionsAction
import com.health.openscale.ui.screen.components.DisplayOptionsInset
import com.health.openscale.ui.screen.components.EmptyMessage
import com.health.openscale.ui.screen.components.HeaderSubtitle
import com.health.openscale.ui.screen.components.LineChart
import com.health.openscale.ui.screen.components.MainActions
import com.health.openscale.ui.screen.components.OptionSheet
import com.health.openscale.ui.screen.components.PageMaxWidth
import com.health.openscale.ui.screen.components.PagePadding
import com.health.openscale.ui.screen.components.RowGroup
import com.health.openscale.ui.screen.components.SectionTitle
import com.health.openscale.ui.screen.components.SectionTitleStyle
import com.health.openscale.ui.screen.components.TonalButton
import com.health.openscale.ui.screen.components.TypeIcon
import com.health.openscale.ui.screen.components.ValueRow
import com.health.openscale.ui.screen.components.WindowLayout
import com.health.openscale.ui.screen.components.rangeTitle
import com.health.openscale.ui.screen.components.windowLayout
import com.health.openscale.ui.screen.scale.BluetoothViewModel
import com.health.openscale.ui.shared.SharedViewModel
import com.health.openscale.ui.shared.SharedViewModel.PageFilter
import com.health.openscale.ui.shared.SharedViewModel.UiState
import com.health.openscale.ui.theme.lineColor
import java.time.LocalDate
import java.time.temporal.TemporalAccessor
import kotlin.math.abs

/** What the readings of one type tell: every section is a sentence and the picture that shows it. */
@Composable
fun InsightsScreen(
    navController: NavController,
    sharedViewModel: SharedViewModel,
    bluetoothViewModel: BluetoothViewModel,
) {
    val state by sharedViewModel.insights.collectAsStateWithLifecycle()
    val filter by remember { sharedViewModel.pageFilter(INSIGHTS_SCREEN_CONTEXT) }.collectAsState(PageFilter())
    val insight = (state as? UiState.Success)?.data
    val userId by sharedViewModel.selectedUserId.collectAsState()

    val layout = windowLayout()
    // Only wide windows show the report here; the others open it as a page of its own.
    var isReportOpen by rememberSaveable { mutableStateOf(false) }
    val hasReportPane = isReportOpen && layout == WindowLayout.TWO_PANES
    BackHandler(enabled = hasReportPane) { isReportOpen = false }
    val openReport = {
        if (layout == WindowLayout.TWO_PANES) isReportOpen = true else navController.navigate(Routes.REPORT)
    }

    Row {
        AppPage(
            title = stringResource(R.string.route_title_insights),
            modifier = if (hasReportPane) Modifier.width(440.dp) else Modifier.weight(1f),
            subtitle = { HeaderSubtitle(filter.rangeTitle()) },
            actions = {
                MainActions(navController, sharedViewModel, bluetoothViewModel)
            },
        ) {
            if (insight == null) {
                if (userId == null) EmptyMessage(stringResource(R.string.no_measurements_title))
                return@AppPage
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(start = PagePadding, end = PagePadding, bottom = 32.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.weight(1f)) { TypeChoice(insight.type, sharedViewModel) }
                    if (layout == WindowLayout.TWO_PANES && !hasReportPane) ReportButton(openReport, Modifier.width(240.dp))
                    Box(Modifier.offset(x = DisplayOptionsInset)) {
                        DisplayOptionsAction(INSIGHTS_SCREEN_CONTEXT, sharedViewModel, showGrouping = false)
                    }
                }
                val sections = sectionsOf(insight, openMeasurement = {
                    navController.navigate(Routes.measurement(it.measurementId))
                })
                if (sections.isEmpty()) EmptyMessage(stringResource(R.string.insights_too_few))
                when (layout) {
                    WindowLayout.SINGLE -> Column(verticalArrangement = Arrangement.spacedBy(48.dp)) {
                        sections.forEach { it(Modifier.fillMaxWidth()) }
                    }
                    WindowLayout.TWO_COLUMNS -> Row(horizontalArrangement = Arrangement.spacedBy(PagePadding)) {
                        val (left, right) = sections.withIndex().partition { it.index % 2 == 0 }
                        listOf(left, right).forEach { column ->
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(32.dp)) {
                                column.forEach { it.value(Modifier.fillMaxWidth()) }
                            }
                        }
                    }
                    WindowLayout.TWO_PANES -> SectionCards(sections, cardsPerRow = if (hasReportPane) 1 else 2)
                }
                if (layout != WindowLayout.TWO_PANES) {
                    Spacer(Modifier.height(40.dp))
                    ReportButton(openReport, Modifier.fillMaxWidth())
                }
            }
        }
        if (hasReportPane) {
            Box(Modifier.weight(1f)) {
                Box(Modifier.widthIn(max = PageMaxWidth)) { ReportScreen(sharedViewModel, onBack = { isReportOpen = false }) }
            }
        }
    }
}

private typealias Section = @Composable (Modifier) -> Unit

/** The development takes two thirds of the first line, all other cards share theirs evenly. */
@Composable
private fun SectionCards(sections: List<Section>, cardsPerRow: Int) {
    Column(Modifier.padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        sections.chunked(cardsPerRow).forEachIndexed { rowIndex, row ->
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                row.forEachIndexed { index, section ->
                    Box(
                        Modifier
                            .weight(if (rowIndex == 0 && index == 0) 2f else 1f)
                            .fillMaxHeight()
                            .background(MaterialTheme.colorScheme.surfaceContainer, MaterialTheme.shapes.extraLarge)
                            .padding(24.dp)
                    ) { section(Modifier.fillMaxWidth()) }
                }
            }
        }
    }
}

@Composable
private fun ReportButton(onClick: () -> Unit, modifier: Modifier) =
    TonalButton(stringResource(R.string.report_share), onClick, modifier, icon = Icons.Outlined.Description)

@Composable
private fun TypeChoice(type: MeasurementType, sharedViewModel: SharedViewModel) {
    val types by sharedViewModel.measurementTypes.collectAsState()
    var isOpen by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .clickable { isOpen = true }
            .heightIn(min = 48.dp)
            .padding(end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        TypeIcon(type, size = 36.dp)
        Text(
            text = type.getDisplayName(LocalContext.current),
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Medium,
        )
        Icon(Icons.Default.KeyboardArrowDown, contentDescription = null, modifier = Modifier.size(20.dp))
    }
    if (isOpen) {
        OptionSheet(
            title = stringResource(R.string.history_choose_value),
            options = types.filter { it.isActiveNumber },
            selected = type,
            onSelect = sharedViewModel::setInsightsType,
            onDismiss = { isOpen = false },
            label = { it.getDisplayName(LocalContext.current) },
            leading = { TypeIcon(it) },
        )
    }
}

private fun sectionsOf(insight: MeasurementInsight, openMeasurement: (UnusualMeasurement) -> Unit): List<Section> =
    listOfNotNull(
        insight.development?.let { { modifier -> DevelopmentSection(it, insight.type, modifier) } },
        insight.pace?.let { { modifier -> PaceSection(it, insight.type, modifier) } },
        insight.bodyComposition?.let { { modifier -> BodyCompositionSection(it, modifier) } },
        insight.yearRhythm?.let { { modifier -> YearRhythmSection(it, insight.type, modifier) } },
        insight.unusual.takeIf { it.isNotEmpty() }
            ?.let { { modifier -> UnusualSection(it, insight.type, openMeasurement, modifier) } },
    )

@Composable
private fun InsightSection(finding: String, modifier: Modifier, detail: String? = null, content: @Composable () -> Unit) {
    val isCard = windowLayout() == WindowLayout.TWO_PANES
    Column(modifier) {
        SectionTitle(
            text = finding,
            modifier = if (isCard) Modifier else Modifier.padding(top = 16.dp),
            style = if (isCard) SectionTitleStyle.LARGE else SectionTitleStyle.HEADLINE,
        )
        if (detail != null) {
            Text(
                text = detail,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        content()
    }
}

@Composable
private fun DevelopmentSection(development: Development, type: MeasurementType, modifier: Modifier) {
    val name = type.getDisplayName(LocalContext.current)
    val color = MaterialTheme.colorScheme.lineColor(type.color)
    val change = development.changePerMonth
    InsightSection(
        finding = when {
            change == null -> stringResource(R.string.insights_stable, name)
            change < 0 -> stringResource(R.string.insights_less_per_month, magnitude(change, type.unit))
            else -> stringResource(R.string.insights_more_per_month, magnitude(change, type.unit))
        },
        detail = development.record?.text(),
        modifier = modifier,
    ) {
        LineChart(
            series = listOf(
                ChartSeries(
                    points = development.trend.ifEmpty { development.readings },
                    color = color,
                    measured = development.readings,
                    deviation = development.usualDeviation,
                    format = { LocaleUtils.formatValueWithoutUnit(it.toString(), type.unit) },
                )
            ),
            formatDate = { LocaleUtils.formatCompactDate(LocaleUtils.toLocalDate(it)) },
            contentDescription = stringResource(R.string.insights_chart_desc, name),
            height = 208.dp,
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            val style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium)
            Text(
                text = stringResource(
                    R.string.history_average,
                    LocaleUtils.formatMeasurement(development.average, type.unit, computed = true),
                ),
                style = style,
                modifier = Modifier.weight(1f, fill = false),
            )
            development.usualDeviation?.let {
                Row(
                    modifier = Modifier.weight(1f, fill = false),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Spacer(Modifier.size(16.dp).background(color.copy(alpha = 0.3f), RoundedCornerShape(4.dp)))
                    Text(stringResource(R.string.insights_usual_deviation, "±" + magnitude(it, type.unit)), style = style)
                }
            }
        }
    }
}

@Composable
private fun Record.text(): String {
    val date = since?.let { monthName(it, "LLLLy") }
    return when {
        date == null -> stringResource(if (isLow) R.string.insights_lowest_ever else R.string.insights_highest_ever)
        isLow -> stringResource(R.string.insights_lowest_since, date)
        else -> stringResource(R.string.insights_highest_since, date)
    }
}

@Composable
private fun PaceSection(pace: Pace, type: MeasurementType, modifier: Modifier) {
    InsightSection(
        finding = when (val verdict = pace.verdict) {
            is Pace.Verdict.Unchanged -> pluralStringResource(R.plurals.insights_pace_unchanged, verdict.weeks, verdict.weeks)
            Pace.Verdict.Steady -> stringResource(R.string.insights_pace_steady)
            Pace.Verdict.DownAgain -> stringResource(R.string.insights_pace_down_again)
            Pace.Verdict.UpAgain -> stringResource(R.string.insights_pace_up_again)
            is Pace.Verdict.SlowerThan -> stringResource(R.string.insights_pace_slower, monthName(verdict.month))
            is Pace.Verdict.FasterThan -> stringResource(R.string.insights_pace_faster, monthName(verdict.month))
            is Pace.Verdict.AsFastAs -> stringResource(R.string.insights_pace_as_fast, monthName(verdict.month))
        },
        detail = withUnit(stringResource(R.string.insights_per_30_days), type.unit),
        modifier = modifier,
    ) {
        val last = pace.months.lastIndex
        MonthBars(
            bars = pace.months.mapIndexed { index, month ->
                Bar(
                    label = monthName(month.month, if (last < 6) "LLL" else "LLLLL"),
                    value = month.change,
                    text = changeWithoutUnit(month.change, type.unit).takeIf { pace.months.size < 7 || index == 0 || index == last },
                    isMain = index == last,
                )
            },
            color = MaterialTheme.colorScheme.lineColor(type.color),
        )
    }
}

@Composable
private fun YearRhythmSection(rhythm: YearRhythm, type: MeasurementType, modifier: Modifier) {
    fun name(month: java.time.Month, skeleton: String) = monthName(LocalDate.of(2024, month, 1), skeleton)
    InsightSection(
        finding = stringResource(R.string.insights_highest_in, name(rhythm.highest, "LLLL")),
        detail = withUnit(stringResource(R.string.insights_distance_from_trend), type.unit),
        modifier = modifier,
    ) {
        MonthBars(
            bars = rhythm.deviations.toSortedMap().map { (month, deviation) ->
                Bar(
                    label = name(month, "LLLLL"),
                    value = deviation,
                    text = changeWithoutUnit(deviation, type.unit).takeIf { month == rhythm.highest || month == rhythm.lowest },
                    isMain = month == rhythm.highest,
                )
            },
            color = MaterialTheme.colorScheme.lineColor(type.color),
        )
    }
}

@Composable
private fun BodyCompositionSection(change: BodyCompositionChange, modifier: Modifier) {
    InsightSection(
        finding = stringResource(
            when (change.finding) {
                Finding.FAT_LOST_MUSCLE_GAINED -> R.string.insights_fat_lost_muscle_gained
                Finding.MOSTLY_FAT_LOST -> R.string.insights_mostly_fat_lost
                Finding.FAT_AND_MUSCLE_LOST -> R.string.insights_fat_and_muscle_lost
                Finding.FAT_AND_MUSCLE_GAINED -> R.string.insights_fat_and_muscle_gained
                Finding.MOSTLY_FAT_GAINED -> R.string.insights_mostly_fat_gained
                Finding.MUSCLE_GAINED -> R.string.insights_muscle_gained
                Finding.MOSTLY_MUSCLE_LOST -> R.string.insights_mostly_muscle_lost
            }
        ),
        modifier = modifier,
    ) {
        val largest = maxOf(abs(change.fatKg), abs(change.muscleKg), 1f)
        MassChange(change.fatType, change.fatKg, change.fatKg / largest, change.massUnit)
        MassChange(change.muscleType, change.muscleKg, change.muscleKg / largest, change.massUnit)
    }
}

/** @param share Length and direction of the bar, -1..1. */
@Composable
private fun MassChange(type: MeasurementType, kg: Float, share: Float, unit: UnitType) {
    Row(
        modifier = Modifier.padding(top = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        TypeIcon(type)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                Text(type.getDisplayName(LocalContext.current), style = MaterialTheme.typography.bodyLarge)
                Text(
                    text = LocaleUtils.formatChange(ConverterUtils.convertFloatValueUnit(kg, UnitType.KG, unit), unit, computed = true),
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                )
            }
            val color = MaterialTheme.colorScheme.lineColor(type.color)
            val track = MaterialTheme.colorScheme.surfaceContainerHighest
            val zero = MaterialTheme.colorScheme.onSurfaceVariant
            val reveal = rememberReveal()
            Spacer(
                Modifier.fillMaxWidth().height(20.dp).drawWithCache {
                    val barHeight = 12.dp.toPx()
                    val top = (size.height - barHeight) / 2
                    val radius = CornerRadius(barHeight / 2)
                    val middle = size.width / 2
                    onDrawBehind {
                        drawRoundRect(track, Offset(0f, top), Size(size.width, barHeight), radius)
                        val length = abs(share) * middle * reveal.value
                        drawRoundRect(color, Offset(if (share < 0) middle - length else middle, top), Size(length, barHeight), radius)
                        drawLine(zero, Offset(middle, 0f), Offset(middle, size.height), 2.dp.toPx())
                    }
                }
            )
        }
    }
}

@Composable
private fun UnusualSection(
    measurements: List<UnusualMeasurement>,
    type: MeasurementType,
    onOpen: (UnusualMeasurement) -> Unit,
    modifier: Modifier,
) {
    InsightSection(stringResource(R.string.insights_unusual), modifier) {
        RowGroup(Modifier.padding(top = 16.dp)) {
            measurements.forEach { measurement ->
                ValueRow(
                    title = LocaleUtils.formatCompactDate(LocaleUtils.toLocalDate(measurement.timestamp)),
                    supporting = measurement.comment,
                    value = LocaleUtils.formatChange(measurement.deviation, type.unit, computed = true),
                    onClick = { onOpen(measurement) },
                )
            }
        }
    }
}

private class Bar(val label: String, val value: Float, val text: String?, val isMain: Boolean)

/** Bars above and below a zero line, one per month. */
@Composable
private fun MonthBars(bars: List<Bar>, color: Color) {
    val colors = MaterialTheme.colorScheme
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.bodyMedium
    val reveal = rememberReveal()
    val description = bars.mapNotNull { bar -> bar.text?.let { "${bar.label} $it" } }.joinToString()
    Spacer(
        Modifier
            .fillMaxWidth()
            .height(168.dp)
            .semantics { contentDescription = description }
            .drawWithCache {
                val labels = bars.map { bar ->
                    val labelStyle = if (bar.isMain) style.copy(color = colors.onSurface, fontWeight = FontWeight.SemiBold)
                    else style.copy(color = colors.onSurfaceVariant)
                    measurer.measure(bar.label, labelStyle) to bar.text?.let { measurer.measure(it, labelStyle) }
                }
                val lineHeight = labels.maxOf { it.first.size.height }.toFloat()
                val gap = 6.dp.toPx()
                val highest = maxOf(bars.maxOf { it.value }, 0f)
                val lowest = minOf(bars.minOf { it.value }, 0f)
                val top = lineHeight + 2 * gap
                val hasTextBelow = bars.any { it.value < 0 && it.text != null }
                val space = size.height - top - lineHeight - 2 * gap - if (hasTextBelow) lineHeight + gap else 0f
                val perUnit = if (highest > lowest) space / (highest - lowest) else 0f
                val zero = top + highest * perUnit
                val slot = size.width / bars.size
                val barWidth = minOf(56.dp.toPx(), slot - 8.dp.toPx())
                onDrawBehind {
                    bars.forEachIndexed { index, bar ->
                        val center = slot * index + slot / 2
                        val length = maxOf(abs(bar.value) * perUnit, 4.dp.toPx()) * reveal.value
                        val barTop = if (bar.value < 0) zero else zero - length
                        drawRoundRect(
                            color = if (bar.isMain) color else colors.secondaryContainer,
                            topLeft = Offset(center - barWidth / 2, barTop),
                            size = Size(barWidth, length),
                            cornerRadius = CornerRadius(minOf(8.dp.toPx(), barWidth / 2)),
                        )
                        val (label, value) = labels[index]
                        value?.let {
                            val y = if (bar.value < 0) barTop + length + gap / 2 else barTop - gap / 2 - it.size.height
                            val x = (center - it.size.width / 2).coerceIn(0f, (size.width - it.size.width).coerceAtLeast(0f))
                            drawText(it, topLeft = Offset(x, y), alpha = reveal.value)
                        }
                        drawText(label, topLeft = Offset(center - label.size.width / 2, size.height - lineHeight))
                    }
                    drawLine(colors.outline, Offset(0f, zero), Offset(size.width, zero), 1.dp.toPx())
                }
            }
    )
}

/** Lets a picture grow in once, when it first appears. */
@Composable
private fun rememberReveal(): Animatable<Float, *> {
    val reveal = remember { Animatable(0f) }
    LaunchedEffect(Unit) { reveal.animateTo(1f, tween(durationMillis = 500)) }
    return reveal
}

private fun monthName(month: TemporalAccessor, skeleton: String = "LLLL"): String = LocaleUtils.dateFormatter(skeleton).format(month)

private fun withUnit(text: String, unit: UnitType): String =
    listOf(text, unit.displayName).filter { it.isNotEmpty() }.joinToString(", ")

private fun magnitude(change: Float, unit: UnitType): String =
    LocaleUtils.formatMeasurement(abs(change), unit, computed = true)

private fun changeWithoutUnit(change: Float, unit: UnitType): String =
    LocaleUtils.withoutUnit(LocaleUtils.formatChange(change, unit, computed = true), unit)
