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
package com.health.openscale.ui.screen.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.health.openscale.R
import com.health.openscale.core.data.InputFieldType
import com.health.openscale.core.data.MeasurementType
import com.health.openscale.core.data.MeasurementTypeIcon
import com.health.openscale.core.data.UnitType
import com.health.openscale.core.utils.CalculationUtils
import com.health.openscale.core.utils.LocaleUtils
import com.health.openscale.ui.components.MeasurementIcon
import com.health.openscale.ui.navigation.Routes
import com.health.openscale.ui.screen.components.AppPage
import com.health.openscale.ui.screen.components.AppSheet
import com.health.openscale.ui.screen.components.HeaderAction
import com.health.openscale.ui.screen.components.HeaderSubtitle
import com.health.openscale.ui.screen.components.OptionSheet
import com.health.openscale.ui.screen.components.PageColumn
import com.health.openscale.ui.screen.components.PageMaxWidth
import com.health.openscale.ui.screen.components.PagePadding
import com.health.openscale.ui.screen.components.PillTextField
import com.health.openscale.ui.screen.components.PrimaryButton
import com.health.openscale.ui.screen.components.RadioRow
import com.health.openscale.ui.screen.components.RowGroup
import com.health.openscale.ui.screen.components.SectionTitle
import com.health.openscale.ui.screen.components.SegmentedChoice
import com.health.openscale.ui.screen.components.TextSheet
import com.health.openscale.ui.screen.components.TypeIcon
import com.health.openscale.ui.screen.components.ValueRow
import com.health.openscale.ui.screen.components.displayText
import com.health.openscale.ui.shared.SharedViewModel

/**
 * Everything that can be set for one type. Changes to a stored type apply at once; a new one is
 * stored with the button at the bottom.
 *
 * @param typeId -1 for a new type.
 */
@Composable
fun MeasurementTypeDetailScreen(
    typeId: Int,
    navController: NavController,
    sharedViewModel: SharedViewModel,
    settingsViewModel: SettingsViewModel,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val types by sharedViewModel.measurementTypes.collectAsStateWithLifecycle()
    val isNew = typeId == -1
    var draft by rememberSaveable(stateSaver = DraftSaver) {
        mutableStateOf(MeasurementType(color = colorPickerPalette.first().toArgb(), isPinned = true))
    }
    val type = if (isNew) draft else types.find { it.id == typeId } ?: return
    var isDeleteDialogOpen by rememberSaveable { mutableStateOf(false) }

    fun edit(change: (MeasurementType) -> MeasurementType) {
        if (isNew) draft = change(draft) else settingsViewModel.editMeasurementTypes(listOf(type), change)
    }

    AppPage(
        title = if (isNew) stringResource(R.string.measurement_type_detail_title_add) else type.getDisplayName(context),
        subtitle = if (type.isDeviceOwned()) ({ HeaderSubtitle(stringResource(R.string.measurement_type_from_scale)) }) else null,
        onBack = onBack,
        closeInsteadOfBack = isNew,
        actions = {
            if (!isNew && !type.isBuiltIn()) {
                HeaderAction(Icons.Outlined.Delete, stringResource(R.string.content_desc_delete_type)) { isDeleteDialogOpen = true }
            }
        },
    ) {
        PageColumn(Modifier.weight(1f)) {
            if (isNew) {
                val label = stringResource(R.string.measurement_type_label_name)
                PillTextField(
                    text = type.name.orEmpty(),
                    onTextChange = { name -> edit { it.copy(name = name) } },
                    label = label,
                    placeholder = label,
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            // The weight leads every page, so there is nothing to choose.
            if (type.key != MeasurementType.WEIGHT) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionTitle(stringResource(R.string.measurement_type_visibility))
                    SegmentedChoice(
                        options = TypeVisibility.entries,
                        selected = type.visibility,
                        onSelect = { visibility -> edit { it.with(visibility) } },
                        label = { stringResource(it.labelResId) },
                    )
                }
            }
            RowGroup {
                if (!isNew && !type.isBuiltIn()) NameRow(type, ::edit)
                IconAndColorRow(type, ::edit)
                InputTypeRow(type, isNew, ::edit)
                UnitRow(type, isNew, settingsViewModel, ::edit)
                if (!isNew) {
                    FormulaRow(type, sharedViewModel) { navController.navigate(Routes.measurementTypeFormula(type.id)) }
                    if (type.isNumeric) {
                        ValueRow(
                            title = stringResource(R.string.display_normal_range),
                            value = normalRangeText(type, sharedViewModel),
                            onClick = { navController.navigate(Routes.measurementTypeEvaluation(type.id)) },
                        )
                    }
                    CsvColumnRow(type, types, ::edit)
                }
            }
        }
        if (isNew) {
            PrimaryButton(
                text = stringResource(R.string.report_save),
                enabled = !type.name.isNullOrBlank(),
                onClick = {
                    settingsViewModel.addMeasurementType(
                        type.copy(name = type.name?.trim(), displayOrder = (types.maxOfOrNull { it.displayOrder } ?: 0) + 1)
                    )
                    onBack()
                },
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .widthIn(max = PageMaxWidth)
                    .padding(horizontal = PagePadding, vertical = 12.dp),
            )
        }
    }

    if (isDeleteDialogOpen) {
        DeleteTypeDialog(listOf(type), onDismiss = { isDeleteDialogOpen = false }) {
            settingsViewModel.deleteMeasurementType(type)
            onBack()
        }
    }
}

private val DraftSaver = listSaver<MeasurementType, Any>(
    save = { listOf(it.name.orEmpty(), it.color, it.icon.name, it.unit.name, it.inputType.name, it.visibility.name) },
    restore = { (name, color, icon, unit, inputType, visibility) ->
        MeasurementType(
            name = name as String,
            color = color as Int,
            icon = MeasurementTypeIcon.valueOf(icon as String),
            unit = UnitType.valueOf(unit as String),
            inputType = InputFieldType.valueOf(inputType as String),
        ).with(TypeVisibility.valueOf(visibility as String))
    },
)

private operator fun <T> List<T>.component6(): T = this[5]

private typealias EditType = ((MeasurementType) -> MeasurementType) -> Unit

@Composable
private fun NameRow(type: MeasurementType, edit: EditType) {
    val title = stringResource(R.string.measurement_type_label_name)
    val name = type.getDisplayName(LocalContext.current)
    var isOpen by rememberSaveable { mutableStateOf(false) }
    ValueRow(title, value = name, onClick = { isOpen = true })
    if (isOpen) {
        TextSheet(title, name, onDismiss = { isOpen = false }, onSave = { newName -> edit { it.copy(name = newName) } })
    }
}

@Composable
private fun InputTypeRow(type: MeasurementType, isNew: Boolean, edit: EditType) {
    val numbersAndTexts = listOf(InputFieldType.FLOAT, InputFieldType.INT, InputFieldType.TEXT, InputFieldType.DATE, InputFieldType.TIME)
    val options = when {
        type.isBuiltIn() || type.isDeviceOwned() -> return
        isNew -> numbersAndTexts + InputFieldType.IMAGE
        // Its values are file names, which no other kind can read.
        type.inputType == InputFieldType.IMAGE -> return
        else -> numbersAndTexts
    }
    val title = stringResource(R.string.measurement_type_label_input_type)
    var isOpen by rememberSaveable { mutableStateOf(false) }
    ValueRow(title, value = stringResource(type.inputType.labelResId), onClick = { isOpen = true })
    if (isOpen) {
        OptionSheet(
            title = title,
            options = options,
            selected = type.inputType,
            onSelect = { inputType ->
                edit {
                    val changed = it.copy(inputType = inputType)
                    changed.copy(
                        unit = if (changed.isNumeric) it.unit else UnitType.NONE,
                        icon = if (it.icon == it.inputType.usualIcon) inputType.usualIcon else it.icon,
                    )
                }
            },
            onDismiss = { isOpen = false },
            label = { stringResource(it.labelResId) },
        )
    }
}

private val InputFieldType.labelResId: Int
    get() = when (this) {
        InputFieldType.FLOAT -> R.string.input_type_number
        InputFieldType.INT -> R.string.input_type_whole_number
        InputFieldType.TEXT -> R.string.input_type_text
        InputFieldType.DATE -> R.string.label_date
        InputFieldType.TIME -> R.string.label_time
        InputFieldType.USER -> R.string.measurement_type_user
        InputFieldType.IMAGE -> R.string.measurement_type_photo
        InputFieldType.SOURCE -> R.string.measurement_type_source
    }

private val InputFieldType.usualIcon: MeasurementTypeIcon
    get() = when (this) {
        InputFieldType.TEXT -> MeasurementTypeIcon.IC_M_NOTES
        InputFieldType.DATE -> MeasurementTypeIcon.IC_DATE
        InputFieldType.TIME -> MeasurementTypeIcon.IC_TIME
        InputFieldType.IMAGE -> MeasurementTypeIcon.IC_PHOTO
        else -> MeasurementTypeIcon.IC_DEFAULT
    }

@Composable
private fun UnitRow(type: MeasurementType, isNew: Boolean, settingsViewModel: SettingsViewModel, edit: EditType) {
    // Stored values can only be converted within a family (kg/lb/st, cm/in).
    val units = when {
        !type.isNumeric -> return
        isNew -> UnitType.entries
        else -> type.key?.allowedUnitTypes ?: type.unit.convertibleUnits()
    }
    if (units.size < 2) return
    val title = stringResource(R.string.measurement_type_label_unit)
    var isOpen by rememberSaveable { mutableStateOf(false) }
    var unitToConfirm by rememberSaveable { mutableStateOf<UnitType?>(null) }

    ValueRow(title, value = unitLabel(type.unit), onClick = { isOpen = true })
    if (isOpen) {
        OptionSheet(
            title = title,
            options = units,
            selected = type.unit,
            onSelect = { unit ->
                when {
                    isNew -> edit { it.copy(unit = unit) }
                    unit != type.unit -> unitToConfirm = unit
                }
            },
            onDismiss = { isOpen = false },
            label = { unitLabel(it) },
        )
    }
    unitToConfirm?.let { unit ->
        AlertDialog(
            onDismissRequest = { unitToConfirm = null },
            title = { Text(stringResource(R.string.measurement_type_dialog_confirm_unit_change_title)) },
            text = {
                val name = type.getDisplayName(LocalContext.current)
                Text(stringResource(R.string.measurement_type_dialog_confirm_unit_change_message, name, unitLabel(type.unit), unitLabel(unit)))
            },
            confirmButton = {
                TextButton(onClick = {
                    unitToConfirm = null
                    settingsViewModel.updateMeasurementTypeWithConversion(type, type.copy(unit = unit))
                }) { Text(stringResource(R.string.confirm_button)) }
            },
            dismissButton = {
                TextButton(onClick = { unitToConfirm = null }) { Text(stringResource(R.string.cancel_button)) }
            },
        )
    }
}

@Composable
private fun unitLabel(unit: UnitType): String = unit.displayName.ifEmpty { stringResource(R.string.evaluation_none) }

@Composable
private fun FormulaRow(type: MeasurementType, sharedViewModel: SharedViewModel, onClick: () -> Unit) {
    val formulas by sharedViewModel.selectedFormulas.collectAsStateWithLifecycle(null)
    val formula = formulas?.of(type.key) ?: return
    ValueRow(stringResource(R.string.formula_title), value = formula.displayName(LocalContext.current), onClick = onClick)
}

/** The header the type exports under. Only the one of an own type is free; the others are what makes an export readable elsewhere. */
@Composable
private fun CsvColumnRow(type: MeasurementType, types: List<MeasurementType>, edit: EditType) {
    val title = stringResource(R.string.measurement_type_label_csv_column)
    val column = MeasurementType.identityColumnKey(type.identity)
    var isOpen by rememberSaveable { mutableStateOf(false) }
    ValueRow(title, value = column, onClick = if (type.isUserOwned()) ({ isOpen = true }) else null)
    if (isOpen) {
        val taken = types.filter { it.id != type.id && it.identity.isNotBlank() }
            .map { MeasurementType.identityColumnKey(it.identity) }
            .toSet()
        TextSheet(
            title = title,
            initialText = column,
            onDismiss = { isOpen = false },
            onSave = { text ->
                MeasurementType.userIdentityFrom(text, taken)?.let { identity -> edit { it.copy(identity = identity) } }
            },
            error = { text ->
                stringResource(R.string.measurement_type_csv_column_taken)
                    .takeIf { text.isNotBlank() && MeasurementType.userIdentityFrom(text, taken) == null }
            },
        )
    }
}

@Composable
private fun IconAndColorRow(type: MeasurementType, edit: EditType) {
    val title = stringResource(R.string.measurement_type_icon_and_color)
    var isOpen by rememberSaveable { mutableStateOf(false) }
    ValueRow(title, trailing = { TypeIcon(type) }, onClick = { isOpen = true })
    if (!isOpen) return

    val tabs = listOf(R.string.measurement_type_label_icon, R.string.measurement_type_label_color)
    var tab by rememberSaveable { mutableIntStateOf(tabs.first()) }
    AppSheet(title = title, onDismiss = { isOpen = false }, scrollable = false) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            TypeIcon(type, size = 56.dp)
            SegmentedChoice(tabs, tab, onSelect = { tab = it }, label = { stringResource(it) })
        }
        LazyVerticalGrid(GridCells.Adaptive(52.dp), Modifier.height(PickerHeight), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (tab == tabs.first()) {
                items(MeasurementTypeIcon.entries.distinctBy { it.resource }) { icon ->
                    val isSelected = icon == type.icon
                    PickerCell(isSelected, if (isSelected) Color(type.color) else Color.Transparent, { edit { it.copy(icon = icon) } }) {
                        MeasurementIcon(icon.resource, size = 26.dp, tint = if (isSelected) Color.Black else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            } else {
                items((colorPickerPalette + Color(type.color)).distinct()) { color ->
                    val isSelected = color.toArgb() == type.color
                    PickerCell(isSelected, color, { edit { it.copy(color = color.toArgb()) } }) {
                        if (isSelected) Icon(Icons.Default.Check, contentDescription = null, tint = if (color.luminance() < 0.18f) Color.White else Color.Black)
                    }
                }
            }
        }
    }
}

private val PickerHeight = 400.dp

@Composable
private fun PickerCell(isSelected: Boolean, color: Color, onClick: () -> Unit, content: @Composable () -> Unit) {
    Box(Modifier.height(52.dp), contentAlignment = Alignment.Center) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(color)
                // Keeps colours visible that are close to the background.
                .border(1.dp, if (color == Color.Transparent) color else MaterialTheme.colorScheme.outlineVariant, CircleShape)
                .selectable(selected = isSelected, role = Role.RadioButton, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) { content() }
    }
}

val colorPickerPalette: List<Color> = listOf(
    Color(0xFF7E57C2), Color(0xFFFFCA28), Color(0xFFEF5350), Color(0xFF29B6F6),
    Color(0xFF66BB6A), Color(0xFF4DBAC0), Color(0xFFBDBDBD), Color(0xFF78909C),
    Color(0xFFFFA726), Color(0xFFFF7043), Color(0xFF5C6BC0), Color(0xFFD84315),
    Color(0xFF8E24AA), Color(0xFFA1887F), Color(0xFFEC407A), Color(0xFFB0BEC5),
    Color(0xFFFFF59D), Color(0xFFFFE082), Color(0xFFFFCC80), Color(0xFFFB8C00),
    Color(0xFFAB47BC), Color(0xFF26A69A), Color(0xFF4CAF50), Color(0xFFE0E0E0),
    Color(0xFF9E9E9E), Color(0xFF757575), Color(0xFFF57900), Color(0xFF8AE234),
    Color(0xFF729FCF), Color(0xFFAD7FA8), Color(0xFF000000), Color(0xFFFFFFFF)
)

/** Picks how a type is calculated, each formula with what it says about the selected user today. */
@Composable
fun MeasurementTypeFormulaScreen(
    typeId: Int,
    sharedViewModel: SharedViewModel,
    settingsViewModel: SettingsViewModel,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val types by sharedViewModel.measurementTypes.collectAsStateWithLifecycle()
    val type = types.find { it.id == typeId } ?: return
    val formulas by sharedViewModel.selectedFormulas.collectAsStateWithLifecycle(null)
    val selected = formulas?.of(type.key)
    val previews by remember(type) { sharedViewModel.formulaPreviews(type) }.collectAsStateWithLifecycle(emptyList())
    val values by sharedViewModel.currentValues.collectAsStateWithLifecycle()
    val weight = values?.values?.find { it.type.key == MeasurementType.WEIGHT }?.displayText()

    AppPage(
        title = stringResource(R.string.formula_title),
        subtitle = { HeaderSubtitle(type.getDisplayName(context)) },
        onBack = onBack,
    ) {
        PageColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            PersonLine(sharedViewModel) {
                if (weight != null) Text(stringResource(R.string.formula_at_weight, weight), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            RowGroup(Modifier.selectableGroup()) {
                previews.forEach { preview ->
                    RadioRow(
                        title = preview.option.displayName(context),
                        supporting = preview.option.shortDescription(context),
                        value = when {
                            preview.missing.isNotEmpty() ->
                                stringResource(R.string.formula_value_missing, preview.missing.map { stringResource(it.nameResId) }.joinToString())
                            weight == null -> null
                            else -> preview.value?.let { LocaleUtils.formatMeasurement(it, type.unit, computed = true) } ?: "–"
                        },
                        selected = preview.option == selected,
                        onClick = {
                            if (selected != null && preview.option != selected) {
                                settingsViewModel.selectFormula(type, preview.option)
                                sharedViewModel.showSnackbar(
                                    messageResId = R.string.formula_applies_from_next,
                                    actionLabelResId = R.string.action_undo,
                                    onAction = { settingsViewModel.selectFormula(type, selected) },
                                )
                            }
                        },
                    )
                }
            }
        }
    }
}

/** Whom the numbers of a page are about. */
@Composable
fun PersonLine(sharedViewModel: SharedViewModel, trailing: @Composable () -> Unit) {
    val user by sharedViewModel.selectedUser.collectAsStateWithLifecycle()
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        user?.let {
            val age = CalculationUtils.ageOn(System.currentTimeMillis(), it.birthDate)
            Text("${it.name}, ${LocaleUtils.formatAge(age)}", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        trailing()
    }
}
