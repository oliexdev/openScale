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

import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.health.openscale.R
import com.health.openscale.core.data.AutoBackupState
import com.health.openscale.core.data.BackupInterval
import com.health.openscale.core.data.User
import com.health.openscale.core.usecase.StoredBackup
import com.health.openscale.core.utils.LocaleUtils
import com.health.openscale.ui.screen.components.AppPage
import com.health.openscale.ui.screen.components.AppSheet
import com.health.openscale.ui.screen.components.ConfirmDialog
import com.health.openscale.ui.screen.components.ExportSheet
import com.health.openscale.ui.screen.components.OptionSheet
import com.health.openscale.ui.screen.components.PageColumn
import com.health.openscale.ui.screen.components.PrimaryButton
import com.health.openscale.ui.screen.components.RowGroup
import com.health.openscale.ui.screen.components.SwitchRow
import com.health.openscale.ui.screen.components.UserAvatar
import com.health.openscale.ui.screen.components.ValueRow
import com.health.openscale.ui.screen.dialog.DeleteConfirmationDialog
import com.health.openscale.ui.shared.SharedViewModel
import java.time.LocalDate
import kotlinx.coroutines.launch

private val ImportMimeTypes = arrayOf("text/csv", "text/comma-separated-values", "application/csv", "text/plain", "application/zip")

/** @param onBack null when the page stands beside the settings list. */
@Composable
fun DataManagementScreen(
    sharedViewModel: SharedViewModel,
    settingsViewModel: SettingsViewModel,
    onBack: (() -> Unit)?,
    onOpenBackup: () -> Unit,
) {
    val users by sharedViewModel.allUsers.collectAsStateWithLifecycle()
    val selectedUser by sharedViewModel.selectedUser.collectAsStateWithLifecycle()
    val isBusy by settingsViewModel.isDataBusy.collectAsStateWithLifecycle()
    val pendingImport by settingsViewModel.pendingImport.collectAsStateWithLifecycle()
    var isExportOpen by rememberSaveable { mutableStateOf(false) }
    var isUserChoiceOpen by rememberSaveable { mutableStateOf(false) }
    var userIdToClear by rememberSaveable { mutableStateOf<Int?>(null) }
    var isDeleteAllOpen by rememberSaveable { mutableStateOf(false) }
    val fileTypes = stringResource(R.string.data_file_types)
    val deleteMeasurementsLabel = stringResource(R.string.settings_delete_all_measurement_data)

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val user = pendingImport?.user ?: selectedUser
        if (uri != null && user != null) settingsViewModel.prepareImport(uri, user)
    }

    AppPage(
        title = stringResource(R.string.settings_item_data_management),
        onBack = onBack,
        actions = { BusyIndicator(isBusy) },
    ) {
        PageColumn {
            RowGroup { ValueRow(stringResource(R.string.backup_title), value = backupSummary(settingsViewModel), onClick = onOpenBackup) }
            if (users.isNotEmpty()) {
                RowGroup {
                    ValueRow(stringResource(R.string.export_title), value = fileTypes, onClick = { isExportOpen = true })
                    ValueRow(stringResource(R.string.import_title), value = fileTypes, onClick = { importLauncher.launch(ImportMimeTypes) })
                }
            }
            RowGroup {
                if (users.isNotEmpty()) {
                    ValueRow(
                        title = deleteMeasurementsLabel,
                        destructive = true,
                        onClick = { if (users.size > 1) isUserChoiceOpen = true else userIdToClear = users.first().id },
                    )
                }
                ValueRow(stringResource(R.string.settings_delete_entire_database), destructive = true, onClick = { isDeleteAllOpen = true })
            }
        }
    }

    if (isExportOpen) ExportSheet(sharedViewModel, onDismiss = { isExportOpen = false })
    pendingImport?.let { import ->
        ImportSheet(import, users, isBusy, settingsViewModel, onChooseFile = { importLauncher.launch(ImportMimeTypes) })
    }
    if (isUserChoiceOpen) {
        OptionSheet(
            title = deleteMeasurementsLabel,
            options = users,
            selected = null,
            onSelect = { userIdToClear = it.id },
            onDismiss = { isUserChoiceOpen = false },
            label = { it.name },
            leading = { UserAvatar(it) },
        )
    }
    users.find { it.id == userIdToClear }?.let { user ->
        DeleteConfirmationDialog(
            onDismissRequest = { userIdToClear = null },
            onConfirm = { settingsViewModel.deleteAllMeasurements(user) },
            title = stringResource(R.string.dialog_title_delete_user_data_confirmation),
            text = stringResource(R.string.dialog_message_delete_user_data_confirmation, user.name),
        )
    }
    if (isDeleteAllOpen) {
        DeleteConfirmationDialog(
            onDismissRequest = { isDeleteAllOpen = false },
            onConfirm = settingsViewModel::deleteEverything,
            title = stringResource(R.string.dialog_title_delete_entire_database_confirmation),
            text = stringResource(R.string.dialog_message_delete_entire_database_confirmation),
        )
    }
}

@Composable
private fun BusyIndicator(isBusy: Boolean) {
    if (isBusy) CircularProgressIndicator(Modifier.padding(12.dp).size(24.dp), strokeWidth = 3.dp)
}

@Composable
internal fun backupSummary(settingsViewModel: SettingsViewModel): String {
    val state by settingsViewModel.autoBackupState.collectAsStateWithLifecycle()
    val lastBackup by settingsViewModel.autoBackupLastSuccessfulTimestamp.collectAsStateWithLifecycle()
    return when {
        state == AutoBackupState.OFF -> stringResource(R.string.switch_off)
        state == AutoBackupState.PAUSED -> stringResource(R.string.settings_backup_paused)
        lastBackup == 0L -> stringResource(R.string.backup_none_yet)
        else -> LocaleUtils.formatMoment(lastBackup)
    }
}

/** What a chosen file would bring, before anything is stored. */
@Composable
private fun ImportSheet(
    import: SettingsViewModel.PendingImport,
    users: List<User>,
    isBusy: Boolean,
    settingsViewModel: SettingsViewModel,
    onChooseFile: () -> Unit,
) {
    var isPickingUser by remember { mutableStateOf(false) }
    if (isPickingUser) {
        OptionSheet(
            title = stringResource(R.string.measurement_type_user),
            options = users,
            selected = import.user,
            onSelect = { settingsViewModel.prepareImport(import.uri, it) },
            onDismiss = { isPickingUser = false },
            label = { it.name },
            leading = { UserAvatar(it) },
        )
        return
    }

    val report = import.preview
    AppSheet(title = stringResource(R.string.import_title), onDismiss = settingsViewModel::cancelImport) {
        Text(import.fileName, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (report == null) {
            Text(stringResource(R.string.import_not_readable))
            PrimaryButton(stringResource(R.string.import_other_file), onChooseFile)
            return@AppSheet
        }
        RowGroup {
            if (users.size > 1) {
                ValueRow(stringResource(R.string.measurement_type_user), value = import.user.name, onClick = { isPickingUser = true })
            }
            report.period?.let { period ->
                ValueRow(stringResource(R.string.import_new), value = "${report.importedMeasurementsCount}")
                ValueRow(stringResource(R.string.report_label_period), value = LocaleUtils.formatPeriod(period.first, period.last))
                val context = LocalContext.current
                ValueRow(stringResource(R.string.import_values), supporting = report.importedTypes.joinToString { it.getDisplayName(context) })
            }
            @Composable
            fun Skipped(@StringRes label: Int, count: Int) {
                if (count > 0) ValueRow(stringResource(label), value = "$count")
            }
            Skipped(R.string.import_existing, report.ignoredMeasurementsCount)
            Skipped(R.string.import_without_date, report.linesSkippedMissingDate + report.linesSkippedDateParseError)
            Skipped(R.string.import_unreadable, report.valuesSkippedParseError)
            if (report.skippedColumns.isNotEmpty()) {
                ValueRow(stringResource(R.string.import_unknown_columns), supporting = report.skippedColumns.joinToString())
            }
        }
        if (report.importedMeasurementsCount > 0) {
            PrimaryButton(
                text = pluralStringResource(R.plurals.import_button, report.importedMeasurementsCount, report.importedMeasurementsCount),
                onClick = settingsViewModel::confirmImport,
                enabled = !isBusy,
            )
        } else {
            Text(stringResource(R.string.import_nothing_new))
            PrimaryButton(stringResource(R.string.import_other_file), onChooseFile)
        }
    }
}

@Composable
fun BackupScreen(settingsViewModel: SettingsViewModel, onBack: () -> Unit) {
    val state by settingsViewModel.autoBackupState.collectAsStateWithLifecycle()
    val folderUri by settingsViewModel.autoBackupLocationUri.collectAsStateWithLifecycle()
    val lastBackup by settingsViewModel.autoBackupLastSuccessfulTimestamp.collectAsStateWithLifecycle()
    val nextBackup by settingsViewModel.autoBackupNextRunAtMillis.collectAsStateWithLifecycle()
    val pendingRestore by settingsViewModel.pendingRestore.collectAsStateWithLifecycle()
    val isBusy by settingsViewModel.isDataBusy.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var storedBackups by remember { mutableStateOf<List<StoredBackup>>(emptyList()) }

    val folderLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) settingsViewModel.setAutoBackupFolder(uri)
    }
    val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) settingsViewModel.backupToFile(uri)
    }
    val openLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) settingsViewModel.prepareRestore(uri)
    }
    val chooseFolder = { folderLauncher.launch(folderUri?.let(::folderDocumentUri)) }
    val chooseFile = { openLauncher.launch(arrayOf("*/*")) }

    AppPage(
        title = stringResource(R.string.backup_title),
        onBack = onBack,
        actions = { BusyIndicator(isBusy) },
    ) {
        PageColumn {
            RowGroup {
                SwitchRow(
                    title = stringResource(R.string.settings_enable_auto_backups),
                    supporting = when (state) {
                        AutoBackupState.OFF -> null
                        AutoBackupState.PAUSED -> stringResource(R.string.settings_backup_paused)
                        AutoBackupState.ON -> nextBackup?.let { stringResource(R.string.settings_next_backup_scheduled, LocaleUtils.formatMoment(it)) }
                    },
                    checked = state != AutoBackupState.OFF,
                    onCheckedChange = { if (it && folderUri == null) chooseFolder() else settingsViewModel.setAutoBackupEnabled(it) },
                )
                if (state != AutoBackupState.OFF) AutoBackupRows(settingsViewModel, chooseFolder)
            }
            RowGroup {
                ValueRow(
                    title = stringResource(R.string.settings_backup_database),
                    supporting = if (lastBackup > 0) stringResource(R.string.settings_last_backup_status_successful, LocaleUtils.formatMoment(lastBackup)) else null,
                    onClick = {
                        if (state == AutoBackupState.OFF) saveLauncher.launch("openScale_backup_${LocalDate.now()}.zip") else settingsViewModel.backupToFolder()
                    },
                )
                ValueRow(
                    title = stringResource(R.string.settings_restore_database),
                    onClick = {
                        scope.launch {
                            storedBackups = settingsViewModel.storedBackups()
                            if (storedBackups.isEmpty()) chooseFile()
                        }
                    },
                )
            }
        }
    }

    if (storedBackups.isNotEmpty()) {
        AppSheet(title = stringResource(R.string.settings_restore_database), onDismiss = { storedBackups = emptyList() }) {
            RowGroup {
                storedBackups.forEach { backup ->
                    ValueRow(LocaleUtils.formatMoment(backup.timestamp), onClick = {
                        storedBackups = emptyList()
                        settingsViewModel.prepareRestore(backup.uri)
                    })
                }
                ValueRow(stringResource(R.string.import_other_file), onClick = {
                    storedBackups = emptyList()
                    chooseFile()
                })
            }
        }
    }
    pendingRestore?.let { restore ->
        val (userCount, measurementCount) = restore.content
        ConfirmDialog(
            title = stringResource(R.string.dialog_title_restore_database_confirmation),
            text = stringResource(
                R.string.restore_content,
                pluralStringResource(R.plurals.user_count, userCount, userCount),
                pluralStringResource(R.plurals.measurement_count, measurementCount, measurementCount),
            ),
            confirmLabel = stringResource(R.string.button_yes_restore),
            onConfirm = { settingsViewModel.restoreBackup(restore.uri) },
            onDismiss = settingsViewModel::cancelRestore,
        )
    }
}

@Composable
private fun AutoBackupRows(settingsViewModel: SettingsViewModel, onChooseFolder: () -> Unit) {
    val folderName by settingsViewModel.autoBackupFolderName.collectAsStateWithLifecycle()
    val error by settingsViewModel.autoBackupLastError.collectAsStateWithLifecycle()
    val interval by settingsViewModel.autoBackupInterval.collectAsStateWithLifecycle()
    val keepsOld by settingsViewModel.autoBackupCreateNewFile.collectAsStateWithLifecycle()
    var isIntervalOpen by rememberSaveable { mutableStateOf(false) }
    var isOldBackupsOpen by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    val intervalLabel = stringResource(R.string.settings_backup_interval_label)
    val oldBackupsLabel = stringResource(R.string.settings_backup_behavior_label)
    val keepLabel = stringResource(R.string.settings_backup_behavior_new_file)
    val replaceLabel = stringResource(R.string.settings_backup_behavior_overwrite)

    ValueRow(
        title = stringResource(R.string.settings_backup_location_label),
        value = folderName,
        supporting = error?.getDisplayName(context),
        supportingColor = MaterialTheme.colorScheme.error,
        onClick = onChooseFolder,
    )
    ValueRow(intervalLabel, value = interval.getDisplayName(context), onClick = { isIntervalOpen = true })
    ValueRow(oldBackupsLabel, value = if (keepsOld) keepLabel else replaceLabel, onClick = { isOldBackupsOpen = true })

    if (isIntervalOpen) {
        OptionSheet(
            title = intervalLabel,
            options = BackupInterval.entries,
            selected = interval,
            onSelect = settingsViewModel::setAutoBackupInterval,
            onDismiss = { isIntervalOpen = false },
            label = { it.getDisplayName(context) },
        )
    }
    if (isOldBackupsOpen) {
        OptionSheet(
            title = oldBackupsLabel,
            options = listOf(true, false),
            selected = keepsOld,
            onSelect = settingsViewModel::setAutoBackupCreateNewFile,
            onDismiss = { isOldBackupsOpen = false },
            label = { if (it) keepLabel else replaceLabel },
        )
    }
}

/** The document URI of a folder; the folder picker ignores the tree URI that is stored. */
private fun folderDocumentUri(treeUri: String): Uri? = runCatching {
    val uri = treeUri.toUri()
    DocumentsContract.buildDocumentUriUsingTree(uri, DocumentsContract.getTreeDocumentId(uri))
}.getOrNull()
