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

import android.R.attr.level
import com.health.openscale.core.data.AggregationLevel
import com.health.openscale.core.data.Measurement
import com.health.openscale.core.data.MeasurementType
import com.health.openscale.core.data.MeasurementValue
import com.health.openscale.core.data.SmoothingAlgorithm
import com.health.openscale.core.data.User
import com.health.openscale.core.model.AggregatedMeasurement
import com.health.openscale.core.model.EnrichedMeasurement
import com.health.openscale.core.model.MeasurementInsight
import com.health.openscale.core.data.MeasurementSource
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
import com.health.openscale.core.usecase.MeasurementSmoothingUseCases
import com.health.openscale.core.usecase.MeasurementTransformationUseCase
import com.health.openscale.core.usecase.MeasurementTypeCrudUseCases
import com.health.openscale.core.utils.LogManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * High-level entry point that orchestrates the typical measurement flow:
 * query → enrich → filter → smooth → aggregate.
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
    private val smooth: MeasurementSmoothingUseCases,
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

    /**
     * Returns an enriched flow for a user combining raw measurements with the global
     * type catalogue. Includes historical trend/difference data and future projections.
     */
    fun enrichedFlowForUser(
        userId: Int,
        measurementTypesFlow: Flow<List<MeasurementType>>,
    ): Flow<List<EnrichedMeasurement>> {
        val base = query.getMeasurementsForUser(userId)
        return combine(base, measurementTypesFlow) { measurements, types ->
            if (measurements.isEmpty()) return@combine emptyList()

            val differenceValues = enricher.enrichWithDifferences(measurements, types)
            val projectedValues  = enricher.enrichWithProjection(measurements, types)

            val differencesByMeasurementId = differenceValues.groupBy {
                it.currentValue.value.measurementId
            }

            measurements.mapIndexed { index, current ->
                val trendsForCurrent = differencesByMeasurementId[current.measurement.id] ?: emptyList()
                val projectedForCurrent = if (index == 0) projectedValues else emptyList()
                EnrichedMeasurement(
                    measurementWithValues          = current,
                    valuesWithTrend                = trendsForCurrent,
                    measurementWithValuesProjected = projectedForCurrent,
                )
            }
        }
    }

    // -------------------------------------------------------------------------
    // Full pipeline: query → enrich → filter → smooth → aggregate
    // -------------------------------------------------------------------------

    /**
     * Full pipeline returning [AggregatedMeasurement] entries ready for UI consumption.
     *
     * Aggregation is the final step, applied after smoothing.
     * When [aggregationLevelFlow] emits [AggregationLevel.NONE] every measurement is
     * wrapped individually ([AggregatedMeasurement.aggregatedFromCount] == 1).
     *
     * @param userId                Database id of the user.
     * @param measurementTypesFlow  Global type catalogue.
     * @param startTimeMillisFlow   Start of the time range (inclusive), null = no bound.
     * @param endTimeMillisFlow     End of the time range (inclusive), null = no bound.
     * @param typesToSmoothFlow     Type ids to apply smoothing to.
     * @param algorithmFlow         Selected smoothing algorithm.
     * @param alphaFlow             Alpha for exponential smoothing (0..1).
     * @param windowFlow            Window size for SMA (≥ 1).
     * @param maxGapDaysFlow        Max days between measurements before smoothing resets.
     * @param aggregationLevelFlow  Desired aggregation granularity (default: NONE).
     */
    fun pipeline(
        userId: Int,
        measurementTypesFlow: Flow<List<MeasurementType>>,
        startTimeMillisFlow: Flow<Long?>,
        endTimeMillisFlow: Flow<Long?>,
        typesToSmoothFlow: Flow<Set<Int>>,
        algorithmFlow: Flow<SmoothingAlgorithm>,
        alphaFlow: Flow<Float>,
        windowFlow: Flow<Int>,
        maxGapDaysFlow: Flow<Int>,
        aggregationLevelFlow: Flow<AggregationLevel> = flowOf(AggregationLevel.NONE),
    ): Flow<List<AggregatedMeasurement>> {
        val enriched = enrichedFlowForUser(userId, measurementTypesFlow)

        @OptIn(ExperimentalCoroutinesApi::class)
        val timeFiltered = combine(enriched, startTimeMillisFlow, endTimeMillisFlow) { list, startMs, endMs ->
            filter.getTimeFiltered(flowOf(list), startMs, endMs)
        }.flatMapLatest { it }

        val aggregated = combine(timeFiltered, aggregationLevelFlow) { list, level ->
            aggregation.aggregate(list, level)
        }

        val smoothed = smooth.applySmoothing(
            baseAggregatedFlow = aggregated,
            typesToSmoothFlow  = typesToSmoothFlow,
            algorithmFlow      = algorithmFlow,
            alphaFlow          = alphaFlow,
            windowFlow         = windowFlow,
            maxGapDaysFlow     = maxGapDaysFlow,
        )

        return combine(smoothed, measurementTypesFlow, aggregationLevelFlow) { list, types, level ->
            if (list.isEmpty() || level == AggregationLevel.NONE) return@combine list

            val newest = list.first()
            val aggregatedAsMwv = list.map { it.enriched.measurementWithValues }
            val projection = enricher.enrichWithProjection(aggregatedAsMwv, types)

            if (projection.isEmpty()) return@combine list

            val withProjection = newest.copy(
                enriched = newest.enriched.copy(
                    measurementWithValuesProjected = projection
                )
            )
            listOf(withProjection) + list.drop(1)
        }
    }

    // -------------------------------------------------------------------------
    // Insights
    // -------------------------------------------------------------------------

    /**
     * Returns a [Flow] emitting a computed [MeasurementInsight] for the given user.
     * Reacts automatically to measurement data changes.
     * Heavy computation is dispatched to [kotlinx.coroutines.Dispatchers.Default].
     *
     * @param userId        Database id of the user.
     * @param primaryTypeId Optional explicit primary type ID for weekday and seasonal
     *                      pattern computation. If null, the use case selects the type
     *                      with the most measurements automatically.
     * @param startMillis   Inclusive start of the time range; `null` = unbounded.
     * @param endMillis     Inclusive end of the time range; `null` = unbounded. Same
     *                      semantics as the pipeline's time filter, so a range picked in
     *                      the filter menu narrows the insights the same way it narrows a
     *                      chart.
     */
    fun insightsForUser(
        userId: Int,
        primaryTypeId: Int? = null,
        startMillis: Long? = null,
        endMillis: Long? = null,
    ): Flow<MeasurementInsight> =
        getMeasurementsForUser(userId)
            .distinctUntilChanged()
            .map { measurements ->
                withContext(Dispatchers.Default) {
                    val inRange = if (startMillis == null && endMillis == null) {
                        measurements
                    } else {
                        measurements.filter { mwv ->
                            val ts = mwv.measurement.timestamp
                            (startMillis == null || ts >= startMillis) &&
                                (endMillis == null || ts <= endMillis)
                        }
                    }
                    insights.compute(inRange, primaryTypeId)
                }
            }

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
     * @return true if a new measurement was stored; false if one already exists at that time or
     *   smart user assignment dropped the reading (both logged). A failed save is thrown.
     */
    suspend fun saveMeasurementFromBleDevice(
        measurement: Measurement,
        values: List<MeasurementValue>,
    ): Boolean {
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
                    return false
                }
            crud.saveMeasurement(
                finalMeasurement,
                transformation.applyValueInheritance(finalMeasurement, values)
            )
        }.getOrThrow()
        if (savedId == -1) {
            LogManager.i(TAG, "Scale measurement at ${measurement.timestamp} is already stored, skipped.")
            return false
        }
        return true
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

    suspend fun saveMeasurement(
        measurement: Measurement,
        values: List<MeasurementValue>,
    ) = crud.saveMeasurement(measurement, values)

    suspend fun updateMeasurement(
        measurement: Measurement,
        changedValues: List<MeasurementValue> = emptyList(),
        clearedTypeIds: Set<Int> = emptySet(),
    ) = crud.updateMeasurement(measurement, changedValues, clearedTypeIds)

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
