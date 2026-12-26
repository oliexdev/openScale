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

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.health.openscale.R
import com.health.openscale.core.data.AutoBackupState
import com.health.openscale.core.data.SupportedLanguage
import com.health.openscale.core.data.ThemeMode
import com.health.openscale.core.utils.LocaleUtils
import com.health.openscale.ui.navigation.Routes
import com.health.openscale.ui.screen.components.AppPage
import com.health.openscale.ui.screen.components.MainActions
import com.health.openscale.ui.screen.components.PageColumn
import com.health.openscale.ui.screen.components.RowGroup
import com.health.openscale.ui.screen.components.ValueRow
import com.health.openscale.ui.screen.scale.BluetoothViewModel
import com.health.openscale.ui.shared.SharedViewModel

/** @param selectedRoute the page that stands beside the list, if there is room for two. */
@Composable
fun SettingsScreen(
    navController: NavController,
    sharedViewModel: SharedViewModel,
    settingsViewModel: SettingsViewModel,
    bluetoothViewModel: BluetoothViewModel,
    selectedRoute: String?,
    onOpen: (route: String) -> Unit,
) {
    val types by sharedViewModel.measurementTypes.collectAsStateWithLifecycle()
    val scale by bluetoothViewModel.savedDevice.collectAsStateWithLifecycle()
    val themeMode by sharedViewModel.themeMode.collectAsStateWithLifecycle(ThemeMode.SYSTEM)
    val languageCode by sharedViewModel.appLanguageCode.collectAsStateWithLifecycle(null)

    AppPage(
        title = stringResource(R.string.route_title_settings),
        actions = { MainActions(navController, sharedViewModel, bluetoothViewModel) },
    ) {
        PageColumn {
            @Composable
            fun Item(icon: ImageVector, @StringRes title: Int, route: String, value: String? = null) = ValueRow(
                title = stringResource(title),
                value = value,
                selected = route == selectedRoute,
                leading = { Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
                onClick = { onOpen(route) },
            )
            RowGroup {
                val active = types.count { it.visibility != TypeVisibility.HIDDEN && it.key !in typesWithoutSettings }
                Item(
                    Icons.Default.Tune, R.string.settings_item_measurement_types, Routes.MEASUREMENT_TYPES,
                    stringResource(R.string.settings_types_active, active),
                )
                ValueRow(
                    title = stringResource(R.string.measurement_source_scale),
                    value = scale?.label ?: stringResource(R.string.evaluation_none),
                    selected = selectedRoute == Routes.SCALE_SETTINGS,
                    leading = { Icon(Icons.Default.Bluetooth, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
                    onClick = { if (scale == null) navController.navigate(Routes.SCALE_SEARCH) else onOpen(Routes.SCALE_SETTINGS) },
                )
                Item(Icons.Outlined.Notifications, R.string.settings_reminder_title, Routes.REMINDER_SETTINGS, reminderSummary(sharedViewModel))
            }
            RowGroup {
                Item(Icons.Outlined.Storage, R.string.settings_item_data_management, Routes.DATA_MANAGEMENT_SETTINGS, backupSummary(settingsViewModel))
            }
            RowGroup {
                Item(Icons.Outlined.Palette, R.string.settings_appearance_title, Routes.APPEARANCE_SETTINGS, stringResource(themeMode.displayNameResId))
                Item(
                    Icons.Outlined.Language, R.string.settings_language_label, Routes.LANGUAGE_SETTINGS,
                    SupportedLanguage.fromCode(languageCode)?.nativeDisplayName ?: stringResource(R.string.theme_system),
                )
                Item(Icons.Outlined.Info, R.string.about_screen_title, Routes.ABOUT_SETTINGS)
            }
        }
    }
}

@Composable
private fun reminderSummary(sharedViewModel: SharedViewModel): String {
    val isEnabled by sharedViewModel.reminderEnabled.collectAsStateWithLifecycle(false)
    val days by sharedViewModel.reminderDays.collectAsStateWithLifecycle(emptySet())
    val hour by sharedViewModel.reminderHour.collectAsStateWithLifecycle(0)
    val minute by sharedViewModel.reminderMinute.collectAsStateWithLifecycle(0)
    if (!isEnabled) return stringResource(R.string.switch_off)

    val on = weekDays().filter { it.name in days }
    val dayText = when (on.size) {
        7 -> stringResource(R.string.interval_daily)
        in 0..3 -> on.map { stringResource(it.shortNameResId) }.joinToString()
        else -> LocaleUtils.formatDays(on.size)
    }
    return "$dayText, ${LocaleUtils.formatTime(todayAt(hour, minute))}"
}

@Composable
private fun backupSummary(settingsViewModel: SettingsViewModel): String {
    val state by settingsViewModel.autoBackupState.collectAsStateWithLifecycle()
    val lastBackup by settingsViewModel.autoBackupLastSuccessfulTimestamp.collectAsStateWithLifecycle()
    return when {
        state == AutoBackupState.OFF -> stringResource(R.string.settings_backup_none)
        state == AutoBackupState.PAUSED || lastBackup == 0L -> stringResource(R.string.settings_backup_paused)
        else -> stringResource(R.string.settings_backup_on_day, LocaleUtils.toLocalDate(lastBackup).format(LocaleUtils.dateFormatter("dMMM")))
    }
}
