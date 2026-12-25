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
package com.health.openscale.ui.screen.weighin

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.health.openscale.R
import com.health.openscale.core.data.ConnectionStatus
import com.health.openscale.core.data.InputFieldType
import com.health.openscale.core.data.MeasurementType
import com.health.openscale.core.utils.LocaleUtils
import com.health.openscale.ui.screen.components.cookieShape
import com.health.openscale.ui.screen.components.rememberAddMeasurementActionButton
import com.health.openscale.ui.screen.components.rememberBluetoothActionButton
import com.health.openscale.ui.screen.settings.BluetoothViewModel
import com.health.openscale.ui.shared.SharedViewModel

/**
 * Follows a weigh-in: connects to the saved scale when opened, then shows the measurement it saved.
 * Scales report their values only once they are final, so there is no running weight to show.
 */
@Composable
fun WeighInScreen(
    navController: NavController,
    sharedViewModel: SharedViewModel,
    bluetoothViewModel: BluetoothViewModel,
) {
    val connectAction   = rememberBluetoothActionButton(bluetoothViewModel, sharedViewModel, navController)
    val addAction       = rememberAddMeasurementActionButton(sharedViewModel, navController)
    val status          by bluetoothViewModel.connectionStatus.collectAsState()
    val savedDevice     by bluetoothViewModel.savedDevice.collectAsState()
    val latest          by sharedViewModel.lastMeasurementOfSelectedUser.collectAsState()

    val userId          by sharedViewModel.selectedUserId.collectAsState()

    // The measurement saved after the screen was opened is this weigh-in. Told apart by its id,
    // because the scale's own clock may be off.
    var knownId         by rememberSaveable(userId) { mutableStateOf<Int?>(null) }
    LaunchedEffect(userId) {
        val id = userId
        if (knownId == null && id != null) knownId = sharedViewModel.newestMeasurementId(id)
    }
    val result = latest?.takeIf { m -> m.measurement.userId == userId && knownId?.let { m.measurement.id > it } == true }
    var connectStarted  by rememberSaveable { mutableStateOf(false) }

    val isConnected = status == ConnectionStatus.CONNECTED || status == ConnectionStatus.BROADCAST_LISTENING
    val isBusy      = status == ConnectionStatus.CONNECTING || status == ConnectionStatus.DISCONNECTING

    val title = savedDevice?.let { device ->
        device.name.ifBlank { device.determinedHandlerDisplayName ?: stringResource(R.string.unknown_device) }
    } ?: stringResource(R.string.weigh_in)
    LaunchedEffect(title) {
        sharedViewModel.setTopBarTitle(title)
        sharedViewModel.setTopBarActions(emptyList())
    }
    LaunchedEffect(Unit) {
        if (!connectStarted && !isConnected && !isBusy) connectAction.onClick()
        connectStarted = true
    }

    val weight = result?.values?.firstOrNull { it.type.key == MeasurementType.WEIGHT }
    val weightText = weight?.value?.floatValue?.let { LocaleUtils.formatValueForDisplay(it.toString(), weight.type.unit) }
    // The scale's own values; what the app derives from the weight is always there.
    val composition = result?.values.orEmpty().filter {
        it.type.isEnabled && !it.type.isDerived && !it.value.inherited && it.type.key != MeasurementType.WEIGHT &&
            it.type.inputType == InputFieldType.FLOAT && it.value.floatValue != null
    }

    val hero: @Composable (Modifier) -> Unit = { modifier ->
        Column(
            modifier = modifier.padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
        ) {
            Box(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .widthIn(max = 360.dp)
                    .aspectRatio(1f)
                    .clip(cookieShape(lobes = 9, depth = 0.12f))
                    .background(MaterialTheme.colorScheme.primary),
                contentAlignment = Alignment.Center,
            ) {
                if (weightText != null) {
                    Text(
                        text      = weightText,
                        modifier  = Modifier.padding(horizontal = 40.dp),
                        color     = MaterialTheme.colorScheme.onPrimary,
                        autoSize  = TextAutoSize.StepBased(minFontSize = 24.sp, maxFontSize = 80.sp),
                        style     = MaterialTheme.typography.displayLarge.copy(lineHeight = 1.1.em),
                        maxLines  = 1,
                    )
                } else {
                    Icon(
                        imageVector        = Icons.Default.Bluetooth,
                        contentDescription = null,
                        modifier           = Modifier.size(96.dp),
                        tint               = MaterialTheme.colorScheme.onPrimary,
                    )
                }
            }
            val (headline, hint) = when {
                result != null -> R.string.weigh_in_saved to null
                isConnected    -> R.string.weigh_in_step_on to R.string.weigh_in_step_on_hint
                isBusy         -> R.string.weigh_in_connecting to R.string.weigh_in_connecting_hint
                else           -> R.string.weigh_in_not_connected to R.string.weigh_in_not_connected_hint
            }
            Text(
                text      = stringResource(headline),
                style     = MaterialTheme.typography.headlineLarge,
                color     = MaterialTheme.colorScheme.onPrimaryContainer,
                textAlign = TextAlign.Center,
            )
            if (hint != null) Text(
                text      = stringResource(hint),
                style     = MaterialTheme.typography.bodyLarge,
                color     = MaterialTheme.colorScheme.onPrimaryContainer,
                textAlign = TextAlign.Center,
            )
        }
    }
    val panel: @Composable (Modifier) -> Unit = { modifier ->
        Column(
            modifier = modifier
                .padding(12.dp)
                .widthIn(max = 560.dp)
                .clip(MaterialTheme.shapes.extraLarge)
                .background(MaterialTheme.colorScheme.surface)
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            WeighInStep(
                label = stringResource(R.string.weigh_in_step_connected),
                done  = isConnected || result != null,
            )
            WeighInStep(
                label = weight?.type?.getDisplayName(LocalContext.current)
                    ?: stringResource(R.string.measurement_type_weight),
                done  = weightText != null,
                value = weightText,
            )
            composition.take(MAX_COMPOSITION_STEPS).forEach {
                WeighInStep(
                    label = it.type.getDisplayName(LocalContext.current),
                    done  = true,
                    value = LocaleUtils.formatValueForDisplay(it.value.floatValue.toString(), it.type.unit),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val buttonModifier = Modifier.weight(1f).height(56.dp)
                if (result != null) {
                    Button(onClick = { navController.popBackStack() }, modifier = buttonModifier) {
                        Text(stringResource(R.string.weigh_in_done))
                    }
                } else {
                    Button(
                        onClick  = connectAction.onClick,
                        enabled  = !isBusy && status != ConnectionStatus.BROADCAST_LISTENING,
                        modifier = buttonModifier,
                    ) {
                        Text(stringResource(if (isConnected) R.string.weigh_in_disconnect else R.string.weigh_in_connect))
                    }
                    FilledTonalButton(onClick = addAction.onClick, modifier = buttonModifier) {
                        Text(stringResource(R.string.weigh_in_by_hand), textAlign = TextAlign.Center)
                    }
                }
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.primaryContainer)) {
        if (maxHeight < 480.dp) { // a phone in landscape
            Row(verticalAlignment = Alignment.CenterVertically) {
                hero(Modifier.weight(1f))
                panel(Modifier.weight(1f))
            }
        } else {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                hero(Modifier.weight(1f))
                panel(Modifier)
            }
        }
    }
}

private const val MAX_COMPOSITION_STEPS = 3

@Composable
private fun WeighInStep(label: String, done: Boolean, value: String? = null) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            imageVector        = if (done) Icons.Default.Check else Icons.Default.Schedule,
            contentDescription = stringResource(if (done) R.string.weigh_in_step_done else R.string.weigh_in_step_pending),
            modifier           = Modifier
                .size(32.dp)
                .clip(cookieShape(lobes = 9, depth = if (done) 0f else 0.12f))
                .background(if (done) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiaryContainer)
                .padding(6.dp),
            tint = if (done) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onTertiaryContainer,
        )
        Text(
            text     = label,
            modifier = Modifier.weight(1f).padding(start = 14.dp),
            style    = MaterialTheme.typography.titleSmall,
        )
        if (value != null) Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}
