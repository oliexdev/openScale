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

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.health.openscale.BuildConfig
import com.health.openscale.R
import com.health.openscale.core.usecase.MeasurementDemoUseCase
import com.health.openscale.core.utils.LogManager
import com.health.openscale.ui.screen.components.AppLogo
import com.health.openscale.ui.screen.components.AppPage
import com.health.openscale.ui.screen.components.OptionSheet
import com.health.openscale.ui.screen.components.PageColumn
import com.health.openscale.ui.screen.components.RowGroup
import com.health.openscale.ui.screen.components.SectionTitle
import com.health.openscale.ui.screen.components.SwitchRow
import com.health.openscale.ui.screen.components.ValueRow
import com.health.openscale.ui.shared.SharedViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun AboutScreen(sharedViewModel: SharedViewModel, onBack: (() -> Unit)?) {
    val context = LocalContext.current

    fun open(url: String) = try {
        context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
    } catch (e: ActivityNotFoundException) {
        LogManager.w("AboutScreen", "No app opens $url", e)
    }

    AppPage(stringResource(R.string.about_screen_title), onBack = onBack) {
        PageColumn {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                AppLogo(Modifier.size(128.dp))
                Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineSmall)
                Text(
                    text = stringResource(R.string.version_info, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            RowGroup {
                ValueRow(stringResource(R.string.project_homepage_display), onClick = { open("https://github.com/oliexdev/openScale") })
                ValueRow(
                    title = stringResource(R.string.about_license),
                    value = "GPLv3",
                    onClick = { open("https://www.gnu.org/licenses/gpl-3.0.html") },
                )
                ValueRow(stringResource(R.string.maintainer_label), value = "olie.xdev")
            }
            LogFileRows(sharedViewModel)
            if (BuildConfig.DEBUG) DemoDataRows(sharedViewModel)
        }
    }
}

@Composable
internal fun LogFileRows(sharedViewModel: SharedViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isLogging by sharedViewModel.isFileLoggingEnabled.collectAsStateWithLifecycle(false)
    val hasLogFile = remember(isLogging) { LogManager.getLogFile()?.exists() == true }
    var isDialogOpen by rememberSaveable { mutableStateOf(false) }

    fun setLogging(isOn: Boolean) {
        scope.launch {
            sharedViewModel.setFileLoggingEnabled(isOn)
            LogManager.updateLoggingPreference(isOn)
        }
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val isExported = withContext(Dispatchers.IO) { LogManager.exportLogToUri(context, uri) }
            sharedViewModel.showSnackbar(messageResId = if (isExported) R.string.log_export_success else R.string.log_export_error)
        }
    }

    RowGroup {
        SwitchRow(
            title = stringResource(R.string.file_logging_label),
            supporting = stringResource(R.string.file_logging_hint),
            checked = isLogging,
            onCheckedChange = { if (it) isDialogOpen = true else setLogging(false) },
        )
        if (isLogging || hasLogFile) {
            ValueRow(
                title = stringResource(R.string.export_log_file_button),
                onClick = {
                    val file = LogManager.getLogFile()?.takeIf { it.exists() }
                    try {
                        if (file != null) export.launch(file.name)
                        else sharedViewModel.showSnackbar(messageResId = R.string.log_export_no_file_to_export)
                    } catch (e: ActivityNotFoundException) {
                        LogManager.e("AboutScreen", "No app to save the log file with", e)
                        sharedViewModel.showSnackbar(messageResId = R.string.log_export_no_app_error)
                    }
                },
            )
        }
    }
    if (isDialogOpen) {
        AlertDialog(
            onDismissRequest = { isDialogOpen = false },
            title = { Text(stringResource(R.string.enable_file_logging_dialog_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(R.string.enable_file_logging_dialog_message))
                    if (hasLogFile) Text(stringResource(R.string.enable_file_logging_dialog_message_warning))
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    isDialogOpen = false
                    setLogging(true)
                }) { Text(stringResource(R.string.enable_button)) }
            },
            dismissButton = {
                TextButton(onClick = { isDialogOpen = false }) { Text(stringResource(R.string.cancel_button)) }
            },
        )
    }
}

/** Only in debug builds. */
@Composable
private fun DemoDataRows(sharedViewModel: SharedViewModel) {
    val context = LocalContext.current
    var scenario by rememberSaveable { mutableStateOf(MeasurementDemoUseCase.DemoScenario.TREND_PROGRESS) }
    var range by rememberSaveable { mutableStateOf(MeasurementDemoUseCase.TimeRange.LAST_6_MONTHS) }
    var isWiping by rememberSaveable { mutableStateOf(false) }
    var isScenarioSheetOpen by rememberSaveable { mutableStateOf(false) }
    var isRangeSheetOpen by rememberSaveable { mutableStateOf(false) }
    var isDialogOpen by rememberSaveable { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionTitle(stringResource(R.string.dev_tools_title))
        RowGroup {
            ValueRow(
                title = stringResource(R.string.dev_tools_scenario_label),
                value = scenario.getDisplayName(context),
                onClick = { isScenarioSheetOpen = true },
            )
            ValueRow(
                title = stringResource(R.string.dev_tools_time_range_label),
                value = range.getDisplayName(context),
                onClick = { isRangeSheetOpen = true },
            )
            SwitchRow(stringResource(R.string.dev_tools_wipe_data_label), checked = isWiping, onCheckedChange = { isWiping = it })
            ValueRow(stringResource(R.string.dev_tools_generate_button), destructive = true, onClick = { isDialogOpen = true })
        }
    }
    if (isScenarioSheetOpen) {
        OptionSheet(
            title = stringResource(R.string.dev_tools_scenario_label),
            options = MeasurementDemoUseCase.DemoScenario.entries,
            selected = scenario,
            onSelect = { scenario = it },
            onDismiss = { isScenarioSheetOpen = false },
            label = { it.getDisplayName(context) },
        )
    }
    if (isRangeSheetOpen) {
        OptionSheet(
            title = stringResource(R.string.dev_tools_time_range_label),
            options = MeasurementDemoUseCase.TimeRange.entries,
            selected = range,
            onSelect = { range = it },
            onDismiss = { isRangeSheetOpen = false },
            label = { it.getDisplayName(context) },
        )
    }
    if (isDialogOpen) {
        AlertDialog(
            onDismissRequest = { isDialogOpen = false },
            title = { Text(stringResource(R.string.dev_tools_dialog_title)) },
            text = { Text(stringResource(if (isWiping) R.string.dev_tools_dialog_wipe_warning else R.string.dev_tools_dialog_add_warning)) },
            confirmButton = {
                TextButton(onClick = {
                    isDialogOpen = false
                    sharedViewModel.generateDemoData(scenario, range, isWiping)
                }) { Text(stringResource(R.string.dev_tools_dialog_confirm), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { isDialogOpen = false }) { Text(stringResource(R.string.cancel_button)) }
            },
        )
    }
}
