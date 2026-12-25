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
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <https://www.gnu.org/licenses/>.
 */
package com.health.openscale.ui.screen.table

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Circle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.automirrored.filled.CompareArrows
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.SupervisorAccount
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.CheckBox
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Surface
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.material3.Text
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.intl.Locale as ComposeLocale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.health.openscale.R
import com.health.openscale.core.data.AggregationLevel
import com.health.openscale.core.data.EvaluationState
import com.health.openscale.core.data.InputFieldType
import com.health.openscale.core.data.MeasurementTypeIcon
import com.health.openscale.core.data.MeasurementType
import com.health.openscale.ui.screen.components.ConnectedChoiceRow
import com.health.openscale.ui.screen.components.connectedRowShape
import com.health.openscale.ui.screen.dialog.highlightTags
import com.health.openscale.core.data.Trend
import com.health.openscale.core.data.UnitType
import com.health.openscale.core.facade.SettingsPreferenceKeys
import com.health.openscale.core.model.AggregatedMeasurement
import com.health.openscale.ui.navigation.Routes
import com.health.openscale.ui.screen.components.MeasurementTypeFilterRow
import com.health.openscale.ui.screen.components.provideFilterTopBarAction
import com.health.openscale.ui.screen.components.rememberAddMeasurementActionButton
import com.health.openscale.ui.screen.components.rememberBluetoothActionButton
import com.health.openscale.ui.screen.components.rememberResolvedAggregationLevel
import com.health.openscale.ui.screen.dialog.DeleteConfirmationDialog
import com.health.openscale.ui.screen.dialog.UserInputDialog
import com.health.openscale.ui.screen.settings.BluetoothViewModel
import com.health.openscale.ui.shared.SharedViewModel
import com.health.openscale.ui.shared.TopBarAction
import com.health.openscale.core.utils.LocaleUtils
import com.health.openscale.ui.screen.components.SHOW_TYPE_FILTER_ROW_SUFFIX
import com.health.openscale.ui.components.InheritedValueIcon
import com.health.openscale.ui.components.FullscreenImageViewer
import com.health.openscale.ui.screen.settings.ExportPhotosDialog
import com.health.openscale.ui.components.MeasurementImageThumbnail
import com.health.openscale.ui.theme.card
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import com.health.openscale.ui.screen.overview.ScrollToNewTopItem
import java.text.DateFormat
import java.io.File
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.Date
import java.util.Locale
import kotlin.math.floor

data class TableCellData(
    val typeId: Int,
    val displayValue: String,
    val diffDisplay: String? = null,
    val trend: Trend = Trend.NOT_APPLICABLE,
    val evalState: EvaluationState? = null,
    val flagged: Boolean = false,
    val flagMessage: String? = null,
    val unitType: UnitType? = null,
    val rawCount: Int = 1,
    val imageFile: File? = null,
    val imageType: MeasurementType? = null,
    val imageTypeName: String? = null,
    val hasTags: Boolean = false,
    /** Carried over from the previous measurement, so shown without trend. */
    val inherited: Boolean = false,
)

data class TableRowDataInternal(
    val measurementId: Int,
    val timestamp: Long,
    val formattedTimestamp: String,
    val item: AggregatedMeasurement,
    val isAggregated: Boolean = false,
    val periodStartMillis: Long? = null,
    val periodEndMillis: Long? = null,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TableScreen(
    navController: NavController,
    sharedViewModel: SharedViewModel,
    bluetoothViewModel: BluetoothViewModel,
    drillDownStartMillis: Long? = null,
    drillDownEndMillis: Long? = null,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope   = rememberCoroutineScope()

    val isDrillDown = drillDownStartMillis != null && drillDownEndMillis != null

    // ── Aggregation ───────────────────────────────────────────────────────────
    val activeAggregationLevel by rememberResolvedAggregationLevel(
        screenContextName = SettingsPreferenceKeys.TABLE_SCREEN_CONTEXT,
        sharedViewModel   = sharedViewModel,
    )
    val effectiveAggregationLevel = if (isDrillDown) AggregationLevel.NONE else activeAggregationLevel

    // ── Data ──────────────────────────────────────────────────────────────────
    val tableUiState by if (isDrillDown) {
        sharedViewModel.drillDownFlow(drillDownStartMillis, drillDownEndMillis)
            .collectAsStateWithLifecycle(initialValue = SharedViewModel.UiState.Loading)
    } else {
        sharedViewModel.screenFlow(SettingsPreferenceKeys.TABLE_SCREEN_CONTEXT)
            .collectAsStateWithLifecycle(initialValue = SharedViewModel.UiState.Loading)
    }

    val aggregatedItems: List<AggregatedMeasurement> = remember(tableUiState) {
        when (val s = tableUiState) {
            is SharedViewModel.UiState.Success -> s.data
            else -> emptyList()
        }
    }

    // ── Column filter ─────────────────────────────────────────────────────────
    val allAvailableTypesFromVM by sharedViewModel.measurementTypes.collectAsState()
    val userEvaluationContext   by sharedViewModel.userEvaluationContext.collectAsState()

    val selectedColumnIdsFromFilter = remember { mutableStateListOf<Int>() }
    LaunchedEffect(isDrillDown, allAvailableTypesFromVM) {
        if (isDrillDown && selectedColumnIdsFromFilter.isEmpty() && allAvailableTypesFromVM.isNotEmpty()) {
            val defaultIds = allAvailableTypesFromVM
                .filter {
                    it.isEnabled &&
                            it.key != MeasurementType.DATE &&
                            it.key != MeasurementType.TIME &&
                            it.key != MeasurementType.USER
                }
                .map { it.id }
            selectedColumnIdsFromFilter.addAll(defaultIds)
        }
    }

    val displayedTypes = remember(allAvailableTypesFromVM, selectedColumnIdsFromFilter.toList()) {
        allAvailableTypesFromVM.filter { it.id in selectedColumnIdsFromFilter }
    }

    // ── Selection ─────────────────────────────────────────────────────────────
    var isInSelectionMode by rememberSaveable { mutableStateOf(false) }
    var selectedKeys by remember { mutableStateOf<Set<String>>(emptySet()) }
    val showTypeFilterRow by sharedViewModel
        .observeSetting("${SettingsPreferenceKeys.TABLE_SCREEN_CONTEXT}${SHOW_TYPE_FILTER_ROW_SUFFIX}", true)
        .collectAsState(initial = true)

    fun toggleKey(key: String) {
        selectedKeys = if (key in selectedKeys) selectedKeys - key else selectedKeys + key
    }
    fun clearKeys() { selectedKeys = emptySet() }
    fun addAllKeys(keys: Collection<String>) { selectedKeys = keys.toSet() }

    var tableDataSnapshot by remember { mutableStateOf<List<TableRowDataInternal>>(emptyList()) }

    val aggItemByPeriodStart: Map<Long, AggregatedMeasurement> = remember(aggregatedItems) {
        aggregatedItems.associateBy { it.periodStartMillis }
    }
    val snapshotByPeriodStart: Map<Long, TableRowDataInternal> = remember(tableDataSnapshot) {
        tableDataSnapshot.mapNotNull { row ->
            val ps = row.periodStartMillis ?: return@mapNotNull null
            ps to row
        }.toMap()
    }

    /**
     * Translates UI selection keys to real flat measurement IDs.
     *
     * Raw mode:        key == measurementId  → parse directly.
     * Aggregated mode: key == periodStartMillis → expand via drillDownFlow.
     *
     * FIX: Use `.filter { it is Success }.first()` instead of `.firstOrNull { it is Success }`
     * because drillDownFlow is a StateFlow starting with Loading — firstOrNull would
     * immediately grab the Loading state and return null.
     */
    suspend fun resolveSelectedMeasurementIds(): List<Int> {
        if (effectiveAggregationLevel == AggregationLevel.NONE) {
            // Raw mode (also covers drill-down): keys are direct measurement IDs
            return selectedKeys.mapNotNull { it.toIntOrNull() }
        }
        // Aggregated mode: expand each selected period to its raw measurement IDs in parallel
        val snap = snapshotByPeriodStart
        return kotlinx.coroutines.coroutineScope {
            selectedKeys.map { key ->
                async {
                    val periodStart = key.toLongOrNull() ?: return@async emptyList<Int>()
                    val row = snap[periodStart] ?: return@async emptyList<Int>()
                    val periodEnd = row.periodEndMillis ?: return@async emptyList<Int>()
                    // FIX: filter+first instead of firstOrNull — StateFlow starts with Loading,
                    // so firstOrNull always grabs Loading (not Success) and returns null.
                    sharedViewModel.drillDownFlow(periodStart, periodEnd)
                        .filter { it is SharedViewModel.UiState.Success }
                        .first()
                        .let { (it as SharedViewModel.UiState.Success).data }
                        .map { it.enriched.measurementWithValues.measurement.id }
                }
            }.awaitAll().flatten().distinct()
        }
    }

    fun rowKey(row: TableRowDataInternal): String =
        if (row.isAggregated) row.periodStartMillis!!.toString()
        else row.measurementId.toString()

    val resolvedSelectionCount = remember(selectedKeys, tableDataSnapshot) {
        if (effectiveAggregationLevel == AggregationLevel.NONE)
            selectedKeys.size
        else
            selectedKeys.sumOf { key ->
                val periodStart = key.toLongOrNull() ?: return@sumOf 0
                aggItemByPeriodStart[periodStart]?.aggregatedFromCount ?: 1
            }
    }

    // ── Actions ───────────────────────────────────────────────────────────────
    val allUsersForDialog       by sharedViewModel.allUsers.collectAsState()
    val selectedUserIdState     by sharedViewModel.selectedUserId.collectAsState()
    var showDeleteConfirmDialog by rememberSaveable { mutableStateOf(false) }
    var showChangeUserDialog    by rememberSaveable { mutableStateOf(false) }

    var showExportPhotosDialog by rememberSaveable { mutableStateOf(false) }

    fun exportSelectionTo(uri: Uri?, includePhotos: Boolean) {
        val currentUserId = sharedViewModel.selectedUserId.value
        if (uri != null && currentUserId != null && currentUserId != 0) {
            scope.launch {
                val resolvedIds = resolveSelectedMeasurementIds()
                if (resolvedIds.isNotEmpty()) {
                    sharedViewModel.performCsvExport(
                        userId                 = currentUserId,
                        uri                    = uri,
                        contentResolver        = context.contentResolver,
                        filterByMeasurementIds = resolvedIds,
                        includePhotos          = includePhotos,
                    )
                    isInSelectionMode = false
                    clearKeys()
                }
            }
        }
    }

    val exportCsvLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/csv"),
        onResult = { uri: Uri? -> exportSelectionTo(uri, includePhotos = false) },
    )
    val exportZipLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip"),
        onResult = { uri: Uri? -> exportSelectionTo(uri, includePhotos = true) },
    )

    fun launchSelectionExport(includePhotos: Boolean) {
        val ts = SimpleDateFormat("yyyyMMdd", Locale.getDefault()).format(Date())
        if (includePhotos) exportZipLauncher.launch("${ts}_openscale_selected_export.zip")
        else exportCsvLauncher.launch("${ts}_openscale_selected_export.csv")
    }

    fun deleteSelectedItems() {
        // Resolve the selection on the composition scope (read-only; needs screen state), then hand
        // the deletion to the ViewModel, which owns the coroutine and reports via snackbar events.
        scope.launch {
            val measurements = resolveSelectedMeasurementIds()
                .mapNotNull { id -> sharedViewModel.getMeasurementById(id).first()?.measurement }
            if (measurements.isEmpty()) return@launch
            sharedViewModel.deleteMeasurements(measurements)
            isInSelectionMode = false
            clearKeys()
        }
    }

    fun exportSelectedItems() {
        val currentUserId = sharedViewModel.selectedUserId.value ?: return
        scope.launch {
            if (sharedViewModel.hasPhotos(currentUserId, resolveSelectedMeasurementIds())) {
                showExportPhotosDialog = true
            } else {
                launchSelectionExport(includePhotos = false)
            }
        }
    }

    fun changeUserOfSelectedItems(newUserId: Int) {
        // Snapshot the selection (with values) before any modification — after the user change Room
        // re-emits the current-user flow without these rows. The ViewModel owns the actual work.
        scope.launch {
            val snapshots = resolveSelectedMeasurementIds()
                .mapNotNull { id -> sharedViewModel.getMeasurementById(id).first() }
            if (snapshots.isEmpty()) return@launch
            sharedViewModel.changeUserForMeasurements(snapshots, newUserId)
            isInSelectionMode = false
            clearKeys()
        }
    }

    // ── Dialogs ───────────────────────────────────────────────────────────────
    if (showChangeUserDialog) {
        val usersForDialog = allUsersForDialog.filter {
            it.id != 0 && it.id != selectedUserIdState
        }
        if (usersForDialog.isNotEmpty()) {
            UserInputDialog(
                title               = stringResource(R.string.dialog_title_select_user_for_assignment),
                users               = usersForDialog,
                initialSelectedId   = usersForDialog.firstOrNull()?.id,
                measurementIcon     = MeasurementTypeIcon.IC_USER,
                iconBackgroundColor = MaterialTheme.colorScheme.primary,
                onDismiss           = { showChangeUserDialog = false },
                onConfirm           = { selectedNewUserId ->
                    if (selectedNewUserId != null) changeUserOfSelectedItems(selectedNewUserId)
                    showChangeUserDialog = false
                    // isInSelectionMode and clearKeys() are handled inside
                    // changeUserOfSelectedItems after the coroutine completes
                },
            )
        } else {
            LaunchedEffect(Unit) {
                showChangeUserDialog = false
                sharedViewModel.showSnackbar(messageResId = R.string.snackbar_no_other_users_to_change_to)
            }
        }
    }

    if (showExportPhotosDialog) {
        ExportPhotosDialog(
            onDismissRequest = { showExportPhotosDialog = false },
            onChoice = { includePhotos ->
                showExportPhotosDialog = false
                launchSelectionExport(includePhotos)
            },
        )
    }

    if (showDeleteConfirmDialog) {
        val resolvedCount = remember(selectedKeys, tableDataSnapshot) {
            if (effectiveAggregationLevel == AggregationLevel.NONE) selectedKeys.size
            else selectedKeys.sumOf { key ->
                val periodStart = key.toLongOrNull() ?: return@sumOf 0
                aggItemByPeriodStart[periodStart]?.aggregatedFromCount ?: 1
            }
        }
        DeleteConfirmationDialog(
            onDismissRequest = { showDeleteConfirmDialog = false },
            onConfirm        = {
                deleteSelectedItems()
                showDeleteConfirmDialog = false
            },
            title = stringResource(R.string.dialog_title_delete_selected_items),
            text  = stringResource(
                if (resolvedCount == 1) R.string.dialog_message_delete_selected_item
                else R.string.dialog_message_delete_selected_items,
                resolvedCount,
            ),
        )
    }

    // ── Formatters ────────────────────────────────────────────────────────────
    val dateFormatterDate      = remember { DateFormat.getDateInstance(DateFormat.MEDIUM, Locale.getDefault()) }
    val dateFormatterDayOfWeek = remember { SimpleDateFormat("EE", Locale.getDefault()) }
    val dateFormatterTime      = remember { DateFormat.getTimeInstance(DateFormat.SHORT, Locale.getDefault()) }

    val calendarWeekAbbrev = stringResource(R.string.calendar_week_abbrev)
    val weekFields         = remember { LocaleUtils.systemWeekFields() }

    // Period labels come from AggregationLevel.periodLabel so the week number shown here is the
    // one the row's period bounds were built from — see issue #1454.
    val aggregationLabelFormatter: (Long, AggregationLevel) -> String =
        remember(calendarWeekAbbrev, weekFields) {
            { timestamp, level ->
                if (level == AggregationLevel.NONE) "" else level.periodLabel(
                    timestamp          = timestamp,
                    calendarWeekAbbrev = calendarWeekAbbrev,
                    weekFields         = weekFields,
                    short              = true,
                )
            }
        }

    // ── Table data ────────────────────────────────────────────────────────────
    // Cells are built per visible row only; nothing outside the row reads them.
    fun cellsFor(aggItem: AggregatedMeasurement): Map<Int, TableCellData?> {
        val enrichedItem   = aggItem.enriched
        val isAggregated   = effectiveAggregationLevel != AggregationLevel.NONE
        val periodRawCount = aggItem.aggregatedFromCount
        val weightKg       = sharedViewModel.weightKgOf(enrichedItem.measurementWithValues)

        val valuesByTypeId = enrichedItem.valuesWithTrend.associateBy { it.currentValue.type.id }

        val cellValues: Map<Int, TableCellData?> = displayedTypes.associate { colType ->
            val typeId         = colType.id
            val valueWithTrend = valuesByTypeId[typeId]

            if (colType.inputType == InputFieldType.SOURCE) {
                val label = if (isAggregated) null
                    else sharedViewModel.sourceLabel(enrichedItem.measurementWithValues.measurement.source)
                typeId to TableCellData(typeId = typeId, displayValue = label ?: "-", unitType = colType.unit)
            } else if (valueWithTrend != null) {
                val originalMeasurementValue = valueWithTrend.currentValue.value
                val actualType               = valueWithTrend.currentValue.type

                val displayValueStr: String = when (actualType.inputType) {
                    InputFieldType.FLOAT -> originalMeasurementValue.floatValue
                        ?.let { LocaleUtils.formatValueForDisplay(it.toString(), actualType.unit) } ?: "-"
                    InputFieldType.INT   -> originalMeasurementValue.intValue
                        ?.let { LocaleUtils.formatValueForDisplay(it.toString(), actualType.unit) } ?: "-"
                    InputFieldType.TEXT  -> originalMeasurementValue.textValue ?: "-"
                    InputFieldType.IMAGE -> "-"
                    else                 -> originalMeasurementValue.textValue
                        ?: originalMeasurementValue.floatValue?.toString()
                        ?: originalMeasurementValue.intValue?.toString()
                        ?: "-"
                }

                val numeric: Float? = when (actualType.inputType) {
                    InputFieldType.FLOAT -> originalMeasurementValue.floatValue
                    InputFieldType.INT   -> originalMeasurementValue.intValue?.toFloat()
                    else                 -> null
                }

                val evalResult = userEvaluationContext?.let { ctx ->
                    if (numeric != null)
                        sharedViewModel.evaluateMeasurement(
                            type                  = actualType,
                            value                 = numeric,
                            userEvaluationContext = ctx,
                            measurement           = enrichedItem.measurementWithValues,
                            weightKg              = weightKg,
                        )
                    else null
                }

                val noAgeBand = evalResult?.state == EvaluationState.UNDEFINED
                val plausible = if (numeric == null || isAggregated) null
                    else sharedViewModel.plausibleRangeFor(actualType, enrichedItem.measurementWithValues.measurement.source, weightKg)
                val outOfPlausibleRange = numeric != null && plausible != null && numeric !in plausible
                val flagMessage = when {
                    outOfPlausibleRange -> context.getString(R.string.eval_out_of_plausible_range, plausible!!.format(actualType.unit))
                    noAgeBand -> context.getString(R.string.eval_no_age_band)
                    else -> null
                }

                val diffDisplayStr = valueWithTrend.difference?.let { diff ->
                    LocaleUtils.formatValueForDisplay(
                        value       = diff.toString(),
                        unit        = actualType.unit,
                        includeSign = (valueWithTrend.trend != Trend.NONE),
                    )
                }

                val inherited = !isAggregated && originalMeasurementValue.inherited
                typeId to TableCellData(
                    typeId       = typeId,
                    displayValue = displayValueStr,
                    hasTags = actualType.key == MeasurementType.COMMENT,
                    diffDisplay  = diffDisplayStr.takeUnless { inherited },
                    trend        = if (inherited) Trend.NOT_APPLICABLE else valueWithTrend.trend,
                    evalState    = evalResult?.state,
                    flagged      = noAgeBand || outOfPlausibleRange,
                    flagMessage  = flagMessage,
                    unitType     = actualType.unit,
                    rawCount     = periodRawCount,
                    imageFile    = if (actualType.inputType == InputFieldType.IMAGE)
                        sharedViewModel.imageFile(originalMeasurementValue.textValue) else null,
                    imageType    = actualType,
                    imageTypeName = actualType.getDisplayName(context).takeIf {
                        actualType.inputType == InputFieldType.IMAGE && originalMeasurementValue.textValue != null
                    },
                    inherited    = inherited,
                )
            } else {
                typeId to TableCellData(
                    typeId       = typeId,
                    displayValue = "-",
                    diffDisplay  = null,
                    trend        = Trend.NOT_APPLICABLE,
                    evalState    = null,
                    flagged      = false,
                    unitType     = colType.unit,
                    rawCount     = 1,
                )
            }
        }
        return cellValues
    }

    val tableData: List<TableRowDataInternal> = remember(
        aggregatedItems,
        displayedTypes,
        userEvaluationContext,
        effectiveAggregationLevel,
    ) {
        if (aggregatedItems.isEmpty() || displayedTypes.isEmpty()) {
            emptyList<TableRowDataInternal>().also { tableDataSnapshot = it }
        } else {
            aggregatedItems.map { aggItem ->
                val enrichedItem = aggItem.enriched
                val ts           = enrichedItem.measurementWithValues.measurement.timestamp
                val date         = Date(ts)
                val isAggregated = effectiveAggregationLevel != AggregationLevel.NONE

                val periodStart    = aggItem.periodStartMillis
                val periodEnd      = aggItem.periodEndMillis
                val periodRawCount = aggItem.aggregatedFromCount

                val formattedTs = if (isAggregated) {
                    "${aggregationLabelFormatter(ts, effectiveAggregationLevel)} ($periodRawCount)"
                } else {
                    "${dateFormatterDate.format(date)} (${dateFormatterDayOfWeek.format(date)})\n${dateFormatterTime.format(date)}"
                }

                TableRowDataInternal(
                    measurementId      = enrichedItem.measurementWithValues.measurement.id,
                    timestamp          = ts,
                    formattedTimestamp = formattedTs,
                    item               = aggItem,
                    isAggregated       = isAggregated,
                    periodStartMillis  = periodStart,
                    periodEndMillis    = periodEnd,
                )
            }.also { tableDataSnapshot = it }
        }
    }

    // ── Scroll + highlight ────────────────────────────────────────────────────
    var highlightedItemId     by remember { mutableStateOf<Int?>(null) }
    val lazyListState         = rememberLazyListState()

    val lastDrillDownPeriodStart by sharedViewModel.lastDrillDownPeriodStart.collectAsState()

    LaunchedEffect(lastDrillDownPeriodStart) {
        val target = lastDrillDownPeriodStart ?: return@LaunchedEffect

        snapshotFlow { tableData }
            .filter { it.isNotEmpty() }
            .first()

        val idx = tableData.indexOfFirst { it.periodStartMillis == target }
        if (idx >= 0) {
            lazyListState.scrollToItem(idx)
            sharedViewModel.setLastDrillDownPeriodStart(null)
            return@LaunchedEffect
        }

        val latestId = tableData.firstOrNull()?.measurementId ?: return@LaunchedEffect
        kotlinx.coroutines.delay(500.milliseconds)
        if (latestId == tableData.firstOrNull()?.measurementId) {
            highlightedItemId = latestId
            lazyListState.animateScrollToItem(0)
            kotlinx.coroutines.delay(1.5.seconds)
            highlightedItemId = null
        }
    }

    val rowIds = remember(tableData) { tableData.map { it.measurementId } }
    lazyListState.ScrollToNewTopItem(rowIds) { newId ->
        highlightedItemId = newId
        try {
            kotlinx.coroutines.delay(1.5.seconds)
        } finally {
            if (highlightedItemId == newId) highlightedItemId = null
        }
    }

    // ── Top bar ───────────────────────────────────────────────────────────────
    val tableScreenTitle = if (isDrillDown) {
        val spanDays  = ChronoUnit.DAYS.between(
            Instant.ofEpochMilli(drillDownStartMillis).atZone(ZoneId.systemDefault()).toLocalDate(),
            Instant.ofEpochMilli(drillDownEndMillis).atZone(ZoneId.systemDefault()).toLocalDate(),
        )
        val midMillis = drillDownStartMillis + (drillDownEndMillis - drillDownStartMillis) / 2L
        // Read the locale observably so the title recomposes on locale changes.
        val locale    = ComposeLocale.current.platformLocale
        val count     = aggregatedItems.size
        // The drill-down range may come from any screen's aggregation, so the level is derived
        // from the range itself rather than from this screen's setting. Labelling then goes
        // through periodLabel like everywhere else.
        val level = when {
            spanDays <= 1  -> AggregationLevel.DAY
            spanDays <= 8  -> AggregationLevel.WEEK
            spanDays <= 32 -> AggregationLevel.MONTH
            else           -> AggregationLevel.YEAR
        }
        val label = level.periodLabel(
            timestamp          = midMillis,
            calendarWeekAbbrev = calendarWeekAbbrev,
            locale             = locale,
            weekFields         = weekFields,
        )
        "$label ($count)"
    } else {
        stringResource(R.string.route_title_history)
    }

    val addMeasurementAction = rememberAddMeasurementActionButton(sharedViewModel, navController)
    val bluetoothAction      = rememberBluetoothActionButton(bluetoothViewModel, sharedViewModel, navController)
    val filterAction         = if (!isDrillDown) provideFilterTopBarAction(
        sharedViewModel   = sharedViewModel,
        screenContextName = SettingsPreferenceKeys.TABLE_SCREEN_CONTEXT,
    ) else null

    LaunchedEffect(tableScreenTitle, isInSelectionMode, aggregatedItems.isEmpty()) {
        sharedViewModel.setContextualSelectionMode(isInSelectionMode)
        sharedViewModel.setTopBarTitle(tableScreenTitle)
        val actions = mutableListOf<TopBarAction>()
        if (!isInSelectionMode) {
            if (!isDrillDown) {
                actions.add(bluetoothAction)
                actions.add(addMeasurementAction)
            }
            if (aggregatedItems.isNotEmpty()) {
                actions.add(TopBarAction(
                    icon                    = Icons.Outlined.CheckBox,
                    contentDescriptionResId = R.string.desc_enter_selection_mode,
                    onClick                 = { isInSelectionMode = true },
                ))
            }
            filterAction?.let { actions.add(it) }
        }
        sharedViewModel.setTopBarActions(actions)
    }

    fun compareSelectedItems() {
        val rowsToCompare = tableDataSnapshot
            .filter { rowKey(it) in selectedKeys }
            .sortedBy { it.timestamp }
        if (rowsToCompare.size != 2) {
            sharedViewModel.showSnackbar(messageResId = R.string.comparison_select_two)
            return
        }
        // An aggregated row stands for its whole period, a raw one for itself;
        // the comparison re-runs the same pipeline over the window they span.
        val (first, last) = rowsToCompare
        val windowStart = first.periodStartMillis?.takeIf { first.isAggregated } ?: first.timestamp
        val windowEnd = last.periodEndMillis?.takeIf { last.isAggregated } ?: last.timestamp
        isInSelectionMode = false
        clearKeys()
        navController.navigate(Routes.measurementComparison(windowStart, windowEnd, effectiveAggregationLevel))
    }

    if (isInSelectionMode) {
        BackHandler(enabled = true) {
            isInSelectionMode = false
            clearKeys()
        }
    }

    // ── Layout ────────────────────────────────────────────────────────────────
    val horizontalScrollState = rememberScrollState()
    val dateColMin   = 100.dp
    val dateColMax   = 180.dp
    val colWidth     = 110.dp
    val commentWidth = 250.dp

    // Columns keep their minimum width and scroll when they don't fit; with room to spare they
    // stretch proportionally to fill the width, whichever columns are shown.
    val density = LocalDensity.current
    var tableWidth by remember { mutableStateOf(0.dp) }
    // One date column width for header and all rows (the widest date seen), so columns line up.
    var dateColWidth by remember { mutableStateOf(dateColMin) }
    val dateColModifier = Modifier
        .widthIn(min = dateColWidth, max = dateColMax)
        .onSizeChanged { size ->
            val width = with(density) { size.width.toDp() }
            if (width > dateColWidth) dateColWidth = width
        }
    val tableViewportWidth = tableWidth - dateColWidth - (if (isInSelectionMode) 60.dp else 0.dp)
    val columnScale = remember(displayedTypes, tableViewportWidth) {
        val minTotal = displayedTypes.sumOf {
            (if (it.key == MeasurementType.COMMENT) commentWidth else colWidth).value.toDouble()
        }.toFloat()
        if (minTotal > 0f) (tableViewportWidth.value / minTotal).coerceAtLeast(1f) else 1f
    }
    fun columnWidth(type: MeasurementType): Dp =
        floor((if (type.key == MeasurementType.COMMENT) commentWidth else colWidth).value * columnScale).dp

    val noColumnsOrMeasurementsMessage = stringResource(R.string.table_message_no_columns_or_measurements)
    val noMeasurementsMessage          = stringResource(R.string.no_data_available)
    val noColumnsSelectedMessage       = stringResource(R.string.table_message_no_columns_selected)
    val noDataForSelectionMessage      = stringResource(R.string.table_message_no_data_for_selection)
    val dateColumnHeader               = stringResource(R.string.table_header_date)

    Box(Modifier.fillMaxSize()) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp)
            .onSizeChanged { tableWidth = with(density) { it.width.toDp() } }
    ) {
        if (!isDrillDown) {
            ConnectedChoiceRow(
                options = AggregationLevel.entries.map { level ->
                    level to stringResource(
                        when (level) {
                            AggregationLevel.NONE  -> R.string.history_level_entries
                            AggregationLevel.DAY   -> R.string.history_level_days
                            AggregationLevel.WEEK  -> R.string.history_level_weeks
                            AggregationLevel.MONTH -> R.string.history_level_months
                            AggregationLevel.YEAR  -> R.string.history_level_years
                        }
                    )
                },
                selected = activeAggregationLevel,
                onSelect = { level ->
                    // The keys of a selection only mean something in the level they were made in.
                    isInSelectionMode = false
                    clearKeys()
                    scope.launch {
                        sharedViewModel.saveAggregationLevel(SettingsPreferenceKeys.TABLE_SCREEN_CONTEXT, level)
                    }
                },
            )
        }
        AnimatedVisibility(visible = !isDrillDown && showTypeFilterRow) {
            MeasurementTypeFilterRow(
                allMeasurementTypesProvider = { allAvailableTypesFromVM },
                selectedTypeIdsFlowProvider = { sharedViewModel.selectedTableTypeIds },
                onPersistSelectedTypeIds    = { idsToSave ->
                    scope.launch { sharedViewModel.saveSelectedTableTypeIds(idsToSave) }
                },
                filterLogic = { allTypes ->
                    allTypes.filter {
                        it.isEnabled &&
                                it.key != MeasurementType.DATE &&
                                it.key != MeasurementType.TIME &&
                                it.key != MeasurementType.USER
                    }
                },
                defaultSelectionLogic = { availableFilteredTypes ->
                    // Matched on the predefined Key constants, not on MeasurementType.id: the row id of a
                    // MeasurementType is auto-generated on insert and does not match the enum id.
                    val defaultKeys = setOf(
                        MeasurementType.WEIGHT,
                        MeasurementType.BMI,
                        MeasurementType.BODY_FAT,
                        MeasurementType.WATER,
                        MeasurementType.MUSCLE,
                        MeasurementType.COMMENT,
                    )
                    availableFilteredTypes
                        .filter { it.key in defaultKeys && it.isEnabled }
                        .map { it.id }
                },
                onSelectionChanged = { newSelectedIds ->
                    selectedColumnIdsFromFilter.clear()
                    selectedColumnIdsFromFilter.addAll(newSelectedIds)
                },
                allowEmptySelection = false,
            )
        }
        when {
            tableUiState is SharedViewModel.UiState.Loading -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    androidx.compose.material3.CircularProgressIndicator()
                }
            }
            aggregatedItems.isEmpty() && displayedTypes.isEmpty() ->
                Box(Modifier.fillMaxSize().padding(16.dp), Alignment.Center) {
                    Text(noColumnsOrMeasurementsMessage)
                }
            aggregatedItems.isEmpty() ->
                Box(Modifier.fillMaxSize().padding(16.dp), Alignment.Center) {
                    Text(noMeasurementsMessage)
                }
            displayedTypes.isEmpty() ->
                Box(Modifier.fillMaxSize().padding(16.dp), Alignment.Center) {
                    Text(noColumnsSelectedMessage)
                }
            tableData.isEmpty() ->
                Box(Modifier.fillMaxSize().padding(16.dp), Alignment.Center) {
                    Text(noDataForSelectionMessage)
                }
            else -> {
                // Header row
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp, bottomStart = 6.dp, bottomEnd = 6.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        .padding(vertical = 8.dp)
                        .height(IntrinsicSize.Min),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (isInSelectionMode) {
                        val allSelected  = tableData.isNotEmpty() && selectedKeys.size == tableData.size
                        val noneSelected = selectedKeys.isEmpty()
                        val checkboxState = when {
                            allSelected  -> ToggleableState.On
                            noneSelected -> ToggleableState.Off
                            else         -> ToggleableState.Indeterminate
                        }
                        Box(
                            Modifier.fillMaxHeight().padding(horizontal = 6.dp),
                            Alignment.CenterStart,
                        ) {
                            TriStateCheckbox(state = checkboxState, onClick = {
                                when (checkboxState) {
                                    ToggleableState.On -> clearKeys()
                                    else -> {
                                        clearKeys()
                                        addAllKeys(tableData.map { rowKey(it) })
                                    }
                                }
                            })
                        }
                    }
                    TableHeaderCellInternal(
                        text      = dateColumnHeader,
                        modifier  = dateColModifier
                            .padding(horizontal = 8.dp)
                            .fillMaxHeight(),
                        alignment = TextAlign.Start,
                    )
                    Row(Modifier.weight(1f).horizontalScroll(horizontalScrollState)) {
                        displayedTypes.forEach { type ->
                            val width = columnWidth(type)
                            TableHeaderCellInternal(
                                text      = type.getDisplayName(LocalContext.current),
                                // Lines up with the cell values: end-aligned before the evaluation symbol.
                                modifier  = Modifier
                                    .width(width)
                                    .padding(start = 8.dp, end = 8.dp + 18.dp)
                                    .fillMaxHeight(),
                                alignment = TextAlign.End,
                            )
                        }
                    }
                }
                LazyColumn(
                    modifier            = Modifier.fillMaxSize().padding(top = 3.dp),
                    state               = lazyListState,
                    // Room to scroll the last rows out from under the selection bar.
                    contentPadding      = PaddingValues(bottom = if (isInSelectionMode) 96.dp else 12.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    itemsIndexed(tableData, key = { _, row -> "${row.measurementId}_${row.timestamp}" }) { index, rowData ->
                        val key         = rowKey(rowData)
                        val isSelected  = selectedKeys.contains(key)
                        val cells       = remember(rowData, displayedTypes, userEvaluationContext) { cellsFor(rowData.item) }
                        val isHighlighted = !rowData.isAggregated && rowData.measurementId == highlightedItemId

                        Row(
                            Modifier
                                .fillMaxWidth()
                                // The header is the first row of the group.
                                .clip(connectedRowShape(index + 1, tableData.size + 1))
                                .background(
                                    if ((isSelected && isInSelectionMode) || isHighlighted)
                                        MaterialTheme.colorScheme.secondaryContainer
                                    else MaterialTheme.colorScheme.card
                                )
                                .clickable {
                                    if (isInSelectionMode) {
                                        toggleKey(key)
                                    } else if (rowData.isAggregated) {
                                        sharedViewModel.setLastDrillDownPeriodStart(rowData.periodStartMillis)
                                        navController.navigate(
                                            Routes.tableDrillDown(rowData.periodStartMillis!!, rowData.periodEndMillis!!)
                                        )
                                    } else {
                                        navController.navigate(
                                            Routes.measurementDetail(
                                                rowData.measurementId,
                                                sharedViewModel.selectedUserId.value,
                                            )
                                        )
                                    }
                                }
                                .height(IntrinsicSize.Min),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (isInSelectionMode) {
                                Box(
                                    Modifier.fillMaxHeight().padding(horizontal = 6.dp),
                                    Alignment.CenterStart,
                                ) {
                                    Checkbox(
                                        checked         = isSelected,
                                        onCheckedChange = { toggleKey(key) },
                                    )
                                }
                            }
                            TableDataCellInternal(
                                cellData     = null,
                                fixedText    = rowData.formattedTimestamp,
                                modifier     = dateColModifier.fillMaxHeight(),
                                alignment    = TextAlign.Start,
                                isDateCell   = true,
                                isAggregated = rowData.isAggregated,
                            )
                            Row(
                                Modifier
                                    .weight(1f)
                                    .horizontalScroll(horizontalScrollState)
                                    .fillMaxHeight(),
                            ) {
                                displayedTypes.forEach { colType ->
                                    val cellData = cells[colType.id]
                                    val width    = columnWidth(colType)
                                    TableDataCellInternal(
                                        cellData     = cellData,
                                        modifier     = Modifier.width(width).fillMaxHeight(),
                                        alignment    = if (colType.key == MeasurementType.COMMENT)
                                            TextAlign.Start else TextAlign.End,
                                        isAggregated = rowData.isAggregated,
                                        emphasized   = colType == displayedTypes.first(),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (isInSelectionMode) {
        SelectionBar(
            count        = resolvedSelectionCount,
            onClose      = { isInSelectionMode = false; clearKeys() },
            onExport     = { exportSelectedItems() },
            onChangeUser = {
                val selectable = allUsersForDialog.filter {
                    it.id != 0 && it.id != sharedViewModel.selectedUser.value?.id
                }
                if (selectable.isNotEmpty()) showChangeUserDialog = true
                else sharedViewModel.showSnackbar(messageResId = R.string.snackbar_no_other_users_to_change_to)
            },
            onDelete     = { if (selectedKeys.isNotEmpty()) showDeleteConfirmDialog = true },
            onCompare    = { compareSelectedItems() },
            modifier     = Modifier.align(Alignment.BottomCenter).padding(12.dp),
        )
    }
    }
}

/** Floating actions for the selected rows. */
@Composable
private fun SelectionBar(
    count: Int,
    onClose: () -> Unit,
    onExport: () -> Unit,
    onChangeUser: () -> Unit,
    onDelete: () -> Unit,
    onCompare: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Surface(
            shape           = CircleShape,
            color           = MaterialTheme.colorScheme.inverseSurface,
            contentColor    = MaterialTheme.colorScheme.inverseOnSurface,
            shadowElevation = 6.dp,
        ) {
            Row(Modifier.height(64.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) {
                    Icon(Icons.Filled.Close, stringResource(R.string.desc_cancel_selection_mode))
                }
                val countDescription = stringResource(R.string.items_selected_count, count)
                Text(
                    text     = count.toString(),
                    style    = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(horizontal = 4.dp).semantics { contentDescription = countDescription },
                )
                IconButton(onClick = onExport) {
                    Icon(Icons.Filled.FileDownload, stringResource(R.string.desc_export_selected))
                }
                IconButton(onClick = onChangeUser) {
                    Icon(Icons.Filled.SupervisorAccount, stringResource(R.string.desc_change_user))
                }
                IconButton(onClick = onDelete) {
                    Icon(Icons.Filled.Delete, stringResource(R.string.desc_delete_selected))
                }
            }
        }
        // Always offered, never hidden: an action that appears only on the second tick is one
        // nobody discovers. Picked the wrong number of rows, it says so instead.
        ExtendedFloatingActionButton(
            onClick        = onCompare,
            modifier       = Modifier.height(64.dp),
            shape          = CircleShape,
            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
        ) {
            Icon(Icons.AutoMirrored.Filled.CompareArrows, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.history_compare))
        }
    }
}

// ---------------------------------------------------------------------------
// Table cell composables
// ---------------------------------------------------------------------------

@Composable
fun TableHeaderCellInternal(
    text: String,
    modifier: Modifier = Modifier,
    alignment: TextAlign = TextAlign.Center,
) {
    Text(
        text       = text,
        style      = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold,
        textAlign  = alignment,
        maxLines   = 2,
        overflow   = TextOverflow.Ellipsis,
        modifier   = modifier.padding(vertical = 4.dp).fillMaxHeight(),
    )
}

@Composable
fun TableDataCellInternal(
    cellData: TableCellData?,
    modifier: Modifier = Modifier,
    alignment: TextAlign = TextAlign.Start,
    fixedText: String? = null,
    isDateCell: Boolean = false,
    isAggregated: Boolean = false,
    emphasized: Boolean = false,
) {
    val symbolColWidth = 18.dp

    Box(
        modifier         = modifier.padding(horizontal = 8.dp, vertical = 6.dp),
        contentAlignment = if (isDateCell) Alignment.CenterStart else Alignment.TopEnd,
    ) {
        if (isDateCell && fixedText != null) {
            Row(
                verticalAlignment     = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Start,
            ) {
                if (isAggregated) {
                    Icon(
                        imageVector        = Icons.Default.ChevronRight,
                        contentDescription = null,
                        modifier           = Modifier.size(16.dp),
                        tint               = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(Modifier.width(2.dp))
                }
                Text(
                    text       = fixedText,
                    style      = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (isAggregated) FontWeight.SemiBold else FontWeight.Normal,
                    textAlign  = alignment,
                    maxLines   = 2,
                    overflow   = TextOverflow.Ellipsis,
                )
            }
        } else if (cellData != null) {
            Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
                Row(
                    modifier              = Modifier.fillMaxWidth(),
                    verticalAlignment     = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.End,
                ) {
                    if (isAggregated && cellData.rawCount > 1) {
                        Text(
                            text       = "⌀",
                            style      = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.SemiBold,
                            modifier   = Modifier.padding(end = 2.dp),
                        )
                    }
                    if (cellData.imageTypeName != null) {
                        var showImageViewer by remember { mutableStateOf(false) }
                        MeasurementImageThumbnail(
                            file               = cellData.imageFile,
                            contentDescription = stringResource(R.string.content_desc_photo, cellData.imageTypeName),
                            modifier           = Modifier.size(36.dp),
                            onClick            = { showImageViewer = true },
                        )
                        if (showImageViewer) {
                            FullscreenImageViewer(
                                file      = cellData.imageFile,
                                title     = cellData.imageTypeName,
                                type      = cellData.imageType,
                                onDismiss = { showImageViewer = false },
                            )
                        }
                    } else {
                        if (cellData.inherited) {
                            InheritedValueIcon()
                            Spacer(Modifier.width(2.dp))
                        }
                        Text(
                            text       = if (cellData.hasTags) highlightTags(cellData.displayValue) else AnnotatedString(cellData.displayValue),
                            style      = MaterialTheme.typography.bodyLarge,
                            fontWeight = when {
                                emphasized   -> FontWeight.Bold
                                isAggregated -> FontWeight.SemiBold
                                else         -> FontWeight.Normal
                            },
                            color      = if (cellData.inherited) MaterialTheme.colorScheme.onSurfaceVariant else Color.Unspecified,
                            textAlign  = alignment,
                            maxLines   = 2,
                            overflow   = TextOverflow.Ellipsis,
                        )
                    }
                    if (cellData.flagged) {
                        Box(Modifier.width(symbolColWidth), Alignment.Center) {
                            FlagIcon(cellData.flagMessage)
                        }
                    } else if (cellData.evalState != null) {
                        val evalIcon = when {
                            cellData.flagged                            -> Icons.Filled.Warning
                            cellData.evalState == EvaluationState.HIGH  -> Icons.Filled.Circle
                            cellData.evalState == EvaluationState.LOW   -> Icons.Filled.Circle
                            else                                        -> Icons.Filled.Circle
                        }

                        val iconSize = when {
                            cellData.flagged                            -> 14.dp
                            cellData.evalState == EvaluationState.HIGH  -> 10.dp
                            cellData.evalState == EvaluationState.LOW   -> 10.dp
                            else                                        -> 10.dp
                        }

                        val color = if (cellData.flagged) MaterialTheme.colorScheme.error
                        else cellData.evalState.toColor()
                        Box(Modifier.width(symbolColWidth), Alignment.Center) {
                            Icon(
                                imageVector        = evalIcon,
                                contentDescription = null,
                                tint               = color,
                                modifier           = Modifier.size(iconSize),
                            )
                        }
                    } else {
                        Spacer(Modifier.width(symbolColWidth))
                    }
                }
                if (!cellData.diffDisplay.isNullOrEmpty() && cellData.trend != Trend.NOT_APPLICABLE) {
                    Spacer(Modifier.height(1.dp))
                    Row(
                        modifier              = Modifier.fillMaxWidth(),
                        verticalAlignment     = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.End,
                    ) {
                        Row(
                            modifier              = Modifier.weight(1f),
                            verticalAlignment     = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.End,
                        ) {
                            val trendIcon = when (cellData.trend) {
                                Trend.UP   -> Icons.Filled.ArrowUpward
                                Trend.DOWN -> Icons.Filled.ArrowDownward
                                else       -> null
                            }
                            val diffColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
                            if (trendIcon != null) {
                                Icon(
                                    imageVector        = trendIcon,
                                    contentDescription = null,
                                    tint               = diffColor,
                                    modifier           = Modifier.size(12.dp),
                                )
                                Spacer(Modifier.width(2.dp))
                            }
                            Text(
                                text      = cellData.diffDisplay,
                                style     = MaterialTheme.typography.bodySmall,
                                color     = diffColor,
                                textAlign = TextAlign.End,
                            )
                        }
                        Spacer(Modifier.width(symbolColWidth))
                    }
                }
            }
        } else {
            Text(text = "-", style = MaterialTheme.typography.bodyLarge, textAlign = alignment)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FlagIcon(message: String?) {
    val icon = @Composable {
        Icon(
            imageVector        = Icons.Filled.Warning,
            contentDescription = message,
            tint               = MaterialTheme.colorScheme.error,
            modifier           = Modifier.size(14.dp),
        )
    }
    if (message == null) return icon()
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
        tooltip = { PlainTooltip { Text(message, style = MaterialTheme.typography.labelSmall) } },
        state = rememberTooltipState(),
    ) { icon() }
}
