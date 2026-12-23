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
import android.database.sqlite.SQLiteConstraintException
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import com.health.openscale.core.data.InputFieldType
import com.health.openscale.core.data.Measurement
import com.health.openscale.core.data.MeasurementValue
import com.health.openscale.core.database.DatabaseRepository
import com.health.openscale.core.facade.SettingsFacade
import com.health.openscale.ui.widget.MeasurementWidget
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import kotlinx.coroutines.flow.first
import java.util.Date
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Bundles CRUD-related use cases for measurements.
 *
 * Contains:
 * - [saveMeasurement]: insert or update a measurement and reconcile its values.
 * - [deleteMeasurement]: delete a measurement (and rely on DB constraints to cascade values if configured).
 */
@Singleton
class MeasurementCrudUseCases @Inject constructor(
    @param:ApplicationContext private val appContext: Context,
    private val settingsFacade: SettingsFacade,
    private val sync: SyncUseCases,
    private val transformation: MeasurementTransformationUseCase,
    private val databaseRepository: DatabaseRepository
    ) {
    private var lastVibrateTime = 0L

    /**
     * Inserts or updates a [measurement] and reconciles its [values].
     *
     * Rules:
     * - If `measurement.id == 0`: insert measurement, then insert all values for the new id.
     * - If `measurement.id != 0`: update measurement, then
     *   - delete values that no longer exist in [values], unless their type is disabled,
     *   - update values that exist (by id),
     *   - insert values that are new (id == 0).
     *
     * @return [Result.success] with the final measurement id (new or existing) on success,
     * [Result.success] with `-1` if the (userId, timestamp) slot is already taken (duplicate),
     * or [Result.failure] on an unexpected error.
     */
    suspend fun saveMeasurement(
        measurement: Measurement,
        values: List<MeasurementValue>
    ): Result<Int> = runCatching {
        val correctedValues = transformation.applyAmputationCorrection(measurement, values)
        // The edit form does not show disabled types (e.g. the raw impedance), so their stored
        // values are missing from the list but were not removed. Keep them, also as formula input.
        val hiddenValues = databaseRepository.getMeasurementWithValuesById(measurement.id).first()
            ?.values.orEmpty()
            .filter { !it.type.isEnabled && !it.type.isDerived && values.none { v -> v.typeId == it.type.id } }
            .map { it.value }
        val finalValues : List<MeasurementValue> = transformation.applySelectedFormulasForMeasurement(measurement, correctedValues + hiddenValues)

        if (measurement.id == 0) {
            // Insert path
            // Measurement and values go in together; a (userId, timestamp) duplicate is ignored
            // and signalled via the sentinel.
            val (insertedIds, ignored) = databaseRepository.insertMeasurementsWithValues(
                listOf(measurement to finalValues)
            )
            val newId = insertedIds.firstOrNull()?.toInt()
                ?: if (ignored.isNotEmpty()) return@runCatching -1 else error("Measurement could not be saved")
            // Only now, with every value in place, so derived values see the complete measurement.
            databaseRepository.recalculateDerivedValuesForMeasurement(newId)
            val measurementWithId = measurement.copy(id = newId)

            // Sync what was stored, not finalValues: the derived values (BMI, BMR, …) only exist
            // after the recalculation that follows the insert, and the sync app must see the same
            // measurement here as through the ContentProvider.
            val syncValues = databaseRepository.getValuesForMeasurement(newId).first()
            sync.triggerSyncInsert(measurementWithId, syncValues,"com.health.openscale.sync")
            sync.triggerSyncInsert(measurementWithId, syncValues,"com.health.openscale.sync.oss")
            sync.triggerSyncInsert(measurementWithId, syncValues,"com.health.openscale.sync.debug")

            MeasurementWidget.refreshAll(appContext)

            maybeVibrateOnMeasurement()

            newId
        } else {
            // Update path. Editing the timestamp onto another measurement's (userId, timestamp) slot
            // violates the unique index; signal that as a duplicate via the sentinel (nothing written).
            try {
                databaseRepository.updateMeasurement(measurement)
            } catch (_: SQLiteConstraintException) {
                return@runCatching -1
            }

            // Derived values (BMI, BMR, TDEE, …) are owned by the recalculation below — they must not
            // be touched by the raw-value reconciliation, otherwise they are deleted and recreated on
            // every edit (id churn). Only reconcile non-derived (raw) values.
            val derivedTypeIds = databaseRepository.getAllMeasurementTypes().first()
                .filter { it.isDerived }
                .map { it.id }
                .toSet()

            val existing = databaseRepository.getValuesForMeasurement(measurement.id).first()
            val existingRawIds = existing
                .filter { it.typeId !in derivedTypeIds }
                .map { it.id }
                .toSet()
            // A measurement holds one value per type. A value without an id (e.g. one a formula
            // just calculated) therefore replaces the stored row of its type instead of adding a
            // second one.
            val targets = finalValues.map { v ->
                v to (existing.firstOrNull { v.id != 0 && it.id == v.id }
                    ?: existing.firstOrNull { v.id == 0 && it.typeId == v.typeId })
            }
            val keptIds = targets.mapNotNull { (_, target) -> target?.id }.toSet()
            val previousImages = imageFileNames(existing)

            // Delete raw values that are no longer present.
            (existingRawIds - keptIds).forEach { id -> databaseRepository.deleteMeasurementValueById(id) }

            // Update or insert values.
            targets.forEach { (v, target) ->
                if (target != null) {
                    databaseRepository.updateMeasurementValue(v.copy(id = target.id, measurementId = measurement.id))
                } else {
                    databaseRepository.insertMeasurementValue(v.copy(measurementId = measurement.id))
                }
            }

            // Ensure derived values reflect the final raw state once (also covers the case where all
            // raw values were cleared, so the loop above triggered no recalculation).
            databaseRepository.recalculateDerivedValuesForMeasurement(measurement.id)

            deleteImageFiles(appContext, previousImages - imageFileNames(finalValues))

            // Stored state incl. the recalculated derived values, as for the insert above.
            val syncValues = databaseRepository.getValuesForMeasurement(measurement.id).first()
            sync.triggerSyncUpdate(measurement, syncValues, "com.health.openscale.sync")
            sync.triggerSyncUpdate(measurement, syncValues,"com.health.openscale.sync.oss")
            sync.triggerSyncUpdate(measurement, syncValues,"com.health.openscale.sync.debug")

            MeasurementWidget.refreshAll(appContext)

            measurement.id
        }
    }


    /**
     * Deletes the given [measurement].
     *
     * Note: If value rows aren't configured to cascade-delete in the schema,
     * the repository is expected to handle value cleanup as needed.
     *
     * @return [Result.success] on success or [Result.failure] on error.
     */
    suspend fun deleteMeasurement(
        measurement: Measurement
    ): Result<Unit> = runCatching {
        val images = imageFileNames(databaseRepository.getValuesForMeasurement(measurement.id).first())
        databaseRepository.deleteMeasurement(measurement)
        deleteImageFiles(appContext, images)
        sync.triggerSyncDelete(measurement.id, measurement.userId, Date(measurement.timestamp), "com.health.openscale.sync")
        sync.triggerSyncDelete(measurement.id, measurement.userId, Date(measurement.timestamp), "com.health.openscale.sync.oss")
        sync.triggerSyncDelete(measurement.id, measurement.userId, Date(measurement.timestamp), "com.health.openscale.sync.debug")

        MeasurementWidget.refreshAll(appContext)
    }

    private suspend fun imageFileNames(values: List<MeasurementValue>): Set<String> {
        val imageTypeIds = databaseRepository.getAllMeasurementTypes().first()
            .filter { it.inputType == InputFieldType.IMAGE }
            .map { it.id }
            .toSet()
        return values.filter { it.typeId in imageTypeIds }.mapNotNull { it.textValue }.toSet()
    }

    suspend fun recalculateDerivedValuesForMeasurement(measurementId: Int) {
        databaseRepository.recalculateDerivedValuesForMeasurement(measurementId)
    }

    private suspend fun maybeVibrateOnMeasurement() {
        val enabled = runCatching { settingsFacade.hapticOnMeasurement.first() }.getOrDefault(false)
        if (!enabled) return

        val now = System.currentTimeMillis()
        if (now - lastVibrateTime < 1500) {
            return
        }
        lastVibrateTime = now

        val vm = appContext.getSystemService(VibratorManager::class.java)
        val vibrator: Vibrator = vm.defaultVibrator
        if (!vibrator.hasVibrator()) return

        val effect = VibrationEffect.createOneShot(
            500L,
            255
        )
        vibrator.vibrate(effect)
    }

    companion object {
        private const val IMAGE_DIR = "measurement_images"
        private val IMAGE_FILE_NAME = Regex("^[0-9a-f-]{36}\\.jpg$")

        fun imageDir(context: Context): File = File(context.filesDir, IMAGE_DIR)

        fun isImageFileName(fileName: String): Boolean = IMAGE_FILE_NAME.matches(fileName)

        fun imageFile(context: Context, fileName: String?): File? =
            fileName?.takeIf(::isImageFileName)?.let { File(imageDir(context), it) }

        fun deleteImageFiles(context: Context, fileNames: Collection<String>) {
            fileNames.forEach { imageFile(context, it)?.delete() }
        }
    }
}
