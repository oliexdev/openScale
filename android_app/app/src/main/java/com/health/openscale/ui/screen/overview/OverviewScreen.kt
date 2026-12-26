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
package com.health.openscale.ui.screen.overview

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.health.openscale.R
import com.health.openscale.core.data.InputFieldType
import com.health.openscale.core.data.MeasurementType
import com.health.openscale.core.data.User
import com.health.openscale.core.model.AggregatedMeasurement
import com.health.openscale.core.model.MeasurementValueWithType
import com.health.openscale.core.model.UserEvaluationContext
import com.health.openscale.core.service.RECENT_TREND_DAYS
import com.health.openscale.core.service.TrendLine
import com.health.openscale.core.service.TrendPoint
import com.health.openscale.core.service.recentTrend
import com.health.openscale.core.usecase.GoalProgress
import com.health.openscale.core.utils.LocaleUtils
import com.health.openscale.ui.navigation.Routes
import com.health.openscale.ui.screen.components.AppLogo
import com.health.openscale.ui.screen.components.AppPage
import com.health.openscale.ui.screen.components.ChartSeries
import com.health.openscale.ui.screen.components.GroupRow
import com.health.openscale.ui.screen.components.LineChart
import com.health.openscale.ui.screen.components.MainActions
import com.health.openscale.ui.screen.components.MeasurementValueRow
import com.health.openscale.ui.screen.components.PageColumn
import com.health.openscale.ui.screen.components.PagePadding
import com.health.openscale.ui.screen.components.PrimaryButton
import com.health.openscale.ui.screen.components.RowGroup
import com.health.openscale.ui.screen.components.SectionTitle
import com.health.openscale.ui.screen.components.SectionTitleStyle
import com.health.openscale.ui.screen.components.TonalButton
import com.health.openscale.ui.screen.components.TypeIcon
import com.health.openscale.ui.screen.components.ValueWithMark
import com.health.openscale.ui.screen.components.WindowLayout
import com.health.openscale.ui.screen.components.displayText
import com.health.openscale.ui.screen.components.windowLayout
import com.health.openscale.ui.screen.history.HistoryScreen
import com.health.openscale.ui.screen.settings.BluetoothViewModel
import com.health.openscale.ui.screen.settings.SettingsViewModel
import com.health.openscale.ui.shared.SharedViewModel
import com.health.openscale.ui.shared.SharedViewModel.UiState
import com.health.openscale.ui.theme.lineColor
import kotlin.math.abs

private const val CHART_DAYS = 60

/** The latest measurement at a glance; wide windows show the history of a value beside it. */
@Composable
fun OverviewScreen(
    navController: NavController,
    sharedViewModel: SharedViewModel,
    settingsViewModel: SettingsViewModel,
    bluetoothViewModel: BluetoothViewModel,
) {
    val state by sharedViewModel.allMeasurements.collectAsStateWithLifecycle()
    val user by sharedViewModel.selectedUser.collectAsState()
    val measurements = (state as? UiState.Success)?.data ?: return
    val selectedUser = user ?: return StartPage(navController, settingsViewModel)
    val layout = windowLayout()

    // Only wide windows keep the value here; the others open it as a page of its own.
    var historyTypeId by rememberSaveable { mutableStateOf<Int?>(null) }
    val openHistory: (MeasurementType) -> Unit = { type ->
        if (layout == WindowLayout.TWO_PANES) historyTypeId = type.id else navController.navigate(Routes.history(type.id))
    }

    Row(Modifier.fillMaxSize()) {
        AppPage(
            title = stringResource(R.string.route_title_overview),
            modifier = if (layout == WindowLayout.TWO_PANES && measurements.isNotEmpty()) Modifier.width(440.dp) else Modifier.weight(1f),
            actions = { MainActions(navController, sharedViewModel, bluetoothViewModel) },
        ) {
            if (measurements.isEmpty()) {
                WelcomePage(navController, bluetoothViewModel, selectedUser)
            } else {
                Overview(navController, sharedViewModel, measurements, selectedUser, layout, openHistory)
            }
        }
        if (layout == WindowLayout.TWO_PANES && measurements.isNotEmpty()) {
            Box(Modifier.weight(1f)) {
                key(selectedUser.id, historyTypeId) {
                    HistoryScreen(navController, sharedViewModel, initialTypeId = historyTypeId, onBack = null)
                }
            }
        }
    }
}

@Composable
private fun Overview(
    navController: NavController,
    sharedViewModel: SharedViewModel,
    measurements: List<AggregatedMeasurement>,
    user: User,
    layout: WindowLayout,
    onOpenHistory: (MeasurementType) -> Unit,
) {
    val userContext by sharedViewModel.userEvaluationContext.collectAsState()
    val goals by sharedViewModel.goalProgressFlow.collectAsStateWithLifecycle()

    val newest = measurements.first()
    var pickedTime by rememberSaveable(newest.measurement.id) { mutableStateOf<Long?>(null) }
    val shown = measurements.find { it.measurement.timestamp == pickedTime } ?: newest
    val pointsByType = remember(measurements) { measurements.pointsByType() }
    val mainType = remember(newest) {
        val types = newest.enriched.valuesWithTrend.map { it.currentValue }.filter { it.number != null }.map { it.type }
        types.find { it.key == MeasurementType.WEIGHT } ?: types.find { it.isPinned } ?: types.firstOrNull()
    }

    val summary: @Composable () -> Unit = {
        if (mainType != null) {
            val points = pointsByType[mainType.id].orEmpty()
            MainValue(
                type = mainType,
                points = points,
                shown = shown,
                userContext = userContext,
                sharedViewModel = sharedViewModel,
                onOpenHistory = { onOpenHistory(mainType) },
                onEdit = {
                    navController.navigate(Routes.measurementDetail(shown.measurement.id, shown.measurement.userId))
                },
            )
            // Wide windows show the same curve larger beside the overview.
            if (layout != WindowLayout.TWO_PANES) {
                RecentChart(mainType, points, pickedTime, onPick = { pickedTime = it })
            }
        }
    }
    val details: @Composable () -> Unit = {
        ValueList(shown, mainType, pointsByType, userContext, sharedViewModel, onOpenHistory)
        val progress = (goals as? UiState.Success)?.data.orEmpty()
        if (progress.isNotEmpty()) GoalList(progress) { navController.navigate(Routes.userDetail(user.id)) }
    }

    if (layout == WindowLayout.TWO_COLUMNS) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(start = PagePadding, end = PagePadding, top = 8.dp, bottom = 32.dp),
            horizontalArrangement = Arrangement.spacedBy(PagePadding),
        ) {
            Column(Modifier.weight(1f)) { summary() }
            Column(Modifier.weight(1f)) { details() }
        }
    } else {
        PageColumn(verticalArrangement = Arrangement.Top) {
            summary()
            details()
        }
    }
}

/** The readings of every numeric type, oldest first. */
private fun List<AggregatedMeasurement>.pointsByType(): Map<Int, List<TrendPoint>> {
    val points = mutableMapOf<Int, MutableList<TrendPoint>>()
    asReversed().forEach { item ->
        item.enriched.valuesWithTrend.forEach { entry ->
            entry.currentValue.number?.let {
                points.getOrPut(entry.currentValue.type.id) { mutableListOf() } += TrendPoint(item.measurement.timestamp, it)
            }
        }
    }
    return points
}

/** Change over the last [RECENT_TREND_DAYS] days, read off the trend rather than off two single readings. */
private fun List<TrendPoint>.recentChange(type: MeasurementType, until: Long): String? =
    recentTrend(until)?.let {
        LocaleUtils.formatChange((it.perDay * RECENT_TREND_DAYS).toFloat(), type.unit, computed = true)
    }

@Composable
private fun MainValue(
    type: MeasurementType,
    points: List<TrendPoint>,
    shown: AggregatedMeasurement,
    userContext: UserEvaluationContext?,
    sharedViewModel: SharedViewModel,
    onOpenHistory: () -> Unit,
    onEdit: () -> Unit,
) {
    val measurement = shown.enriched.measurementWithValues
    val value = measurement.valueOf(type.id)
    val time = shown.measurement.timestamp
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .clickable(onClickLabel = stringResource(R.string.overview_open_history), onClick = onOpenHistory),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        TypeIcon(type, size = 48.dp)
        AnimatedContent(targetState = value?.displayText() ?: "–") { text ->
            ValueWithMark(
                text = text,
                check = value?.let { sharedViewModel.checkValue(it, measurement, userContext) },
                style = MaterialTheme.typography.displayLarge.copy(fontSize = 57.sp, letterSpacing = (-1).sp),
                markSize = 12.dp,
            )
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = 48.dp)) {
        Text(
            text = LocaleUtils.formatMoment(time),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        IconButton(onClick = onEdit) {
            Icon(
                imageVector = Icons.Outlined.Edit,
                contentDescription = stringResource(R.string.title_edit_measurement),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
        val change = remember(points, time) { points.recentChange(type, time) }
        val previous = points.lastOrNull { it.time < time }
        Text(
            text = when {
                change != null -> stringResource(R.string.trend_30_days, change)
                previous == null || value?.number == null -> stringResource(R.string.trend_first_measurement)
                else -> stringResource(
                    R.string.trend_since_previous,
                    LocaleUtils.formatChange(value.number!! - previous.value, type.unit),
                    LocaleUtils.formatCompactDate(LocaleUtils.toLocalDate(previous.time)),
                )
            },
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun RecentChart(type: MeasurementType, points: List<TrendPoint>, pickedTime: Long?, onPick: (Long?) -> Unit) {
    val recent = remember(points) { points.filter { it.time >= points.last().time - CHART_DAYS * TrendLine.DAY_MILLIS } }
    if (recent.size < 2) return Spacer(Modifier.height(16.dp))
    val color = MaterialTheme.colorScheme.lineColor(type.color)
    val series = remember(recent, color) {
        listOf(
            ChartSeries(
                points = recent,
                color = color,
                format = { LocaleUtils.formatValueWithoutUnit(it.toString(), type.unit) },
            )
        )
    }
    LineChart(
        series = series,
        selectedTime = pickedTime,
        onSelect = onPick,
        formatDate = { LocaleUtils.formatCompactDate(LocaleUtils.toLocalDate(it)) },
        contentDescription = stringResource(R.string.overview_chart_desc, type.getDisplayName(LocalContext.current)),
        height = 156.dp,
    )
}

/** All other values of the shown measurement: the pinned ones, and the rest behind a tap. */
@Composable
private fun ValueList(
    shown: AggregatedMeasurement,
    mainType: MeasurementType?,
    pointsByType: Map<Int, List<TrendPoint>>,
    userContext: UserEvaluationContext?,
    sharedViewModel: SharedViewModel,
    onOpenHistory: (MeasurementType) -> Unit,
) {
    var isExpanded by rememberSaveable { mutableStateOf(false) }
    val measurement = shown.enriched.measurementWithValues
    val (pinned, others) = remember(shown, mainType) {
        shown.enriched.valuesWithTrend.map { it.currentValue }
            .filter { it.type.id != mainType?.id && it.isShownInOverview() }
            .partition { it.type.isPinned }
    }
    if (pinned.isEmpty() && others.isEmpty()) return

    // A row for "1 more" would take the place of the very value it hides.
    val visible = if (isExpanded || others.size < 2) pinned + others else pinned
    RowGroup(Modifier.padding(top = 8.dp)) {
        visible.forEach { value ->
            key(value.type.id) {
                MeasurementValueRow(
                    value = value,
                    check = remember(value, userContext) { sharedViewModel.checkValue(value, measurement, userContext) },
                    imageFile = sharedViewModel::imageFile,
                    supporting = if (value.value.inherited) stringResource(R.string.value_inherited) else {
                        pointsByType[value.type.id]?.recentChange(value.type, shown.measurement.timestamp)
                    },
                    onClick = if (value.number == null) null else ({ onOpenHistory(value.type) }),
                )
            }
        }
        if (others.size > 1) {
            GroupRow(onClick = { isExpanded = !isExpanded }) {
                Text(
                    text = if (isExpanded) stringResource(R.string.show_fewer)
                    else pluralStringResource(R.plurals.overview_more_values, others.size, others.size),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f).padding(start = 56.dp),
                )
                Icon(
                    imageVector = if (isExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

private fun MeasurementValueWithType.isShownInOverview(): Boolean =
    if (type.inputType == InputFieldType.IMAGE) !value.textValue.isNullOrEmpty() else displayText().isNotEmpty()

@Composable
private fun GoalList(goals: List<GoalProgress>, onClick: () -> Unit) {
    SectionTitle(
        text = stringResource(R.string.overview_goals),
        style = SectionTitleStyle.LARGE,
        modifier = Modifier.padding(top = 24.dp, bottom = 8.dp),
    )
    Column(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .clickable(onClickLabel = stringResource(R.string.user_detail_edit_user_title), onClick = onClick)
            .padding(vertical = 4.dp)
    ) {
        goals.forEach { goal ->
            Row(
                modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min).heightIn(min = 28.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(Modifier.width(4.dp).fillMaxHeight().background(MaterialTheme.colorScheme.lineColor(goal.type.color)))
                Text(
                    text = "${goal.type.getDisplayName(LocalContext.current)} ${goal.statusText()}",
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.weight(1f),
                )
                if (!goal.isReached) {
                    Text(
                        text = goal.expectedDate?.let {
                            stringResource(R.string.overview_goal_date, it.format(LocaleUtils.dateFormatter("MMMy")))
                        } ?: stringResource(R.string.overview_goal_no_date),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun GoalProgress.statusText(): String {
    val target = LocaleUtils.formatValueForDisplay(goalValue.toString(), type.unit)
    return if (isReached) stringResource(R.string.overview_goal_reached, target)
    else stringResource(
        R.string.overview_goal_left,
        LocaleUtils.formatValueForDisplay(abs(remainingToGoal).toString(), type.unit),
        target,
    )
}

/** A user without measurements: the two ways to get the first one. */
@Composable
private fun WelcomePage(navController: NavController, bluetoothViewModel: BluetoothViewModel, user: User) {
    val savedScale by bluetoothViewModel.savedDevice.collectAsState()
    CenteredPage(
        title = stringResource(R.string.overview_hello, user.name),
        text = stringResource(R.string.overview_ready),
    ) {
        if (savedScale == null) {
            PrimaryButton(stringResource(R.string.overview_connect_scale), { navController.navigate(Routes.BLUETOOTH_SETTINGS) })
        }
        TonalButton(
            text = stringResource(R.string.overview_enter_manually),
            onClick = { navController.navigate(Routes.measurementDetail(measurementId = null, userId = user.id)) },
        )
    }
}

/** The very first start: nothing is there yet, or everything comes back from a backup. */
@Composable
private fun StartPage(navController: NavController, settingsViewModel: SettingsViewModel) {
    val contentResolver = LocalContext.current.contentResolver
    val restoreLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) settingsViewModel.performDatabaseRestore(uri, contentResolver)
    }
    CenteredPage(
        title = stringResource(R.string.app_name),
        text = stringResource(R.string.app_description),
        modifier = Modifier.statusBarsPadding().navigationBarsPadding(),
    ) {
        PrimaryButton(stringResource(R.string.start_begin), { navController.navigate(Routes.userDetail(null)) })
        TonalButton(stringResource(R.string.start_restore_backup), { restoreLauncher.launch(arrayOf("*/*")) })
    }
}

@Composable
private fun CenteredPage(
    title: String,
    text: String,
    modifier: Modifier = Modifier,
    buttons: @Composable () -> Unit,
) {
    Box(modifier.fillMaxSize().verticalScroll(rememberScrollState()), contentAlignment = Alignment.Center) {
        Column(
            modifier = Modifier.widthIn(max = 448.dp).fillMaxWidth().padding(PagePadding),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AppLogo(Modifier.size(200.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.headlineLarge,
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                text = text,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(bottom = 20.dp),
            )
            buttons()
        }
    }
}
