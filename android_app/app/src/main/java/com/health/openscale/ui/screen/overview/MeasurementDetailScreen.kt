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
package com.health.openscale.ui.screen.overview

import android.net.Uri
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.CalendarToday
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.navigation.NavController
import androidx.window.core.layout.WindowSizeClass
import com.health.openscale.R
import com.health.openscale.core.data.InputFieldType
import com.health.openscale.core.data.Measurement
import com.health.openscale.core.data.MeasurementSource
import com.health.openscale.core.data.MeasurementType
import com.health.openscale.ui.screen.components.MeasurementTypeIconBadge
import com.health.openscale.ui.screen.components.connectedRowShape
import com.health.openscale.ui.screen.dialog.highlightTags
import com.health.openscale.core.data.MeasurementTypeIcon
import com.health.openscale.core.data.MeasurementValue
import com.health.openscale.core.data.UnitType
import com.health.openscale.core.utils.ConverterUtils
import com.health.openscale.core.utils.LocaleUtils
import com.health.openscale.ui.components.InheritedValueIcon
import com.health.openscale.ui.components.FullscreenImageViewer
import com.health.openscale.ui.components.MeasurementImageThumbnail
import com.health.openscale.ui.shared.SharedViewModel
import com.health.openscale.ui.screen.dialog.DateInputDialog
import com.health.openscale.ui.screen.dialog.DeleteConfirmationDialog
import com.health.openscale.ui.screen.dialog.DiscardChangesDialog
import com.health.openscale.ui.screen.dialog.NumberInputDialog
import com.health.openscale.ui.screen.dialog.TextInputDialog
import com.health.openscale.ui.screen.dialog.TimeInputDialog
import com.health.openscale.ui.screen.dialog.UserInputDialog
import com.health.openscale.ui.shared.TopBarAction
import com.health.openscale.ui.theme.card
import kotlinx.coroutines.launch
import java.io.File
import java.text.DateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * A screen for creating a new measurement or editing an existing one.
 * It displays a list of available measurement types and allows users to input values for them.
 *
 * @param navController The NavController for navigation.
 * @param measurementId The ID of the measurement to edit. If -1, a new measurement is created.
 * @param userId The ID of the user for whom the measurement is being recorded/edited.
 * @param sharedViewModel The SharedViewModel providing access to data and actions.
 */
@Composable
fun MeasurementDetailScreen(
    navController: NavController,
    measurementId: Int,
    userId: Int,
    sharedViewModel: SharedViewModel
) {
    // Entering values while standing on the scale means not touching the phone for a while, so
    // keep the display awake. The flag is cleared on dispose, so it only affects this screen (and
    // the system drops it anyway once the activity leaves the foreground).
    LocalActivity.current?.window?.let { window ->
        DisposableEffect(window) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            onDispose { window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
        }
    }

    val context = LocalContext.current
    val resources = LocalResources.current

    // Holds the string representation of measurement values, keyed by MeasurementType ID.
    val valuesState = remember { mutableStateMapOf<Int, String>() }
    // Form text of each inherited value as loaded; a value stays inherited while its text is unchanged.
    val inheritedTexts = remember { mutableStateMapOf<Int, String>() }
    var isPendingNavigation by rememberSaveable { mutableStateOf(false) }
    var measurementTimestampState by remember { mutableStateOf(System.currentTimeMillis()) }
    var currentMeasurementDbId by remember { mutableStateOf(0) } // DB ID of the current measurement being edited (0 for new)
    var currentUserIdState by remember { mutableStateOf(userId) } // User ID for the measurement

    // Controls which generic input dialog (Number or Text) is shown, based on MeasurementType.
    var dialogTargetType by remember { mutableStateOf<MeasurementType?>(null) }

    // Flags for date and time dialogs that edit the main measurement timestamp.
    var showDatePickerForMainTimestamp by remember { mutableStateOf(false) }
    var showTimePickerForMainTimestamp by remember { mutableStateOf(false) }
    var showDeleteConfirmation by remember { mutableStateOf(false) }
    var showDiscardConfirmation by remember { mutableStateOf(false) }

    // Snapshot of the form right after it was (pre)loaded — used to detect unsaved changes ("dirty").
    var initialValues by remember { mutableStateOf<Map<Int, String>?>(null) }
    var initialTimestamp by remember { mutableStateOf(0L) }
    var initialUserId by remember { mutableStateOf(userId) }

    val allMeasurementTypes by sharedViewModel.measurementTypes.collectAsState()
    val lastMeasurementToPreloadFrom by sharedViewModel.lastMeasurementOfSelectedUser.collectAsState()
    val loadedData by sharedViewModel.currentMeasurementWithValues.collectAsState()
    val editedSource: MeasurementSource =
        if (currentMeasurementDbId == 0) MeasurementSource.Manual else loadedData?.measurement?.source ?: MeasurementSource.Unknown

    val dateFormat = remember { DateFormat.getDateInstance(DateFormat.DEFAULT, Locale.getDefault()) }
    val timeFormat = remember { DateFormat.getTimeInstance(DateFormat.SHORT, Locale.getDefault()) }

    val allUsers by sharedViewModel.allUsers.collectAsState()
    val recentTags by sharedViewModel.recentTags.collectAsState()
    val defaultTags = listOf(
        stringResource(R.string.comment_tag_training),
        stringResource(R.string.comment_tag_sick),
        stringResource(R.string.comment_tag_cycle),
        stringResource(R.string.comment_tag_vacation),
        stringResource(R.string.comment_tag_feast),
    )
    val tagSuggestions = remember(recentTags, defaultTags) {
        val used = recentTags.map { it.first.lowercase() }.toSet()
        recentTags + defaultTags.filter { it.lowercase() !in used }.map { it to 0 }
    }
    var pendingUserId by remember { mutableStateOf<Int?>(null) }
    var showUserPicker by remember { mutableStateOf(false) }

    // Photos stored during this edit session; the ones not saved are removed when the screen is left.
    val createdImages = remember { mutableStateListOf<String>() }
    var savedImages by remember { mutableStateOf<Set<String>>(emptySet()) }
    DisposableEffect(Unit) {
        onDispose { sharedViewModel.deleteImages(createdImages.toSet() - savedImages) }
    }
    var imageSheetType by remember { mutableStateOf<MeasurementType?>(null) }
    var imageLoadingTypeId by remember { mutableStateOf<Int?>(null) }
    var cameraCapture by remember { mutableStateOf<Pair<Int, File>?>(null) }
    var viewerImage by remember { mutableStateOf<Pair<String, MeasurementType>?>(null) }
    val scope = rememberCoroutineScope()

    fun storeImage(typeId: Int, uri: Uri, onDone: () -> Unit = {}) {
        scope.launch {
            imageLoadingTypeId = typeId
            sharedViewModel.saveImage(uri)
                .onSuccess { name ->
                    createdImages += name
                    valuesState[typeId] = name
                }
                .onFailure { Toast.makeText(context, R.string.error_saving_image, Toast.LENGTH_LONG).show() }
            imageLoadingTypeId = null
            onDone()
        }
    }

    val takePictureLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        val (typeId, file) = cameraCapture ?: return@rememberLauncherForActivityResult
        cameraCapture = null
        if (success) storeImage(typeId, Uri.fromFile(file)) { file.delete() } else file.delete()
    }
    var galleryTargetTypeId by remember { mutableStateOf<Int?>(null) }
    val pickImageLauncher = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        val typeId = galleryTargetTypeId ?: return@rememberLauncherForActivityResult
        galleryTargetTypeId = null
        if (uri != null) storeImage(typeId, uri)
    }

    // Show a loading indicator if navigation is pending (e.g., after saving).
    if (isPendingNavigation) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        return
    }

    // Set the current measurement ID in ViewModel and update the top bar title.
    /** Null if plausible; the stored value (e.g. imported) may stay as it is. */
    fun implausibleMessage(type: MeasurementType, number: Float, source: MeasurementSource): String? {
        val stored = loadedData?.values?.find { it.type.id == type.id }?.value
        if (stored != null && (stored.floatValue ?: stored.intValue?.toFloat()) == number) return null
        val weightType = allMeasurementTypes.firstOrNull { it.key == MeasurementType.WEIGHT }
        val weightKg = weightType?.let { w -> valuesState[w.id]?.toFloatOrNull()
            ?.let { ConverterUtils.convertFloatValueUnit(it, w.unit, UnitType.KG) } }
        if (sharedViewModel.isPlausible(type, number, source, weightKg)) return null
        val range = sharedViewModel.plausibleRangeFor(type, source, weightKg)?.format(type.unit).orEmpty()
        return resources.getString(
            R.string.toast_value_implausible,
            type.getDisplayName(context),
            LocaleUtils.formatValueForDisplay(number.toString(), type.unit),
            range,
        )
    }

    LaunchedEffect(measurementId) {
        sharedViewModel.setCurrentMeasurementId(measurementId)
        sharedViewModel.setTopBarTitle(
            if (measurementId == -1) resources.getString(R.string.title_new_measurement)
            else resources.getString(R.string.title_edit_measurement)
        )
    }

    // Load data for an existing measurement or preload values for a new measurement.
    LaunchedEffect(loadedData, measurementId, userId, allMeasurementTypes, lastMeasurementToPreloadFrom) {
        if (measurementId != -1 && measurementId != 0) { // Editing an existing measurement
            loadedData?.let { data ->
                currentMeasurementDbId = data.measurement.id
                currentUserIdState = data.measurement.userId // Use UserID from the loaded measurement
                measurementTimestampState = data.measurement.timestamp
                pendingUserId = null
                valuesState.clear()
                inheritedTexts.clear()
                data.values.forEach { mvWithType ->
                    // Populate valuesState for non-date/time, enabled types.
                    if (mvWithType.type.isEnabled && mvWithType.type.inputType != InputFieldType.DATE && mvWithType.type.inputType != InputFieldType.TIME) {
                        val valueString = inputTextOf(mvWithType.type.inputType, mvWithType.value)
                        if (valueString.isNotEmpty()) {
                            valuesState[mvWithType.type.id] = valueString
                            if (mvWithType.value.inherited) inheritedTexts[mvWithType.type.id] = valueString
                        }
                    }
                }
            }
        } else { // Creating a new measurement (measurementId is -1 or 0)
            currentMeasurementDbId = 0
            currentUserIdState = userId // Use the passed userId for a new measurement
            measurementTimestampState = System.currentTimeMillis() // Always use current timestamp for new
            pendingUserId = null
            valuesState.clear()

            // Pre-fill from the user's preceding measurement. Which values may be inherited is
            // decided in one place for the whole app (MeasurementTransformationUseCase's
            // applyValueInheritance), so a manual entry starts out exactly where a Bluetooth
            // sync would — the form only formats what it gets back.
            inheritedTexts.clear()
            if (allMeasurementTypes.isNotEmpty()) {
                sharedViewModel.prefillValuesForNewMeasurement(userId, measurementTimestampState)
                    .forEach { inherited ->
                        val correspondingType = allMeasurementTypes.find { it.id == inherited.typeId }
                            ?: return@forEach
                        val valueString = inputTextOf(correspondingType.inputType, inherited)
                            .takeIf { it.isNotEmpty() } ?: return@forEach

                        valuesState[correspondingType.id] = valueString
                    }
            }
        }

        // Capture the loaded/preloaded state as the baseline for unsaved-changes detection.
        initialValues = valuesState.toMap()
        initialTimestamp = measurementTimestampState
        initialUserId = currentUserIdState
    }

    // Unsaved-changes detection: current form vs. the captured baseline.
    val effectiveUserId = pendingUserId ?: currentUserIdState
    val hasUnsavedChanges = initialValues != null && (
        valuesState.toMap() != initialValues ||
        measurementTimestampState != initialTimestamp ||
        effectiveUserId != initialUserId
    )

    // Intercept back (both the top-bar arrow — routed through the dispatcher — and system/gesture
    // back) while there are unsaved changes, and ask before discarding.
    BackHandler(enabled = hasUnsavedChanges) {
        showDiscardConfirmation = true
    }

    LaunchedEffect(measurementTimestampState, measurementId) {
        sharedViewModel.setTopBarActions(
            if (measurementId > 0) listOf(
                TopBarAction(
                    icon = Icons.Default.Delete,
                    contentDescription = resources.getString(R.string.action_delete_measurement_desc,dateFormat.format(Date(measurementTimestampState))),
                    onClick = { showDeleteConfirmation = true }
                )
            ) else emptyList()
        )
    }

    fun saveMeasurement() {
        val effectiveUserIdForSave = pendingUserId ?: currentUserIdState

        if (effectiveUserIdForSave == -1) {
            Toast.makeText(context, R.string.toast_no_user_selected, Toast.LENGTH_SHORT).show()
            return
        }

        if (currentMeasurementDbId == 0 &&
            lastMeasurementToPreloadFrom != null &&
            lastMeasurementToPreloadFrom!!.measurement.userId == effectiveUserIdForSave &&
            measurementTimestampState == lastMeasurementToPreloadFrom!!.measurement.timestamp
        ) {
            Toast.makeText(context, R.string.toast_duplicate_timestamp, Toast.LENGTH_LONG).show()
            return
        }

        val measurementToSave = Measurement(
            id = currentMeasurementDbId,
            userId = effectiveUserIdForSave,
            timestamp = measurementTimestampState,
            source = if (currentMeasurementDbId == 0) MeasurementSource.Manual
                else loadedData?.measurement?.source ?: MeasurementSource.Unknown
        )

        val valueList = mutableListOf<MeasurementValue>()
        var allConversionsOk = true

        allMeasurementTypes
            .filterNot { it.inputType == InputFieldType.DATE || it.inputType == InputFieldType.TIME }
            .filterNot { it.isDerived }
            .forEach { type ->
                val inputString = valuesState[type.id]?.trim()

                if (inputString.isNullOrBlank()) return@forEach // Skip empty values

                val existingValueId =
                    if (measurementId != -1 && measurementId != 0) {
                        loadedData?.values?.find { v -> v.type.id == type.id }?.value?.id
                            ?: 0
                    } else 0

                var floatVal: Float? = null
                var intVal: Int? = null
                var textVal: String? = null

                when (type.inputType) {
                    InputFieldType.FLOAT -> {
                        floatVal = inputString.toFloatOrNull()
                        if (floatVal == null) {
                            Toast.makeText(
                                context,
                                resources.getString(
                                    R.string.toast_invalid_number_format,
                                    type.getDisplayName(context),
                                    inputString
                                ),
                                Toast.LENGTH_LONG
                            ).show()
                            allConversionsOk = false
                        }
                    }

                    InputFieldType.INT -> {
                        intVal = inputString.toIntOrNull()
                        if (intVal == null) {
                            Toast.makeText(
                                context,
                                resources.getString(
                                    R.string.toast_invalid_integer_format,
                                    type.getDisplayName(context),
                                    inputString
                                ),
                                Toast.LENGTH_LONG
                            ).show()
                            allConversionsOk = false
                        }
                    }

                    InputFieldType.TEXT, InputFieldType.IMAGE -> {
                        textVal = inputString
                    }

                    else -> { /* Should not happen due to filters */
                    }
                }

                if (!allConversionsOk) return // Stop processing if a conversion error occurred.

                valueList.add(
                    MeasurementValue(
                        id = existingValueId,
                        measurementId = 0, // This will be set by the ViewModel/Repository upon insertion.
                        typeId = type.id,
                        floatValue = floatVal,
                        intValue = intVal,
                        textValue = textVal,
                        dateValue = null, // Date/Time values are not stored this way.
                        inherited = inheritedTexts[type.id] == inputString
                    )
                )
            }

        // Rechecked here: a changed weight changes the range of masses stored as percentages.
        valueList.forEach { v ->
            val type = allMeasurementTypes.firstOrNull { it.id == v.typeId } ?: return@forEach
            val number = v.floatValue ?: v.intValue?.toFloat() ?: return@forEach
            implausibleMessage(type, number, measurementToSave.source)?.let { message ->
                Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                return
            }
        }

        // Any conversion error returned early above, so saving is safe here.
        // Fire-and-forget on the ViewModel's scope → the save completes even though we
        // navigate away immediately; the result snackbar is shown by the ViewModel
        // (and may appear on the previous screen).
        savedImages = valueList.mapNotNull { it.textValue }.toSet()
        if (measurementToSave.id == 0) {
            sharedViewModel.saveMeasurement(measurementToSave, valueList)
        } else {
            val loaded = initialValues.orEmpty()
            sharedViewModel.updateMeasurement(
                measurementToSave,
                changedValues = valueList.filter { valuesState[it.typeId] != loaded[it.typeId] },
                clearedTypeIds = loaded.keys.filter { valuesState[it].isNullOrBlank() }.toSet(),
            )
        }
        pendingUserId = null
        isPendingNavigation = true
        navController.popBackStack()
    }

    // Show loading indicator while data for an existing measurement is being fetched.
    if (measurementId != -1 && measurementId != 0 && loadedData == null) {
        Box(
            modifier = Modifier
                .fillMaxSize() // Changed from fillMaxWidth().padding() to fillMaxSize() for consistency
                .padding(16.dp), // Padding can remain if desired for the indicator's position
            contentAlignment = Alignment.Center
        ) {
            CircularProgressIndicator()
        }
    } else {
        val activeTypes = allMeasurementTypes.filter { it.isEnabled }
        val dateTypes   = activeTypes.filter { it.inputType == InputFieldType.DATE || it.inputType == InputFieldType.TIME }
        val heroType    = activeTypes.firstOrNull { it.key == MeasurementType.WEIGHT && it.inputType == InputFieldType.FLOAT }
        val rowTypes    = activeTypes - dateTypes.toSet() - setOfNotNull(heroType)

        Column(modifier = Modifier.padding(horizontal = 12.dp)) {
            // One connected group on phones; expanded windows put the fields side by side as tiles
            // instead of stretching each row across the whole width.
            val useTiles = currentWindowAdaptiveInfoV2().windowSizeClass
                .isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_EXPANDED_LOWER_BOUND)
            val gap = if (useTiles) 12.dp else 3.dp
            LazyVerticalGrid(
                columns               = if (useTiles) GridCells.Adaptive(minSize = 360.dp) else GridCells.Fixed(1),
                modifier              = Modifier.weight(1f),
                contentPadding        = PaddingValues(bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(gap),
                verticalArrangement   = Arrangement.spacedBy(gap),
            ) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Column(
                        modifier            = Modifier.padding(bottom = 9.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            dateTypes.forEachIndexed { index, type ->
                                val isDate = type.inputType == InputFieldType.DATE
                                val start  = if (index == 0) 28.dp else 8.dp
                                val end    = if (index == dateTypes.lastIndex) 28.dp else 8.dp
                                Surface(
                                    onClick  = {
                                        if (isDate) showDatePickerForMainTimestamp = true
                                        else showTimePickerForMainTimestamp = true
                                    },
                                    modifier = Modifier.weight(1f),
                                    shape    = RoundedCornerShape(start, end, end, start),
                                    color    = MaterialTheme.colorScheme.surfaceContainerHighest,
                                ) {
                                    Row(
                                        modifier              = Modifier.heightIn(min = 52.dp).padding(horizontal = 12.dp),
                                        horizontalArrangement = Arrangement.Center,
                                        verticalAlignment     = Alignment.CenterVertically,
                                    ) {
                                        Icon(
                                            imageVector        = if (isDate) Icons.Default.CalendarToday else Icons.Default.Schedule,
                                            contentDescription = type.getDisplayName(context),
                                            modifier           = Modifier.size(18.dp),
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            text  = (if (isDate) dateFormat else timeFormat).format(Date(measurementTimestampState)),
                                            style = MaterialTheme.typography.titleSmall,
                                        )
                                    }
                                }
                            }
                        }
                        if (heroType != null) {
                            WeightHero(
                                type        = heroType,
                                value       = valuesState[heroType.id],
                                onEdit      = { dialogTargetType = heroType },
                                onIncrement = { valuesState[heroType.id] = incrementValue(valuesState[heroType.id] ?: "0.0", heroType) },
                                onDecrement = { valuesState[heroType.id] = decrementValue(valuesState[heroType.id] ?: "0.0", heroType) },
                            )
                        }
                    }
                }

                itemsIndexed(rowTypes, key = { _, type -> type.id }) { index, type ->
                    val displayValue: String
                    val currentValueForIncrementDecrement: String? // Used for increment/decrement operations

                    when (type.inputType) {
                        InputFieldType.USER -> {
                            val effectiveUserId = pendingUserId ?: currentUserIdState
                            val selectedUserName = allUsers
                                .firstOrNull { it.id == effectiveUserId }
                                ?.name
                                ?: stringResource(R.string.placeholder_empty_value)

                            displayValue = selectedUserName
                            currentValueForIncrementDecrement = null
                        }
                        InputFieldType.SOURCE -> {
                            val source = if (currentMeasurementDbId == 0) MeasurementSource.Manual
                                else loadedData?.measurement?.source ?: MeasurementSource.Unknown
                            displayValue = sharedViewModel.sourceLabel(source) ?: ""
                            currentValueForIncrementDecrement = null
                        }
                        else -> { // For FLOAT, INT, TEXT
                            displayValue = valuesState[type.id] ?: ""
                            currentValueForIncrementDecrement = valuesState[type.id]
                        }
                    }

                    MeasurementValueEditRow(
                        type = type,
                        inherited = inheritedTexts[type.id]?.let { it == valuesState[type.id] } == true,
                        value = if (displayValue.isBlank()) {
                            stringResource(R.string.placeholder_empty_value)
                        } else displayValue,
                        onEditClick = {
                            if (!type.isDerived) {
                                when (type.inputType) {
                                    InputFieldType.USER -> showUserPicker = true
                                    InputFieldType.IMAGE -> imageSheetType = type
                                    InputFieldType.SOURCE -> Unit // Read-only
                                    else -> dialogTargetType = type // Show generic dialog
                                }
                            }
                        },
                        imageFile = if (type.inputType == InputFieldType.IMAGE) sharedViewModel.imageFile(valuesState[type.id]) else null,
                        imageLoading = imageLoadingTypeId == type.id,
                        onImageClick = valuesState[type.id]?.let { name ->
                            { viewerImage = name to type }
                        },
                        showIncrementDecrement = (type.inputType == InputFieldType.FLOAT || type.inputType == InputFieldType.INT) && !type.isDerived,
                        onIncrement = if ((type.inputType == InputFieldType.FLOAT || type.inputType == InputFieldType.INT) && !type.isDerived) {
                            {
                                val currentStr = currentValueForIncrementDecrement ?: if (type.inputType == InputFieldType.FLOAT) "0.0" else "0"
                                valuesState[type.id] = incrementValue(currentStr, type)
                            }
                        } else null,
                        onDecrement = if ((type.inputType == InputFieldType.FLOAT || type.inputType == InputFieldType.INT) && !type.isDerived) {
                            {
                                val currentStr = currentValueForIncrementDecrement ?: if (type.inputType == InputFieldType.FLOAT) "0.0" else "0"
                                valuesState[type.id] = decrementValue(currentStr, type)
                            }
                        } else null,
                        modifier = Modifier
                            .clip(if (useTiles) CardDefaults.shape else connectedRowShape(index, rowTypes.size))
                            .background(MaterialTheme.colorScheme.card),
                    )
                }
            }
            Button(
                onClick  = { saveMeasurement() },
                modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp).height(64.dp),
            ) {
                Icon(Icons.Default.Check, contentDescription = null)
                Spacer(Modifier.width(12.dp))
                Text(stringResource(R.string.action_save_measurement), style = MaterialTheme.typography.titleMedium)
            }
        }
    }

    // --- Dialogs for FLOAT, INT, TEXT based on dialogTargetType ---
    dialogTargetType?.let { currentType ->
        val measurementTypeIcon = remember(currentType.icon) { currentType.icon }
        val typeColor = remember(currentType.color) { Color(currentType.color) }
        val initialDialogValue = valuesState[currentType.id] ?: when (currentType.inputType) {
            InputFieldType.FLOAT -> "0.0" // Default for empty float
            InputFieldType.INT -> "0"   // Default for empty int
            else -> ""
        }
        val dialogTitle = stringResource(R.string.dialog_title_edit_value, currentType.getDisplayName(context))

        when (currentType.inputType) {
            InputFieldType.FLOAT, InputFieldType.INT -> {
                NumberInputDialog(
                    title = dialogTitle,
                    initialValue = initialDialogValue,
                    inputType = currentType.inputType,
                    unit = currentType.unit,
                    measurementIcon = measurementTypeIcon,
                    iconBackgroundColor = typeColor,
                    onDismiss = { dialogTargetType = null },
                    onConfirm = { confirmedValue ->
                        val trimmedValue = confirmedValue.trim()
                        if (trimmedValue.isEmpty()) {
                            valuesState.remove(currentType.id) // Clear value if input is empty
                            dialogTargetType = null
                        } else {
                            var isValid = false
                            if (currentType.inputType == InputFieldType.FLOAT) {
                                val floatOrNull = trimmedValue.toFloatOrNull()
                                val implausible = floatOrNull?.let { implausibleMessage(currentType, it, editedSource) }
                                if (implausible != null) {
                                    Toast.makeText(context, implausible, Toast.LENGTH_LONG).show()
                                } else if (floatOrNull != null) {
                                    valuesState[currentType.id] = floatOrNull.toString()
                                    isValid = true
                                } else {
                                    Toast.makeText(context, resources.getString(R.string.toast_invalid_number_format_short, currentType.getDisplayName(context)), Toast.LENGTH_SHORT).show()
                                }
                            } else { // INT
                                val intOrNull = trimmedValue.toIntOrNull()
                                val implausible = intOrNull?.let { implausibleMessage(currentType, it.toFloat(), editedSource) }
                                if (implausible != null) {
                                    Toast.makeText(context, implausible, Toast.LENGTH_LONG).show()
                                } else if (intOrNull != null) {
                                    valuesState[currentType.id] = intOrNull.toString()
                                    isValid = true
                                } else {
                                    Toast.makeText(context, resources.getString(R.string.toast_invalid_integer_format_short, currentType.getDisplayName(context)), Toast.LENGTH_SHORT).show()
                                }
                            }
                            if (isValid) {
                                dialogTargetType = null // Dismiss dialog only on valid input
                            }
                        }
                    }
                )
            }
            InputFieldType.TEXT -> {
                TextInputDialog(
                    title = dialogTitle,
                    initialValue = initialDialogValue,
                    measurementIcon = measurementTypeIcon,
                    iconBackgroundColor = typeColor,
                    onDismiss = { dialogTargetType = null },
                    onConfirm = { confirmedValue ->
                        val finalValue = confirmedValue.trim()
                        if (finalValue.isEmpty()) {
                            valuesState.remove(currentType.id)
                        } else {
                            valuesState[currentType.id] = finalValue
                        }
                        dialogTargetType = null
                    },
                    tagSuggestions = if (currentType.key == MeasurementType.COMMENT) tagSuggestions else emptyList(),
                )
            }
            else -> { /* Should not be reached as DATE/TIME have their own flags and derived are not editable here. */ }
        }
    }

    imageSheetType?.let { type ->
        ImageSourceSheet(
            hasImage = !valuesState[type.id].isNullOrBlank(),
            onDismiss = { imageSheetType = null },
            onTakePhoto = {
                imageSheetType = null
                val file = File(File(context.cacheDir, "camera").apply { mkdirs() }, "${UUID.randomUUID()}.jpg")
                cameraCapture = type.id to file
                takePictureLauncher.launch(
                    FileProvider.getUriForFile(context, "${context.packageName}.file_provider", file)
                )
            },
            onPickFromGallery = {
                imageSheetType = null
                galleryTargetTypeId = type.id
                pickImageLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            },
            onRemove = {
                imageSheetType = null
                valuesState.remove(type.id)
            },
        )
    }

    viewerImage?.let { (name, type) ->
        FullscreenImageViewer(
            file = sharedViewModel.imageFile(name),
            title = type.getDisplayName(context),
            type = type,
            onDismiss = { viewerImage = null },
        )
    }

    if (showDeleteConfirmation && loadedData != null) {
        val formattedDate = remember(measurementTimestampState) {
            DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, Locale.getDefault())
                .format(Date(measurementTimestampState))
        }

        val weightType = allMeasurementTypes.find { it.key == MeasurementType.WEIGHT }
        val weightValue = weightType?.let { type ->
            valuesState[type.id]?.let { value ->
                LocaleUtils.formatValueForDisplay(value, type.unit)
            }
        } ?: ""

        DeleteConfirmationDialog(
            onDismissRequest = { showDeleteConfirmation = false },
            onConfirm = {
                showDeleteConfirmation = false
                // VM owns the coroutine → the delete completes even though we navigate away now.
                sharedViewModel.deleteMeasurement(loadedData!!.measurement)
                isPendingNavigation = true
                navController.popBackStack()
            },
            title = stringResource(R.string.dialog_title_delete_item),
            text = stringResource(R.string.dialog_message_delete_item, formattedDate, weightValue)
        )
    }

    // Ask before discarding unsaved changes when leaving the screen.
    if (showDiscardConfirmation) {
        DiscardChangesDialog(
            onDismissRequest = { showDiscardConfirmation = false },
            onConfirm = {
                isPendingNavigation = true
                navController.popBackStack()
            },
        )
    }

    // --- Dialogs for the main measurement timestamp (measurementTimestampState) ---
    if (showDatePickerForMainTimestamp) {
        val triggeringType = allMeasurementTypes.find { it.key == MeasurementType.DATE }
        val dateDialogTitle = stringResource(
            R.string.dialog_title_change_value,
            triggeringType?.getDisplayName(context) ?: stringResource(R.string.label_date)
        )

        DateInputDialog(
            title = dateDialogTitle,
            initialTimestamp = measurementTimestampState,
            measurementIcon = triggeringType?.icon ?: MeasurementTypeIcon.IC_DATE,
            iconBackgroundColor = triggeringType?.let { Color(it.color) }
                ?: MaterialTheme.colorScheme.primary,
            onDismiss = { showDatePickerForMainTimestamp = false },
            onConfirm = { newTimestamp ->
                measurementTimestampState = newTimestamp
                showDatePickerForMainTimestamp = false
            }
        )
    }

    if (showTimePickerForMainTimestamp) {
        val triggeringType = allMeasurementTypes.find { it.key == MeasurementType.TIME }
        val timeDialogTitle = stringResource(
            R.string.dialog_title_change_value,
            triggeringType?.getDisplayName(context) ?: stringResource(R.string.label_time)
        )

        TimeInputDialog(
            title = timeDialogTitle,
            initialTimestamp = measurementTimestampState,
            measurementIcon = triggeringType?.icon ?: MeasurementTypeIcon.IC_TIME,
            iconBackgroundColor = triggeringType?.let { Color(it.color) } ?: MaterialTheme.colorScheme.primary,
            onDismiss = { showTimePickerForMainTimestamp = false },
            onConfirm = { newTimeMillis ->
                val oldCal = Calendar.getInstance().apply { timeInMillis = measurementTimestampState }
                val newCal = Calendar.getInstance().apply { timeInMillis = newTimeMillis }

                oldCal.set(Calendar.HOUR_OF_DAY, newCal.get(Calendar.HOUR_OF_DAY))
                oldCal.set(Calendar.MINUTE, newCal.get(Calendar.MINUTE))
                oldCal.set(Calendar.SECOND, newCal.get(Calendar.SECOND))
                oldCal.set(Calendar.MILLISECOND, newCal.get(Calendar.MILLISECOND))

                measurementTimestampState = oldCal.timeInMillis
                showTimePickerForMainTimestamp = false
            }
        )
    }

    if (showUserPicker) {
        val triggeringType = allMeasurementTypes.find { it.key == MeasurementType.USER }
        val userDialogTitle = stringResource(R.string.dialog_title_change_value, triggeringType?.getDisplayName(context) ?: stringResource(R.string.measurement_type_user))

        UserInputDialog(
            title = userDialogTitle,
            users = allUsers,
            initialSelectedId = pendingUserId ?: currentUserIdState,
            measurementIcon = triggeringType?.icon ?: MeasurementTypeIcon.IC_USER,
            iconBackgroundColor = triggeringType?.let { Color(it.color) } ?: MaterialTheme.colorScheme.primary,
            onDismiss = { showUserPicker = false },
            onConfirm = { id ->
                pendingUserId = id
                showUserPicker = false
            }
        )
    }
}

/** The weight as the form's headline, with large buttons to step it up and down. */
@Composable
private fun WeightHero(
    type: MeasurementType,
    value: String?,
    onEdit: () -> Unit,
    onIncrement: () -> Unit,
    onDecrement: () -> Unit,
) {
    val name = type.getDisplayName(LocalContext.current)
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape    = MaterialTheme.shapes.extraLarge,
        color    = MaterialTheme.colorScheme.primaryContainer,
    ) {
        Column(Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(name, style = MaterialTheme.typography.titleMedium)
            Row(verticalAlignment = Alignment.CenterVertically) {
                val buttonModifier = Modifier.size(width = 64.dp, height = 80.dp)
                FilledIconButton(onDecrement, buttonModifier, shape = MaterialTheme.shapes.large) {
                    Icon(Icons.Default.Remove, stringResource(R.string.content_desc_decrease_value, name))
                }
                Text(
                    text      = value?.let { LocaleUtils.formatValueForDisplay(it, type.unit) }
                        ?: stringResource(R.string.placeholder_empty_value),
                    modifier  = Modifier
                        .weight(1f)
                        .clip(MaterialTheme.shapes.medium)
                        .clickable(
                            onClickLabel = stringResource(R.string.content_desc_edit_value, name),
                            onClick      = onEdit,
                        )
                        .padding(horizontal = 8.dp, vertical = 12.dp),
                    autoSize  = TextAutoSize.StepBased(minFontSize = 24.sp, maxFontSize = 56.sp),
                    style     = MaterialTheme.typography.displayLarge.copy(lineHeight = 1.1.em),
                    textAlign = TextAlign.Center,
                    maxLines  = 1,
                )
                FilledIconButton(onIncrement, buttonModifier, shape = MaterialTheme.shapes.large) {
                    Icon(Icons.Default.Add, stringResource(R.string.content_desc_increase_value, name))
                }
            }
        }
    }
}

/**
 * A Composable that displays a row for editing a single measurement value.
 * It shows the measurement type's icon, name and current value.
 * For numeric types, it can also show increment/decrement buttons.
 *
 * @param type The [MeasurementType] this row represents.
 * @param value The current string value to display for the measurement type.
 * @param onEditClick Lambda triggered when the user clicks the row.
 * @param showIncrementDecrement Whether to show increment and decrement buttons (for numeric types).
 * @param onIncrement Lambda triggered when the increment button is clicked.
 * @param onDecrement Lambda triggered when the decrement button is clicked.
 */
@Composable
fun MeasurementValueEditRow(
    type: MeasurementType,
    value: String,
    inherited: Boolean = false,
    onEditClick: () -> Unit,
    showIncrementDecrement: Boolean,
    onIncrement: (() -> Unit)? = null,
    onDecrement: (() -> Unit)? = null,
    imageFile: File? = null,
    imageLoading: Boolean = false,
    onImageClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val editable = !type.isDerived && type.inputType != InputFieldType.SOURCE
    val displayText = when (type.inputType) {
        InputFieldType.FLOAT, InputFieldType.INT -> LocaleUtils.formatValueForDisplay(value, type.unit)
        InputFieldType.IMAGE -> if (imageFile == null) value else null
        else -> value
    }
    // Texts can be long and go below the name, everything else into a field at the end.
    val isText = type.inputType == InputFieldType.TEXT
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .clickable(
                enabled = editable,
                onClickLabel = stringResource(R.string.content_desc_edit_value, type.getDisplayName(context)),
                onClick = onEditClick,
            )
            .heightIn(min = 64.dp)
            .padding(horizontal = 14.dp, vertical = 8.dp)
    ) {
        MeasurementTypeIconBadge(type, size = 22.dp)
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(text = type.getDisplayName(context), style = MaterialTheme.typography.titleSmall)
            if (displayText != null && isText) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = if (type.key == MeasurementType.COMMENT) highlightTags(displayText) else AnnotatedString(displayText),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (inherited) {
                        Spacer(modifier = Modifier.width(4.dp))
                        InheritedValueIcon()
                    }
                }
            }
        }
        if (displayText != null && !isText) {
            if (inherited) InheritedValueIcon()
            Text(
                text = displayText,
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .padding(horizontal = 8.dp)
                    .widthIn(min = 84.dp)
                    // Without a background, the value reads as fixed.
                    .background(
                        if (editable) MaterialTheme.colorScheme.surfaceContainerHigh else Color.Transparent,
                        RoundedCornerShape(14.dp),
                    )
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            )
        }
        if (imageLoading) {
            Box(Modifier.size(56.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(modifier = Modifier.size(24.dp))
            }
        } else if (imageFile != null) {
            MeasurementImageThumbnail(
                file = imageFile,
                contentDescription = stringResource(R.string.content_desc_photo, type.getDisplayName(context)),
                modifier = Modifier.size(56.dp),
                onClick = onImageClick,
            )
        }
        if (showIncrementDecrement && onIncrement != null && onDecrement != null && !type.isDerived) {
            Column { // Layout for increment/decrement buttons
                IconButton(onClick = onIncrement, modifier = Modifier.size(24.dp)) {
                    Icon(Icons.Default.ArrowUpward, contentDescription = stringResource(R.string.content_desc_increase_value, type.getDisplayName(context)))
                }
                IconButton(onClick = onDecrement, modifier = Modifier.size(24.dp)) {
                    Icon(Icons.Default.ArrowDownward, contentDescription = stringResource(R.string.content_desc_decrease_value, type.getDisplayName(context)))
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ImageSourceSheet(
    hasImage: Boolean,
    onDismiss: () -> Unit,
    onTakePhoto: () -> Unit,
    onPickFromGallery: () -> Unit,
    onRemove: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        val itemColors = ListItemDefaults.colors(containerColor = Color.Transparent)
        ListItem(
            headlineContent = { Text(stringResource(R.string.image_take_photo)) },
            leadingContent = { Icon(Icons.Default.PhotoCamera, contentDescription = null) },
            colors = itemColors,
            modifier = Modifier.clickable(onClick = onTakePhoto)
        )
        ListItem(
            headlineContent = { Text(stringResource(R.string.image_choose_from_gallery)) },
            leadingContent = { Icon(Icons.Default.PhotoLibrary, contentDescription = null) },
            colors = itemColors,
            modifier = Modifier.clickable(onClick = onPickFromGallery)
        )
        if (hasImage) {
            ListItem(
                headlineContent = { Text(stringResource(R.string.image_remove_photo)) },
                leadingContent = { Icon(Icons.Default.Delete, contentDescription = null) },
                colors = ListItemDefaults.colors(
                    containerColor = Color.Transparent,
                    headlineColor = MaterialTheme.colorScheme.error,
                    leadingIconColor = MaterialTheme.colorScheme.error,
                ),
                modifier = Modifier.clickable(onClick = onRemove)
            )
        }
        Spacer(Modifier.padding(bottom = 16.dp))
    }
}

fun incrementValue(value: String, type: MeasurementType): String {
    return when (type.inputType) {
        InputFieldType.INT -> (value.toIntOrNull()?.plus(1) ?: 1).toString()
        InputFieldType.FLOAT -> {
            val step = when (type.unit) {
                UnitType.KG, UnitType.LB, UnitType.PERCENT, UnitType.INCH -> 0.1f
                UnitType.CM -> 0.5f
                UnitType.KCAL -> 10f
                else -> 0.1f
            }

            (value.toFloatOrNull()?.plus(step) ?: 0.1f).toString()
        }
        else -> value
    }
}

fun decrementValue(value: String, type: MeasurementType): String {
    return when (type.inputType) {
        InputFieldType.INT -> (value.toIntOrNull()?.minus(1) ?: 0).toString()
        InputFieldType.FLOAT -> {
            val step = when (type.unit) {
                UnitType.KG, UnitType.LB, UnitType.PERCENT, UnitType.INCH -> 0.1f
                UnitType.CM -> 0.5f
                UnitType.KCAL -> 10f
                else -> 0.1f
            }

            (value.toFloatOrNull()?.minus(step) ?: 0.1f).toString()
        }
        else -> value
    }
}

/** How a stored value is shown in the edit form. */
private fun inputTextOf(inputType: InputFieldType, value: MeasurementValue): String = when (inputType) {
    InputFieldType.FLOAT -> value.floatValue?.let { String.format(Locale.US, "%.2f", it) } ?: ""
    InputFieldType.INT -> value.intValue?.toString() ?: ""
    InputFieldType.TEXT, InputFieldType.IMAGE -> value.textValue ?: ""
    else -> "" // Should not happen for these types
}
