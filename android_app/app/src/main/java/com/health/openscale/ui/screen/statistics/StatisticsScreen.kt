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
package com.health.openscale.ui.screen.statistics

import androidx.compose.material3.CardDefaults
import com.health.openscale.ui.screen.components.MeasurementTypeIconBadge
import com.health.openscale.ui.screen.components.StatTileRow
import com.health.openscale.ui.screen.components.TimeRangeChoiceRow
import com.health.openscale.ui.screen.components.rememberContextualSelectedTypeIds
import com.health.openscale.ui.screen.components.rememberContextualBooleanSetting
import com.health.openscale.ui.screen.components.SHOW_TYPE_FILTER_ROW_SUFFIX
import com.health.openscale.ui.screen.components.SELECTED_TYPES_SUFFIX
import com.health.openscale.ui.screen.components.MeasurementTypeFilterRow
import com.health.openscale.ui.theme.card
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.health.openscale.R
import com.health.openscale.core.data.InputFieldType
import com.health.openscale.core.data.MeasurementType
import com.health.openscale.core.facade.SettingsPreferenceKeys
import com.health.openscale.core.model.EnrichedMeasurement
import com.health.openscale.core.utils.LocaleUtils
import com.health.openscale.ui.screen.components.MeasurementChart
import com.health.openscale.ui.screen.components.provideFilterTopBarAction
import com.health.openscale.ui.shared.TopBarAction
import com.health.openscale.ui.screen.components.rememberAddMeasurementActionButton
import com.health.openscale.ui.screen.components.rememberBluetoothActionButton
import com.health.openscale.ui.screen.settings.BluetoothViewModel
import com.health.openscale.ui.shared.SharedViewModel
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Data class to hold calculated statistics for a specific measurement type.
 */
data class MeasurementStatistics(
    val minValue: Float?,
    val maxValue: Float?,
    val averageValue: Float?,
    val firstValue: Float?,
    val firstValueDate: LocalDate?,
    val lastValue: Float?,
    val lastValueDate: LocalDate?,
    val difference: Float?,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StatisticsScreen(
    navController: NavController,
    sharedViewModel: SharedViewModel,
    bluetoothViewModel: BluetoothViewModel,
) {
    val allTypes by sharedViewModel.measurementTypes.collectAsState()

    // screenFlow is cached — no second pipeline is built even though MeasurementChart
    // calls the same flow internally for each StatisticCard.
    val statsUiState by sharedViewModel
        .screenFlow(SettingsPreferenceKeys.STATISTICS_SCREEN_CONTEXT)
        .collectAsStateWithLifecycle(initialValue = SharedViewModel.UiState.Loading)

    val bluetoothAction      = rememberBluetoothActionButton(bluetoothViewModel, sharedViewModel, navController)
    val addMeasurementAction = rememberAddMeasurementActionButton(sharedViewModel, navController)
    val filterAction         = provideFilterTopBarAction(
        sharedViewModel   = sharedViewModel,
        screenContextName = SettingsPreferenceKeys.STATISTICS_SCREEN_CONTEXT,
    )
    var showReportDialog by rememberSaveable { mutableStateOf(false) }
    val reportAction = TopBarAction(
        icon = Icons.Default.PictureAsPdf,
        onClick = { showReportDialog = true },
        contentDescriptionResId = R.string.report_action,
    )
    val title               = stringResource(R.string.route_title_trends)
    val noRelevantTypesMsg  = stringResource(R.string.statistics_no_relevant_types)
    val noDataMsg           = stringResource(R.string.no_data_available)

    // Use Unit as key — filterAction is recreated on every recomposition
    LaunchedEffect(Unit) {
        sharedViewModel.setTopBarTitle(title)
        sharedViewModel.setTopBarActions(listOfNotNull(bluetoothAction, addMeasurementAction, reportAction, filterAction))
    }

    val scope = rememberCoroutineScope()
    val showTypeFilterRow by rememberContextualBooleanSetting(
        screenContextName = SettingsPreferenceKeys.STATISTICS_SCREEN_CONTEXT,
        settingSuffix     = SHOW_TYPE_FILTER_ROW_SUFFIX,
        observeBoolean    = { key, default -> sharedViewModel.observeSetting(key, default) },
        defaultValue      = true,
    )
    val selectedTypeIds by rememberContextualSelectedTypeIds(
        screenContextName = SettingsPreferenceKeys.STATISTICS_SCREEN_CONTEXT,
        observeStringSet  = { key, default -> sharedViewModel.observeSetting(key, default) },
    )

    val selectableTypes = remember(allTypes) {
        allTypes.filter {
            it.isEnabled &&
                    (it.inputType == InputFieldType.FLOAT || it.inputType == InputFieldType.INT)
        }
    }
    // Nothing chosen yet means the defaults, as in the other screens' type rows.
    val relevantTypes = remember(selectableTypes, selectedTypeIds) {
        if (selectedTypeIds.isEmpty()) defaultStatisticsTypes(selectableTypes)
        else selectableTypes.filter { it.id.toString() in selectedTypeIds }
    }

    if (showReportDialog) {
        MeasurementReportDialog(
            sharedViewModel = sharedViewModel,
            types           = relevantTypes.filterNot { it.isInternal },
            onDismiss       = { showReportDialog = false },
        )
    }

    Column(Modifier.fillMaxSize()) {
        TimeRangeChoiceRow(
            screenContextName = SettingsPreferenceKeys.STATISTICS_SCREEN_CONTEXT,
            sharedViewModel   = sharedViewModel,
            modifier          = Modifier.padding(start = 12.dp, top = 8.dp, end = 12.dp),
        )
        AnimatedVisibility(visible = showTypeFilterRow) {
            MeasurementTypeFilterRow(
                allMeasurementTypesProvider = { allTypes },
                selectedTypeIdsFlowProvider = {
                    sharedViewModel.observeSetting(
                        "${SettingsPreferenceKeys.STATISTICS_SCREEN_CONTEXT}$SELECTED_TYPES_SUFFIX", emptySet(),
                    )
                },
                onPersistSelectedTypeIds = { ids ->
                    scope.launch {
                        sharedViewModel.saveSetting(
                            "${SettingsPreferenceKeys.STATISTICS_SCREEN_CONTEXT}$SELECTED_TYPES_SUFFIX", ids,
                        )
                    }
                },
                onSelectionChanged    = {},
                filterLogic           = { types -> types.filter { it in selectableTypes } },
                defaultSelectionLogic = { types -> defaultStatisticsTypes(types).map { it.id } },
                allowEmptySelection   = false,
            )
        }
        when (val state = statsUiState) {
            is SharedViewModel.UiState.Loading -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
            is SharedViewModel.UiState.Error -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text      = state.message ?: stringResource(R.string.error_loading_data),
                        textAlign = TextAlign.Center,
                    )
                }
            }
            is SharedViewModel.UiState.Success -> {
                // Unpack AggregatedMeasurement → EnrichedMeasurement for stats calculation.
                // Statistics always operate on the raw enriched values, never on averages.
                val enrichedData: List<EnrichedMeasurement> = remember(state.data) {
                    state.data.map { it.enriched }
                }

                if (enrichedData.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(noDataMsg, textAlign = TextAlign.Center)
                    }
                    return@Column
                }

                if (relevantTypes.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(noRelevantTypesMsg, textAlign = TextAlign.Center)
                    }
                    return@Column
                }

                // One column on phones, more side by side on wider windows.
                LazyVerticalStaggeredGrid(
                    columns = StaggeredGridCells.Adaptive(minSize = 360.dp),
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(relevantTypes, key = { it.id }) { type ->
                        val measurementsForType = remember(enrichedData, type) {
                            enrichedData.filter { em ->
                                em.measurementWithValues.values.any { it.type.id == type.id }
                            }
                        }
                        if (measurementsForType.isNotEmpty()) {
                            val stats = remember(measurementsForType, type) {
                                calculateStatisticsForType(measurementsForType, type)
                            }
                            StatisticCard(
                                sharedViewModel       = sharedViewModel,
                                measurementType       = type,
                                statistics            = stats,
                                screenContextForChart = SettingsPreferenceKeys.STATISTICS_SCREEN_CONTEXT,
                            )
                        }
                    }
                }
            }
        }
    }
}

private val DEFAULT_STATISTICS_KEYS = setOf(
    MeasurementType.WEIGHT, MeasurementType.BMI, MeasurementType.BODY_FAT, MeasurementType.WATER, MeasurementType.MUSCLE,
)

private fun defaultStatisticsTypes(types: List<MeasurementType>) =
    types.filter { it.key in DEFAULT_STATISTICS_KEYS }.ifEmpty { types.take(1) }

/**
 * Calculates statistics for a given list of enriched measurements and a target type.
 * This function is unchanged — it already works on [EnrichedMeasurement].
 */
fun calculateStatisticsForType(
    enrichedMeasurements: List<EnrichedMeasurement>,
    targetType: MeasurementType,
): MeasurementStatistics {
    val relevantValuesWithTime: List<Pair<Float, Long>> = enrichedMeasurements.mapNotNull { em ->
        val ts  = em.measurementWithValues.measurement.timestamp
        val mvo = em.measurementWithValues.values.find { it.type.id == targetType.id }
            ?: return@mapNotNull null
        val floatValue: Float? = when (targetType.inputType) {
            InputFieldType.FLOAT -> mvo.value.floatValue
            InputFieldType.INT   -> mvo.value.intValue?.toFloat()
            else                 -> null
        }
        floatValue?.let { it to ts }
    }.sortedBy { it.second }

    if (relevantValuesWithTime.isEmpty()) {
        return MeasurementStatistics(null, null, null, null, null, null, null, null)
    }

    val floatValuesOnly = relevantValuesWithTime.map { it.first }
    val firstEntry      = relevantValuesWithTime.first()
    val lastEntry       = relevantValuesWithTime.last()

    return MeasurementStatistics(
        minValue       = floatValuesOnly.minOrNull(),
        maxValue       = floatValuesOnly.maxOrNull(),
        averageValue   = floatValuesOnly.average().toFloat(),
        firstValue     = firstEntry.first,
        firstValueDate = Instant.ofEpochMilli(firstEntry.second)
            .atZone(ZoneId.systemDefault()).toLocalDate(),
        lastValue      = lastEntry.first,
        lastValueDate  = Instant.ofEpochMilli(lastEntry.second)
            .atZone(ZoneId.systemDefault()).toLocalDate(),
        difference     = lastEntry.first - firstEntry.first,
    )
}

@Composable
fun StatisticCard(
    sharedViewModel: SharedViewModel,
    measurementType: MeasurementType,
    statistics: MeasurementStatistics,
    screenContextForChart: String,
) {
    val unit = remember(measurementType.unit) { measurementType.unit }

    fun fmt(value: Float?, default: String = "-"): String =
        value?.let { LocaleUtils.formatValueForDisplay(it.toString(), unit) } ?: default

    fun fmtDiff(value: Float?, default: String = "-"): String =
        value?.let { LocaleUtils.formatValueForDisplay(it.toString(), unit, includeSign = true) } ?: default

    Card(
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        shape    = MaterialTheme.shapes.large,
        colors   = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.card),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            // Icon + name / latest value and its change
            Row(verticalAlignment = Alignment.CenterVertically) {
                MeasurementTypeIconBadge(measurementType)
                Spacer(modifier = Modifier.width(12.dp))
                Text(
                    text     = measurementType.getDisplayName(LocalContext.current),
                    style    = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                Column(horizontalAlignment = Alignment.End) {
                    Text(fmt(statistics.lastValue), style = MaterialTheme.typography.headlineSmall)
                    val difference = statistics.difference
                    if (difference != null) {
                        val (icon, description) = when {
                            difference > 0 -> Icons.Filled.ArrowUpward to R.string.statistics_content_desc_increase
                            difference < 0 -> Icons.Filled.ArrowDownward to R.string.statistics_content_desc_decrease
                            else           -> Icons.Filled.Remove to R.string.statistics_content_desc_no_change
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(icon, stringResource(description), Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text  = "${fmtDiff(difference)} (${fmt(statistics.firstValue)})",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Embedded chart — hits the screenFlow cache, no extra pipeline
            MeasurementChart(
                sharedViewModel         = sharedViewModel,
                screenContextName       = screenContextForChart,
                showFilterControls      = false,
                targetMeasurementTypeId = measurementType.id,
                showYAxis               = false,
                showFilterTitle         = false,
                modifier                = Modifier.fillMaxWidth().height(100.dp),
            )

            Spacer(modifier = Modifier.height(12.dp))

            StatTileRow(
                stats = listOf(
                    stringResource(R.string.statistics_label_min) to fmt(statistics.minValue),
                    stringResource(R.string.statistics_label_max) to fmt(statistics.maxValue),
                    stringResource(R.string.statistics_label_average) to fmt(statistics.averageValue),
                ),
                container = MaterialTheme.colorScheme.surfaceContainerHigh,
            )
        }
    }
}
