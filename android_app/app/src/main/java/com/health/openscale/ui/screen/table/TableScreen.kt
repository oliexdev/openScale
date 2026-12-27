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

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CompareArrows
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.material.icons.outlined.PersonOutline
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.health.openscale.R
import com.health.openscale.core.data.AggregationLevel
import com.health.openscale.core.data.InputFieldType
import com.health.openscale.core.data.MeasurementType
import com.health.openscale.core.data.TimeRangeFilter
import com.health.openscale.core.data.UnitType
import com.health.openscale.core.facade.SettingsPreferenceKeys.TABLE_SCREEN_CONTEXT
import com.health.openscale.core.model.AggregatedMeasurement
import com.health.openscale.core.model.MeasurementValueWithType
import com.health.openscale.core.model.UserEvaluationContext
import com.health.openscale.core.model.ValueWithDifference
import com.health.openscale.core.utils.LocaleUtils
import com.health.openscale.ui.components.FullscreenImageViewer
import com.health.openscale.ui.components.InheritedValueIcon
import com.health.openscale.ui.components.MeasurementImageThumbnail
import com.health.openscale.ui.navigation.Routes
import com.health.openscale.ui.screen.components.AppPage
import com.health.openscale.ui.screen.components.DisplayOption
import com.health.openscale.ui.screen.components.DisplayOptionsAction
import com.health.openscale.ui.screen.components.EmptyMessage
import com.health.openscale.ui.screen.components.ExportSheet
import com.health.openscale.ui.screen.components.HeaderAction
import com.health.openscale.ui.screen.components.HeaderSubtitle
import com.health.openscale.ui.screen.components.MainActions
import com.health.openscale.ui.screen.components.OptionSheet
import com.health.openscale.ui.screen.components.PagePadding
import com.health.openscale.ui.screen.components.TonalButton
import com.health.openscale.ui.screen.components.TypeIcon
import com.health.openscale.ui.screen.components.UserAvatar
import com.health.openscale.ui.screen.components.ValueMark
import com.health.openscale.ui.screen.components.WindowLayout
import com.health.openscale.ui.screen.components.displayText
import com.health.openscale.ui.screen.components.highlightTags
import com.health.openscale.ui.screen.components.rangeTitle
import com.health.openscale.ui.screen.components.rememberPageData
import com.health.openscale.ui.screen.components.windowLayout
import com.health.openscale.ui.screen.dialog.DeleteConfirmationDialog
import com.health.openscale.ui.screen.measurement.MeasurementScreen
import com.health.openscale.ui.screen.scale.BluetoothViewModel
import com.health.openscale.ui.shared.SharedViewModel
import com.health.openscale.ui.shared.SharedViewModel.PageFilter
import com.health.openscale.ui.shared.SharedViewModel.UiState
import java.time.LocalDate
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val MinDateColumnWidth = 128.dp
private val MaxWeekColumnWidth = 160.dp
private val ValueColumnWidth = 88.dp
private val StoneColumnWidth = 108.dp
private val TextColumnWidth = 160.dp
private val EndPadding = 12.dp
private val PaneWidth = 400.dp

/** Columns of the table until the user picks their own. */
private val defaultColumns = setOf(
    MeasurementType.WEIGHT,
    MeasurementType.BMI,
    MeasurementType.BODY_FAT,
    MeasurementType.WATER,
    MeasurementType.MUSCLE,
    MeasurementType.COMMENT,
)

/** Date, time and user already have their place outside of the columns. */
private val typesWithoutColumn = setOf(MeasurementType.DATE, MeasurementType.TIME, MeasurementType.USER)

/** Identifies a row across reloads; averages have no id of their own. */
private val AggregatedMeasurement.rowKey: String get() = "${measurement.id}-$periodKey"

/**
 * All measurements as a table.
 *
 * @param startMillis together with [endMillis] a fixed period: the readings behind an average the
 *   user tapped. Without them the page follows its saved time range.
 */
@Composable
fun TableScreen(
    navController: NavController,
    sharedViewModel: SharedViewModel,
    bluetoothViewModel: BluetoothViewModel,
    startMillis: Long? = null,
    endMillis: Long? = null,
    onBack: (() -> Unit)? = null,
) {
    val isFixedPeriod = startMillis != null && endMillis != null
    val (filter, state) = rememberPageData(TABLE_SCREEN_CONTEXT, sharedViewModel, startMillis, endMillis)
    val rows = (state as? UiState.Success)?.data.orEmpty()

    val types by sharedViewModel.measurementTypes.collectAsState()
    val selectedTypeIds by sharedViewModel.selectedTableTypeIds.collectAsState(emptySet())
    val selectableTypes = remember(types) { types.filter { it.isEnabled && it.key !in typesWithoutColumn } }
    val columns = remember(selectableTypes, selectedTypeIds) {
        selectableTypes.filter { it.id.toString() in selectedTypeIds }
            .ifEmpty { selectableTypes.filter { it.key in defaultColumns } }
    }

    var selectedKeys by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val selectedRows = remember(rows, selectedKeys) { rows.filter { it.rowKey in selectedKeys } }
    val clearSelection = { selectedKeys = emptyList() }
    BackHandler(enabled = selectedRows.isNotEmpty(), onBack = clearSelection)

    // Only wide windows show the measurement here; the others open it as a page of its own.
    val hasPane = windowLayout() == WindowLayout.TWO_PANES && filter.level == AggregationLevel.NONE
    var openedId by rememberSaveable { mutableStateOf<Int?>(null) }
    val paneId = openedId.takeIf { hasPane && selectedRows.isEmpty() }
    val closePane = { openedId = null }
    BackHandler(enabled = paneId != null, onBack = closePane)

    Row {
        AppPage(
            modifier = Modifier.weight(1f),
            title = if (selectedRows.isEmpty()) stringResource(R.string.route_title_table)
            else stringResource(R.string.items_selected_count, selectedRows.sumOf { it.aggregatedFromCount }),
            subtitle = if (selectedRows.isNotEmpty()) null else {
                { HeaderSubtitle(filter.rangeTitle()) }
            },
            onBack = if (selectedRows.isEmpty()) onBack else clearSelection,
            closeInsteadOfBack = selectedRows.isNotEmpty(),
            actions = {
                if (selectedRows.isNotEmpty()) {
                    SelectionActions(
                        sharedViewModel = sharedViewModel,
                        selectedRows = selectedRows,
                        filter = filter,
                        onSelectAll = { selectedKeys = rows.map { it.rowKey } },
                        onDone = clearSelection,
                    )
                } else if (!isFixedPeriod) {
                    TableOptions(sharedViewModel, selectableTypes, columns, rows, filter)
                    MainActions(navController, sharedViewModel, bluetoothViewModel)
                }
            },
        ) {
            when {
                state is UiState.Loading -> Unit
                rows.isEmpty() -> EmptyMessage(
                    stringResource(if (filter.range == TimeRangeFilter.ALL_DAYS) R.string.no_measurements_title else R.string.history_no_data)
                )
                else -> MeasurementTable(
                    rows = rows,
                    columns = columns,
                    level = filter.level,
                    selectedKeys = selectedKeys,
                    openedId = paneId,
                    sharedViewModel = sharedViewModel,
                    onOpenColumn = { navController.navigate(Routes.history(it.id)) },
                    onToggle = { row ->
                        selectedKeys = if (row.rowKey in selectedKeys) selectedKeys - row.rowKey else selectedKeys + row.rowKey
                    },
                    onOpen = { row ->
                        val id = row.measurement.id
                        when {
                            hasPane -> openedId = id.takeIf { it != openedId }
                            filter.level == AggregationLevel.NONE -> navController.navigate(Routes.measurement(id))
                            else -> {
                                val period = filter.shownPeriodOf(row)
                                navController.navigate(Routes.tableDrillDown(period.first, period.last))
                            }
                        }
                    },
                )
            }
        }
        AnimatedContent(
            targetState = paneId,
            contentKey = { it != null },
            transitionSpec = { fadeIn() togetherWith fadeOut() },
        ) { id ->
            if (id != null) {
                MeasurementScreen(
                    measurementId = id,
                    navController = navController,
                    sharedViewModel = sharedViewModel,
                    onBack = closePane,
                    closeInsteadOfBack = true,
                    onShow = { openedId = it },
                    modifier = Modifier.width(PaneWidth),
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TableOptions(
    sharedViewModel: SharedViewModel,
    selectableTypes: List<MeasurementType>,
    columns: List<MeasurementType>,
    rows: List<AggregatedMeasurement>,
    filter: PageFilter,
) {
    val scope = rememberCoroutineScope()
    var isExporting by remember { mutableStateOf(false) }
    DisplayOptionsAction(TABLE_SCREEN_CONTEXT, sharedViewModel) {
        DisplayOption(stringResource(R.string.table_columns)) {
            FlowRow(maxItemsInEachRow = 4, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                selectableTypes.forEach { type ->
                    val isShown = type in columns
                    ColumnToggle(type, isShown, Modifier.weight(1f)) {
                        val shown = if (isShown) columns - type else columns + type
                        if (shown.isNotEmpty()) scope.launch {
                            sharedViewModel.saveSelectedTableTypeIds(shown.map { it.id.toString() }.toSet())
                        }
                    }
                }
                repeat((4 - selectableTypes.size % 4) % 4) { Box(Modifier.weight(1f)) }
            }
        }
        TonalButton(
            text = stringResource(R.string.export_title),
            icon = Icons.Outlined.FileUpload,
            onClick = { isExporting = true },
            enabled = rows.isNotEmpty(),
        )
        if (isExporting) {
            ExportSheet(
                sharedViewModel = sharedViewModel,
                measurementIds = rememberMeasurementIds(rows, filter, sharedViewModel),
                onDismiss = { isExporting = false },
            )
        }
    }
}

@Composable
private fun ColumnToggle(type: MeasurementType, isShown: Boolean, modifier: Modifier, onToggle: () -> Unit) {
    Column(
        modifier = modifier
            .clip(MaterialTheme.shapes.large)
            .toggleable(value = isShown, role = Role.Checkbox, onValueChange = { onToggle() })
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box {
            TypeIcon(type, Modifier.alpha(if (isShown) 1f else 0.38f), size = 44.dp)
            if (isShown) {
                Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .offset(x = 5.dp, y = 3.dp)
                        .size(20.dp)
                        .background(MaterialTheme.colorScheme.surface, CircleShape)
                        .padding(2.dp)
                        .background(MaterialTheme.colorScheme.primary, CircleShape)
                        .padding(2.dp),
                )
            }
        }
        Text(
            text = type.getDisplayName(LocalContext.current),
            style = MaterialTheme.typography.bodyMedium.copy(hyphens = Hyphens.Auto),
            color = if (isShown) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** The single measurements behind table rows, which may be averages. */
@Composable
private fun rememberMeasurementIds(
    rows: List<AggregatedMeasurement>,
    filter: PageFilter,
    sharedViewModel: SharedViewModel,
): List<Int> {
    val all by sharedViewModel.allMeasurements.collectAsState()
    return remember(rows, filter, all) { filter.measurementIdsOf(rows, (all as? UiState.Success)?.data.orEmpty()) }
}

@Composable
private fun SelectionActions(
    sharedViewModel: SharedViewModel,
    selectedRows: List<AggregatedMeasurement>,
    filter: PageFilter,
    onSelectAll: () -> Unit,
    onDone: () -> Unit,
) {
    val measurementIds = rememberMeasurementIds(selectedRows, filter, sharedViewModel)
    val users by sharedViewModel.allUsers.collectAsState()
    val selectedUserId by sharedViewModel.selectedUserId.collectAsState()
    val otherUsers = users.filter { it.id != selectedUserId }
    var isPickingUser by remember { mutableStateOf(false) }
    var isExporting by remember { mutableStateOf(false) }
    var isDeleting by remember { mutableStateOf(false) }
    var isComparing by remember { mutableStateOf(false) }

    HeaderAction(Icons.Outlined.SelectAll, stringResource(R.string.table_select_all), onClick = onSelectAll)
    HeaderAction(Icons.AutoMirrored.Filled.CompareArrows, stringResource(R.string.desc_compare_selected)) {
        if (selectedRows.size != 2) {
            sharedViewModel.showSnackbar(messageResId = R.string.comparison_select_two)
        } else {
            isComparing = true
        }
    }
    if (otherUsers.isNotEmpty()) {
        HeaderAction(Icons.Outlined.PersonOutline, stringResource(R.string.desc_change_user)) { isPickingUser = true }
    }
    HeaderAction(Icons.Outlined.FileUpload, stringResource(R.string.desc_export_selected)) { isExporting = true }
    HeaderAction(Icons.Outlined.DeleteOutline, stringResource(R.string.desc_delete_selected)) { isDeleting = true }

    if (isComparing) {
        ComparisonSheet(
            older = selectedRows.last(),
            newer = selectedRows.first(),
            isAverage = filter.level != AggregationLevel.NONE,
            sharedViewModel = sharedViewModel,
            onDismiss = { isComparing = false },
        )
    }
    if (isPickingUser) {
        OptionSheet(
            title = stringResource(R.string.dialog_title_select_user_for_assignment),
            options = otherUsers,
            selected = null,
            onSelect = {
                sharedViewModel.changeUserForMeasurements(measurementIds, it.id)
                onDone()
            },
            onDismiss = { isPickingUser = false },
            label = { it.name },
            leading = { UserAvatar(it) },
        )
    }
    if (isExporting) {
        ExportSheet(sharedViewModel, onDismiss = { isExporting = false }, measurementIds = measurementIds, onExported = onDone)
    }
    if (isDeleting) {
        DeleteConfirmationDialog(
            onDismissRequest = { isDeleting = false },
            onConfirm = {
                isDeleting = false
                sharedViewModel.deleteMeasurements(measurementIds)
                onDone()
            },
            title = stringResource(R.string.dialog_title_delete_selected_items),
            text = stringResource(
                if (measurementIds.size == 1) R.string.dialog_message_delete_selected_item
                else R.string.dialog_message_delete_selected_items,
                measurementIds.size,
            ),
        )
    }
}

@Composable
private fun MeasurementTable(
    rows: List<AggregatedMeasurement>,
    columns: List<MeasurementType>,
    level: AggregationLevel,
    selectedKeys: List<String>,
    openedId: Int?,
    sharedViewModel: SharedViewModel,
    onOpenColumn: (MeasurementType) -> Unit,
    onToggle: (AggregatedMeasurement) -> Unit,
    onOpen: (AggregatedMeasurement) -> Unit,
) {
    val userContext by sharedViewModel.userEvaluationContext.collectAsState()
    val horizontalScroll = rememberScrollState()
    val listState = rememberLazyListState()
    var newKey by remember { mutableStateOf<String?>(null) }
    listState.ScrollToNewTopItem(rows.map { it.rowKey }) { key ->
        newKey = key
        delay(1.5.seconds)
        newKey = null
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val fontScale = LocalDensity.current.fontScale
        val dateWidth = rememberDateColumnWidth(rows, level)
        val needed = columns.fold(0.dp) { sum, type -> sum + type.columnWidth(level) * fontScale }
        // With room to spare the columns share the whole width.
        val stretch = if (needed > 0.dp) ((maxWidth - dateWidth - EndPadding) / needed).coerceAtLeast(1f) else 1f
        val widths = columns.associateWith { it.columnWidth(level) * fontScale * stretch }

        Column {
            Row(Modifier.fillMaxWidth().padding(start = dateWidth).horizontalScroll(horizontalScroll).padding(end = EndPadding)) {
                columns.forEach { type ->
                    val name = type.getDisplayName(LocalContext.current)
                    Box(
                        modifier = Modifier
                            .width(widths.getValue(type))
                            .heightIn(min = 48.dp)
                            .combinedClickable(enabled = type.isNumeric, onClick = { onOpenColumn(type) })
                            .semantics { contentDescription = name }
                            .padding(end = 12.dp),
                        contentAlignment = if (type.isText) Alignment.CenterStart else Alignment.CenterEnd,
                    ) { TypeIcon(type, size = 32.dp) }
                }
            }
            LazyColumn(state = listState, contentPadding = PaddingValues(bottom = 24.dp)) {
                itemsIndexed(rows, key = { _, row -> row.rowKey }) { index, row ->
                    val isSelected = row.rowKey in selectedKeys
                    TableRow(
                        row = row,
                        columns = columns,
                        widths = widths,
                        dateWidth = dateWidth,
                        level = level,
                        isShaded = index % 2 == 0,
                        isSelected = isSelected || row.rowKey == newKey || row.measurement.id == openedId,
                        showCheck = isSelected,
                        horizontalScroll = horizontalScroll,
                        userContext = userContext,
                        sharedViewModel = sharedViewModel,
                        onClick = { if (selectedKeys.isEmpty()) onOpen(row) else onToggle(row) },
                        onLongClick = { onToggle(row) },
                    )
                }
            }
        }
    }
}

private val MeasurementType.isText: Boolean get() = inputType == InputFieldType.TEXT || inputType == InputFieldType.SOURCE

private fun MeasurementType.columnWidth(level: AggregationLevel): Dp = when {
    isText -> TextColumnWidth
    unit == UnitType.ST -> StoneColumnWidth
    level == AggregationLevel.NONE -> ValueColumnWidth
    // Room for the average sign, which short values have anyway.
    else -> when (unit) {
        UnitType.NONE, UnitType.PERCENT -> ValueColumnWidth
        UnitType.KG, UnitType.LB, UnitType.INCH, UnitType.OHM -> ValueColumnWidth + 4.dp
        else -> ValueColumnWidth + 12.dp
    }
}

/**
 * A lazy list keeps its first row in place when a new one comes in above it, so a new measurement
 * would stay just out of sight. Scrolls to it if the list was at the top.
 */
@Composable
private fun LazyListState.ScrollToNewTopItem(keys: List<String>, onNewItem: suspend (String) -> Unit) {
    var previousTop by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(keys) {
        val previous = previousTop
        val top = keys.firstOrNull() ?: return@LaunchedEffect
        previousTop = top
        if (previous == null || top == previous) return@LaunchedEffect
        if (keys.getOrNull(1) != previous || firstVisibleItemIndex > 1) return@LaunchedEffect
        animateScrollToItem(0)
        onNewItem(top)
    }
}

@Composable
private fun TableRow(
    row: AggregatedMeasurement,
    columns: List<MeasurementType>,
    widths: Map<MeasurementType, Dp>,
    dateWidth: Dp,
    level: AggregationLevel,
    isShaded: Boolean,
    isSelected: Boolean,
    showCheck: Boolean,
    horizontalScroll: ScrollState,
    userContext: UserEvaluationContext?,
    sharedViewModel: SharedViewModel,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val container by animateColorAsState(
        when {
            isSelected -> MaterialTheme.colorScheme.secondaryContainer
            isShaded -> MaterialTheme.colorScheme.surfaceContainer
            else -> MaterialTheme.colorScheme.surface
        }
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(container)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .heightIn(min = 52.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DateCell(row, level, showCheck, Modifier.width(dateWidth))
        Row(Modifier.weight(1f).horizontalScroll(horizontalScroll).padding(end = EndPadding), verticalAlignment = Alignment.CenterVertically) {
            columns.forEach { type ->
                val entry = remember(row, type) { row.enriched.valuesWithTrend.find { it.currentValue.type.id == type.id } }
                Box(Modifier.width(widths.getValue(type)).padding(start = 4.dp, end = 2.dp)) {
                    when {
                        type.inputType == InputFieldType.SOURCE -> TextCell(
                            AnnotatedString(if (level != AggregationLevel.NONE) "" else sharedViewModel.sourceLabel(row.measurement.source).orEmpty())
                        )
                        entry == null -> Unit
                        entry.currentValue.number != null ->
                            NumberCell(entry, row, isAverage = level != AggregationLevel.NONE, userContext, sharedViewModel)
                        type.inputType == InputFieldType.IMAGE -> PhotoCell(entry.currentValue, sharedViewModel)
                        else -> TextCell(highlightTags(entry.currentValue.displayText()))
                    }
                }
            }
        }
    }
}

/** Fits the longest date: not every language has short names for weekdays and months. */
@Composable
private fun rememberDateColumnWidth(rows: List<AggregatedMeasurement>, level: AggregationLevel): Dp {
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.bodyLarge
    val density = LocalDensity.current
    val weekAbbrev = stringResource(R.string.calendar_week_abbrev)
    return remember(measurer, style, density, rows, level, weekAbbrev) {
        val dates = if (level <= AggregationLevel.DAY) {
            val formatter = LocaleUtils.dateFormatter("EdMMM")
            (1..12).flatMap { month -> (20..26).map { LocalDate.of(2026, month, it).format(formatter) } }
        } else rows.map { it.dateLabel(level, weekAbbrev) }
        val count = if (level == AggregationLevel.NONE) "" else rows.maxBy { it.aggregatedFromCount }.countLabel
        val longest = dates.maxBy { it.length } + count
        with(density) {
            val width = maxOf(MinDateColumnWidth * fontScale, PagePadding + measurer.measure(longest, style).size.width.toDp() + 4.dp)
            // Some languages have no short word for the week; the cell shortens it.
            if (level == AggregationLevel.WEEK) minOf(width, MaxWeekColumnWidth * fontScale) else width
        }
    }
}

private fun AggregatedMeasurement.dateLabel(level: AggregationLevel, weekAbbrev: String): String = when (level) {
    AggregationLevel.NONE, AggregationLevel.DAY ->
        LocaleUtils.toLocalDate(measurement.timestamp).format(LocaleUtils.dateFormatter("EdMMM"))
    else -> level.periodLabel(measurement.timestamp, weekAbbrev)
}

/** How many measurements are behind an average. */
private val AggregatedMeasurement.countLabel: String get() = " ($aggregatedFromCount)"

@Composable
private fun DateCell(row: AggregatedMeasurement, level: AggregationLevel, showCheck: Boolean, modifier: Modifier) {
    val time = row.measurement.timestamp
    val year = LocaleUtils.toLocalDate(time).year
    val isPeriod = level != AggregationLevel.NONE
    Box(modifier) {
        if (showCheck || isPeriod) {
            Icon(
                imageVector = if (showCheck) Icons.Default.Check else Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = if (showCheck) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.align(Alignment.CenterStart).padding(start = 3.dp).size(18.dp),
            )
        }
        Column(Modifier.padding(start = PagePadding)) {
            Row {
                Text(
                    text = row.dateLabel(level, stringResource(R.string.calendar_week_abbrev)),
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    // Keeps the number of a week whose name is long.
                    overflow = TextOverflow.MiddleEllipsis,
                    modifier = Modifier.weight(1f, fill = false).alignByBaseline(),
                )
                if (isPeriod) {
                    Text(
                        text = row.countLabel,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        modifier = Modifier.alignByBaseline(),
                    )
                }
            }
            val details = listOfNotNull(
                year.takeIf { it != LocalDate.now().year && level <= AggregationLevel.DAY },
                if (isPeriod) null else LocaleUtils.formatTime(time),
            )
            if (details.isNotEmpty()) {
                Text(
                    text = details.joinToString(", "),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun NumberCell(
    entry: ValueWithDifference,
    row: AggregatedMeasurement,
    isAverage: Boolean,
    userContext: UserEvaluationContext?,
    sharedViewModel: SharedViewModel,
) {
    val value = entry.currentValue
    val unit = value.type.unit
    val check = remember(row, value, userContext) {
        sharedViewModel.checkValue(value, row.enriched.measurementWithValues, userContext)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.End) {
            Text(
                text = value.displayText(computed = isAverage).withSmallUnit(unit, prefix = if (row.isAggregated) "⌀ " else ""),
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
            )
            if (value.value.inherited && !isAverage) {
                InheritedValueIcon()
            } else entry.difference?.let {
                Text(
                    text = LocaleUtils.withoutUnit(LocaleUtils.formatChange(it, unit, computed = isAverage), unit),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
        ValueMark(check, 6.dp, Modifier.padding(top = 9.dp))
    }
}

@Composable
private fun String.withSmallUnit(unit: UnitType, prefix: String): AnnotatedString {
    val number = LocaleUtils.withoutUnit(this, unit)
    val style = SpanStyle(
        fontSize = MaterialTheme.typography.bodyMedium.fontSize,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    return buildAnnotatedString {
        withStyle(style) { append(prefix) }
        append(number)
        withStyle(style) { append(removePrefix(number)) }
    }
}

@Composable
private fun TextCell(text: AnnotatedString) {
    Text(text, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun PhotoCell(value: MeasurementValueWithType, sharedViewModel: SharedViewModel) {
    val file = sharedViewModel.imageFile(value.value.textValue) ?: return
    val name = value.type.getDisplayName(LocalContext.current)
    var isOpen by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
        MeasurementImageThumbnail(file, stringResource(R.string.content_desc_photo, name), onClick = { isOpen = true })
    }
    if (isOpen) FullscreenImageViewer(file = file, title = name, type = value.type, onDismiss = { isOpen = false })
}
