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
package com.health.openscale.ui.screen.settings

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.outlined.Info
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.health.openscale.R
import com.health.openscale.core.data.BmrFormulaOption
import com.health.openscale.core.data.BodyFatFormulaOption
import com.health.openscale.core.data.BodyWaterFormulaOption
import com.health.openscale.core.data.Evaluation
import com.health.openscale.core.data.InputFieldType
import com.health.openscale.core.data.LbmFormulaOption
import com.health.openscale.core.data.MeasurementType
import com.health.openscale.core.data.MeasurementTypeIcon
import com.health.openscale.core.data.UnitType
import com.health.openscale.ui.components.MeasurementIcon
import com.health.openscale.ui.shared.SharedViewModel
import com.health.openscale.ui.screen.dialog.ColorPickerDialog
import com.health.openscale.ui.screen.dialog.IconPickerDialog
import com.health.openscale.ui.navigation.Routes
import com.health.openscale.ui.shared.TopBarAction
import kotlinx.coroutines.launch
import kotlin.text.lowercase

private sealed interface PendingDialog {
    data class UnitChange(val from: UnitType, val to: UnitType) : PendingDialog
    data class FormulaOnBodyFat(val option: BodyFatFormulaOption) : PendingDialog
    data class FormulaOnBodyWater(val option: BodyWaterFormulaOption) : PendingDialog
    data class FormulaOnLBM(val option: LbmFormulaOption) : PendingDialog
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MeasurementTypeDetailScreen(
    navController: NavController,
    typeId: Int,
    sharedViewModel: SharedViewModel,
    settingsViewModel: SettingsViewModel,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val measurementTypes by sharedViewModel.measurementTypes.collectAsState()
    val originalExistingType = remember(measurementTypes, typeId) {
        measurementTypes.find { it.id == typeId }
    }
    val isEdit = typeId != -1

    // The predefined key behind the edited row — null for a new type and for every
    // ble.*/user.* row. It constrains units and input types; a custom type is free.
    val editedKey: MeasurementType.Key<*>? = remember(originalExistingType, isEdit) {
        if (isEdit) originalExistingType?.key else null
    }

    // Once saved, a type stays inside its unit family (kg/lb/st, cm/inch): stored values and
    // own normal ranges can only be converted within it. A handler-contributed type also keeps
    // the input type its protocol writes — switching it would make every future reading load
    // into a column nothing reads. Expressed as allowed lists, which the existing plumbing below
    // already renders as hidden dropdowns once there is nothing left to choose.
    val allowedUnitsForKey = remember(editedKey, originalExistingType, isEdit) {
        when {
            editedKey != null -> editedKey.allowedUnitTypes
            isEdit && originalExistingType != null -> originalExistingType.unit.convertibleUnits()
            else -> UnitType.entries.toList()
        }
    }
    // IMAGE is only offered for a new type: its values are file names, which no other input
    // type can read, and switching away would leave the stored photos unreachable.
    val allowedInputTypesForKey = remember(editedKey, originalExistingType, isEdit) {
        val customTypes = listOf(
            InputFieldType.FLOAT, InputFieldType.INT, InputFieldType.TEXT,
            InputFieldType.DATE, InputFieldType.TIME
        )
        when {
            editedKey != null -> editedKey.allowedInputTypes
            originalExistingType?.isDeviceOwned() == true -> listOf(originalExistingType.inputType)
            originalExistingType?.inputType == InputFieldType.IMAGE -> listOf(InputFieldType.IMAGE)
            isEdit -> customTypes
            else -> customTypes + InputFieldType.IMAGE
        }
    }

    // The CSV column is the user-facing side of a user-created type's identity. One value
    // answers both questions: null means the column is not free, and when it is, this is
    // exactly the identity that gets saved.
    val isUserOwnedType = originalExistingType?.isUserOwned() == true
    var csvColumnKey by rememberSaveable(originalExistingType?.identity) {
        mutableStateOf(
            originalExistingType?.identity
                ?.takeIf { it.isNotBlank() }
                ?.let { MeasurementType.identityColumnKey(it) }
                .orEmpty()
        )
    }
    val takenColumnKeys = remember(measurementTypes, typeId) {
        measurementTypes.filter { it.id != typeId && it.identity.isNotBlank() }
            .map { MeasurementType.identityColumnKey(it.identity) }
            .toSet()
    }
    val claimedIdentity = remember(csvColumnKey, takenColumnKeys) {
        MeasurementType.userIdentityFrom(csvColumnKey, takenColumnKeys)
    }

    var name by rememberSaveable { mutableStateOf(originalExistingType?.getDisplayName(context).orEmpty()) }
    var selectedUnit by rememberSaveable {
        val u = originalExistingType?.unit
        mutableStateOf(if (u != null && u in allowedUnitsForKey) u else allowedUnitsForKey.firstOrNull() ?: UnitType.NONE)
    }
    var selectedInputType by rememberSaveable {
        val itp = originalExistingType?.inputType
        mutableStateOf(if (itp != null && itp in allowedInputTypesForKey) itp else allowedInputTypesForKey.firstOrNull() ?: InputFieldType.FLOAT)
    }
    var selectedColor by rememberSaveable { mutableStateOf(originalExistingType?.color ?: 0xFFFFA726.toInt()) }
    var selectedIcon by rememberSaveable { mutableStateOf(originalExistingType?.icon ?: MeasurementTypeIcon.IC_DEFAULT) }
    var isEnabled by rememberSaveable { mutableStateOf(originalExistingType?.isEnabled ?: true) }
    var isPinned by rememberSaveable { mutableStateOf(originalExistingType?.isPinned ?: false) }
    var isOnRightYAxis by rememberSaveable { mutableStateOf(originalExistingType?.isOnRightYAxis ?: false) }
    var evaluationOverride by rememberSaveable(
        stateSaver = Saver(save = { EvaluationScreenResult.encode(it) }, restore = { EvaluationScreenResult.decode(it) })
    ) { mutableStateOf(originalExistingType?.evaluationOverride) }
    val ownEntry = remember { navController.currentBackStackEntry }
    LaunchedEffect(ownEntry) {
        val handle = ownEntry?.savedStateHandle ?: return@LaunchedEffect
        handle.getStateFlow<String?>(EvaluationScreenResult.OUT, null).collect { result ->
            if (result != null) {
                evaluationOverride = EvaluationScreenResult.decode(result)
                handle.remove<String>(EvaluationScreenResult.OUT)
            }
        }
    }
    // Restored after returning from a sub-screen: the stored row must not overwrite the edits.
    var seeded by rememberSaveable { mutableStateOf(false) }

    val bodyFatFormulaOption by sharedViewModel.selectedBodyFatFormula.collectAsState(BodyFatFormulaOption.OFF)
    val bodyWaterFormulaOption by sharedViewModel.selectedBodyWaterFormula.collectAsState(BodyWaterFormulaOption.OFF)
    val lbmFormulaOption by sharedViewModel.selectedLbmFormula.collectAsState(LbmFormulaOption.OFF)
    val bmrFormulaOption by sharedViewModel.selectedBmrFormula.collectAsState(BmrFormulaOption.MIFFLIN_ST_JEOR)

    var bodyFatFormulaPick by rememberSaveable { mutableStateOf<BodyFatFormulaOption?>(null) }
    val bodyFatFormula by remember { derivedStateOf { bodyFatFormulaPick ?: bodyFatFormulaOption } }
    var bodyWaterFormulaPick by rememberSaveable { mutableStateOf<BodyWaterFormulaOption?>(null) }
    val bodyWaterFormula by remember { derivedStateOf { bodyWaterFormulaPick ?: bodyWaterFormulaOption } }
    var lbmFormulaPick by rememberSaveable { mutableStateOf<LbmFormulaOption?>(null) }
    val lbmFormula by remember { derivedStateOf { lbmFormulaPick ?: lbmFormulaOption } }
    var bmrFormulaPick by rememberSaveable { mutableStateOf<BmrFormulaOption?>(null) }
    val bmrFormula by remember { derivedStateOf { bmrFormulaPick ?: bmrFormulaOption } }

    var formulaInfoTitle by remember { mutableStateOf<String?>(null) }
    var formulaInfoText by remember { mutableStateOf<String?>(null) }

    var pendingDialog by remember { mutableStateOf<PendingDialog?>(null) }

    var expandedUnit by remember { mutableStateOf(false) }
    var expandedInputType by remember { mutableStateOf(false) }
    var showColorPicker by remember { mutableStateOf(false) }
    var showIconPicker by remember { mutableStateOf(false) }

    val titleEdit = stringResource(R.string.measurement_type_detail_title_edit)
    val titleAdd = stringResource(R.string.measurement_type_detail_title_add)

    val unitDropdownEnabled by remember(allowedUnitsForKey) { derivedStateOf { allowedUnitsForKey.size > 1 } }
    val inputTypeDropdownEnabled by remember(allowedInputTypesForKey) { derivedStateOf { allowedInputTypesForKey.size > 1 } }

    LaunchedEffect(originalExistingType, allowedUnitsForKey) {
        if (!seeded) originalExistingType?.unit?.let { if (it in allowedUnitsForKey && it != selectedUnit) selectedUnit = it }
        if (allowedUnitsForKey.isNotEmpty() && selectedUnit !in allowedUnitsForKey) selectedUnit = allowedUnitsForKey.first()
        if (allowedUnitsForKey.isEmpty() && selectedUnit != UnitType.NONE) selectedUnit = UnitType.NONE
    }
    LaunchedEffect(originalExistingType, allowedInputTypesForKey) {
        if (!seeded) originalExistingType?.inputType?.let { if (it in allowedInputTypesForKey && it != selectedInputType) selectedInputType = it }
        if (allowedInputTypesForKey.isNotEmpty() && selectedInputType !in allowedInputTypesForKey) selectedInputType = allowedInputTypesForKey.first()
        if (allowedInputTypesForKey.isEmpty()) selectedInputType = InputFieldType.FLOAT
    }
    LaunchedEffect(originalExistingType) {
        if (originalExistingType != null || !isEdit) seeded = true
    }

    LaunchedEffect(Unit) {
        sharedViewModel.setTopBarTitle(if (isEdit) titleEdit else titleAdd)
        sharedViewModel.setTopBarAction(
            TopBarAction(icon = Icons.Default.Save, onClick = {
                if (name.isBlank()) {
                    Toast.makeText(context, R.string.toast_enter_valid_data, Toast.LENGTH_SHORT).show()
                    return@TopBarAction
                }

                if (isUserOwnedType && claimedIdentity == null) {
                    Toast.makeText(context, R.string.measurement_type_csv_column_taken, Toast.LENGTH_SHORT).show()
                    return@TopBarAction
                }

                val derivedForType = when (editedKey) {
                    MeasurementType.BODY_FAT -> bodyFatFormula != BodyFatFormulaOption.OFF
                    MeasurementType.WATER    -> bodyWaterFormula != BodyWaterFormulaOption.OFF
                    MeasurementType.LBM      -> lbmFormula != LbmFormulaOption.OFF
                    else -> originalExistingType?.isDerived ?: false
                }

                val updatedType = MeasurementType(
                    id = originalExistingType?.id ?: 0,
                    name = name,
                    icon = selectedIcon,
                    color = selectedColor,
                    unit = if (selectedInputType == InputFieldType.IMAGE) UnitType.NONE else selectedUnit,
                    inputType = selectedInputType,
                    displayOrder = originalExistingType?.displayOrder ?: measurementTypes.size,
                    isEnabled = isEnabled,
                    isPinned = isPinned,
                    // A user-owned type carries the (possibly edited) CSV column back as
                    // its identity; everything else travels untouched — a brand-new type
                    // leaves it blank and MeasurementTypeCrudUseCases assigns the user.*
                    // one, predefined and ble.* identities are frozen in the use case.
                    identity = if (isUserOwnedType) claimedIdentity.orEmpty()
                               else originalExistingType?.identity.orEmpty(),
                    isDerived = derivedForType,
                    isOnRightYAxis = isOnRightYAxis,
                    evaluationOverride = evaluationOverride,
                )

                scope.launch {
                    when (editedKey) {
                        MeasurementType.BODY_FAT -> if (bodyFatFormula != bodyFatFormulaOption) sharedViewModel.setSelectedBodyFatFormula(bodyFatFormula)
                        MeasurementType.WATER    -> if (bodyWaterFormula != bodyWaterFormulaOption) sharedViewModel.setSelectedBodyWaterFormula(bodyWaterFormula)
                        MeasurementType.LBM      -> if (lbmFormula != lbmFormulaOption) sharedViewModel.setSelectedLbmFormula(lbmFormula)
                        MeasurementType.BMR      -> if (bmrFormula != bmrFormulaOption) sharedViewModel.setSelectedBmrFormula(bmrFormula)
                        else -> Unit
                    }
                }

                val unitChanged = isEdit && (originalExistingType?.unit != selectedUnit)
                val needsConversion =
                    unitChanged &&
                            (originalExistingType?.inputType == InputFieldType.FLOAT) &&
                            (selectedInputType == InputFieldType.FLOAT)

                if (isEdit && originalExistingType != null) {
                    if (needsConversion) {
                        settingsViewModel.updateMeasurementTypeWithConversion(
                            originalType = originalExistingType,
                            updatedType = updatedType
                        )
                    } else {
                        settingsViewModel.updateMeasurementType(updatedType)
                    }
                    navController.popBackStack()
                } else {
                    settingsViewModel.addMeasurementType(updatedType)
                    navController.popBackStack()
                }
            })
        )
    }

    fun requestFormulaChange(newValue: Any) {
        val turningOn = when (newValue) {
            is BodyFatFormulaOption   -> newValue != BodyFatFormulaOption.OFF
            is BodyWaterFormulaOption -> newValue != BodyWaterFormulaOption.OFF
            is LbmFormulaOption       -> newValue != LbmFormulaOption.OFF
            else -> false
        }
        if (turningOn) {
            pendingDialog = when (newValue) {
                is BodyFatFormulaOption   -> PendingDialog.FormulaOnBodyFat(newValue)
                is BodyWaterFormulaOption -> PendingDialog.FormulaOnBodyWater(newValue)
                is LbmFormulaOption       -> PendingDialog.FormulaOnLBM(newValue)
                else -> null
            }
        } else {
            when (newValue) {
                is BodyFatFormulaOption   -> { bodyFatFormulaPick = newValue; }
                is BodyWaterFormulaOption -> { bodyWaterFormulaPick = newValue; }
                is LbmFormulaOption       -> { lbmFormulaPick = newValue; }
            }
        }
    }

    pendingDialog?.let { dlg ->
        val titleId = when (dlg) {
            is PendingDialog.UnitChange -> R.string.measurement_type_dialog_confirm_unit_change_title
            is PendingDialog.FormulaOnBodyFat,
            is PendingDialog.FormulaOnBodyWater,
            is PendingDialog.FormulaOnLBM -> R.string.formula_warning_title
        }

        val message = when (dlg) {
            is PendingDialog.UnitChange -> {
                val typeName = (originalExistingType?.getDisplayName(context) ?: name)
                val fromName = selectedUnit.displayName.lowercase().replaceFirstChar { it.uppercase() }
                val toName   = dlg.to.displayName.lowercase().replaceFirstChar { it.uppercase() }
                stringResource(
                    R.string.measurement_type_dialog_confirm_unit_change_message,
                    typeName, fromName, toName
                )
            }
            is PendingDialog.FormulaOnBodyFat,
            is PendingDialog.FormulaOnBodyWater,
            is PendingDialog.FormulaOnLBM -> {
                stringResource(R.string.formula_warning_message)
            }
        }

        AlertDialog(
            onDismissRequest = { pendingDialog = null },
            icon= {
                Icon(
                    imageVector = Icons.Outlined.Warning,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(20.dp)
                )
            },
            title = {
                Text(
                    text = stringResource(titleId),
                    style = MaterialTheme.typography.titleLarge
                )
            },
            text = {
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        when (dlg) {
                            is PendingDialog.UnitChange -> {
                                selectedUnit = dlg.to
                            }
                            is PendingDialog.FormulaOnBodyFat -> {
                                bodyFatFormulaPick = dlg.option
                            }
                            is PendingDialog.FormulaOnBodyWater -> {
                                bodyWaterFormulaPick = dlg.option
                            }
                            is PendingDialog.FormulaOnLBM -> {
                                lbmFormulaPick = dlg.option
                            }
                        }
                        pendingDialog = null
                    },
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error
                    )
                ) {
                    Text(stringResource(R.string.confirm_button))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDialog = null }) {
                    Text(stringResource(R.string.cancel_button))
                }
            }
        )
    }



    // Scrolls across the full width, but the form itself keeps a readable width on tablets.
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .wrapContentWidth()
            .widthIn(max = 640.dp)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Marks the whole type rather than any single field, so it sits above the
        // controls: you learn what you are looking at before you start changing things.
        // Predefined and user-created types carry no such marker.
        if (originalExistingType?.isDeviceOwned() == true) {
            Surface(
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Bluetooth,
                        contentDescription = null, // the label right next to it carries the meaning
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = stringResource(R.string.measurement_type_from_scale),
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            }
        }

        OutlinedSettingRow(label = stringResource(R.string.measurement_type_label_enabled)) {
            Switch(checked = isEnabled, onCheckedChange = { isEnabled = it })
        }

        if (!isEdit || originalExistingType?.isBuiltIn() == false) {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text(stringResource(R.string.measurement_type_label_name)) },
                modifier = Modifier.fillMaxWidth(),
            )
        }

        OutlinedTextField(
            value = "",
            onValueChange = {},
            label = { Text(stringResource(R.string.measurement_type_label_color)) },
            modifier = Modifier.fillMaxWidth().clickable { showColorPicker = true },
            readOnly = true,
            enabled = false,
            trailingIcon = {
                Box(modifier = Modifier.size(24.dp).clip(CircleShape).background(Color(selectedColor)))
            },
            colors = TextFieldDefaults.colors(
                disabledTextColor = LocalContentColor.current,
                disabledIndicatorColor = MaterialTheme.colorScheme.outline,
                disabledLabelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                disabledTrailingIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                disabledContainerColor = Color.Transparent
            )
        )

        OutlinedTextField(
            value = "",
            onValueChange = {},
            label = { Text(stringResource(R.string.measurement_type_label_icon)) },
            modifier = Modifier.fillMaxWidth().clickable { showIconPicker = true },
            readOnly = true,
            enabled = false,
            trailingIcon = { MeasurementIcon(icon = selectedIcon.resource) },
            colors = TextFieldDefaults.colors(
                disabledTextColor = LocalContentColor.current,
                disabledIndicatorColor = MaterialTheme.colorScheme.outline,
                disabledLabelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                disabledTrailingIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                disabledContainerColor = Color.Transparent
            )
        )

        // Formula pickers use local state
        when (editedKey) {
            MeasurementType.BODY_FAT -> {
                FormulaPickerRow(
                    label = stringResource(R.string.formula_label_body_fat),
                    currentText = bodyFatFormula.displayName(context),
                    options = BodyFatFormulaOption.entries,
                    optionLabel = { it.displayName(context) },
                    optionSubtitle = { it.shortDescription(context) },
                    onInfo = { opt ->
                        formulaInfoTitle = opt.displayName(context)
                        formulaInfoText  = opt.longDescription(context)
                    },
                    onSelect = { requestFormulaChange( it) }
                )
            }
            MeasurementType.WATER -> {
                FormulaPickerRow(
                    label = stringResource(R.string.formula_label_body_water),
                    currentText = bodyWaterFormula.displayName(context),
                    options = BodyWaterFormulaOption.entries,
                    optionLabel = { it.displayName(context) },
                    optionSubtitle = { it.shortDescription(context) },
                    onInfo = { opt ->
                        formulaInfoTitle = opt.displayName(context)
                        formulaInfoText  = opt.longDescription(context)
                    },
                    onSelect = { requestFormulaChange(it) }
                )
            }
            MeasurementType.LBM -> {
                FormulaPickerRow(
                    label = stringResource(R.string.formula_label_lbm),
                    currentText = lbmFormula.displayName(context),
                    options = LbmFormulaOption.entries,
                    optionLabel = { it.displayName(context) },
                    optionSubtitle = { it.shortDescription(context) },
                    onInfo = { opt ->
                        formulaInfoTitle = opt.displayName(context)
                        formulaInfoText  = opt.longDescription(context)
                    },
                    onSelect = { requestFormulaChange(it) }
                )
            }
            MeasurementType.BMR -> {
                FormulaPickerRow(
                    label = stringResource(R.string.formula_label_bmr),
                    currentText = bmrFormula.displayName(context),
                    options = BmrFormulaOption.entries,
                    optionLabel = { it.displayName(context) },
                    optionSubtitle = { it.shortDescription(context) },
                    onInfo = { opt ->
                        formulaInfoTitle = opt.displayName(context)
                        formulaInfoText  = opt.longDescription(context)
                    },
                    // BMR is always calculated, so switching formulas needs no warning.
                    onSelect = { bmrFormulaPick = it }
                )
            }
            else -> Unit
        }

        if (unitDropdownEnabled && selectedInputType != InputFieldType.IMAGE) {
            ExposedDropdownMenuBox(
                expanded = expandedUnit,
                onExpandedChange = { expandedUnit = !expandedUnit },
                modifier = Modifier.fillMaxWidth()
            ) {
                OutlinedSettingRow(
                    label = stringResource(R.string.measurement_type_label_unit),
                    surfaceModifier = Modifier
                        .menuAnchor(type = ExposedDropdownMenuAnchorType.PrimaryNotEditable)
                        .clickable { expandedUnit = true },
                    controlContent = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = selectedUnit.displayName,
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            ExposedDropdownMenuDefaults.TrailingIcon(expanded = expandedUnit)
                        }
                    }
                )
                ExposedDropdownMenu(
                    expanded = expandedUnit,
                    onDismissRequest = { expandedUnit = false },
                    modifier = Modifier.exposedDropdownSize(matchAnchorWidth = true)
                ) {
                    allowedUnitsForKey.forEach { unit ->
                        DropdownMenuItem(
                            text = {
                                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                                    Text(unit.displayName, modifier = Modifier.padding(end = 32.dp))
                                }
                            },
                            onClick = {
                                expandedUnit = false
                                if (unit == selectedUnit) return@DropdownMenuItem

                                val needsConfirm =
                                    isEdit &&
                                            (originalExistingType?.inputType == InputFieldType.FLOAT) &&
                                            (selectedInputType == InputFieldType.FLOAT)

                                if (needsConfirm) {
                                    pendingDialog = PendingDialog.UnitChange(from = selectedUnit, to = unit)
                                } else {
                                    selectedUnit = unit
                                }
                            }
                        )
                    }
                }
            }
        }

        if (inputTypeDropdownEnabled) {
            ExposedDropdownMenuBox(expanded = expandedInputType, onExpandedChange = { expandedInputType = !expandedInputType }) {
                OutlinedTextField(
                    readOnly = true,
                    value = selectedInputType.name.lowercase().replaceFirstChar { it.uppercase() },
                    onValueChange = {},
                    label = { Text(stringResource(R.string.measurement_type_label_input_type)) },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expandedInputType) },
                    modifier = Modifier.menuAnchor(type = ExposedDropdownMenuAnchorType.PrimaryNotEditable, enabled = true).fillMaxWidth()
                )
                ExposedDropdownMenu(expanded = expandedInputType, onDismissRequest = { expandedInputType = false }) {
                    allowedInputTypesForKey.forEach { type ->
                        DropdownMenuItem(
                            text = { Text(type.name.lowercase().replaceFirstChar { it.uppercase() }) },
                            onClick = {
                                selectedInputType = type
                                expandedInputType = false
                                if (type == InputFieldType.IMAGE && selectedIcon == MeasurementTypeIcon.IC_DEFAULT) {
                                    selectedIcon = MeasurementTypeIcon.IC_PHOTO
                                }
                            }
                        )
                    }
                }
            }
        }

        OutlinedSettingRow(label = stringResource(R.string.measurement_type_label_pinned)) {
            Switch(checked = isPinned, onCheckedChange = { isPinned = it })
        }
        if (selectedInputType == InputFieldType.FLOAT || selectedInputType == InputFieldType.INT) {
            OutlinedSettingRow(label = stringResource(R.string.measurement_type_label_on_right_y_axis)) {
                Switch(checked = isOnRightYAxis, onCheckedChange = { isOnRightYAxis = it })
            }
            OutlinedSettingRow(
                label = stringResource(R.string.evaluation_section_title),
                surfaceModifier = Modifier.clickable {
                    navController.currentBackStackEntry?.savedStateHandle
                        ?.set(EvaluationScreenResult.IN, EvaluationScreenResult.encode(evaluationOverride))
                    navController.navigate(Routes.measurementTypeEvaluation(typeId, selectedUnit))
                },
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        evaluationSummary(editedKey?.evaluation ?: Evaluation.None, editedKey?.evaluationOptions.orEmpty(), evaluationOverride),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    Icon(
                        Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        // Reference rather than a control, hence last: the header this type exports under.
        // Editable only for a self-created type — a predefined column is the shared
        // vocabulary that makes an export readable elsewhere, and a ble.* identity is the
        // handler's link to its own values. Those two stay visible with a padlock: this
        // row is the one place that answers "why does my export say BODY_FAT?".
        if (originalExistingType != null && originalExistingType.key != MeasurementType.USER) {
            if (isUserOwnedType) {
                OutlinedTextField(
                    value = csvColumnKey,
                    onValueChange = { csvColumnKey = it },
                    label = { Text(stringResource(R.string.measurement_type_label_csv_column)) },
                    singleLine = true,
                    isError = claimedIdentity == null,
                    supportingText = {
                        if (claimedIdentity == null) {
                            Text(stringResource(R.string.measurement_type_csv_column_taken))
                        }
                    },
                    textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace),
                    modifier = Modifier.fillMaxWidth()
                )
            } else {
                OutlinedSettingRow(label = stringResource(R.string.measurement_type_label_csv_column)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Lock,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = MeasurementType.identityColumnKey(originalExistingType.identity),
                            style = MaterialTheme.typography.bodyMedium,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }

    if (showColorPicker) {
        ColorPickerDialog(
            currentColor = Color(selectedColor),
            onColorSelected = { selectedColor = it.toArgb() },
            onDismiss = { showColorPicker = false }
        )
    }
    if (showIconPicker) {
        IconPickerDialog(
            iconBackgroundColor = Color(selectedColor),
            iconTintColor = Color.Black,
            availableIcons = MeasurementTypeIcon.entries.map { it.resource },
            onIconSelected =  { selectedResource ->
                selectedIcon = MeasurementTypeIcon.entries.first { it.resource == selectedResource }
                showIconPicker = false },
            onDismiss = { showIconPicker = false }
        )
    }

    if (formulaInfoTitle != null && formulaInfoText != null) {
        AlertDialog(
            onDismissRequest = { formulaInfoTitle = null; formulaInfoText = null },
            icon = {
                Icon(
                    imageVector = Icons.Outlined.Info,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
            },
            title = {
                Text(
                    text = formulaInfoTitle!!,
                    style = MaterialTheme.typography.titleLarge
                )
            },
            text = {
                Text(
                    text = formulaInfoText!!,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmButton = {
                TextButton(onClick = { formulaInfoTitle = null; formulaInfoText = null }) {
                    Text(stringResource(R.string.dialog_ok))
                }
            }
        )
    }
}


@Composable
private fun OutlinedSettingRow(
    label: String,
    modifier: Modifier = Modifier,
    surfaceModifier: Modifier = Modifier,
    controlContent: @Composable () -> Unit
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = OutlinedTextFieldDefaults.MinHeight)
            .then(surfaceModifier),
        shape = OutlinedTextFieldDefaults.shape,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(width = 1.dp, color = MaterialTheme.colorScheme.outline)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            controlContent()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T> FormulaPickerRow(
    label: String,
    currentText: String,
    options: List<T>,
    optionLabel: (T) -> String,
    optionSubtitle: ((T) -> String)? = null,
    onInfo: ((T) -> Unit)? = null,
    onSelect: (T) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }

    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { expanded = !expanded },
        modifier = Modifier.fillMaxWidth()
    ) {
        OutlinedSettingRow(
            label = label,
            surfaceModifier = Modifier
                .menuAnchor(type = ExposedDropdownMenuAnchorType.PrimaryNotEditable, enabled = true)
                .clickable { expanded = true },
            controlContent = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = currentText,
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 2,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        modifier = Modifier
                            .widthIn(min = 24.dp, max = 240.dp)
                            .padding(end = 12.dp),
                        textAlign = androidx.compose.ui.text.style.TextAlign.End
                    )
                    ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded)
                }
            }
        )

        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.exposedDropdownSize(matchAnchorWidth = true)
        ) {
            options.forEach { opt ->
                DropdownMenuItem(
                    text = {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.End
                        ) {
                            Text(
                                optionLabel(opt),
                                textAlign = androidx.compose.ui.text.style.TextAlign.End
                            )
                            optionSubtitle?.let { sub ->
                                Text(
                                    sub(opt),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                    textAlign = androidx.compose.ui.text.style.TextAlign.End
                                )
                            }
                        }
                    },
                    trailingIcon = if (onInfo != null) {
                        {
                            Icon(
                                imageVector = Icons.Outlined.Info,
                                contentDescription = null,
                                modifier = Modifier
                                    .size(18.dp)
                                    .clickable { onInfo(opt) },
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    } else null,
                    onClick = {
                        expanded = false
                        onSelect(opt)
                    }
                )
            }
        }
    }
}
