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
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <https://www.gnu.org/licenses/>.
 */
package com.health.openscale.ui.screen.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.annotation.StringRes
import androidx.compose.material3.SnackbarDuration
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.health.openscale.R
import com.health.openscale.core.data.AutoBackupError
import com.health.openscale.core.data.AutoBackupState
import com.health.openscale.core.data.BackupInterval
import com.health.openscale.core.data.FormulaOption
import com.health.openscale.core.data.MeasurementType
import com.health.openscale.core.data.User
import com.health.openscale.core.facade.DataManagementFacade
import com.health.openscale.core.facade.MeasurementFacade
import com.health.openscale.core.facade.UserFacade
import com.health.openscale.core.usecase.BackupContent
import com.health.openscale.core.usecase.ImportReport
import com.health.openscale.core.usecase.ReminderUseCase
import com.health.openscale.core.usecase.StoredBackup
import com.health.openscale.core.utils.LogManager
import com.health.openscale.ui.shared.SnackbarEvent
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * UI-centric ViewModel delegating to Facades only.
 *
 * - Users & app language: [UserFacade]
 * - Auto-backup, DB backup/restore, CSV import/export: [DataManagementFacade]
 * - Measurement types: [MeasurementFacade]
 */
@HiltViewModel
class SettingsViewModel @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val userFacade: UserFacade,
    private val dataManagementFacade: DataManagementFacade,
    private val measurementFacade: MeasurementFacade,
    private val reminderUseCase: ReminderUseCase
) : ViewModel() {

    private companion object {
        const val TAG = "SettingsViewModel"
    }

    // --- Snackbar ---
    private val _snackbarEvents = MutableSharedFlow<SnackbarEvent>(replay = 0, extraBufferCapacity = 1)
    val snackbarEvents = _snackbarEvents.asSharedFlow()

    private suspend fun showSnackbar(
        resId: Int,
        args: List<Any> = emptyList(),
        duration: SnackbarDuration = SnackbarDuration.Short,
        onUndo: (() -> Unit)? = null,
    ) {
        _snackbarEvents.emit(
            SnackbarEvent(
                messageResId = resId,
                messageFormatArgs = args,
                duration = duration,
                actionLabelResId = if (onUndo != null) R.string.action_undo else null,
                onAction = onUndo,
            )
        )
    }

    // --- Users (UserFacade) ---
    val allUsers: StateFlow<List<User>> =
        userFacade.observeAllUsers()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    suspend fun addUser(user: User): Long {
        return try {
            val id = userFacade.addUser(user).getOrThrow()
            id
        } catch (e: Exception) {
            LogManager.e(TAG, "addUser failed", e)
            showSnackbar(R.string.user_updated_error, listOf(user.name))
            -1L
        }
    }

    fun editUser(userId: Int, change: (User) -> User) {
        viewModelScope.launch {
            userFacade.editUser(userId, change).onFailure { e ->
                LogManager.e(TAG, "editUser failed", e)
                showSnackbar(R.string.user_updated_error, listOf(allUsers.value.find { it.id == userId }?.name.orEmpty()))
            }
        }
    }

    /** Fire-and-forget delete on [viewModelScope] so it completes even if the screen is left. */
    fun deleteUser(user: User, reseatSelection: Boolean = true) {
        viewModelScope.launch {
            try {
                userFacade.deleteUser(user, reseatSelection).getOrThrow()
                showSnackbar(R.string.user_deleted_successfully, listOf(user.name))
            } catch (e: Exception) {
                LogManager.e(TAG, "deleteUser failed", e)
                showSnackbar(R.string.user_deleted_error, listOf(user.name))
            }
        }
    }

    /** Stores [user] and selects them. [addUser] reports errors. */
    fun createUser(user: User) {
        viewModelScope.launch {
            val newId = addUser(user)
            if (newId > 0) {
                userFacade.setSelectedUserId(newId.toInt())
                showSnackbar(R.string.user_added_successfully, listOf(user.name))
            }
        }
    }

    // --- Backup (DataManagementFacade) ---
    val autoBackupFolderName =
        dataManagementFacade.autoBackupFolderName.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val autoBackupLocationUri =
        dataManagementFacade.autoBackupTargetUri.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val autoBackupInterval =
        dataManagementFacade.autoBackupInterval.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), BackupInterval.WEEKLY)

    val autoBackupCreateNewFile =
        dataManagementFacade.isAutoBackupNewFileMode.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    val autoBackupLastSuccessfulTimestamp =
        dataManagementFacade.autoBackupLastSuccessTimestamp.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0L)

    /** Why the last automatic backup failed; null again as soon as one succeeds. */
    val autoBackupLastError: StateFlow<AutoBackupError?> =
        dataManagementFacade.autoBackupLastError.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val autoBackupState: StateFlow<AutoBackupState> = combine(
        dataManagementFacade.isAutoBackupEnabled,
        dataManagementFacade.autoBackupTargetUri,
        dataManagementFacade.autoBackupLastError,
    ) { isEnabled, folder, error ->
        when {
            !isEnabled -> AutoBackupState.OFF
            folder == null || error != null -> AutoBackupState.PAUSED
            else -> AutoBackupState.ON
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AutoBackupState.OFF)

    /** When the next automatic backup is due, or null if none is queued. */
    val autoBackupNextRunAtMillis: StateFlow<Long?> =
        dataManagementFacade.autoBackupNextRunAtMillis.stateIn(
            viewModelScope, SharingStarted.WhileSubscribed(5_000), null
        )

    fun setAutoBackupEnabled(enabled: Boolean) {
        viewModelScope.launch { dataManagementFacade.setAutoBackupEnabled(enabled) }
    }

    /** Backs up into the folder [uri] from now on. */
    fun setAutoBackupFolder(uri: Uri) {
        viewModelScope.launch {
            context.contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
            dataManagementFacade.setAutoBackupTargetUri(uri.toString())
        }
    }

    fun setAutoBackupInterval(interval: BackupInterval) {
        viewModelScope.launch { dataManagementFacade.setAutoBackupInterval(interval) }
    }

    fun setAutoBackupCreateNewFile(createNew: Boolean) {
        viewModelScope.launch { dataManagementFacade.setAutoBackupNewFileMode(createNew) }
    }

    // --- Everything that works on all data; one at a time ---
    private val _isDataBusy = MutableStateFlow(false)
    val isDataBusy: StateFlow<Boolean> = _isDataBusy.asStateFlow()

    /** @param errorArg fills the placeholder of the error message, by default with the reason. */
    private fun runDataTask(@StringRes errorResId: Int, errorArg: String? = null, task: suspend () -> Unit) {
        if (!_isDataBusy.compareAndSet(expect = false, update = true)) return
        viewModelScope.launch {
            try {
                task()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                LogManager.e(TAG, "Data task failed", e)
                showSnackbar(errorResId, listOf(errorArg ?: e.localizedMessage.orEmpty()), SnackbarDuration.Long)
            } finally {
                _isDataBusy.value = false
            }
        }
    }

    /** Backs up into the folder of the automatic backup; a failure shows up in [autoBackupLastError]. */
    fun backupToFolder() = runDataTask(R.string.backup_error_generic) {
        if (dataManagementFacade.backupToFolder() == null) showSnackbar(R.string.backup_successful)
    }

    fun backupToFile(uri: Uri) = runDataTask(R.string.backup_error_generic) {
        dataManagementFacade.backupDatabase(uri, context.contentResolver).getOrThrow()
        showSnackbar(R.string.backup_successful)
    }

    suspend fun storedBackups(): List<StoredBackup> = dataManagementFacade.storedBackups()

    /** A backup the user has chosen but not confirmed yet. */
    data class PendingRestore(val uri: Uri, val content: BackupContent)

    private val _pendingRestore = MutableStateFlow<PendingRestore?>(null)
    val pendingRestore: StateFlow<PendingRestore?> = _pendingRestore.asStateFlow()

    fun prepareRestore(uri: Uri) = runDataTask(R.string.restore_error_zip_format) {
        _pendingRestore.value = PendingRestore(uri, dataManagementFacade.readBackupContent(uri, context.contentResolver).getOrThrow())
    }

    fun cancelRestore() { _pendingRestore.value = null }

    fun restoreBackup(uri: Uri) = runDataTask(R.string.restore_error_generic) {
        dataManagementFacade.restoreDatabase(uri, context.contentResolver).getOrThrow()
        restartApp()
    }

    // The singleton Room database stays closed after a restore or wipe; only a fresh process reopens it.
    private fun restartApp() {
        val intent = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        context.startActivity(intent)
        Runtime.getRuntime().exit(0)
    }

    /** A file the user has chosen but not imported yet; [preview] is null if openScale cannot read it. */
    data class PendingImport(val uri: Uri, val fileName: String, val user: User, val preview: ImportReport?)

    private val _pendingImport = MutableStateFlow<PendingImport?>(null)
    val pendingImport: StateFlow<PendingImport?> = _pendingImport.asStateFlow()

    fun prepareImport(uri: Uri, user: User) = runDataTask(R.string.import_error_generic) {
        val fileName = withContext(Dispatchers.IO) { DocumentFile.fromSingleUri(context, uri)?.name }
        val preview = dataManagementFacade.previewImport(user.id, uri, context.contentResolver)
            .onFailure { LogManager.w(TAG, "Not importable: $uri", it) }
            .getOrNull()
        _pendingImport.value = PendingImport(uri, fileName.orEmpty(), user, preview)
    }

    fun cancelImport() { _pendingImport.value = null }

    fun confirmImport() {
        val import = _pendingImport.value ?: return
        _pendingImport.value = null
        runDataTask(R.string.import_error_generic) {
            val report = dataManagementFacade.importUserFromCsv(import.user.id, import.uri, context.contentResolver).getOrThrow()
            showSnackbar(
                R.string.import_successful_records,
                listOf(report.importedMeasurementsCount),
                SnackbarDuration.Long,
                onUndo = { runDataTask(R.string.import_error_generic) { dataManagementFacade.undoImport(report.importedIds).getOrThrow() } },
            )
        }
    }

    fun deleteAllMeasurements(user: User) = runDataTask(R.string.delete_data_user_error, errorArg = user.name) {
        val deletedCount = userFacade.deleteAllMeasurementsForUser(user.id).getOrThrow()
        showSnackbar(
            if (deletedCount > 0) R.string.delete_data_user_successful else R.string.delete_data_user_no_data_found,
            listOf(user.name),
        )
    }

    fun deleteEverything() = runDataTask(R.string.delete_db_error) {
        dataManagementFacade.wipeDatabase().getOrThrow()
        restartApp()
    }

    /** Applies [change] and plans the next reminder accordingly. */
    fun changeReminder(change: suspend () -> Unit) {
        viewModelScope.launch {
            change()
            reminderUseCase.rescheduleNext()
        }
    }

    // --- Measurement types (MeasurementFacade) ---
    fun addMeasurementType(type: MeasurementType) = viewModelScope.launch {
        try {
            measurementFacade.addMeasurementType(type).getOrThrow()
            showSnackbar(R.string.measurement_type_added_successfully, listOf(type.name.orEmpty()))
        } catch (e: Exception) {
            LogManager.e(TAG, "addMeasurementType failed", e)
            showSnackbar(R.string.measurement_type_added_error, listOf(type.name.orEmpty()))
        }
    }

    fun updateMeasurementType(type: MeasurementType, showSnackbar: Boolean = true) = viewModelScope.launch {
        try {
            measurementFacade.updateMeasurementType(type).getOrThrow()
            if (showSnackbar) {
                showSnackbar(
                    R.string.measurement_type_updated_successfully,
                    listOf(type.name.orEmpty())
                )
            }
        } catch (e: Exception) {
            LogManager.e(TAG, "updateMeasurementType failed", e)
            showSnackbar(R.string.measurement_type_updated_error, listOf(type.name.orEmpty()))
        }
    }

    fun deleteMeasurementType(type: MeasurementType) = viewModelScope.launch {
        try {
            measurementFacade.deleteMeasurementType(type).getOrThrow()
            showSnackbar(R.string.measurement_type_deleted_successfully, listOf(type.name.orEmpty()))
        } catch (e: Exception) {
            LogManager.e(TAG, "deleteMeasurementType failed", e)
            showSnackbar(R.string.measurement_type_deleted_error, listOf(type.name.orEmpty()))
        }
    }

    fun updateMeasurementTypeWithConversion(
        originalType: MeasurementType,
        updatedType: MeasurementType
    ) = viewModelScope.launch {
        try {
            val report = measurementFacade
                .updateTypeWithUnitConversion(originalType, updatedType)
                .getOrThrow()

            if (report.attempted) {
                if (report.updatedCount > 0) {
                    showSnackbar(
                        R.string.measurement_type_updated_and_values_converted_successfully,
                        listOf(updatedType.name.orEmpty(), report.updatedCount)
                    )
                } else {
                    showSnackbar(
                        R.string.measurement_type_updated_unit_changed_no_values_converted,
                        listOf(updatedType.name.orEmpty())
                    )
                }
            } else {
                showSnackbar(
                    R.string.measurement_type_updated_successfully,
                    listOf(updatedType.name.orEmpty())
                )
            }
        } catch (e: Exception) {
            LogManager.e(TAG, "updateMeasurementTypeWithConversion failed", e)
            showSnackbar(
                R.string.measurement_type_update_error_conversion_failed,
                listOf(updatedType.name.orEmpty())
            )
        }
    }

    /** For changes the page itself shows, so only a failure is reported. */
    fun editMeasurementTypes(types: List<MeasurementType>, change: (MeasurementType) -> MeasurementType) = viewModelScope.launch {
        reportFailure(types, measurementFacade.editMeasurementTypes(types.map { it.id }, change))
    }

    fun selectFormula(type: MeasurementType, option: FormulaOption) = viewModelScope.launch {
        reportFailure(listOf(type), measurementFacade.selectFormula(type, option))
    }

    private suspend fun reportFailure(types: List<MeasurementType>, result: Result<Unit>) {
        result.onFailure { e ->
            LogManager.e(TAG, "Changing a measurement type failed", e)
            showSnackbar(R.string.measurement_type_updated_error, listOf(types.joinToString { it.getDisplayName(context) }))
        }
    }
}
