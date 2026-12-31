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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SignalCellularAlt
import androidx.compose.material.icons.filled.SignalCellularAlt1Bar
import androidx.compose.material.icons.filled.SignalCellularAlt2Bar
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.MonitorWeight
import androidx.compose.material.icons.outlined.VolunteerActivism
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.health.openscale.R
import com.health.openscale.core.service.ScannedDeviceInfo
import com.health.openscale.ui.screen.components.AppPage
import com.health.openscale.ui.screen.components.HeaderAction
import com.health.openscale.ui.screen.components.HeaderSubtitle
import com.health.openscale.ui.screen.components.PageButtons
import com.health.openscale.ui.screen.components.PageColumn
import com.health.openscale.ui.screen.components.PrimaryButton
import com.health.openscale.ui.screen.components.RowGroup
import com.health.openscale.ui.screen.components.SectionTitle
import com.health.openscale.ui.screen.components.ValueRow

/** Finds the scales nearby. [onChosen] is called once one of them is stored. */
@Composable
fun ScaleSearchScreen(bluetoothViewModel: BluetoothViewModel, onBack: () -> Unit, onChosen: () -> Unit) {
    val access = rememberBluetoothAccess(bluetoothViewModel)
    val devices by bluetoothViewModel.scannedDevices.collectAsStateWithLifecycle()
    val isScanning by bluetoothViewModel.isScanning.collectAsStateWithLifecycle()
    val error by bluetoothViewModel.scanError.collectAsStateWithLifecycle()
    val savedScale by bluetoothViewModel.savedDevice.collectAsStateWithLifecycle()
    val isDeveloperMode by bluetoothViewModel.developerModeEnabled.collectAsStateWithLifecycle(false)
    var hasStarted by remember { mutableStateOf(false) }
    var chosen by remember { mutableStateOf<ScannedDeviceInfo?>(null) }

    val scales = devices.filter { it.isSupported }
    // Without a name nobody recognizes a device, but developer mode has to reach every one.
    val otherDevices = devices.filter { !it.isSupported && (isDeveloperMode || it.name.isNotEmpty()) }.sortedBy { it.name.isEmpty() }
    val isSearching = error == null && (isScanning || !hasStarted)
    val isListShown = access == BluetoothAccess.READY && scales.isNotEmpty()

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
        if (access != BluetoothAccess.READY) {
            BluetoothAccessRequest(access)
            return@AppPage
        }
        // Keeps its room, so the page does not jump when the search ends.
        Box(Modifier.fillMaxWidth().height(4.dp)) { if (isSearching) LinearProgressIndicator(Modifier.fillMaxWidth()) }
        if (isListShown) {
            PageColumn {
                ScannedRows(scales, isDeveloperMode, savedScale, onChoose = { chosen = it })
                OtherDevices(otherDevices, isDeveloperMode, savedScale, onChoose = { chosen = it })
            }
            return@AppPage
        }
        ScaleStatus(
            badge = if (isSearching) ScaleBadge.SEARCHING else ScaleBadge.IDLE,
            title = stringResource(if (isSearching) R.string.scale_search_running else R.string.scale_search_nothing),
            text = stringResource(R.string.scale_wake_up),
            error = error,
        ) {
            if (otherDevices.isNotEmpty()) Spacer(Modifier.height(40.dp))
            OtherDevices(otherDevices, isDeveloperMode, savedScale, onChoose = { chosen = it })
        }
        if (!isSearching) {
            PageButtons { PrimaryButton(stringResource(R.string.scale_search_again), { bluetoothViewModel.requestStartDeviceScan() }) }
        }
    }

    chosen?.let { device ->
        val save = { forDeveloperMode: Boolean ->
            bluetoothViewModel.saveDeviceAsPreferred(device)
            bluetoothViewModel.setDeveloperMode(forDeveloperMode)
            onChosen()
        }
        val replacedScale = savedScale?.takeIf { it.address != device.address }
        if (device.isSupported && !isDeveloperMode) {
            UseScaleDialog(device, onConfirm = { save(false) }, onDismiss = { chosen = null })
        } else {
            DeveloperModeDialog(device, replacedScale, isActive = isDeveloperMode, onConfirm = { save(true) }, onDismiss = { chosen = null })
        }
    }
}

@Composable
private fun UseScaleDialog(device: ScannedDeviceInfo, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    // First what to expect, then the invitation to contribute.
    val paragraphs = stringResource(R.string.bluetooth_compatibility_disclaimer).split("\n\n", limit = 2)
    ScaleDialog(
        icon = Icons.Default.Bluetooth,
        title = stringResource(R.string.scale_use_title, device.label),
        text = paragraphs.first(),
        notes = listOfNotNull(paragraphs.getOrNull(1)?.let { Icons.Outlined.VolunteerActivism to it }),
        confirmLabel = stringResource(R.string.confirm_button),
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}

/** @param notes shown in a box of their own, each with its symbol. */
@Composable
private fun ScaleDialog(
    icon: ImageVector,
    title: String,
    text: String?,
    notes: List<Pair<ImageVector, String>>,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(icon, contentDescription = null) },
        title = { Text(title, textAlign = TextAlign.Center) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                if (text != null) Text(text)
                if (notes.isNotEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.secondaryContainer, RoundedCornerShape(16.dp))
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        val color = MaterialTheme.colorScheme.onSecondaryContainer
                        notes.forEach { (noteIcon, note) ->
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Icon(noteIcon, contentDescription = null, Modifier.size(20.dp), tint = color)
                                Text(note, color = color)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onDismiss()
                onConfirm()
            }) { Text(confirmLabel) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel_button)) } },
    )
}

/** Devices openScale does not know; recording one of them is the first step to supporting it. */
@Composable
private fun OtherDevices(
    devices: List<ScannedDeviceInfo>,
    isDeveloperMode: Boolean,
    savedScale: ScannedDeviceInfo?,
    onChoose: (ScannedDeviceInfo) -> Unit,
) {
    if (devices.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionTitle(stringResource(R.string.scale_search_other_devices))
        ScannedRows(devices, isDeveloperMode, savedScale, onChoose)
    }
}

@Composable
private fun ScannedRows(
    devices: List<ScannedDeviceInfo>,
    isDeveloperMode: Boolean,
    savedScale: ScannedDeviceInfo?,
    onChoose: (ScannedDeviceInfo) -> Unit,
) {
    RowGroup {
        devices.forEach { device ->
            ScannedRow(
                device = device,
                supporting = if (isDeveloperMode) device.address else device.name,
                isSaved = device.address == savedScale?.address,
                onClick = { onChoose(device) },
            )
        }
    }
}

@Composable
private fun ScannedRow(device: ScannedDeviceInfo, supporting: String, isSaved: Boolean, onClick: () -> Unit) {
    ValueRow(
        title = device.label,
        supporting = supporting.takeIf { it.isNotBlank() && it != device.label },
        selected = isSaved,
        leading = if (device.isSupported) ({
            Icon(Icons.Outlined.MonitorWeight, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        }) else null,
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

/**
 * @param replacedScale the scale in use, which [device] would replace.
 * @param isActive developer mode is already on and only moves to [device].
 */
@Composable
fun DeveloperModeDialog(
    device: ScannedDeviceInfo,
    replacedScale: ScannedDeviceInfo?,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    isActive: Boolean = false,
) {
    ScaleDialog(
        icon = Icons.Default.BugReport,
        title = if (isActive) stringResource(R.string.scale_use_title, device.label) else stringResource(R.string.developer_mode_dialog_title),
        text = if (device.isSupported) null else stringResource(R.string.developer_mode_dialog_unknown, device.label),
        notes = listOfNotNull(
            Icons.Outlined.Description to stringResource(R.string.developer_mode_dialog_logs),
            Icons.Default.Block to stringResource(R.string.developer_mode_dialog_not_saved),
            replacedScale?.let { Icons.Default.SwapHoriz to stringResource(R.string.developer_mode_dialog_replaces, device.label, it.label) },
        ),
        confirmLabel = stringResource(if (isActive) R.string.confirm_button else R.string.developer_mode_dialog_confirm_button),
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}
