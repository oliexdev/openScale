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
import androidx.navigation.NavController
import com.health.openscale.R
import com.health.openscale.ui.navigation.Routes
import com.health.openscale.ui.screen.settings.BluetoothViewModel
import com.health.openscale.ui.shared.SharedViewModel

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
    val bluetooth = rememberBluetoothActionButton(bluetoothViewModel, sharedViewModel, navController)
    HeaderAction(bluetooth.icon, bluetooth.contentDescription.orEmpty(), bluetooth.tint ?: LocalContentColor.current, bluetooth.onClick)

    val switchUser = stringResource(R.string.content_desc_switch_user, selectedUser.name)
    IconButton(onClick = { isUserSheetOpen = true }, modifier = Modifier.semantics { contentDescription = switchUser }) {
        UserAvatar(selectedUser)
    }
    if (isUserSheetOpen) {
        UserSheet(navController, sharedViewModel, selectedUser.id, onDismiss = { isUserSheetOpen = false })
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
    AppSheet(title = stringResource(R.string.user_sheet_title), onDismiss = onDismiss) {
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
