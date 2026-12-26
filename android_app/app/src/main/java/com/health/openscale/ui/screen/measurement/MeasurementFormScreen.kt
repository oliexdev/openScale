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
package com.health.openscale.ui.screen.measurement

import android.net.Uri
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.health.openscale.R
import com.health.openscale.core.data.InputFieldType
import com.health.openscale.core.data.MeasurementType
import com.health.openscale.core.data.MeasurementTypeIcon
import com.health.openscale.core.data.UnitType
import com.health.openscale.core.data.User
import com.health.openscale.core.usecase.MeasurementQueryUseCases
import com.health.openscale.core.utils.LocaleUtils
import com.health.openscale.ui.components.MeasurementImageThumbnail
import com.health.openscale.ui.screen.components.AppPage
import com.health.openscale.ui.screen.components.AppSheet
import com.health.openscale.ui.screen.components.GroupRow
import com.health.openscale.ui.screen.components.HeaderAction
import com.health.openscale.ui.screen.components.HeaderSubtitle
import com.health.openscale.ui.screen.components.NumberStepper
import com.health.openscale.ui.screen.components.OptionSheet
import com.health.openscale.ui.screen.components.PageColumn
import com.health.openscale.ui.screen.components.PageMaxWidth
import com.health.openscale.ui.screen.components.PagePadding
import com.health.openscale.ui.screen.components.PrimaryButton
import com.health.openscale.ui.screen.components.RowGroup
import com.health.openscale.ui.screen.components.RowLabel
import com.health.openscale.ui.screen.components.StepperValueWidth
import com.health.openscale.ui.screen.components.TypeIcon
import com.health.openscale.ui.screen.components.UserAvatar
import com.health.openscale.ui.screen.components.ValueRow
import com.health.openscale.ui.screen.components.rememberBackAction
import com.health.openscale.ui.screen.dialog.DateInputDialog
import com.health.openscale.ui.screen.dialog.DiscardChangesDialog
import com.health.openscale.ui.screen.dialog.NumberInputDialog
import com.health.openscale.ui.screen.dialog.TimeInputDialog
import com.health.openscale.ui.screen.measurement.MeasurementFormViewModel.Form
import com.health.openscale.ui.screen.measurement.MeasurementFormViewModel.Submission
import com.health.openscale.ui.shared.SharedViewModel
import java.io.File
import java.util.UUID
import kotlinx.coroutines.launch

/**
 * Form for a new measurement or a stored one.
 *
 * @param onClose leaves the form, asking first if that would lose input.
 * @param onDeleted leaves the form and every page that shows the measurement.
 */
@Composable
fun MeasurementFormScreen(
    sharedViewModel: SharedViewModel,
    onClose: () -> Unit,
    onDeleted: () -> Unit,
    viewModel: MeasurementFormViewModel = hiltViewModel(),
) {
    KeepScreenOn()
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val loadedForm by viewModel.form.collectAsStateWithLifecycle()
    var isTimeSheetOpen by rememberSaveable { mutableStateOf(false) }
    var isDiscardDialogOpen by rememberSaveable { mutableStateOf(false) }
    val form = loadedForm

    BackHandler(enabled = form != null && viewModel.hasUnsavedChanges(form)) { isDiscardDialogOpen = true }

    fun save() {
        // Closes the keyboard, which would hide a message.
        focusManager.clearFocus()
        scope.launch {
            when (val submission = viewModel.submit()) {
                is Submission.Ready -> {
                    sharedViewModel.saveMeasurement(submission.measurement, submission.values, submission.clearedTypeIds)
                    onClose()
                }
                is Submission.Invalid -> {
                    val name = submission.type.getDisplayName(context)
                    val range = submission.problem.plausibleRange
                    sharedViewModel.showSnackbar(
                        if (range == null) resources.getString(R.string.toast_invalid_number_format_short, name)
                        else resources.getString(R.string.form_value_implausible, name, range)
                    )
                }
                Submission.TimeTaken -> {
                    sharedViewModel.showSnackbar(messageResId = R.string.form_time_taken)
                    isTimeSheetOpen = true
                }
                null -> Unit
            }
        }
    }

    AppPage(
        title = stringResource(if (viewModel.isNew) R.string.title_new_measurement else R.string.title_edit_measurement),
        subtitle = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                HeaderSubtitle(form?.let { LocaleUtils.formatMoment(it.timestamp) }.orEmpty(), MaterialTheme.colorScheme.primary)
                Icon(Icons.Default.KeyboardArrowDown, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            }
        },
        onTitleClick = { isTimeSheetOpen = true },
        onBack = rememberBackAction(),
        closeInsteadOfBack = true,
        actions = {
            viewModel.storedMeasurement?.takeIf { form != null }?.let { measurement ->
                val description = stringResource(R.string.action_delete_measurement_desc, LocaleUtils.formatMoment(measurement.timestamp))
                HeaderAction(Icons.Outlined.Delete, description) {
                    sharedViewModel.deleteMeasurement(measurement)
                    onDeleted()
                }
            }
        },
    ) {
        if (form == null) return@AppPage
        PageColumn(Modifier.weight(1f)) { Fields(form, viewModel, sharedViewModel) }
        PrimaryButton(
            text = stringResource(R.string.report_save),
            enabled = form.texts.isNotEmpty(),
            onClick = ::save,
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .widthIn(max = PageMaxWidth)
                .padding(horizontal = PagePadding, vertical = 12.dp),
        )
    }

    if (isTimeSheetOpen && form != null) {
        TimeSheet(form.timestamp, viewModel::setTimestamp, onDismiss = { isTimeSheetOpen = false })
    }
    if (isDiscardDialogOpen) {
        DiscardChangesDialog(onDismissRequest = { isDiscardDialogOpen = false }, onConfirm = onClose)
    }
}

/** Entering values while standing on the scale means not touching the phone for a while. */
@Composable
private fun KeepScreenOn() {
    val window = LocalActivity.current?.window ?: return
    DisposableEffect(window) {
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }
}

@Composable
private fun Fields(form: Form, viewModel: MeasurementFormViewModel, sharedViewModel: SharedViewModel) {
    val types by viewModel.types.collectAsStateWithLifecycle()
    val calculated by viewModel.calculated.collectAsStateWithLifecycle()
    val users by sharedViewModel.allUsers.collectAsStateWithLifecycle()
    val (comments, fields) = types.partition { it.key == MeasurementType.COMMENT }

    RowGroup {
        fields.forEach { type ->
            key(type.id) {
                when (type.inputType) {
                    InputFieldType.FLOAT, InputFieldType.INT ->
                        if (type.isDerived) CalculatedRow(type, calculated[type.id])
                        else NumberRow(type, form, viewModel)
                    InputFieldType.TEXT -> TextRow(type, form.texts[type.id].orEmpty()) { viewModel.setText(type, it) }
                    InputFieldType.IMAGE -> PhotoRow(type, form.texts[type.id], viewModel, sharedViewModel)
                    // The time is in the header, the user in its own row; the source cannot be changed.
                    InputFieldType.DATE, InputFieldType.TIME, InputFieldType.USER, InputFieldType.SOURCE -> Unit
                }
            }
        }
        if (users.size > 1) UserRow(users, form.userId, types.find { it.key == MeasurementType.USER }, viewModel::setUser)
        comments.forEach { type ->
            CommentRow(type, form.texts[type.id].orEmpty(), viewModel) { viewModel.setText(type, it) }
        }
    }
}

private val FieldRowPadding = PaddingValues(start = 16.dp, top = 4.dp, end = 8.dp, bottom = 4.dp)
private val TextFieldWidth = 176.dp

@Composable
private fun NumberRow(type: MeasurementType, form: Form, viewModel: MeasurementFormViewModel) {
    val name = type.getDisplayName(LocalContext.current)
    val text = form.texts[type.id].orEmpty()
    val problem = viewModel.problemOf(type, form)
    var isDialogOpen by rememberSaveable { mutableStateOf(false) }
    GroupRow(contentPadding = FieldRowPadding) {
        TypeIcon(type)
        RowLabel(name, problem?.plausibleRange, supportingColor = MaterialTheme.colorScheme.error)
        NumberStepper(
            text = if (type.unit == UnitType.ST) LocaleUtils.parseNumber(text)?.let { LocaleUtils.formatMeasurement(it, type.unit) } ?: "–" else text,
            unit = type.unit.displayName,
            label = name,
            onTextChange = { viewModel.setText(type, it) },
            onStep = { viewModel.step(type, it) },
            isInteger = type.inputType == InputFieldType.INT,
            isError = problem != null,
            muted = viewModel.isNew && type.key != MeasurementType.WEIGHT && form.isUntouched(type.id),
            onTextClick = if (type.unit == UnitType.ST) ({ isDialogOpen = true }) else null,
        )
    }
    if (isDialogOpen) {
        NumberInputDialog(
            title = stringResource(R.string.dialog_title_edit_value, name),
            initialValue = LocaleUtils.parseNumber(text)?.toString().orEmpty(),
            inputType = type.inputType,
            unit = type.unit,
            measurementIcon = type.icon,
            iconBackgroundColor = Color(type.color),
            onDismiss = { isDialogOpen = false },
            onConfirm = {
                viewModel.setText(type, it)
                isDialogOpen = false
            },
        )
    }
}

/** Stands where the numbers of the steppers stand. */
@Composable
private fun CalculatedRow(type: MeasurementType, value: Float?) {
    GroupRow(contentPadding = FieldRowPadding) {
        TypeIcon(type)
        RowLabel(type.getDisplayName(LocalContext.current))
        Text(
            text = value?.let { LocaleUtils.formatMeasurement(it, type.unit, computed = true) } ?: "–",
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(end = 48.dp).widthIn(min = StepperValueWidth),
        )
    }
}

@Composable
private fun PillTextField(text: String, onTextChange: (String) -> Unit, label: String, modifier: Modifier = Modifier) {
    BasicTextField(
        value = text,
        onValueChange = onTextChange,
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        singleLine = true,
        modifier = modifier
            .semantics { contentDescription = label }
            .height(48.dp)
            .background(MaterialTheme.colorScheme.surface, CircleShape)
            .padding(horizontal = 16.dp)
            .wrapContentHeight(),
    )
}

@Composable
private fun TextRow(type: MeasurementType, text: String, onTextChange: (String) -> Unit) {
    val name = type.getDisplayName(LocalContext.current)
    GroupRow(contentPadding = FieldRowPadding) {
        TypeIcon(type)
        RowLabel(name)
        PillTextField(text, onTextChange, name, Modifier.width(TextFieldWidth))
    }
}

@Composable
private fun UserRow(users: List<User>, userId: Int, type: MeasurementType?, onSelect: (Int) -> Unit) {
    var isSheetOpen by rememberSaveable { mutableStateOf(false) }
    val user = users.find { it.id == userId }
    ValueRow(
        title = stringResource(R.string.measurement_type_user),
        value = user?.name,
        leading = { if (type != null) TypeIcon(type) else user?.let { UserAvatar(it) } },
        trailing = { Icon(Icons.Default.KeyboardArrowDown, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
        onClick = { isSheetOpen = true },
    )
    if (isSheetOpen) {
        OptionSheet(
            title = stringResource(R.string.user_sheet_title),
            options = users,
            selected = user,
            onSelect = { onSelect(it.id) },
            onDismiss = { isSheetOpen = false },
            label = { it.name },
            leading = { UserAvatar(it) },
        )
    }
}

/** The comment with its tags, which show up once it is being written. */
@Composable
private fun CommentRow(type: MeasurementType, text: String, viewModel: MeasurementFormViewModel, onTextChange: (String) -> Unit) {
    val name = type.getDisplayName(LocalContext.current)
    var isWriting by rememberSaveable { mutableStateOf(false) }
    val chips = remember { BringIntoViewRequester() }
    val keyboardHeight = WindowInsets.ime.getBottom(LocalDensity.current)
    LaunchedEffect(isWriting, keyboardHeight) { if (isWriting) chips.bringIntoView() }
    GroupRow(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)) {
        TypeIcon(type)
        BasicTextField(
            value = text,
            onValueChange = onTextChange,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            decorationBox = { field ->
                if (text.isEmpty()) {
                    Text(name, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                field()
            },
            modifier = Modifier
                .weight(1f)
                .semantics { contentDescription = name }
                .onFocusChanged { if (it.isFocused) isWriting = true },
        )
    }
    if (isWriting) {
        TagChips(
            text = text,
            recentTags = viewModel.recentTags.collectAsStateWithLifecycle().value,
            onTextChange = onTextChange,
            modifier = Modifier.bringIntoViewRequester(chips),
        )
    }
}

private const val MAX_TAGS = 12

@Composable
private fun TagChips(
    text: String,
    recentTags: List<Pair<String, Int>>,
    onTextChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val suggestions = listOf(
        stringResource(R.string.comment_tag_training),
        stringResource(R.string.comment_tag_sick),
        stringResource(R.string.comment_tag_cycle),
        stringResource(R.string.comment_tag_vacation),
        stringResource(R.string.comment_tag_feast),
    )
    val tags = (recentTags.map { it.first } + suggestions).distinctBy { it.lowercase() }.take(MAX_TAGS)
    val used = MeasurementQueryUseCases.tagsIn(text).map { it.lowercase() }
    GroupRow(modifier = modifier) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            tags.forEach { tag ->
                FilterChip(
                    selected = tag.lowercase() in used,
                    onClick = { onTextChange(MeasurementQueryUseCases.toggleTag(text, tag)) },
                    label = { Text(tag) },
                )
            }
        }
    }
}

@Composable
private fun PhotoRow(type: MeasurementType, fileName: String?, viewModel: MeasurementFormViewModel, sharedViewModel: SharedViewModel) {
    val name = type.getDisplayName(LocalContext.current)
    var isSheetOpen by rememberSaveable { mutableStateOf(false) }
    var isStoring by remember { mutableStateOf(false) }
    GroupRow(contentPadding = FieldRowPadding) {
        TypeIcon(type)
        RowLabel(name)
        when {
            isStoring -> CircularProgressIndicator(Modifier.padding(end = 16.dp).size(24.dp))
            fileName != null -> MeasurementImageThumbnail(
                file = sharedViewModel.imageFile(fileName),
                contentDescription = stringResource(R.string.content_desc_photo, name),
                modifier = Modifier.padding(end = 8.dp),
                onClick = { isSheetOpen = true },
            )
            else -> Button(
                onClick = { isSheetOpen = true },
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    contentColor = MaterialTheme.colorScheme.primary,
                ),
                modifier = Modifier.width(TextFieldWidth).height(48.dp),
            ) { Text(stringResource(R.string.measurement_add_photo)) }
        }
    }
    PhotoSource(
        isOpen = isSheetOpen,
        hasPhoto = fileName != null,
        type = type,
        viewModel = viewModel,
        onDismiss = { isSheetOpen = false },
        onPicked = { uri ->
            isStoring = true
            if (!viewModel.setImage(type, uri)) sharedViewModel.showSnackbar(messageResId = R.string.error_saving_image)
            isStoring = false
        },
    )
}

/** Camera, gallery or no photo at all; the launchers stay registered while the sheet is closed. */
@Composable
private fun PhotoSource(
    isOpen: Boolean,
    hasPhoto: Boolean,
    type: MeasurementType,
    viewModel: MeasurementFormViewModel,
    onDismiss: () -> Unit,
    onPicked: suspend (Uri) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { isTaken ->
        val file = viewModel.photoInProgress?.takeIf { it.first == type.id }?.second ?: return@rememberLauncherForActivityResult
        viewModel.photoInProgress = null
        scope.launch {
            if (isTaken) onPicked(Uri.fromFile(file))
            file.delete()
        }
    }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch { onPicked(uri) }
    }
    if (!isOpen) return

    AppSheet(title = type.getDisplayName(context), onDismiss = onDismiss) {
        RowGroup {
            PhotoSourceRow(R.string.image_take_photo, Icons.Default.PhotoCamera) {
                onDismiss()
                val file = File(File(context.cacheDir, "camera").apply { mkdirs() }, "${UUID.randomUUID()}.jpg")
                viewModel.photoInProgress = type.id to file
                camera.launch(FileProvider.getUriForFile(context, "${context.packageName}.file_provider", file))
            }
            PhotoSourceRow(R.string.image_choose_from_gallery, Icons.Default.PhotoLibrary) {
                onDismiss()
                gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            }
            if (hasPhoto) {
                PhotoSourceRow(R.string.image_remove_photo, Icons.Default.Delete) {
                    onDismiss()
                    viewModel.setText(type, "")
                }
            }
        }
    }
}

@Composable
private fun PhotoSourceRow(titleResId: Int, icon: ImageVector, onClick: () -> Unit) =
    ValueRow(stringResource(titleResId), leading = { Icon(icon, contentDescription = null) }, onClick = onClick)

@Composable
private fun TimeSheet(timestamp: Long, onChange: (Long) -> Unit, onDismiss: () -> Unit) {
    var isDateDialogOpen by rememberSaveable { mutableStateOf(false) }
    var isTimeDialogOpen by rememberSaveable { mutableStateOf(false) }
    val color = MaterialTheme.colorScheme.secondaryContainer

    AppSheet(title = LocaleUtils.formatMoment(timestamp), onDismiss = onDismiss) {
        RowGroup {
            ValueRow(
                title = stringResource(R.string.label_date),
                value = LocaleUtils.toLocalDate(timestamp).format(LocaleUtils.dateFormatter("dMMMMy")),
                onClick = { isDateDialogOpen = true },
            )
            ValueRow(
                title = stringResource(R.string.label_time),
                value = LocaleUtils.formatTime(timestamp),
                onClick = { isTimeDialogOpen = true },
            )
        }
        PrimaryButton(stringResource(R.string.form_done), onClick = onDismiss)
    }
    if (isDateDialogOpen) {
        DateInputDialog(
            title = stringResource(R.string.label_date),
            initialTimestamp = timestamp,
            measurementIcon = MeasurementTypeIcon.IC_DATE,
            iconBackgroundColor = color,
            onDismiss = { isDateDialogOpen = false },
            onConfirm = onChange,
        )
    }
    if (isTimeDialogOpen) {
        TimeInputDialog(
            title = stringResource(R.string.label_time),
            initialTimestamp = timestamp,
            measurementIcon = MeasurementTypeIcon.IC_TIME,
            iconBackgroundColor = color,
            onDismiss = { isTimeDialogOpen = false },
            onConfirm = onChange,
        )
    }
}
