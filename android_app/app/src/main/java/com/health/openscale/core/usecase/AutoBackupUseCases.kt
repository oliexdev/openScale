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
package com.health.openscale.core.usecase

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import androidx.core.net.toUri
import androidx.documentfile.provider.DocumentFile
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.health.openscale.core.data.AutoBackupError
import com.health.openscale.core.data.BackupInterval
import com.health.openscale.core.database.AppDatabase
import com.health.openscale.core.facade.SettingsFacade
import com.health.openscale.core.utils.LogManager
import com.health.openscale.core.worker.BackupWorker
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/** A backup file in the chosen folder. */
data class StoredBackup(val uri: Uri, val timestamp: Long)

/**
 * Encapsulates all auto-backup related settings and scheduling logic.
 *
 * Responsibilities:
 * - Expose/modify auto-backup preferences via [SettingsFacade].
 * - (Re)Schedule or cancel the periodic [BackupWorker] based on the current preferences.
 * - Offer a single entry point to recompute scheduling after any preference change.
 *
 * This keeps ViewModels free from WorkManager wiring and business rules.
 */
@Singleton
class AutoBackupUseCases @Inject constructor(
    @param:ApplicationContext private val appContext: Context,
    private val settings: SettingsFacade,
    private val backupRestore: BackupRestoreUseCases,
) {
    private val TAG = "AutoBackupUseCase"

    // --- Observables (pass-through) ---
    val enabled: Flow<Boolean> get() = settings.autoBackupEnabledGlobally
    val locationUri: Flow<String?> get() = settings.autoBackupLocationUri
    val interval: Flow<BackupInterval> get() = settings.autoBackupInterval
    val createNewFile: Flow<Boolean> get() = settings.autoBackupCreateNewFile
    val lastSuccessfulTimestamp: Flow<Long> get() = settings.autoBackupLastSuccessfulTimestamp
    val lastError: Flow<AutoBackupError?> get() = settings.autoBackupLastError

    /**
     * When the periodic worker is due next, or null if nothing is queued — this lets the UI
     * distinguish "not scheduled at all" from "scheduled, just not due yet", which otherwise
     * both look like "Last backup: Never".
     *
     * WorkManager reports [Long.MAX_VALUE] whenever no next run is known, which also covers the
     * short window while a backup is actually running.
     */
    val nextBackupAtMillis: Flow<Long?>
        get() = WorkManager.getInstance(appContext)
            .getWorkInfosForUniqueWorkFlow(BackupWorker.WORK_NAME)
            .map { infos ->
                infos.firstOrNull()?.nextScheduleTimeMillis?.takeIf { it != Long.MAX_VALUE }
            }
            .distinctUntilChanged()

    /** The name of the chosen folder; null if there is none or it can no longer be read. */
    val folderName: Flow<String?>
        get() = locationUri.map { uri -> runCatching { folder(uri)?.name }.getOrNull() }.flowOn(Dispatchers.IO)

    // --- Mutations ---

    /** Enable/disable global auto-backup and refresh scheduling. */
    suspend fun setEnabled(value: Boolean) {
        settings.setAutoBackupEnabledGlobally(value)
        refreshSchedule()
    }

    /** Update target folder URI. Enabling is auto-implied when a non-null uri is set. */
    suspend fun setLocationUri(uri: String?) {
        settings.setAutoBackupLocationUri(uri)
        settings.setAutoBackupLastError(null)
        if (uri != null && !enabled.first()) settings.setAutoBackupEnabledGlobally(true)
        if (uri == null && enabled.first()) settings.setAutoBackupEnabledGlobally(false)
        refreshSchedule()
    }

    /** Update interval and refresh scheduling. */
    suspend fun setInterval(value: BackupInterval) {
        settings.setAutoBackupInterval(value)
        refreshSchedule()
    }

    /** Update file creation mode (append vs new). Does not affect scheduling. */
    suspend fun setCreateNewFile(value: Boolean) {
        settings.setAutoBackupCreateNewFile(value)
    }

    /**
     * Writes a backup into the chosen folder and notes how it went.
     *
     * @return what went wrong, or null.
     */
    suspend fun backupToFolder(): AutoBackupError? {
        val error = withContext(Dispatchers.IO) { writeBackupFile() }
        if (error == null) settings.setAutoBackupLastSuccessfulTimestamp(System.currentTimeMillis())
        settings.setAutoBackupLastError(error)
        return error
    }

    private suspend fun writeBackupFile(): AutoBackupError? {
        val folder = folder(locationUri.first())
        if (folder == null || !folder.canWrite()) {
            LogManager.e(TAG, "Cannot write to the backup folder; it is gone or the permission was revoked.")
            return AutoBackupError.LOCATION_INACCESSIBLE
        }
        val suffix = if (createNewFile.first()) "_" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss")) else ""
        val fileName = "$FILE_PREFIX$suffix.zip"
        // A file that cannot be deleted would make the provider create "… (1).zip" next to it.
        val file = if (folder.findFile(fileName)?.delete() == false) null else folder.createFile("application/zip", fileName)
        if (file == null) {
            LogManager.e(TAG, "Could not create the backup file $fileName.")
            return AutoBackupError.FILE_CREATION_FAILED
        }
        return backupRestore.backupDatabase(file.uri, appContext.contentResolver).exceptionOrNull()?.let {
            LogManager.e(TAG, "Writing the backup failed.", it)
            AutoBackupError.WRITE_FAILED
        }
    }

    private fun folder(uri: String?): DocumentFile? = uri?.let { DocumentFile.fromTreeUri(appContext, it.toUri()) }

    /** The newest backups in the chosen folder, the latest first; empty if it cannot be read. */
    suspend fun storedBackups(): List<StoredBackup> = withContext(Dispatchers.IO) {
        runCatching {
            // One query instead of DocumentFile.listFiles(), which asks for every property of every file.
            val folder = locationUri.first()?.toUri() ?: return@runCatching emptyList()
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(folder, DocumentsContract.getTreeDocumentId(folder))
            val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_LAST_MODIFIED)
            appContext.contentResolver.query(children, columns, null, null, null)?.use { cursor ->
                buildList {
                    while (cursor.moveToNext()) {
                        if (cursor.getString(1).orEmpty().startsWith(FILE_PREFIX)) {
                            add(StoredBackup(DocumentsContract.buildDocumentUriUsingTree(folder, cursor.getString(0)), cursor.getLong(2)))
                        }
                    }
                }
            }.orEmpty()
        }
            .onFailure { LogManager.w(TAG, "Could not list the backup folder.", it) }
            .getOrDefault(emptyList())
            .sortedByDescending { it.timestamp }
            .take(MAX_STORED_BACKUPS)
    }

    /**
     * Recompute WorkManager scheduling according to current preferences.
     * Cancels the worker if disabled or no location set.
     */
    suspend fun refreshSchedule() {
        val isEnabled = enabled.first()
        val uri = locationUri.first()
        val chosen = interval.first()

        val wm = WorkManager.getInstance(appContext)
        if (!isEnabled || uri == null) {
            wm.cancelUniqueWork(BackupWorker.WORK_NAME)
            LogManager.i(TAG, "Auto-backup disabled or no URI; worker cancelled.")
            return
        }

        val repeatMillis = intervalMillis(chosen)
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.NOT_REQUIRED)
            .setRequiresStorageNotLow(true)
            .build()

        // No flex window on purpose: WorkManager applies flex only to the *first* run of a
        // periodic worker (see WorkSpec.calculateNextRunTime), so it would merely postpone the
        // very first backup by (interval - flex) without making later runs any more regular.
        val req = PeriodicWorkRequestBuilder<BackupWorker>(
            repeatMillis, TimeUnit.MILLISECONDS
        ).setConstraints(constraints)
            .addTag(BackupWorker.TAG)
            .build()

        // UPDATE instead of REPLACE: REPLACE discards the elapsed period, so every settings
        // change and every reboot (BootReceiver calls us) restarted the interval from zero and
        // the backup could be postponed indefinitely. UPDATE keeps lastEnqueueTime/periodCount,
        // still enqueues the work if it is missing or cancelled, and lets a running backup
        // finish instead of cancelling it mid-write.
        wm.enqueueUniquePeriodicWork(
            BackupWorker.WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            req
        )
        LogManager.i(TAG, "Auto-backup scheduled: interval=$chosen repeat=${repeatMillis}ms")
    }

    private fun intervalMillis(interval: BackupInterval): Long = when (interval) {
        BackupInterval.DAILY -> 24L * 60 * 60 * 1000L
        BackupInterval.WEEKLY -> 7L * 24 * 60 * 60 * 1000L
        BackupInterval.MONTHLY -> 30L * 24 * 60 * 60 * 1000L
    }

    private companion object {
        const val FILE_PREFIX = "${AppDatabase.DATABASE_NAME}_auto_backup"
        const val MAX_STORED_BACKUPS = 10
    }
}
