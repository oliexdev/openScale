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
package com.health.openscale.core.worker

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.health.openscale.core.usecase.AutoBackupUseCases
import com.health.openscale.core.utils.LogManager
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.flow.first

@HiltWorker
class BackupWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted workerParams: WorkerParameters,
    private val autoBackup: AutoBackupUseCases,
) : CoroutineWorker(appContext, workerParams) {
    companion object {
        const val TAG = "AutoBackupWorker"
        const val WORK_NAME = "com.health.openscale.AUTO_DATABASE_BACKUP"
    }

    override suspend fun doWork(): Result {
        LogManager.i(TAG, "Automatic backup worker started.")

        if (!autoBackup.enabled.first() || autoBackup.locationUri.first() == null) {
            LogManager.i(TAG, "Auto backup is disabled or location not set. Worker finishing.")
            return Result.success()
        }
        return if (autoBackup.backupToFolder() == null) Result.success() else Result.failure()
    }
}
