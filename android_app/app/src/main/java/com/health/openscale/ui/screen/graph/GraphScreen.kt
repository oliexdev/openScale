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
package com.health.openscale.ui.screen.graph

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import androidx.window.core.layout.WindowSizeClass
import com.health.openscale.R
import com.health.openscale.core.data.AggregationLevel
import com.health.openscale.core.data.InputFieldType
import com.health.openscale.core.data.MeasurementType
import com.health.openscale.core.data.Trend
import com.health.openscale.core.facade.SettingsPreferenceKeys
import com.health.openscale.core.model.AggregatedMeasurement
import com.health.openscale.core.model.MeasurementWithValues
import com.health.openscale.core.model.UserEvaluationContext
import com.health.openscale.core.model.ValueWithDifference
import com.health.openscale.core.utils.LocaleUtils
import com.health.openscale.ui.navigation.Routes
import com.health.openscale.ui.screen.components.MeasurementChart
import com.health.openscale.ui.screen.components.MeasurementChartTypeFilterRow
import com.health.openscale.ui.screen.components.StatTileRow
import com.health.openscale.ui.screen.components.TimeRangeChoiceRow
import com.health.openscale.ui.screen.components.provideFilterTopBarAction
import com.health.openscale.ui.screen.components.rememberAddMeasurementActionButton
import com.health.openscale.ui.screen.components.rememberBluetoothActionButton
import com.health.openscale.ui.screen.components.rememberContextualSelectedTypeIds
import com.health.openscale.ui.screen.components.rememberResolvedAggregationLevel
import com.health.openscale.ui.screen.dialog.DeleteConfirmationDialog
import com.health.openscale.ui.screen.overview.MeasurementRowExpandable
import com.health.openscale.ui.screen.settings.BluetoothViewModel
import com.health.openscale.ui.screen.statistics.MeasurementStatistics
import com.health.openscale.ui.screen.statistics.calculateStatisticsForType
import com.health.openscale.ui.shared.SharedViewModel
import com.health.openscale.ui.theme.card
import java.text.DateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GraphScreen(
    navController: NavController,
    sharedViewModel: SharedViewModel,
    bluetoothViewModel: BluetoothViewModel,
) {
    val resources = LocalResources.current

    val graphState by sharedViewModel
        .screenFlow(SettingsPreferenceKeys.GRAPH_SCREEN_CONTEXT, useSmoothing = true)
        .collectAsStateWithLifecycle(initialValue = SharedViewModel.UiState.Loading)

    val allMeasurementsWithValues = remember(graphState) {
        when (val s = graphState) {
            is SharedViewModel.UiState.Success -> s.data.map { it.enriched.measurementWithValues }
            else -> emptyList()
        }
    }

    val userEvalContext by sharedViewModel.userEvaluationContext.collectAsState()
    val selectedUserId  by sharedViewModel.selectedUserId.collectAsState()
    val activeAggregationLevel by rememberResolvedAggregationLevel(
        screenContextName = SettingsPreferenceKeys.GRAPH_SCREEN_CONTEXT,
        sharedViewModel   = sharedViewModel,
    )
    val isAggregated = activeAggregationLevel != AggregationLevel.NONE

    // The first selected type is the one summed up above and below the chart.
    val allTypes by sharedViewModel.measurementTypes.collectAsState()
    val selectedTypeIds by rememberContextualSelectedTypeIds(
        screenContextName = SettingsPreferenceKeys.GRAPH_SCREEN_CONTEXT,
        observeStringSet  = { key, default -> sharedViewModel.observeSetting(key, default) },
    )
    val headlineType = remember(allTypes, selectedTypeIds) {
        allTypes.filter { it.isEnabled && (it.inputType == InputFieldType.FLOAT || it.inputType == InputFieldType.INT) }
            .let { types -> if (selectedTypeIds.isEmpty()) types else types.filter { it.id.toString() in selectedTypeIds } }
            .firstOrNull()
    }
    val goals by remember(selectedUserId) { sharedViewModel.getAllGoalsForUser(selectedUserId ?: -1) }
        .collectAsStateWithLifecycle(initialValue = emptyList())

    // ── BottomSheet state ─────────────────────────────────────────────────────
    val sheetState        = rememberModalBottomSheetState(skipPartiallyExpanded = false)
    var sheetMeasurementId by rememberSaveable { mutableStateOf<Int?>(null) }
    var sheetPeriodStart   by rememberSaveable { mutableStateOf<Long?>(null) }
    var showDeleteDialog   by remember { mutableStateOf(false) }

    // ── Double-tap detection ──────────────────────────────────────────────────
    // Measurement id, or the period start of an aggregated entry
    var lastTapKey by rememberSaveable { mutableStateOf<Long?>(null) }
    var lastTapAt  by rememberSaveable { mutableStateOf(0L) }
    val doubleTapWindowMs = 600L

    // ── Top bar ───────────────────────────────────────────────────────────────
    val bluetoothAction     = rememberBluetoothActionButton(bluetoothViewModel, sharedViewModel, navController)
    val addMeasurementAction = rememberAddMeasurementActionButton(sharedViewModel, navController)
    val timeFilterAction    = provideFilterTopBarAction(
        sharedViewModel   = sharedViewModel,
        screenContextName = SettingsPreferenceKeys.GRAPH_SCREEN_CONTEXT,
    )

    // Use Unit as key — timeFilterAction is recreated on every recomposition so using
    // it as a key would re-fire this effect every time. The title and actions are
    // stable after the first composition.
    LaunchedEffect(Unit) {
        sharedViewModel.setTopBarTitle(resources.getString(R.string.route_title_trends))
        sharedViewModel.setTopBarActions(listOfNotNull(bluetoothAction, addMeasurementAction, timeFilterAction))
    }

    // ── Delete dialog ─────────────────────────────────────────────────────────
    // Derived from screenFlow data — no separate state needed
    val sheetEnrichedMeasurement = remember(sheetMeasurementId, graphState) {
        when (val s = graphState) {
            is SharedViewModel.UiState.Success ->
                s.data.firstOrNull {
                    it.enriched.measurementWithValues.measurement.id == sheetMeasurementId
                }?.enriched
            else -> null
        }
    }

    if (showDeleteDialog && sheetEnrichedMeasurement != null) {
        val enrichedItem  = sheetEnrichedMeasurement
        val weightValue   = enrichedItem.valuesWithTrend.find {
            it.currentValue.type.key == MeasurementType.WEIGHT
        }
        val weightString  = weightValue?.currentValue?.let {
            LocaleUtils.formatValueForDisplay(it.value.floatValue.toString(), it.type.unit)
        } ?: ""
        val formattedDate = remember(enrichedItem.measurementWithValues.measurement.timestamp) {
            DateFormat
                .getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, Locale.getDefault())
                .format(Date(enrichedItem.measurementWithValues.measurement.timestamp))
        }

        DeleteConfirmationDialog(
            onDismissRequest = { showDeleteDialog = false },
            onConfirm        = {
                // VM owns the coroutine → completes even though the sheet/screen is dismissed now.
                sharedViewModel.deleteMeasurement(enrichedItem.measurementWithValues.measurement)
                sheetMeasurementId = null
                showDeleteDialog   = false
            },
            title = stringResource(R.string.dialog_title_delete_item),
            text  = stringResource(R.string.dialog_message_delete_item, formattedDate, weightString),
        )
    }

    val sheetMeasurement = remember(sheetMeasurementId, allMeasurementsWithValues) {
        allMeasurementsWithValues.firstOrNull { it.measurement.id == sheetMeasurementId }
    }
    val sheetAggregate = remember(sheetPeriodStart, graphState, isAggregated) {
        if (!isAggregated) null
        else (graphState as? SharedViewModel.UiState.Success)?.data
            ?.firstOrNull { it.periodStartMillis == sheetPeriodStart }
    }
    val hasSheet = sheetMeasurement != null || sheetAggregate != null
    val closeSheet = {
        sheetMeasurementId = null
        sheetPeriodStart   = null
    }
    val useSidePane = currentWindowAdaptiveInfoV2().windowSizeClass
        .isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_EXPANDED_LOWER_BOUND)

    val measurementDetails: @Composable (MeasurementWithValues) -> Unit = { mwv ->
        val dateStr = remember(mwv.measurement.timestamp) {
            DateFormat
                .getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, Locale.getDefault())
                .format(Date(mwv.measurement.timestamp))
        }
        val uid = selectedUserId
        SheetDetails(
            title   = dateStr,
            values  = mwv.values.filter { it.type.isEnabled }.map {
                ValueWithDifference(currentValue = it, difference = null, trend = Trend.NOT_APPLICABLE)
            },
            measurement           = mwv,
            sharedViewModel       = sharedViewModel,
            userEvaluationContext = userEvalContext,
            onClose               = closeSheet.takeIf { useSidePane },
        ) {
            IconButton(
                enabled = uid != null,
                onClick = {
                    closeSheet()
                    if (uid != null) navController.navigate(Routes.measurementDetail(mwv.measurement.id, uid))
                },
            ) {
                Icon(
                    imageVector        = Icons.Default.Edit,
                    contentDescription = stringResource(R.string.action_edit_measurement_desc),
                )
            }
            IconButton(
                enabled = uid != null,
                onClick = { showDeleteDialog = true },
            ) {
                Icon(
                    imageVector        = Icons.Default.Delete,
                    contentDescription = stringResource(R.string.action_delete_measurement_desc),
                )
            }
        }
    }

    val aggregateDetails: @Composable (AggregatedMeasurement) -> Unit = { agg ->
        val mwv = agg.enriched.measurementWithValues
        val periodLabel = activeAggregationLevel.periodLabel(
            timestamp          = mwv.measurement.timestamp,
            calendarWeekAbbrev = stringResource(R.string.calendar_week_abbrev),
        )
        val openDrillDown = {
            closeSheet()
            navController.navigate(Routes.overviewDrillDown(agg.periodStartMillis, agg.periodEndMillis))
        }
        SheetDetails(
            title                 = "$periodLabel (${agg.aggregatedFromCount})",
            onTitleClick          = openDrillDown,
            values                = agg.enriched.valuesWithTrend.filter { it.currentValue.type.isEnabled },
            measurement           = mwv,
            sharedViewModel       = sharedViewModel,
            userEvaluationContext = userEvalContext,
            onClose               = closeSheet.takeIf { useSidePane },
            valuePrefix           = if (agg.isAggregated) "⌀ " else "",
        ) {
            IconButton(onClick = openDrillDown) {
                Icon(
                    imageVector        = Icons.Default.ChevronRight,
                    contentDescription = null,
                    tint               = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }

    // ── Main content ──────────────────────────────────────────────────────────
    Row(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
            when (val state = graphState) {
                SharedViewModel.UiState.Loading -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }
                is SharedViewModel.UiState.Error -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(state.message ?: stringResource(R.string.error_loading_data))
                    }
                }
                is SharedViewModel.UiState.Success -> {
                    if (allMeasurementsWithValues.isEmpty()) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(stringResource(R.string.no_data_available))
                        }
                    } else {
                        // MeasurementChart internally calls screenFlow(GRAPH_CONTEXT, useSmoothing=true)
                        // which hits the ViewModel cache — no second pipeline is created.
                        val measurementChart: @Composable (Modifier) -> Unit = { chartModifier -> MeasurementChart(
                            modifier          = chartModifier,
                            showTypeFilterRow = false,
                            sharedViewModel   = sharedViewModel,
                            screenContextName = SettingsPreferenceKeys.GRAPH_SCREEN_CONTEXT,
                            showFilterControls = true,
                            showPeriodChart   = true,
                            showFilterTitle   = true,
                            onPointSelected   = { selectedTs ->
                                val key = if (isAggregated) {
                                    (graphState as? SharedViewModel.UiState.Success)?.data
                                        ?.firstOrNull { selectedTs in it.periodStartMillis until it.periodEndMillis }
                                        ?.periodStartMillis
                                } else {
                                    sharedViewModel.findClosestMeasurement(selectedTs, allMeasurementsWithValues)
                                        ?.second?.measurement?.id?.toLong()
                                } ?: return@MeasurementChart
                                val now = System.currentTimeMillis()

                                if (lastTapKey == key && (now - lastTapAt) <= doubleTapWindowMs) {
                                    if (isAggregated) sheetPeriodStart = key else sheetMeasurementId = key.toInt()
                                    lastTapKey = null
                                    lastTapAt = 0L
                                } else {
                                    lastTapKey = key
                                    lastTapAt = now
                                }
                            },
                        ) }
                        BoxWithConstraints(Modifier.fillMaxSize()) {
                            // Short windows (phone landscape) keep the whole height for the chart.
                            val showSummary = maxHeight > 520.dp
                            Column {
                                if (showSummary) TimeRangeChoiceRow(
                                    screenContextName = SettingsPreferenceKeys.GRAPH_SCREEN_CONTEXT,
                                    sharedViewModel   = sharedViewModel,
                                    modifier          = Modifier.padding(start = 12.dp, top = 8.dp, end = 12.dp),
                                )
                                MeasurementChartTypeFilterRow(
                                    sharedViewModel    = sharedViewModel,
                                    screenContextName  = SettingsPreferenceKeys.GRAPH_SCREEN_CONTEXT,
                                    showFilterControls = true,
                                )
                                val headline = headlineType?.takeIf { showSummary }
                                val stats = remember(state, headline) {
                                    headline?.let { calculateStatisticsForType(state.data.map { m -> m.enriched }, it) }
                                }
                                Card(
                                    modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
                                    shape    = MaterialTheme.shapes.extraLarge,
                                    colors   = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.card),
                                ) {
                                    if (headline != null && stats != null) TrendHeadline(headline, stats)
                                    measurementChart(Modifier.fillMaxSize().padding(top = 8.dp, bottom = 12.dp))
                                }
                                if (headline != null && stats != null) {
                                    fun format(value: Float?) =
                                        value?.let { LocaleUtils.formatValueForDisplay(it.toString(), headline.unit) } ?: "-"
                                    StatTileRow(
                                        stats = listOfNotNull(
                                            stringResource(R.string.statistics_label_min) to format(stats.minValue),
                                            stringResource(R.string.statistics_label_max) to format(stats.maxValue),
                                            stringResource(R.string.statistics_label_average) to format(stats.averageValue),
                                            goals.firstOrNull { it.measurementTypeId == headline.id }?.let {
                                                stringResource(R.string.measurement_type_label_goal) to format(it.goalValue)
                                            },
                                        ),
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        if (useSidePane && hasSheet) {
            Surface(
                modifier = Modifier.width(360.dp).fillMaxHeight(),
                color    = MaterialTheme.colorScheme.surfaceContainerLow,
            ) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    sheetAggregate?.let { aggregateDetails(it) } ?: sheetMeasurement?.let { measurementDetails(it) }
                }
            }
        }
    }

    // ── Measurement details: bottom sheet, or a side pane on expanded windows ─
    if (!useSidePane && hasSheet) {
        LaunchedEffect(sheetMeasurementId, sheetPeriodStart) { sheetState.expand() }

        ModalBottomSheet(
            onDismissRequest = closeSheet,
            sheetState       = sheetState,
            dragHandle       = { BottomSheetDefaults.DragHandle() },
            containerColor   = MaterialTheme.colorScheme.surfaceContainerHighest,
        ) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                sheetAggregate?.let { aggregateDetails(it) } ?: sheetMeasurement?.let { measurementDetails(it) }
            }
        }
    }
}

/** The latest value of [type] and its change over the shown time range. */
@Composable
private fun TrendHeadline(type: MeasurementType, stats: MeasurementStatistics) {
    val last = stats.lastValue ?: return
    Row(
        modifier          = Modifier.fillMaxWidth().padding(start = 20.dp, top = 16.dp, end = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text  = type.getDisplayName(LocalContext.current),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text     = LocaleUtils.formatValueForDisplay(last.toString(), type.unit),
                style    = MaterialTheme.typography.displaySmall,
                maxLines = 1,
            )
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(
                text  = LocaleUtils.formatValueForDisplay((stats.difference ?: 0f).toString(), type.unit, includeSign = true),
                style = MaterialTheme.typography.titleMedium,
            )
            stats.firstValueDate?.let {
                Text(
                    text  = stringResource(R.string.progress_since_date, LocaleUtils.formatCompactDate(it)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** Sheet / side-pane body: a title row with [actions], then one row per value. The side pane needs [onClose]. */
@Composable
private fun SheetDetails(
    title: String,
    values: List<ValueWithDifference>,
    measurement: MeasurementWithValues,
    sharedViewModel: SharedViewModel,
    userEvaluationContext: UserEvaluationContext?,
    onClose: (() -> Unit)?,
    onTitleClick: (() -> Unit)? = null,
    valuePrefix: String = "",
    actions: @Composable RowScope.() -> Unit,
) {
    Column(
        modifier            = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier          = Modifier
                .fillMaxWidth()
                .then(if (onTitleClick != null) Modifier.clickable(onClick = onTitleClick) else Modifier),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text     = title,
                style    = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
            )
            actions()
            if (onClose != null) {
                IconButton(onClick = onClose) {
                    Icon(
                        imageVector        = Icons.Default.Close,
                        contentDescription = stringResource(R.string.cancel_button),
                    )
                }
            }
        }
        val expandedTypeIds = remember(measurement) { mutableStateMapOf<Int, Boolean>() }
        values.forEach { v ->
            MeasurementRowExpandable(
                sharedViewModel       = sharedViewModel,
                valueWithTrend        = v,
                userEvaluationContext = userEvaluationContext,
                measurement           = measurement,
                expandedTypeIds       = expandedTypeIds,
                valuePrefix           = valuePrefix,
            )
        }
    }
}
