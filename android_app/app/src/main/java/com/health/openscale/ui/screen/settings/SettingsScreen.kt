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

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.ShowChart
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.health.openscale.R
import com.health.openscale.ui.components.MeasurementIcon
import com.health.openscale.ui.navigation.Routes
import com.health.openscale.ui.screen.components.connectedRowShape
import com.health.openscale.ui.screen.components.cookieShape
import com.health.openscale.ui.screen.components.expressiveShape
import com.health.openscale.ui.shared.SharedViewModel
import com.health.openscale.ui.theme.card

/**
 * Represents an item in the main settings screen.
 *
 * @param label The text label displayed for the settings item.
 * @param icon The [ImageVector] to be displayed as an icon for the item.
 * @param route The navigation route associated with this settings item.
 * @param summary What the category holds, shown below the label.
 */
data class SettingsItem(
    val label: String,
    val icon: ImageVector,
    val route: String,
    val summary: String
)

/**
 * Composable function for the main settings screen.
 * It displays a list of settings categories that the user can navigate to.
 *
 * @param navController The [NavController] used for navigating to different settings screens.
 * @param sharedViewModel The [SharedViewModel] used to update shared UI elements like the top bar title.
 * @param bluetoothViewModel The [BluetoothViewModel] that knows the saved scale.
 * @param selectedRoute Route of the category shown in the detail pane, highlighted in the list.
 * @param onOpenItem Opens a category in the detail pane; `null` navigates to its screen instead.
 */
@Composable
fun SettingsScreen(
    navController: NavController,
    sharedViewModel: SharedViewModel,
    bluetoothViewModel: BluetoothViewModel,
    selectedRoute: String? = null,
    onOpenItem: ((String) -> Unit)? = null
) {
    // Define strings for titles and content descriptions in the Composable context
    val generalSettingsLabel = stringResource(R.string.settings_item_general)
    val userSettingsLabel = stringResource(R.string.settings_item_user)
    val measurementTypesLabel = stringResource(R.string.settings_item_measurement_types)
    val bluetoothLabel = stringResource(R.string.settings_item_bluetooth)
    val chartSettingsLabel = stringResource(R.string.settings_item_chart)
    val dataManagementLabel = stringResource(R.string.settings_item_data_management)
    val aboutLabel = stringResource(R.string.settings_item_about)

    val items = listOf(
        SettingsItem(
            label = generalSettingsLabel,
            icon = Icons.Default.Tune,
            route = Routes.GENERAL_SETTINGS,
            summary = stringResource(R.string.settings_item_general_summary)
        ),
        SettingsItem(
            label = userSettingsLabel,
            icon = Icons.Default.Person,
            route = Routes.USER_SETTINGS,
            summary = stringResource(R.string.settings_item_user_summary)
        ),
        SettingsItem(
            label = measurementTypesLabel,
            icon = Icons.Default.Edit,
            route = Routes.MEASUREMENT_TYPES,
            summary = stringResource(R.string.settings_item_measurement_types_summary)
        ),
        SettingsItem(
            label = bluetoothLabel,
            icon = Icons.Filled.Bluetooth,
            route = Routes.BLUETOOTH_SETTINGS,
            summary = stringResource(R.string.settings_item_bluetooth_summary)
        ),
        SettingsItem(
            label = chartSettingsLabel,
            icon = Icons.AutoMirrored.Filled.ShowChart,
            route = Routes.CHART_SETTINGS,
            summary = stringResource(R.string.settings_item_chart_summary)
        ),
        SettingsItem(
            label = dataManagementLabel,
            icon = Icons.Filled.Storage,
            route = Routes.DATA_MANAGEMENT_SETTINGS,
            summary = stringResource(R.string.settings_item_data_management_summary)
        ),
        SettingsItem(
            label = aboutLabel,
            icon = Icons.Default.Info,
            route = Routes.ABOUT_SETTINGS,
            summary = stringResource(R.string.settings_item_about_summary)
        )
    )

    val settingsScreenTitle = stringResource(R.string.route_title_settings)
    // As the list beside a detail pane (a category is shown), that category owns the top bar.
    if (selectedRoute == null) {
        LaunchedEffect(Unit) {
            sharedViewModel.setTopBarTitle(settingsScreenTitle)
            sharedViewModel.setTopBarActions(emptyList())
        }
    }

    val openItem = onOpenItem ?: { route -> navController.navigate(route) }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        UserRow(
            sharedViewModel = sharedViewModel,
            onAddUser = { navController.navigate(Routes.userDetail(null)) },
        )
        ScaleCard(
            bluetoothViewModel = bluetoothViewModel,
            onConnect = { navController.navigate(Routes.WEIGH_IN) },
            onFindScale = { openItem(Routes.BLUETOOTH_SETTINGS) },
        )
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            items.forEachIndexed { index, item ->
                ListItem(
                    modifier = Modifier
                        .clip(connectedRowShape(index, items.size))
                        .clickable { openItem(item.route) },
                    colors = ListItemDefaults.colors(
                        containerColor = if (item.route == selectedRoute) MaterialTheme.colorScheme.secondaryContainer
                        else MaterialTheme.colorScheme.card
                    ),
                    headlineContent = { Text(item.label, style = MaterialTheme.typography.titleMedium) },
                    supportingContent = { Text(item.summary) },
                    leadingContent = {
                        val (container, content) = with(MaterialTheme.colorScheme) {
                            listOf(
                                secondaryContainer to onSecondaryContainer,
                                tertiaryContainer to onTertiaryContainer,
                                primaryContainer to onPrimaryContainer,
                            )[index % 3]
                        }
                        ShapedIcon(item.icon, expressiveShape(index), container, content, size = 44.dp)
                    },
                    trailingContent = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null) }
                )
            }
        }
        Text(
            text = stringResource(R.string.settings_privacy_note),
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun ShapedIcon(icon: ImageVector, shape: Shape, container: Color, content: Color, size: Dp) {
    Icon(
        imageVector = icon,
        contentDescription = null,
        modifier = Modifier.size(size).clip(shape).background(container).padding(size / 4),
        tint = content,
    )
}

/** Switches the user, or adds one. */
@Composable
private fun UserRow(sharedViewModel: SharedViewModel, onAddUser: () -> Unit) {
    val users by sharedViewModel.allUsers.collectAsState()
    val selectedUserId by sharedViewModel.selectedUserId.collectAsState()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.extraLarge)
            .background(MaterialTheme.colorScheme.tertiaryContainer)
            .horizontalScroll(rememberScrollState())
            .padding(10.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        users.forEach { user ->
            val selected = user.id == selectedUserId
            Surface(
                selected = selected,
                onClick = { sharedViewModel.selectUser(user.id) },
                shape = if (selected) CircleShape else MaterialTheme.shapes.medium,
                color = if (selected) MaterialTheme.colorScheme.onTertiaryContainer
                else MaterialTheme.colorScheme.tertiary.copy(alpha = 0.16f),
                contentColor = if (selected) MaterialTheme.colorScheme.tertiaryContainer
                else MaterialTheme.colorScheme.onTertiaryContainer,
            ) {
                Row(
                    modifier = Modifier.height(56.dp).padding(start = 14.dp, end = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    MeasurementIcon(icon = user.icon.resource)
                    Text(user.name, style = MaterialTheme.typography.titleMedium)
                }
            }
        }
        Surface(
            onClick = onAddUser,
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.16f),
        ) {
            Box(Modifier.size(width = 64.dp, height = 56.dp), Alignment.Center) {
                Icon(Icons.Default.Add, contentDescription = stringResource(R.string.user_settings_content_description_add_user))
            }
        }
    }
}

/** The saved scale, or the way to one. */
@Composable
private fun ScaleCard(bluetoothViewModel: BluetoothViewModel, onConnect: () -> Unit, onFindScale: () -> Unit) {
    val savedDevice by bluetoothViewModel.savedDevice.collectAsState()
    val device = savedDevice
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.extraLarge)
            .background(MaterialTheme.colorScheme.primaryContainer)
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ShapedIcon(
                icon = Icons.Default.Bluetooth,
                shape = cookieShape(lobes = 9, depth = 0.12f),
                container = MaterialTheme.colorScheme.primary,
                content = MaterialTheme.colorScheme.onPrimary,
                size = 60.dp,
            )
            Column(Modifier.padding(start = 16.dp)) {
                Text(
                    text = if (device == null) stringResource(R.string.settings_scale_none)
                    else device.name.ifBlank { device.determinedHandlerDisplayName ?: stringResource(R.string.unknown_device) },
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
                device?.determinedHandlerDisplayName?.takeIf { it != device.name }?.let {
                    Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val buttonModifier = Modifier.weight(1f).heightIn(min = 52.dp)
            if (device == null) {
                Button(onClick = onFindScale, modifier = buttonModifier) { Text(stringResource(R.string.settings_scale_find)) }
            } else {
                Button(onClick = onConnect, modifier = buttonModifier) { Text(stringResource(R.string.weigh_in)) }
                FilledTonalButton(onClick = onFindScale, modifier = buttonModifier) {
                    Text(stringResource(R.string.settings_scale_find_another), textAlign = TextAlign.Center)
                }
            }
        }
    }
}
