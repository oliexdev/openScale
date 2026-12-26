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
package com.health.openscale.core.facade

import android.content.ContentResolver
import android.net.Uri
import com.health.openscale.core.data.AutoBackupError
import com.health.openscale.core.data.BackupInterval
import com.health.openscale.core.usecase.AutoBackupUseCases
import com.health.openscale.core.usecase.BackupContent
import com.health.openscale.core.usecase.BackupRestoreUseCases
import com.health.openscale.core.usecase.ImportExportUseCases
import com.health.openscale.core.usecase.ImportReport
import com.health.openscale.core.usecase.StoredBackup
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow

/**
 * High-level facade for managing app data end‑to‑end:
 * - Auto-backup preferences & scheduling (delegates to [AutoBackupUseCases])
 * - Manual DB backup / restore / wipe (delegates to [BackupRestoreUseCases])
 * - CSV import / export for user data (delegates to [ImportExportUseCases])
 *
 * ViewModels should depend on this facade instead of individual use cases.
 */
@Singleton
class DataManagementFacade @Inject constructor(
    private val autoBackup: AutoBackupUseCases,
    private val backupRestore: BackupRestoreUseCases,
    private val importExport: ImportExportUseCases
) {
    // ---------------------------------------------------------------------
    // Auto-backup (settings + scheduling)
    // ---------------------------------------------------------------------

    // Observables
    val isAutoBackupEnabled: Flow<Boolean> get() = autoBackup.enabled
    val autoBackupTargetUri: Flow<String?> get() = autoBackup.locationUri
    val autoBackupFolderName: Flow<String?> get() = autoBackup.folderName
    val autoBackupInterval: Flow<BackupInterval> get() = autoBackup.interval
    val isAutoBackupNewFileMode: Flow<Boolean> get() = autoBackup.createNewFile
    val autoBackupLastSuccessTimestamp: Flow<Long> get() = autoBackup.lastSuccessfulTimestamp
    val autoBackupLastError: Flow<AutoBackupError?> get() = autoBackup.lastError
    val autoBackupNextRunAtMillis: Flow<Long?> get() = autoBackup.nextBackupAtMillis

    // Mutations
    suspend fun setAutoBackupEnabled(enabled: Boolean) =
        autoBackup.setEnabled(enabled)

    suspend fun setAutoBackupTargetUri(uri: String?) =
        autoBackup.setLocationUri(uri)

    suspend fun setAutoBackupInterval(interval: BackupInterval) =
        autoBackup.setInterval(interval)

    suspend fun setAutoBackupNewFileMode(createNew: Boolean) =
        autoBackup.setCreateNewFile(createNew)

    suspend fun backupToFolder(): AutoBackupError? =
        autoBackup.backupToFolder()

    suspend fun storedBackups(): List<StoredBackup> =
        autoBackup.storedBackups()

    // ---------------------------------------------------------------------
    // Manual DB backup / restore / wipe (SAF)
    // ---------------------------------------------------------------------

    suspend fun backupDatabase(
        uri: Uri,
        resolver: ContentResolver
    ) = backupRestore.backupDatabase(uri, resolver)

    suspend fun restoreDatabase(
        uri: Uri,
        resolver: ContentResolver
    ) = backupRestore.restoreDatabase(uri, resolver)

    suspend fun readBackupContent(uri: Uri, resolver: ContentResolver): Result<BackupContent> =
        backupRestore.readBackupContent(uri, resolver)

    suspend fun wipeDatabase() =
        backupRestore.wipeDatabase()

    // ---------------------------------------------------------------------
    // CSV Import / Export (user-scoped)
    // ---------------------------------------------------------------------

    suspend fun exportUserToCsv(
        userId: Int,
        uri: Uri,
        resolver: ContentResolver,
        filterByMeasurementIds: List<Int>? = null,
        includePhotos: Boolean = false,
    ): Result<Int> = importExport.exportUserToCsv(userId, uri, resolver, filterByMeasurementIds, includePhotos)

    suspend fun hasPhotos(userId: Int, filterByMeasurementIds: List<Int>? = null): Boolean =
        importExport.hasPhotos(userId, filterByMeasurementIds)

    suspend fun importUserFromCsv(
        userId: Int,
        uri: Uri,
        resolver: ContentResolver
    ): Result<ImportReport> = importExport.importUserFromCsv(userId, uri, resolver)

    suspend fun previewImport(userId: Int, uri: Uri, resolver: ContentResolver): Result<ImportReport> =
        importExport.previewImport(userId, uri, resolver)

    suspend fun undoImport(measurementIds: List<Int>): Result<Unit> =
        importExport.undoImport(measurementIds)
}