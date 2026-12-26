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

import android.net.Uri
import com.health.openscale.core.data.AggregationLevel
import com.health.openscale.core.data.FormulaOption
import com.health.openscale.core.data.Measurement
import com.health.openscale.core.data.MeasurementSource
import com.health.openscale.core.data.MeasurementType
import com.health.openscale.core.data.MeasurementValue
import com.health.openscale.core.data.User
import com.health.openscale.core.model.AggregatedMeasurement
import com.health.openscale.core.model.EnrichedMeasurement
import com.health.openscale.core.model.MeasurementInsight
import com.health.openscale.core.model.MeasurementWithValues
import com.health.openscale.core.model.UserEvaluationContext
import com.health.openscale.core.service.MeasurementEnricher
import com.health.openscale.core.usecase.MeasurementAggregationUseCase
import com.health.openscale.core.usecase.MeasurementCrudUseCases
import com.health.openscale.core.usecase.MeasurementDemoUseCase
import com.health.openscale.core.usecase.MeasurementEvaluationUseCases
import com.health.openscale.core.usecase.MeasurementFilterUseCases
import com.health.openscale.core.usecase.MeasurementInsightsUseCase
import com.health.openscale.core.usecase.MeasurementQueryUseCases
import com.health.openscale.core.usecase.MeasurementTransformationUseCase
import com.health.openscale.core.usecase.MeasurementTypeCrudUseCases
import com.health.openscale.core.utils.LogManager
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

/**
 * High-level entry point that orchestrates the typical measurement flow:
 * query → enrich → filter → aggregate.
 *
 * [pipeline] is the primary entry point for screens. It returns
 * [Flow<List<AggregatedMeasurement>>] — each entry carries period metadata
 * ([AggregatedMeasurement.periodStartMillis], [AggregatedMeasurement.periodEndMillis],
 * [AggregatedMeasurement.periodKey], [AggregatedMeasurement.aggregatedFromCount])
 * so screens never need to recompute these values themselves.
 *
 * When [AggregationLevel.NONE] is used every raw measurement is wrapped individually
 * with [AggregatedMeasurement.aggregatedFromCount] == 1.
 */
@Singleton
class MeasurementFacade @Inject constructor(
    private val query: MeasurementQueryUseCases,
    private val filter: MeasurementFilterUseCases,
    private val transformation: MeasurementTransformationUseCase,
    private val crud: MeasurementCrudUseCases,
    private val typeCrud: MeasurementTypeCrudUseCases,
    private val enricher: MeasurementEnricher,
    private val evaluationUseCases: MeasurementEvaluationUseCases,
    private val aggregation: MeasurementAggregationUseCase,
    private val insights: MeasurementInsightsUseCase,
    private val demoUseCase: MeasurementDemoUseCase,
    ) {

    private val TAG = "MeasurementFacade"

    private var pendingReferenceUser: User? = null

    fun getMeasurementsForUser(userId: Int): Flow<List<MeasurementWithValues>> =
        query.getMeasurementsForUser(userId)

    fun recentTags(userId: Int): Flow<List<Pair<String, Int>>> = query.recentTags(userId)

    suspend fun recalculateDerivedValuesForMeasurement(measurementId: Int) =
        crud.recalculateDerivedValuesForMeasurement(measurementId)

    // -------------------------------------------------------------------------
    // Enriched flow (no aggregation)
    // -------------------------------------------------------------------------

    /** Every measurement of the user with its change to the previous one, newest first. */
    fun enrichedFlowForUser(
        userId: Int,
        measurementTypesFlow: Flow<List<MeasurementType>>,
    ): Flow<List<EnrichedMeasurement>> =
        combine(query.getMeasurementsForUser(userId), measurementTypesFlow) { measurements, types ->
            val valuesByMeasurementId = enricher.enrichWithDifferences(measurements, types)
                .groupBy { it.currentValue.value.measurementId }
            measurements.map { current ->
                EnrichedMeasurement(
                    measurementWithValues = current,
                    valuesWithTrend       = valuesByMeasurementId[current.measurement.id].orEmpty(),
                )
            }
        }

    // -------------------------------------------------------------------------
    // Full pipeline: query → enrich → filter → aggregate
    // -------------------------------------------------------------------------

    /**
     * The user's measurements in a time range, ready for display.
     *
     * With [AggregationLevel.NONE] every measurement is wrapped individually
     * ([AggregatedMeasurement.aggregatedFromCount] == 1).
     *
     * @param startMillis Start of the time range (inclusive), null = no bound.
     * @param endMillis   End of the time range (inclusive), null = no bound.
     */
    fun pipeline(
        userId: Int,
        measurementTypesFlow: Flow<List<MeasurementType>>,
        startMillis: Long? = null,
        endMillis: Long? = null,
        level: AggregationLevel = AggregationLevel.NONE,
    ): Flow<List<AggregatedMeasurement>> =
        filter.getTimeFiltered(enrichedFlowForUser(userId, measurementTypesFlow), startMillis, endMillis)
            .map { aggregation.aggregate(it, level) }
            .flowOn(Dispatchers.Default)

    // -------------------------------------------------------------------------
    // Insights
    // -------------------------------------------------------------------------

    /** The time range is inclusive on both ends; null leaves that end open. */
    fun insightsForUser(
        userId: Int,
        type: MeasurementType,
        goalValue: Float?,
        startMillis: Long?,
        endMillis: Long?,
    ): Flow<MeasurementInsight> =
        getMeasurementsForUser(userId)
            .distinctUntilChanged()
            .map { insights.compute(it, type, goalValue, startMillis, endMillis) }
            .flowOn(Dispatchers.Default)

    // -------------------------------------------------------------------------
    // BLE
    // -------------------------------------------------------------------------

    /**
     * Persists a measurement received from a scale.
     *
     * The carry-over runs last, on the measurement whose user is already final (smart assignment may
     * have reassigned it), so the gaps are filled from the history of the user the entry ends up on.
     * It also runs before CRUD applies the body-composition formulas, which lets an inherited
     * waist/neck/hips feed e.g. the US-Navy body fat formula.
     *
     * @return the id of the new measurement; null if one already exists at that time or smart user
     *   assignment dropped the reading (both logged). A failed save is thrown.
     */
    suspend fun saveMeasurementFromBleDevice(
        measurement: Measurement,
        values: List<MeasurementValue>,
    ): Int? {
        val ref = pendingReferenceUser
        val savedId = if (ref != null) {
            val finalValues = transformation.applyAssistedWeighing(measurement, values, ref)
            crud.saveMeasurement(
                measurement,
                transformation.applyValueInheritance(measurement, finalValues)
            )
        } else {
            val finalMeasurement = transformation.applySmartUserAssignment(measurement, values)
                ?: run {
                    LogManager.i(TAG, "Scale measurement matched no user within tolerance, not saved.")
                    return null
                }
            crud.saveMeasurement(
                finalMeasurement,
                transformation.applyValueInheritance(finalMeasurement, values)
            )
        }.getOrThrow()
        if (savedId == -1) {
            LogManager.i(TAG, "Scale measurement at ${measurement.timestamp} is already stored, skipped.")
            return null
        }
        return savedId
    }

    fun setPendingReferenceUserForBle(referenceUser: User?) {
        pendingReferenceUser = referenceUser
    }

    // -------------------------------------------------------------------------
    // CRUD delegates
    // -------------------------------------------------------------------------

    /**
     * The values to pre-fill an empty "new measurement" form with: whatever the measurement at
     * [timestamp] would inherit from its predecessor, via the very same carry-over a Bluetooth sync
     * runs — so a manual entry and a scale sync start from an identical state.
     */
    suspend fun prefillValuesForNewMeasurement(userId: Int, timestamp: Long): List<MeasurementValue> =
        transformation.applyValueInheritance(
            Measurement(userId = userId, timestamp = timestamp),
            emptyList(),
        )

    /** The calculated values that saving [measurement] would bring, by type id. */
    suspend fun previewCalculatedValues(
        measurement: Measurement,
        editedValues: List<MeasurementValue>,
        storedValues: List<MeasurementValue>,
    ): Map<Int, Float> = transformation.previewCalculatedValues(measurement, editedValues, storedValues)

    /** Copies the picture behind [uri] into the app; returns the stored file name. */
    suspend fun saveImage(uri: Uri): Result<String> = crud.saveImage(uri)

    fun deleteImages(fileNames: Collection<String>) = crud.deleteImages(fileNames)

    suspend fun saveMeasurement(
        measurement: Measurement,
        values: List<MeasurementValue>,
    ) = crud.saveMeasurement(measurement, values)

    suspend fun updateMeasurement(
        measurement: Measurement,
        changedValues: List<MeasurementValue> = emptyList(),
        clearedTypeIds: Set<Int> = emptySet(),
    ) = crud.updateMeasurement(measurement, changedValues, clearedTypeIds)

    suspend fun moveToUser(measurement: MeasurementWithValues, userId: Int) = crud.moveToUser(measurement, userId)

    suspend fun restoreMeasurement(
        measurement: Measurement,
        values: List<MeasurementValue>,
    ) = crud.restoreMeasurement(measurement, values)

    suspend fun deleteMeasurement(measurement: Measurement) =
        crud.deleteMeasurement(measurement)

    // -------------------------------------------------------------------------
    // Measurement types
    // -------------------------------------------------------------------------

    fun getAllMeasurementTypes(): Flow<List<MeasurementType>> =
        query.getAllMeasurementTypes()

    fun getMeasurementWithValuesById(id: Int): Flow<MeasurementWithValues?> =
        query.getMeasurementWithValuesById(id)

    suspend fun addMeasurementType(type: MeasurementType): Result<Long> =
        typeCrud.add(type)

    /**
     * Resolves the measurement type a scale handler contributed, creating it on first use;
     * null when it could neither be found nor created.
     */
    suspend fun resolveOrCreateMeasurementType(key: MeasurementType.Key<*>): MeasurementType? =
        typeCrud.resolveOrCreate(key)

    suspend fun editMeasurementTypes(ids: Collection<Int>, change: (MeasurementType) -> MeasurementType): Result<Unit> =
        typeCrud.edit(ids, change)

    /** From now on calculates [type] with [option]; stored measurements keep their values. */
    suspend fun selectFormula(type: MeasurementType, option: FormulaOption): Result<Unit> {
        transformation.selectFormula(option)
        return typeCrud.edit(listOf(type.id)) { it.copy(isDerived = !option.isOff) }
    }

    suspend fun previewFormulas(type: MeasurementType, measurement: MeasurementWithValues) =
        transformation.previewFormulas(type, measurement)

    suspend fun updateMeasurementType(type: MeasurementType): Result<Unit> =
        typeCrud.update(type)

    suspend fun deleteMeasurementType(type: MeasurementType): Result<Unit> =
        typeCrud.delete(type)

    suspend fun updateTypeWithUnitConversion(
        original: MeasurementType,
        updated: MeasurementType,
    ): Result<MeasurementTypeCrudUseCases.UnitConversionReport> =
        typeCrud.updateTypeAndConvertValues(original, updated)

    suspend fun generateDemoData(
        userId: Int,
        scenario: MeasurementDemoUseCase.DemoScenario,
        range: MeasurementDemoUseCase.TimeRange,
        wipeExisting: Boolean
    ) = demoUseCase.generate(userId, scenario, range, wipeExisting)

    // -------------------------------------------------------------------------
    // Evaluation / plausibility
    // -------------------------------------------------------------------------

    fun evaluate(
        type: MeasurementType,
        value: Float,
        userEvaluationContext: UserEvaluationContext,
        measurement: MeasurementWithValues,
        weightKg: Float? = weightKgOf(measurement),
    ) = evaluationUseCases.evaluate(type, value, userEvaluationContext, measurement, weightKg)

    fun isEvaluated(type: MeasurementType, source: MeasurementSource?) = evaluationUseCases.isEvaluated(type, source)

    fun normalRangeOf(type: MeasurementType, userEvaluationContext: UserEvaluationContext, measurement: MeasurementWithValues) =
        evaluationUseCases.normalRangeOf(type, userEvaluationContext, measurement)

    fun weightKgOf(measurement: MeasurementWithValues) = MeasurementEvaluationUseCases.weightKgOf(measurement)

    fun plausibleRangeFor(type: MeasurementType, measurement: MeasurementWithValues) =
        evaluationUseCases.plausibleRangeFor(type, measurement)

    fun plausibleRangeFor(type: MeasurementType, source: MeasurementSource?, weightKg: Float?) =
        evaluationUseCases.plausibleRangeFor(type, source, weightKg)

    fun isPlausible(type: MeasurementType, value: Float, source: MeasurementSource?, weightKg: Float?) =
        evaluationUseCases.isPlausible(type, value, source, weightKg)

    fun validRangeFor(key: MeasurementType.Key<*>, source: MeasurementSource?) =
        evaluationUseCases.validRangeFor(key, source)

    // -------------------------------------------------------------------------
    // Selection helper
    // -------------------------------------------------------------------------

    fun findClosestMeasurement(
        selectedTimestamp: Long,
        items: List<MeasurementWithValues>,
    ) = query.findClosestMeasurement(selectedTimestamp, items)
}
