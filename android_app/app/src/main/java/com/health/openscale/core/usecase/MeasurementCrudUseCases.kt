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
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import com.health.openscale.core.data.InputFieldType
import com.health.openscale.core.data.Measurement
import com.health.openscale.core.data.MeasurementType
import com.health.openscale.core.data.MeasurementValue
import com.health.openscale.core.database.DatabaseRepository
import com.health.openscale.core.facade.SettingsFacade
import com.health.openscale.core.model.MeasurementWithValues
import com.health.openscale.core.utils.LogManager
import com.health.openscale.ui.widget.MeasurementWidget
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.util.Date
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * Bundles CRUD-related use cases for measurements.
 *
 * Contains:
 * - [saveMeasurement]: insert a new measurement with its values.
 * - [updateMeasurement]: change a stored measurement and its edited values.
 * - [restoreMeasurement]: undo a delete.
 * - [deleteMeasurement]: delete a measurement (and rely on DB constraints to cascade values if configured).
 * - [backfillDerivedValues]: calculate the derived values old app versions did not store.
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
     * Inserts a new [measurement] with its [values], after applying the amputation correction and
     * the selected body-composition formulas.
     *
     * @return [Result.success] with the id of the new measurement on success,
     * [Result.success] with `-1` if the (userId, timestamp) slot is already taken (duplicate),
     * or [Result.failure] on an unexpected error.
     */
    suspend fun saveMeasurement(
        measurement: Measurement,
        values: List<MeasurementValue>
    ): Result<Int> = runCatching {
        require(measurement.id == 0) { "Use updateMeasurement() for a stored measurement" }
        val correctedValues = transformation.applyAmputationCorrection(measurement, values)
        insert(measurement, transformation.applySelectedFormulasForMeasurement(measurement, correctedValues))
    }

    /**
     * Re-inserts a [measurement] deleted with `canUndo`, with the [values] it had. They are stored
     * as they are: the weight already carries the amputation correction.
     *
     * @return see [saveMeasurement].
     */
    suspend fun restoreMeasurement(
        measurement: Measurement,
        values: List<MeasurementValue>
    ): Result<Int> = runCatching {
        copyImages(imageFileNames(values), from = undoImageDir(), to = imageDir(appContext))
        insert(measurement.copy(id = 0), values)
    }

    private suspend fun insert(measurement: Measurement, values: List<MeasurementValue>): Int {
        // Measurement and values go in together; a (userId, timestamp) duplicate is ignored
        // and signalled via the sentinel.
        val (insertedIds, ignored) = databaseRepository.insertMeasurementsWithValues(
            listOf(measurement to values)
        )
        val newId = insertedIds.firstOrNull()?.toInt()
            ?: if (ignored.isNotEmpty()) return -1 else error("Measurement could not be saved")
        // Only now, with every value in place, so derived values see the complete measurement.
        databaseRepository.recalculateDerivedValuesForMeasurement(newId)
        val measurementWithId = measurement.copy(id = newId)

        // Sync what was stored, not the passed values: the derived values (BMI, BMR, …) only exist
        // after the recalculation that follows the insert, and the sync app must see the same
        // measurement here as through the ContentProvider.
        val syncValues = databaseRepository.getValuesForMeasurement(newId).first()
        sync.triggerSyncInsert(measurementWithId, syncValues,"com.health.openscale.sync")
        sync.triggerSyncInsert(measurementWithId, syncValues,"com.health.openscale.sync.oss")
        sync.triggerSyncInsert(measurementWithId, syncValues,"com.health.openscale.sync.debug")

        MeasurementWidget.refreshAll(appContext)

        maybeVibrateOnMeasurement()

        return newId
    }

    /**
     * Updates a stored [measurement] and only those of its values that were edited: [changedValues]
     * are written, the values of [clearedTypeIds] are deleted, every other value stays as it is.
     *
     * The formulas run again only if one of their inputs (a number, the time or the user) changed.
     *
     * @return [Result.success] with the measurement id on success, [Result.success] with `-1` if the
     * (userId, timestamp) slot is already taken (nothing written), or [Result.failure] on an
     * unexpected error.
     */
    suspend fun updateMeasurement(
        measurement: Measurement,
        changedValues: List<MeasurementValue> = emptyList(),
        clearedTypeIds: Set<Int> = emptySet()
    ): Result<Int> = runCatching {
        val stored = databaseRepository.getMeasurementWithValuesById(measurement.id).first()
            ?: error("Measurement ${measurement.id} does not exist")
        val existing = stored.values.map { it.value }
        val types = databaseRepository.getAllMeasurementTypes().first().associateBy { it.id }

        val (removed, remaining) = existing.partition { it.typeId in clearedTypeIds }
        val changed = transformation.applyAmputationCorrection(measurement, changedValues) +
            transformation.transferAmputationCorrection(stored.measurement.userId, measurement.userId, remaining)
                .filter { moved -> changedValues.none { it.typeId == moved.typeId } }
        val changedTypeIds = changed.map { it.typeId }.toSet()

        val formulaInputChanged = measurement.userId != stored.measurement.userId ||
            measurement.timestamp != stored.measurement.timestamp ||
            (changedTypeIds + clearedTypeIds).any { types[it]?.isNumeric == true }
        val newValues = if (formulaInputChanged) {
            // The stored BMI, BMR, … belong to the old inputs and must not feed the formulas.
            val inputs = remaining.filter { it.typeId !in changedTypeIds && types[it.typeId]?.key?.isDerived != true }
            transformation.applySelectedFormulasForMeasurement(measurement, inputs + changed)
        } else {
            changed
        }

        // Editing the timestamp onto another measurement's (userId, timestamp) slot violates the
        // unique index; signal that as a duplicate via the sentinel (nothing written).
        try {
            databaseRepository.updateMeasurement(measurement)
        } catch (_: SQLiteConstraintException) {
            return@runCatching -1
        }

        removed.forEach { databaseRepository.deleteMeasurementValueById(it.id) }
        newValues.forEach { v ->
            // A measurement holds one value per type, so a value without an id (e.g. one a formula
            // just calculated) replaces the stored row of its type.
            val target = remaining.firstOrNull { v.id != 0 && it.id == v.id }
                ?: remaining.firstOrNull { it.typeId == v.typeId }
            val row = v.copy(id = target?.id ?: 0, measurementId = measurement.id)
            when (target) {
                null -> databaseRepository.insertMeasurementValue(row)
                row -> Unit
                else -> databaseRepository.updateMeasurementValue(row)
            }
        }
        databaseRepository.recalculateDerivedValuesForMeasurement(measurement.id)

        // Stored state incl. the recalculated derived values, as for the insert above.
        val syncValues = databaseRepository.getValuesForMeasurement(measurement.id).first()
        deleteImageFiles(appContext, imageFileNames(existing) - imageFileNames(syncValues))

        sync.triggerSyncUpdate(measurement, syncValues, "com.health.openscale.sync")
        sync.triggerSyncUpdate(measurement, syncValues,"com.health.openscale.sync.oss")
        sync.triggerSyncUpdate(measurement, syncValues,"com.health.openscale.sync.debug")

        MeasurementWidget.refreshAll(appContext)

        measurement.id
    }

    /**
     * Gives [measurement] to another user. What was only carried over from the former user's
     * history is replaced by what the new user's history has.
     *
     * @return see [updateMeasurement].
     */
    suspend fun moveToUser(measurement: MeasurementWithValues, userId: Int): Result<Int> {
        val moved = measurement.measurement.copy(userId = userId)
        val (inherited, own) = measurement.values.map { it.value }.partition { it.inherited }
        return updateMeasurement(
            measurement = moved,
            changedValues = transformation.applyValueInheritance(moved, own) - own.toSet(),
            clearedTypeIds = inherited.map { it.typeId }.toSet(),
        )
    }

    /**
     * Deletes the given [measurement].
     *
     * Note: If value rows aren't configured to cascade-delete in the schema,
     * the repository is expected to handle value cleanup as needed.
     *
     * @param canUndo keeps a copy of the photos for [restoreMeasurement].
     * @return [Result.success] on success or [Result.failure] on error.
     */
    suspend fun deleteMeasurement(
        measurement: Measurement,
        canUndo: Boolean = false,
    ): Result<Unit> = runCatching {
        val images = imageFileNames(databaseRepository.getValuesForMeasurement(measurement.id).first())
        if (canUndo) copyImages(images, from = imageDir(appContext), to = undoImageDir())
        databaseRepository.deleteMeasurement(measurement)
        deleteImageFiles(appContext, images)
        sync.triggerSyncDelete(measurement.id, measurement.userId, Date(measurement.timestamp), "com.health.openscale.sync")
        sync.triggerSyncDelete(measurement.id, measurement.userId, Date(measurement.timestamp), "com.health.openscale.sync.oss")
        sync.triggerSyncDelete(measurement.id, measurement.userId, Date(measurement.timestamp), "com.health.openscale.sync.debug")

        MeasurementWidget.refreshAll(appContext)
    }

    /** Downscales and re-encodes the picked image into app storage; returns the stored file name. */
    suspend fun saveImage(uri: Uri): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val source = ImageDecoder.createSource(appContext.contentResolver, uri)
            val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                val longSide = maxOf(info.size.width, info.size.height)
                if (longSide > MAX_IMAGE_SIDE_PX) {
                    val scale = MAX_IMAGE_SIDE_PX.toFloat() / longSide
                    decoder.setTargetSize(
                        (info.size.width * scale).toInt(),
                        (info.size.height * scale).toInt(),
                    )
                }
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
            val fileName = "${UUID.randomUUID()}.jpg"
            val file = File(imageDir(appContext).apply { mkdirs() }, fileName)
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it) }
            bitmap.recycle()
            fileName
        }.onFailure { LogManager.e(TAG, "Saving image failed: ${it.message}", it) }
    }

    fun deleteImages(fileNames: Collection<String>) = deleteImageFiles(appContext, fileNames)

    private suspend fun imageFileNames(values: List<MeasurementValue>): Set<String> {
        val imageTypeIds = databaseRepository.getAllMeasurementTypes().first()
            .filter { it.inputType == InputFieldType.IMAGE }
            .map { it.id }
            .toSet()
        return values.filter { it.typeId in imageTypeIds }.mapNotNull { it.textValue }.toSet()
    }

    private fun undoImageDir(): File = File(appContext.cacheDir, "undo_images")

    private fun copyImages(fileNames: Collection<String>, from: File, to: File) {
        fileNames.filter(::isImageFileName).forEach { name ->
            val source = File(from, name)
            if (source.exists()) source.copyTo(File(to, name), overwrite = true)
        }
    }

    /**
     * Calculates the derived values of users who have no BMI at all, as after the update from an
     * old app version, which did not store them.
     *
     * @param onStart called once if there is something to calculate.
     * @return whether there was.
     */
    suspend fun backfillDerivedValues(onStart: () -> Unit): Result<Boolean> = runCatching {
        val missing = databaseRepository.getAllUsers().first().flatMap { user ->
            val measurements = databaseRepository.getMeasurementsWithValuesForUser(user.id).first()
            val hasBmi = measurements.any { item ->
                item.values.any { it.type.key == MeasurementType.BMI && (it.value.floatValue ?: 0f) > 0f }
            }
            if (hasBmi) emptyList() else measurements.map { it.measurement.id }
        }
        if (missing.isEmpty()) return@runCatching false

        LogManager.i(TAG, "Calculating the derived values of ${missing.size} measurements")
        onStart()
        missing.forEach { id ->
            runCatching { databaseRepository.recalculateDerivedValuesForMeasurement(id) }
                .onFailure { LogManager.e(TAG, "Derived values of measurement $id failed", it) }
        }
        true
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
        private const val TAG = "MeasurementCrud"
        private const val MAX_IMAGE_SIDE_PX = 1600
        private const val JPEG_QUALITY = 85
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
