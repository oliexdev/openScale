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
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.BluetoothSearching
import androidx.compose.material.icons.filled.BluetoothConnected
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.health.openscale.R
import com.health.openscale.core.bluetooth.scales.DeviceCapability
import com.health.openscale.core.bluetooth.scales.DeviceSupport
import com.health.openscale.core.bluetooth.scales.TuningProfile
import com.health.openscale.core.data.UnitType
import com.health.openscale.core.service.ScannedDeviceInfo
import com.health.openscale.ui.screen.components.AppPage
import com.health.openscale.ui.screen.components.ControlRow
import com.health.openscale.ui.screen.components.EmptyMessage
import com.health.openscale.ui.screen.components.GroupRow
import com.health.openscale.ui.screen.components.HeaderAction
import com.health.openscale.ui.screen.components.HeaderSubtitle
import com.health.openscale.ui.screen.components.NumberStepper
import com.health.openscale.ui.screen.components.OptionSheet
import com.health.openscale.ui.screen.components.PageButtons
import com.health.openscale.ui.screen.components.PageColumn
import com.health.openscale.ui.screen.components.PrimaryButton
import com.health.openscale.ui.screen.components.RowGroup
import com.health.openscale.ui.screen.components.SectionTitle
import com.health.openscale.ui.screen.components.SwitchRow
import com.health.openscale.ui.screen.components.TonalButton
import com.health.openscale.ui.screen.components.ValueRow
import com.health.openscale.ui.screen.dialog.DeleteConfirmationDialog
import com.health.openscale.ui.screen.settings.LogFileRows
import com.health.openscale.ui.shared.SharedViewModel
import kotlinx.coroutines.launch

private val ToleranceRange = 1..50

/** @param onBack null when the page stands beside the settings list. */
@Composable
fun ScaleSettingsScreen(
    sharedViewModel: SharedViewModel,
    bluetoothViewModel: BluetoothViewModel,
    onBack: (() -> Unit)?,
    onSearch: () -> Unit,
    onRemoved: () -> Unit,
) {
    val savedScale by bluetoothViewModel.savedDevice.collectAsStateWithLifecycle()
    val support by bluetoothViewModel.savedDeviceSupport.collectAsStateWithLifecycle()
    val isDeveloperMode by bluetoothViewModel.developerModeEnabled.collectAsStateWithLifecycle(false)
    var isDeleteDialogOpen by rememberSaveable { mutableStateOf(false) }
    val scale = savedScale

    AppPage(
        title = scale?.label ?: stringResource(R.string.measurement_source_scale),
        subtitle = if (scale != null && isDeveloperMode) ({
            HeaderSubtitle(stringResource(R.string.developer_banner_active), MaterialTheme.colorScheme.error)
        }) else null,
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
            support?.let { Abilities(it) }
            Column {
                Section(stringResource(R.string.scale_section_general)) { GeneralRows(support, bluetoothViewModel) }
                DriverSettings(scale, bluetoothViewModel)
            }
            Section(stringResource(R.string.scale_section_developer)) {
                RowGroup { DeveloperModeRow(scale, isDeveloperMode, bluetoothViewModel) }
                if (isDeveloperMode) LogFileRows(sharedViewModel)
            }
        }
        PageButtons { TonalButton(stringResource(R.string.scale_search_other), onSearch, icon = Icons.AutoMirrored.Filled.BluetoothSearching) }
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

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionTitle(title)
        content()
    }
}

/** The settings the driver of the scale brings along; takes no room when it has none. */
@Composable
private fun DriverSettings(scale: ScannedDeviceInfo, bluetoothViewModel: BluetoothViewModel) {
    val padding = 16.dp
    Layout(
        content = {
            SectionTitle(stringResource(R.string.scale_section_driver, scale.label))
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(20.dp))
                    .padding(padding)
            ) { bluetoothViewModel.DeviceConfigurationUi() }
        }
    ) { (titleMeasurable, settingsMeasurable), constraints ->
        val title = titleMeasurable.measure(constraints)
        val settings = settingsMeasurable.measure(constraints)
        if (settings.height <= (padding * 2).roundToPx()) return@Layout layout(settings.width, 0) {}
        val top = 24.dp.roundToPx()
        val settingsTop = top + title.height + 8.dp.roundToPx()
        layout(settings.width, settingsTop + settings.height) {
            title.placeRelative(0, top)
            settings.placeRelative(0, settingsTop)
        }
    }
}

@Composable
private fun GeneralRows(support: DeviceSupport?, bluetoothViewModel: BluetoothViewModel) {
    val recognizesUser by bluetoothViewModel.isSmartAssignmentEnabled.collectAsStateWithLifecycle(false)
    val ignoresOthers by bluetoothViewModel.smartAssignmentIgnoreOutsideTolerance.collectAsStateWithLifecycle(false)
    val connectsOnStart by bluetoothViewModel.autoConnectOnStartup.collectAsStateWithLifecycle(false)
    var isConnectionSheetOpen by rememberSaveable { mutableStateOf(false) }
    val connectionLabel = stringResource(R.string.tuning_profile_label)
    val connection = support?.tuningProfile ?: TuningProfile.Balanced

    RowGroup {
        SwitchRow(
            title = stringResource(R.string.smart_assignment_assignment),
            checked = recognizesUser,
            onCheckedChange = { bluetoothViewModel.setSmartAssignmentEnabled(it) },
            leading = { RowIcon(Icons.Default.People) },
        )
        if (recognizesUser) {
            ToleranceRow(bluetoothViewModel)
            SwitchRow(
                title = stringResource(R.string.ignore_outside_tolerance_title),
                checked = ignoresOthers,
                onCheckedChange = { bluetoothViewModel.setSmartAssignmentIgnoreOutsideTolerance(it) },
                leading = { RowIcon(null) },
            )
        }
        SwitchRow(
            title = stringResource(R.string.auto_connect_on_startup_title),
            checked = connectsOnStart,
            onCheckedChange = { bluetoothViewModel.setAutoConnectOnStartup(it) },
            leading = { RowIcon(Icons.Default.BluetoothConnected) },
        )
        ValueRow(
            title = connectionLabel,
            value = stringResource(connection.labelRes),
            leading = { RowIcon(connection.icon) },
            onClick = { isConnectionSheetOpen = true },
        )
    }

    if (isConnectionSheetOpen) {
        OptionSheet(
            title = connectionLabel,
            options = TuningProfile.entries,
            selected = connection,
            onSelect = bluetoothViewModel::setSavedTuning,
            onDismiss = { isConnectionSheetOpen = false },
            label = { stringResource(it.labelRes) },
            leading = { RowIcon(it.icon) },
        )
    }
}

@Composable
private fun DeveloperModeRow(scale: ScannedDeviceInfo, isActive: Boolean, bluetoothViewModel: BluetoothViewModel) {
    var isDeveloperDialogOpen by rememberSaveable { mutableStateOf(false) }
    SwitchRow(
        title = stringResource(R.string.bluetooth_developer_mode),
        supporting = if (isActive) stringResource(R.string.developer_mode_hint) else null,
        supportingColor = MaterialTheme.colorScheme.error,
        checked = isActive,
        onCheckedChange = { if (it) isDeveloperDialogOpen = true else bluetoothViewModel.setDeveloperMode(false) },
        leading = { RowIcon(Icons.Default.BugReport) },
    )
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
    ControlRow(title, leading = { RowIcon(null) }) {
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

/** @param icon null only keeps the room, for rows that depend on the one above. */
@Composable
private fun RowIcon(icon: ImageVector?) {
    if (icon == null) Spacer(Modifier.size(24.dp))
    else Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** What the scale can do; grey is what openScale does not support yet. A tap on a symbol tells its meaning. */
@Composable
private fun Abilities(support: DeviceSupport) {
    val abilities = DeviceCapability.entries.filter { it in support.capabilities || it in support.implemented }
    if (abilities.isEmpty()) return
    Section(stringResource(R.string.scale_abilities)) {
        RowGroup {
            GroupRow(contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp)) {
                BoxWithConstraints(Modifier.weight(1f)) {
                    // Tablets have the room to name the symbols.
                    val isNamed = maxWidth >= 480.dp
                    Row {
                        abilities.forEach {
                            AbilityIcon(it, isSupported = it in support.implemented, isNamed = isNamed, modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AbilityIcon(ability: DeviceCapability, isSupported: Boolean, isNamed: Boolean, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    val tooltip = rememberTooltipState()
    val label = stringResource(ability.labelRes)
    val hint = if (isSupported) label else stringResource(R.string.scale_ability_missing, label)
    val color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (isSupported) 1f else 0.38f)
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        TooltipBox(
            positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
            tooltip = { PlainTooltip { Text(hint, style = MaterialTheme.typography.bodyMedium) } },
            state = tooltip,
        ) {
            IconButton(onClick = { scope.launch { tooltip.show() } }) {
                Icon(ability.icon, contentDescription = hint, tint = color)
            }
        }
        if (isNamed) {
            Text(
                text = label,
                modifier = Modifier.padding(start = 4.dp, end = 4.dp, bottom = 8.dp).clearAndSetSemantics {},
                style = MaterialTheme.typography.bodySmall,
                color = color,
                textAlign = TextAlign.Center,
            )
        }
    }
}
