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

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SignalCellularAlt
import androidx.compose.material.icons.filled.SignalCellularAlt1Bar
import androidx.compose.material.icons.filled.SignalCellularAlt2Bar
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.health.openscale.R
import com.health.openscale.core.service.ScannedDeviceInfo
import com.health.openscale.ui.screen.components.AppPage
import com.health.openscale.ui.screen.components.ConfirmDialog
import com.health.openscale.ui.screen.components.HeaderAction
import com.health.openscale.ui.screen.components.HeaderSubtitle
import com.health.openscale.ui.screen.components.PageButtons
import com.health.openscale.ui.screen.components.PageColumn
import com.health.openscale.ui.screen.components.PrimaryButton
import com.health.openscale.ui.screen.components.RowGroup
import com.health.openscale.ui.screen.components.TonalButton
import com.health.openscale.ui.screen.components.ValueRow

/** Finds the scales nearby. [onChosen] is called once one of them is stored. */
@Composable
fun ScaleSearchScreen(bluetoothViewModel: BluetoothViewModel, onBack: () -> Unit, onChosen: () -> Unit) {
    val access = rememberBluetoothAccess(bluetoothViewModel)
    val devices by bluetoothViewModel.scannedDevices.collectAsStateWithLifecycle()
    val isScanning by bluetoothViewModel.isScanning.collectAsStateWithLifecycle()
    val error by bluetoothViewModel.scanError.collectAsStateWithLifecycle()
    val savedScale by bluetoothViewModel.savedDevice.collectAsStateWithLifecycle()
    var hasStarted by remember { mutableStateOf(false) }
    var isMissingOpen by rememberSaveable { mutableStateOf(false) }
    var chosen by remember { mutableStateOf<ScannedDeviceInfo?>(null) }

    val (scales, unknownDevices) = devices.partition { it.isSupported }
    val isSearching = error == null && (isScanning || !hasStarted)
    val isListShown = access == BluetoothAccess.READY && (scales.isNotEmpty() || isMissingOpen)

    LaunchedEffect(access) { if (access == BluetoothAccess.READY) bluetoothViewModel.requestStartDeviceScan() }
    LaunchedEffect(isScanning) { if (isScanning) hasStarted = true }
    DisposableEffect(Unit) { onDispose { bluetoothViewModel.requestStopDeviceScan() } }

    AppPage(
        title = stringResource(R.string.search_for_scales_button),
        subtitle = if (isListShown) ({
            HeaderSubtitle(
                if (isSearching) stringResource(R.string.scale_search_running) else stringResource(R.string.scale_search_found, scales.size)
            )
        }) else null,
        onBack = onBack,
        closeInsteadOfBack = true,
        actions = {
            if (isListShown && !isSearching) {
                HeaderAction(Icons.Default.Refresh, stringResource(R.string.scale_search_again)) { bluetoothViewModel.requestStartDeviceScan() }
            }
        },
    ) {
        when {
            access != BluetoothAccess.READY -> BluetoothAccessRequest(access)
            isListShown -> PageColumn {
                RowGroup {
                    scales.forEach { device ->
                        ScannedRow(device, isSaved = device.address == savedScale?.address, onClick = { chosen = device })
                    }
                }
                MissingScale(unknownDevices, isMissingOpen, onToggle = { isMissingOpen = !isMissingOpen }, onChoose = { chosen = it })
            }
            isSearching -> ScaleStatus(ScaleBadge.SEARCHING, stringResource(R.string.scale_search_running), stringResource(R.string.scale_wake_up))
            else -> {
                ScaleStatus(ScaleBadge.IDLE, stringResource(R.string.scale_search_nothing), stringResource(R.string.scale_wake_up), error)
                PageButtons {
                    PrimaryButton(stringResource(R.string.scale_search_again), { bluetoothViewModel.requestStartDeviceScan() })
                    if (unknownDevices.isNotEmpty()) TonalButton(stringResource(R.string.scale_missing), { isMissingOpen = true })
                }
            }
        }
    }

    chosen?.let { device ->
        val save = { forDeveloperMode: Boolean ->
            bluetoothViewModel.saveDeviceAsPreferred(device)
            bluetoothViewModel.setDeveloperMode(forDeveloperMode)
            onChosen()
        }
        if (device.isSupported) {
            ConfirmDialog(
                title = stringResource(R.string.scale_use_title, device.label),
                text = stringResource(R.string.bluetooth_compatibility_disclaimer),
                confirmLabel = stringResource(R.string.scale_use),
                onConfirm = { save(false) },
                onDismiss = { chosen = null },
            )
        } else {
            DeveloperModeDialog(device, replacedScale = savedScale, onConfirm = { save(true) }, onDismiss = { chosen = null })
        }
    }
}

@Composable
private fun ScannedRow(device: ScannedDeviceInfo, isSaved: Boolean, onClick: () -> Unit) {
    ValueRow(
        title = device.label,
        supporting = device.name.takeIf { it.isNotBlank() && it != device.label },
        selected = isSaved,
        trailing = {
            val (icon, description) = when {
                device.rssi > -65 -> Icons.Default.SignalCellularAlt to R.string.scale_signal_strong
                device.rssi > -80 -> Icons.Default.SignalCellularAlt2Bar to R.string.scale_signal_medium
                else -> Icons.Default.SignalCellularAlt1Bar to R.string.scale_signal_weak
            }
            Icon(icon, stringResource(description), tint = MaterialTheme.colorScheme.primary)
        },
        onClick = onClick,
    )
}

/** Devices openScale does not know; recording one of them is the first step to supporting it. */
@Composable
private fun MissingScale(devices: List<ScannedDeviceInfo>, isOpen: Boolean, onToggle: () -> Unit, onChoose: (ScannedDeviceInfo) -> Unit) {
    if (devices.isEmpty()) return
    Column(Modifier.animateContentSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(CircleShape)
                .clickable(onClick = onToggle)
                .heightIn(min = 48.dp)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.scale_missing), Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
            Icon(
                imageVector = if (isOpen) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                contentDescription = stringResource(if (isOpen) R.string.action_show_less_desc else R.string.action_show_more_desc),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (isOpen) {
            Text(stringResource(R.string.scale_missing_hint), Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            RowGroup { devices.forEach { device -> ValueRow(device.label, onClick = { onChoose(device) }) } }
        }
    }
}

/** @param replacedScale the scale in use, which [device] would replace. */
@Composable
fun DeveloperModeDialog(device: ScannedDeviceInfo, replacedScale: ScannedDeviceInfo?, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val message = stringResource(R.string.developer_mode_dialog_message, device.label)
    val replaces = replacedScale?.takeIf { it.address != device.address }
        ?.let { "\n\n" + stringResource(R.string.developer_mode_dialog_replaces, device.label, it.label) }
    ConfirmDialog(
        title = stringResource(R.string.developer_mode_dialog_title),
        text = message + replaces.orEmpty(),
        confirmLabel = stringResource(R.string.developer_mode_dialog_confirm_button),
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}
