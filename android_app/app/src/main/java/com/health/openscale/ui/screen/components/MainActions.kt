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
package com.health.openscale.ui.screen.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.BluetoothConnected
import androidx.compose.material.icons.filled.BluetoothDisabled
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.health.openscale.R
import com.health.openscale.core.data.ConnectionStatus
import com.health.openscale.ui.navigation.Routes
import com.health.openscale.ui.screen.scale.BluetoothViewModel
import com.health.openscale.ui.shared.SharedViewModel
import com.health.openscale.ui.theme.warning

/** What the header of every main page offers: enter a measurement, weigh, switch the user. */
@Composable
fun MainActions(
    navController: NavController,
    sharedViewModel: SharedViewModel,
    bluetoothViewModel: BluetoothViewModel,
) {
    val user by sharedViewModel.selectedUser.collectAsState()
    var isUserSheetOpen by remember { mutableStateOf(false) }
    val selectedUser = user ?: return

    HeaderAction(Icons.Default.Add, stringResource(R.string.action_add_measurement_desc)) {
        navController.navigate(Routes.measurementForm(measurementId = null, userId = selectedUser.id))
    }
    WeighAction(navController, bluetoothViewModel)

    val switchUser = stringResource(R.string.content_desc_switch_user, selectedUser.name)
    IconButton(onClick = { isUserSheetOpen = true }, modifier = Modifier.semantics { contentDescription = switchUser }) {
        UserAvatar(selectedUser)
    }
    if (isUserSheetOpen) {
        UserSheet(navController, sharedViewModel, selectedUser.id, onDismiss = { isUserSheetOpen = false })
    }
}

/** Starts a weigh-in, disconnects a connected scale, or starts the search as long as there is no scale. */
@Composable
private fun WeighAction(navController: NavController, bluetoothViewModel: BluetoothViewModel) {
    val scale by bluetoothViewModel.savedDevice.collectAsStateWithLifecycle()
    val status by bluetoothViewModel.connectionStatus.collectAsStateWithLifecycle()
    val isOn by bluetoothViewModel.isBluetoothOn.collectAsStateWithLifecycle()
    val isDeveloperMode by bluetoothViewModel.developerModeEnabled.collectAsStateWithLifecycle(false)
    val isConnected = status == ConnectionStatus.CONNECTING || status == ConnectionStatus.CONNECTED || status == ConnectionStatus.BROADCAST_LISTENING

    HeaderAction(
        icon = when {
            !isOn -> Icons.Default.BluetoothDisabled
            isConnected -> Icons.Default.BluetoothConnected
            else -> Icons.Default.Bluetooth
        },
        description = listOfNotNull(
            scale?.let {
                stringResource(if (isConnected) R.string.bluetooth_action_disconnect_desc else R.string.bluetooth_action_connect_to_desc, it.label)
            } ?: stringResource(R.string.overview_connect_scale),
            if (isOn) null else stringResource(R.string.bluetooth_disabled_title),
            if (isDeveloperMode) stringResource(R.string.developer_mode_active_icon_desc) else null,
        ).joinToString(),
        tint = when {
            // Nothing is stored in this mode, so it has to be visible where people weigh themselves.
            isDeveloperMode -> MaterialTheme.colorScheme.error
            !isOn -> MaterialTheme.colorScheme.warning
            isConnected -> MaterialTheme.colorScheme.primary
            else -> LocalContentColor.current
        },
    ) {
        when {
            scale == null -> navController.navigate(Routes.SCALE_SEARCH)
            isConnected -> bluetoothViewModel.disconnectDevice()
            else -> navController.navigate(Routes.WEIGHING)
        }
    }
}

/** Switches the user; also the place where users are added and edited. */
@Composable
private fun UserSheet(
    navController: NavController,
    sharedViewModel: SharedViewModel,
    selectedUserId: Int,
    onDismiss: () -> Unit,
) {
    val users by sharedViewModel.allUsers.collectAsState()
    AppSheet(title = stringResource(R.string.measurement_type_user), onDismiss = onDismiss) {
        RowGroup {
            users.forEach { user ->
                ValueRow(
                    title = user.name,
                    selected = user.id == selectedUserId,
                    leading = {
                        UserAvatar(
                            name = user.name,
                            icon = user.icon,
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                        )
                    },
                    trailing = {
                        HeaderAction(Icons.Outlined.Edit, stringResource(R.string.user_settings_content_description_edit)) {
                            onDismiss()
                            navController.navigate(Routes.userDetail(user.id))
                        }
                    },
                    onClick = {
                        onDismiss()
                        sharedViewModel.selectUser(user.id)
                    },
                )
            }
            ValueRow(
                title = stringResource(R.string.action_add_user),
                leading = { Icon(Icons.Default.PersonAdd, contentDescription = null) },
                onClick = {
                    onDismiss()
                    navController.navigate(Routes.userDetail(null))
                },
            )
        }
    }
}
