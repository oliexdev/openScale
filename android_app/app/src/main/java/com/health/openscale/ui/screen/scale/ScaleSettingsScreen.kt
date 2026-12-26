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
package com.health.openscale.ui.screen.scale

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.health.openscale.R
import com.health.openscale.core.bluetooth.scales.DeviceCapability
import com.health.openscale.core.bluetooth.scales.DeviceSupport
import com.health.openscale.core.bluetooth.scales.TuningProfile
import com.health.openscale.core.data.UnitType
import com.health.openscale.core.service.ScannedDeviceInfo
import com.health.openscale.ui.screen.components.AppPage
import com.health.openscale.ui.screen.components.EmptyMessage
import com.health.openscale.ui.screen.components.GroupRow
import com.health.openscale.ui.screen.components.HeaderAction
import com.health.openscale.ui.screen.components.NumberStepper
import com.health.openscale.ui.screen.components.OptionSheet
import com.health.openscale.ui.screen.components.PageColumn
import com.health.openscale.ui.screen.components.PrimaryButton
import com.health.openscale.ui.screen.components.RowGroup
import com.health.openscale.ui.screen.components.RowLabel
import com.health.openscale.ui.screen.components.SectionTitle
import com.health.openscale.ui.screen.components.SwitchRow
import com.health.openscale.ui.screen.components.ValueRow
import com.health.openscale.ui.screen.dialog.DeleteConfirmationDialog
import com.health.openscale.ui.screen.settings.LogFileRows
import com.health.openscale.ui.shared.SharedViewModel

private val ToleranceRange = 1..50

/** @param onBack null when the page stands beside the settings list. */
@Composable
fun ScaleSettingsScreen(
    sharedViewModel: SharedViewModel,
    bluetoothViewModel: BluetoothViewModel,
    onBack: (() -> Unit)?,
    onSearch: () -> Unit,
    onWeigh: () -> Unit,
    onRemoved: () -> Unit,
) {
    val savedScale by bluetoothViewModel.savedDevice.collectAsStateWithLifecycle()
    val support by bluetoothViewModel.savedDeviceSupport.collectAsStateWithLifecycle()
    val isDeveloperMode by bluetoothViewModel.developerModeEnabled.collectAsStateWithLifecycle(false)
    var isDeleteDialogOpen by rememberSaveable { mutableStateOf(false) }
    val scale = savedScale

    AppPage(
        title = scale?.label ?: stringResource(R.string.measurement_source_scale),
        onBack = onBack,
        actions = {
            if (scale != null) {
                HeaderAction(Icons.Outlined.Delete, stringResource(R.string.bluetooth_remove_saved_device)) { isDeleteDialogOpen = true }
            }
        },
    ) {
        if (scale == null) {
            EmptyMessage(stringResource(R.string.scale_none)) { PrimaryButton(stringResource(R.string.overview_connect_scale), onSearch) }
            return@AppPage
        }
        PageColumn(Modifier.weight(1f)) {
            Column {
                DriverSettings(bluetoothViewModel)
                GeneralRows(scale, support, isDeveloperMode, bluetoothViewModel, onSearch)
            }
            if (isDeveloperMode) LogFileRows(sharedViewModel)
            support?.implemented?.takeIf { it.isNotEmpty() }?.let { Abilities(it) }
        }
        ScaleStatusButtons { PrimaryButton(stringResource(R.string.scale_weigh_now), onWeigh) }
    }

    if (isDeleteDialogOpen && scale != null) {
        DeleteConfirmationDialog(
            onDismissRequest = { isDeleteDialogOpen = false },
            onConfirm = {
                bluetoothViewModel.removeSavedDevice()
                onRemoved()
            },
            title = stringResource(R.string.scale_remove_title, scale.label),
            text = stringResource(R.string.scale_remove_text),
        )
    }
}

/** The settings the driver of the scale brings along; takes no room when it has none. */
@Composable
private fun DriverSettings(bluetoothViewModel: BluetoothViewModel) {
    val padding = 16.dp
    Column(
        Modifier
            .layout { measurable, constraints ->
                val placeable = measurable.measure(constraints)
                val isEmpty = placeable.height <= (padding * 2).roundToPx()
                layout(placeable.width, if (isEmpty) 0 else placeable.height + 20.dp.roundToPx()) {
                    if (!isEmpty) placeable.place(0, 0)
                }
            }
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(20.dp))
            .padding(padding)
    ) { bluetoothViewModel.DeviceConfigurationUi() }
}

@Composable
private fun GeneralRows(
    scale: ScannedDeviceInfo,
    support: DeviceSupport?,
    isDeveloperMode: Boolean,
    bluetoothViewModel: BluetoothViewModel,
    onSearch: () -> Unit,
) {
    val recognizesUser by bluetoothViewModel.isSmartAssignmentEnabled.collectAsStateWithLifecycle(false)
    val ignoresOthers by bluetoothViewModel.smartAssignmentIgnoreOutsideTolerance.collectAsStateWithLifecycle(false)
    val connectsOnStart by bluetoothViewModel.autoConnectOnStartup.collectAsStateWithLifecycle(false)
    var isConnectionSheetOpen by rememberSaveable { mutableStateOf(false) }
    var isDeveloperDialogOpen by rememberSaveable { mutableStateOf(false) }
    val connectionLabel = stringResource(R.string.tuning_profile_label)
    val connection = support?.tuningProfile ?: TuningProfile.Balanced

    RowGroup {
        SwitchRow(stringResource(R.string.smart_assignment_assignment), recognizesUser, { bluetoothViewModel.setSmartAssignmentEnabled(it) })
        if (recognizesUser) {
            ToleranceRow(bluetoothViewModel)
            SwitchRow(
                title = stringResource(R.string.ignore_outside_tolerance_title),
                checked = ignoresOthers,
                onCheckedChange = { bluetoothViewModel.setSmartAssignmentIgnoreOutsideTolerance(it) },
            )
        }
        SwitchRow(stringResource(R.string.auto_connect_on_startup_title), connectsOnStart, { bluetoothViewModel.setAutoConnectOnStartup(it) })
        ValueRow(connectionLabel, value = stringResource(connection.labelRes), onClick = { isConnectionSheetOpen = true })
        SwitchRow(
            title = stringResource(R.string.bluetooth_developer_mode),
            supporting = if (isDeveloperMode) stringResource(R.string.developer_banner_active) else null,
            checked = isDeveloperMode,
            onCheckedChange = { if (it) isDeveloperDialogOpen = true else bluetoothViewModel.setDeveloperMode(false) },
        )
        ValueRow(stringResource(R.string.scale_search_other), onClick = onSearch)
    }

    if (isConnectionSheetOpen) {
        OptionSheet(
            title = connectionLabel,
            options = TuningProfile.entries,
            selected = connection,
            onSelect = bluetoothViewModel::setSavedTuning,
            onDismiss = { isConnectionSheetOpen = false },
            label = { stringResource(it.labelRes) },
        )
    }
    if (isDeveloperDialogOpen) {
        DeveloperModeDialog(
            device = scale,
            replacedScale = null,
            onConfirm = { bluetoothViewModel.setDeveloperMode(true) },
            onDismiss = { isDeveloperDialogOpen = false },
        )
    }
}

@Composable
private fun ToleranceRow(bluetoothViewModel: BluetoothViewModel) {
    val title = stringResource(R.string.tolerance_label)
    val tolerance by bluetoothViewModel.smartAssignmentTolerancePercent.collectAsStateWithLifecycle(null)
    val stored = tolerance ?: return
    var text by rememberSaveable { mutableStateOf(stored.toString()) }
    fun set(newText: String) {
        text = newText
        newText.toIntOrNull()?.takeIf { it in ToleranceRange }?.let { bluetoothViewModel.setSmartAssignmentTolerancePercent(it) }
    }
    GroupRow(contentPadding = PaddingValues(start = 16.dp, top = 4.dp, end = 8.dp, bottom = 4.dp)) {
        RowLabel(title)
        NumberStepper(
            text = text,
            unit = UnitType.PERCENT.displayName,
            label = title,
            onTextChange = ::set,
            onStep = { up -> set((stored + if (up) 1 else -1).coerceIn(ToleranceRange).toString()) },
            isInteger = true,
            isError = text.toIntOrNull() !in ToleranceRange,
        )
    }
}

@Composable
private fun Abilities(abilities: Set<DeviceCapability>) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionTitle(stringResource(R.string.scale_abilities))
        RowGroup {
            DeviceCapability.entries.filter { it in abilities }.forEach { ability ->
                ValueRow(
                    title = stringResource(ability.labelRes),
                    leading = { Icon(ability.icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
                )
            }
        }
    }
}
