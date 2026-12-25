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
package com.health.openscale.ui.shared

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.annotation.StringRes
import androidx.compose.material3.SnackbarDuration
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.health.openscale.R
import com.health.openscale.core.data.MeasurementSource
import com.health.openscale.core.data.AggregationLevel
import com.health.openscale.core.data.InputFieldType
import com.health.openscale.core.data.Measurement
import com.health.openscale.core.data.MeasurementType
import com.health.openscale.core.data.MeasurementValue
import com.health.openscale.core.data.SmoothingAlgorithm
import com.health.openscale.core.data.TimeRangeFilter
import com.health.openscale.core.data.User
import com.health.openscale.core.data.UserGoals
import com.health.openscale.core.facade.BluetoothFacade
import com.health.openscale.core.facade.DataManagementFacade
import com.health.openscale.core.facade.MeasurementFacade
import com.health.openscale.core.facade.SettingsFacade
import com.health.openscale.core.facade.UserFacade
import com.health.openscale.core.model.AggregatedMeasurement
import com.health.openscale.core.model.MeasurementInsight
import com.health.openscale.core.model.MeasurementWithValues
import com.health.openscale.core.model.UserEvaluationContext
import com.health.openscale.core.usecase.MeasurementDemoUseCase
import com.health.openscale.core.usecase.GoalProgress
import com.health.openscale.core.usecase.MeasurementCrudUseCases
import com.health.openscale.core.usecase.SyncUseCases
import com.health.openscale.core.utils.LogManager
import com.health.openscale.core.facade.SettingsPreferenceKeys
import com.health.openscale.ui.screen.components.AGGREGATION_LEVEL_SUFFIX
import com.health.openscale.ui.screen.components.CUSTOM_END_DATE_MILLIS_SUFFIX
import com.health.openscale.ui.screen.components.CUSTOM_START_DATE_MILLIS_SUFFIX
import com.health.openscale.ui.screen.components.TIME_RANGE_SUFFIX
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds
import java.io.File
import java.text.DateFormat
import java.util.Date
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject

/**
 * Shared ViewModel coordinating user selection, measurement flows, and UI chrome.
 *
 * ### Screen data access
 * Each screen obtains its data via [screenFlow], which is the single entry point for
 * filtered + aggregated measurement data. The flow is built lazily and cached per
 * screen context, so repeated calls from recompositions are free after the first access.
 *
 * ### Drill-down
 * Screens that need raw (non-aggregated) data for a fixed time window (e.g. a period
 * drill-down) use [drillDownFlow].
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class SharedViewModel @Inject constructor(
    private val userFacade: UserFacade,
    private val measurementFacade: MeasurementFacade,
    private val dataManagementFacade: DataManagementFacade,
    private val settingsFacade: SettingsFacade,
    private val sync: SyncUseCases,
    private val bluetoothFacade: BluetoothFacade,
    @param:ApplicationContext private val appContext: Context,
) : ViewModel(), SettingsFacade by settingsFacade {

    // When openScale can't wake an installed-but-force-stopped sync app, nudge the user to open it.
    init {
        viewModelScope.launch {
            sync.syncAppUnreachable.collect { pkg ->
                showSnackbar(
                    messageResId = R.string.sync_app_unreachable_hint,
                    duration = SnackbarDuration.Long,
                    actionLabelResId = R.string.sync_app_open_action,
                    onAction = { sync.openSyncApp(pkg) }
                )
            }
        }
    }

    companion object {
        private const val TAG = "SharedViewModel"
        private const val MAX_IMAGE_SIDE_PX = 1600
        private const val JPEG_QUALITY = 85
    }

    // -------------------------------------------------------------------------
    // UiState
    // -------------------------------------------------------------------------

    sealed interface UiState<out T> {
        data object Loading : UiState<Nothing>
        data class Success<T>(val data: T) : UiState<T>
        data class Error(val message: String? = null) : UiState<Nothing>
    }

    // -------------------------------------------------------------------------
    // Top Bar (UI chrome)
    // -------------------------------------------------------------------------

    private val _topBarTitle = MutableStateFlow<Any>(R.string.app_name)
    val topBarTitle: StateFlow<Any> = _topBarTitle.asStateFlow()

    fun setTopBarTitle(title: String) { _topBarTitle.value = title }
    fun setTopBarTitle(@StringRes titleResId: Int) { _topBarTitle.value = titleResId }

    private val _topBarActions = MutableStateFlow<List<TopBarAction>>(emptyList())
    val topBarActions: StateFlow<List<TopBarAction>> = _topBarActions.asStateFlow()

    fun setTopBarAction(action: TopBarAction?) {
        _topBarActions.value = if (action != null) listOf(action) else emptyList()
    }
    fun setTopBarActions(actions: List<TopBarAction>) { _topBarActions.value = actions }

    private val _isInContextualSelectionMode = MutableStateFlow(false)
    val isInContextualSelectionMode: StateFlow<Boolean> =
        _isInContextualSelectionMode.asStateFlow()

    fun setContextualSelectionMode(isActive: Boolean) {
        _isInContextualSelectionMode.value = isActive
    }

    // -------------------------------------------------------------------------
    // Bluetooth / Assisted Weighing
    // -------------------------------------------------------------------------

    private val _pendingAssistedWeighingUser = MutableStateFlow<User?>(null)
    val pendingAssistedWeighingUser = _pendingAssistedWeighingUser.asStateFlow()

    fun setPendingAssistedWeighingUser(user: User?) {
        _pendingAssistedWeighingUser.value = user
    }

    fun setPendingReferenceUserForBle(referenceUser: User?) {
        viewModelScope.launch {
            measurementFacade.setPendingReferenceUserForBle(referenceUser)
        }
    }

    // -------------------------------------------------------------------------
    // Snackbar events
    // -------------------------------------------------------------------------

    private val _snackbarEvents =
        MutableSharedFlow<SnackbarEvent>(replay = 0, extraBufferCapacity = 1)
    val snackbarEvents: SharedFlow<SnackbarEvent> = _snackbarEvents.asSharedFlow()

    fun showSnackbar(
        message: String? = null,
        @StringRes messageResId: Int? = null,
        formatArgs: List<Any> = emptyList(),
        duration: SnackbarDuration = SnackbarDuration.Short,
        @StringRes actionLabelResId: Int? = null,
        actionLabel: String? = null,
        onAction: (() -> Unit)? = null,
    ) {
        if (message == null && messageResId == null) return
        viewModelScope.launch {
            _snackbarEvents.emit(
                SnackbarEvent(
                    message              = message,
                    messageResId         = messageResId ?: 0,
                    messageFormatArgs    = formatArgs,
                    duration             = duration,
                    actionLabelResId     = actionLabelResId,
                    actionLabel          = if (actionLabelResId != null) null else actionLabel,
                    onAction             = onAction,
                )
            )
        }
    }

    // -------------------------------------------------------------------------
    // Init guard
    // -------------------------------------------------------------------------

    private val didRunDerivedBackfill = AtomicBoolean(false)
    private val _isInitialUserLoadComplete = MutableStateFlow(false)

    // -------------------------------------------------------------------------
    // Users
    // -------------------------------------------------------------------------

    val allUsers: StateFlow<List<User>> =
        userFacade.observeAllUsers()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /**
     * Currently selected user id.
     * [distinctUntilChanged] prevents unnecessary pipeline restarts when Room emits
     * the same value after an unrelated table update.
     * Eagerly shared: screenFlow depends on this; a WhileSubscribed gap would cause
     * a null emission that makes screenFlow return an empty list.
     */
    val selectedUserId: StateFlow<Int?> =
        userFacade.observeSelectedUserId()
            .distinctUntilChanged()
            .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val selectedUser: StateFlow<User?> =
        userFacade.observeSelectedUser()
            .distinctUntilChanged()
            .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    // -------------------------------------------------------------------------
    // User Goals
    // -------------------------------------------------------------------------

    data class UserGoalDialogContext(
        val showDialog: Boolean = false,
        val typeForDialog: MeasurementType? = null,
        val existingGoalForDialog: UserGoals? = null,
    )

    private val _userGoalDialogContext = MutableStateFlow(UserGoalDialogContext())
    val userGoalDialogContext: StateFlow<UserGoalDialogContext> =
        _userGoalDialogContext.asStateFlow()

    fun showUserGoalDialogWithContext(
        type: MeasurementType,
        existingGoal: UserGoals? = null,
    ) {
        _userGoalDialogContext.value = UserGoalDialogContext(
            showDialog            = true,
            typeForDialog         = type,
            existingGoalForDialog = existingGoal,
        )
    }

    fun dismissUserGoalDialogWithContext() {
        if (_userGoalDialogContext.value.showDialog) {
            _userGoalDialogContext.value = UserGoalDialogContext(showDialog = false)
        }
    }

    fun getAllGoalsForUser(userId: Int): Flow<List<UserGoals>> {
        if (userId == 0) return flowOf(emptyList())
        return userFacade.getAllGoalsForUser(userId).catch { emit(emptyList()) }
    }

    fun insertUserGoal(goal: UserGoals) {
        viewModelScope.launch { userFacade.insertUserGoal(goal) }
    }

    fun updateUserGoal(goal: UserGoals) {
        viewModelScope.launch { userFacade.updateUserGoal(goal) }
    }

    fun deleteUserGoal(userId: Int, measurementTypeId: Int) {
        viewModelScope.launch { userFacade.deleteUserGoal(userId, measurementTypeId) }
    }

    val userEvaluationContext: StateFlow<UserEvaluationContext?> =
        userFacade.observeUserEvaluationContext()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun selectUser(userId: Int?) {
        viewModelScope.launch(Dispatchers.IO) {
            userFacade.setSelectedUserId(userId)
                .onSuccess { LogManager.i(TAG, "Selected user: $userId") }
                .onFailure {
                    LogManager.e(TAG, "Failed to select user: $userId -> ${it.message}")
                    showSnackbar(messageResId = R.string.error_selecting_user)
                }
        }
    }

    // -------------------------------------------------------------------------
    // Aggregation level (persisted per screen context)
    // -------------------------------------------------------------------------

    /**
     * Where the setting named by [settingSuffix] is stored for [screenContextName]: the screen's
     * own context, or one shared context while that setting is linked across screens.
     *
     * The per-screen entries stay in DataStore untouched while linked, so unlinking hands each
     * screen back exactly what it had before - no migration, no lost settings. Time range and
     * aggregation are linked independently, so sharing one starting date across the app while the
     * table still groups by month is possible.
     */
    fun filterContext(screenContextName: String, settingSuffix: String): Flow<String> =
        linkedAcrossScreens(settingSuffix).map { linked ->
            if (linked) SettingsPreferenceKeys.SHARED_FILTER_CONTEXT else screenContextName
        }

    fun observeAggregationLevel(screenContextName: String): Flow<AggregationLevel> =
        filterContext(screenContextName, AGGREGATION_LEVEL_SUFFIX)
            .flatMapLatest { context ->
                observeSetting("${context}${AGGREGATION_LEVEL_SUFFIX}", AggregationLevel.NONE.name)
            }
            .map { name ->
                AggregationLevel.entries.find { it.name == name } ?: AggregationLevel.NONE
            }

    suspend fun saveAggregationLevel(screenContextName: String, level: AggregationLevel) {
        val context = filterContext(screenContextName, AGGREGATION_LEVEL_SUFFIX).first()
        saveSetting("${context}${AGGREGATION_LEVEL_SUFFIX}", level.name)
    }

    // -------------------------------------------------------------------------
    // Unified screen data flow — single entry point per screen context
    // -------------------------------------------------------------------------

    /**
     * Cache of built screen flows keyed by screen context name.
     * Flows are constructed lazily on first call and reused for the ViewModel's lifetime,
     * so repeated [screenFlow] calls from recompositions incur no extra work.
     */
    private val screenFlowCache =
        mutableMapOf<String, StateFlow<UiState<List<AggregatedMeasurement>>>>()

    /**
     * Returns a [StateFlow] emitting the current [UiState] for [screenContextName].
     *
     * The flow reacts automatically to:
     * - selected user changes
     * - persisted time range for this context
     * - persisted aggregation level for this context
     * - underlying measurement data changes
     *
     * Screens do **not** pass start/end timestamps — time-range resolution happens here,
     * keeping that logic out of the UI layer.
     *
     * @param screenContextName One of the constants in [SettingsPreferenceKeys].
     * @param useSmoothing      Apply the user's smoothing settings. Should be `true` only
     *                          for [SettingsPreferenceKeys.GRAPH_SCREEN_CONTEXT].
     */
    fun screenFlow(
        screenContextName: String,
        useSmoothing: Boolean = false,
    ): StateFlow<UiState<List<AggregatedMeasurement>>> =
    // Cache key includes useSmoothing — a smoothed and non-smoothed flow for the
        // same screen context are distinct pipelines and must not share the same entry.
        screenFlowCache.getOrPut("$screenContextName#$useSmoothing") {
            buildScreenFlow(screenContextName, useSmoothing)
        }

    /**
     * The persisted time range of [screenContextName], resolved into the inclusive epoch-millisecond
     * bounds the data layer filters on (`null` on a side = unbounded).
     *
     * Shared by every screen that carries the filter menu, so the range a screen shows and the range
     * it computes on cannot drift apart.
     */
    private fun timeRangeBoundsFlow(screenContextName: String): Flow<Pair<Long?, Long?>> =
        filterContext(screenContextName, TIME_RANGE_SUFFIX)
            .flatMapLatest { context ->
                combine(
                    observeSetting("${context}${TIME_RANGE_SUFFIX}", TimeRangeFilter.ALL_DAYS.name),
                    observeSetting("${context}${CUSTOM_START_DATE_MILLIS_SUFFIX}", 0L),
                    observeSetting("${context}${CUSTOM_END_DATE_MILLIS_SUFFIX}", 0L),
                ) { rangeName, customStart, customEnd ->
                    val range = TimeRangeFilter.entries.find { it.name == rangeName }
                        ?: TimeRangeFilter.ALL_DAYS
                    range.resolveBounds(customStart, customEnd)
                }
            }

    private fun buildScreenFlow(
        screenContextName: String,
        useSmoothing: Boolean,
    ): StateFlow<UiState<List<AggregatedMeasurement>>> {
        val timeRangeFlow: Flow<Pair<Long?, Long?>> = timeRangeBoundsFlow(screenContextName)

        val aggregationFlow: Flow<AggregationLevel> = observeAggregationLevel(screenContextName)

        return _isInitialUserLoadComplete
            .flatMapLatest { ready ->
                if (!ready) return@flatMapLatest flowOf(UiState.Loading)

                combine(
                    selectedUserId,
                    timeRangeFlow,
                    aggregationFlow,
                ) { uid, timeRange, level ->
                    Triple(uid, timeRange, level)
                }.flatMapLatest { (uid, timeRange, level) ->
                    if (uid == null) {
                        return@flatMapLatest flowOf(UiState.Success(emptyList()))
                    }

                    val (startMs, endMs) = timeRange

                    measurementFacade.pipeline(
                        userId               = uid,
                        measurementTypesFlow = measurementTypes,
                        startTimeMillisFlow  = flowOf(startMs),
                        endTimeMillisFlow    = flowOf(endMs),
                        typesToSmoothFlow    = if (useSmoothing) typesToSmoothAndDisplay
                        else flowOf(emptySet()),
                        algorithmFlow        = if (useSmoothing) selectedSmoothingAlgorithm
                        else flowOf(SmoothingAlgorithm.NONE),
                        alphaFlow            = if (useSmoothing) smoothingAlpha
                        else flowOf(0.5f),
                        windowFlow           = if (useSmoothing) smoothingWindowSize
                        else flowOf(5),
                        maxGapDaysFlow       = if (useSmoothing) smoothingMaxGapDays
                        else flowOf(7),
                        aggregationLevelFlow = flowOf(level),
                    )
                        .map<List<AggregatedMeasurement>, UiState<List<AggregatedMeasurement>>> {
                            UiState.Success(it)
                        }
                        .onStart { emit(UiState.Loading) }
                        .catch { emit(UiState.Error(it.message)) }
                }
            }
            .stateIn(
                scope        = viewModelScope,
                // Eagerly: keeps the upstream pipeline alive for the ViewModel's lifetime,
                // regardless of whether a screen is currently subscribed.
                // WhileSubscribed(5_000) was the source of two bugs:
                //   • The time-filter appeared to reset when navigating away and back, because
                //     the upstream was torn down and restarted with initialValue = Loading.
                //   • selectedUserId emitting null after the 5 s gap caused an empty-list flash.
                started      = SharingStarted.Eagerly,
                initialValue = UiState.Loading,
            )
    }

// -------------------------------------------------------------------------
// Insights — primary type selection + flow
// -------------------------------------------------------------------------

    /**
     * Emits a fully computed [MeasurementInsight] for the currently selected user.
     * Reacts automatically to user switches, measurement data changes, and primary
     * type selection changes from insightsPrimaryTypeIdFlow.
     *
     * The computation is dispatched to [kotlinx.coroutines.Dispatchers.Default] inside
     * [MeasurementFacade.insightsForUser] to keep the main thread free.
     * [kotlinx.coroutines.flow.distinctUntilChanged] inside the facade prevents redundant
     * recomputation when Room emits an unrelated table update that does not affect
     * the measurement list.
     *
     * Emits [UiState.Loading] while the selected user is being resolved or while the
     * first computation is in progress. Emits [UiState.Error] if the computation fails.
     *
     * The flow is eagerly shared for the ViewModel's lifetime — identical reasoning
     * as [screenFlow]: a [kotlinx.coroutines.flow.SharingStarted.WhileSubscribed] gap
     * would cause a [UiState.Loading] flash on navigation back to the Insights screen.
     */
    private val insightsFlowCache = mutableMapOf<Int?, StateFlow<UiState<MeasurementInsight>>>()

    fun insightsFlow(primaryTypeId: Int?): StateFlow<UiState<MeasurementInsight>> =
        // The cache key stays the type alone: the flow reads the time range from settings and
        // re-emits on its own when the filter menu changes it.
        insightsFlowCache.getOrPut(primaryTypeId) {
            combine(
                selectedUserId,
                timeRangeBoundsFlow(SettingsPreferenceKeys.INSIGHTS_SCREEN_CONTEXT),
            ) { uid, timeRange -> uid to timeRange }
                .flatMapLatest { (uid, timeRange) ->
                    if (uid == null) return@flatMapLatest flowOf(UiState.Loading)
                    val (startMs, endMs) = timeRange
                    measurementFacade.insightsForUser(uid, primaryTypeId, startMs, endMs)
                        .map<MeasurementInsight, UiState<MeasurementInsight>> { UiState.Success(it) }
                        .onStart { emit(UiState.Loading) }
                        .catch { emit(UiState.Error(it.message)) }
                }
                .stateIn(
                    scope        = viewModelScope,
                    started      = SharingStarted.Eagerly,
                    initialValue = UiState.Loading,
                )
        }

    fun generateDemoData(
        scenario: MeasurementDemoUseCase.DemoScenario,
        range: MeasurementDemoUseCase.TimeRange,
        wipe: Boolean
    ) {
        val user = selectedUser.value ?: return
        val userId = user.id
        val userName = user.name

        viewModelScope.launch {
            // Estimate count based on range (should match MeasurementDemoUseCase logic)
            val count = when (range) {
                MeasurementDemoUseCase.TimeRange.LAST_30_DAYS -> 15
                MeasurementDemoUseCase.TimeRange.LAST_6_MONTHS -> 70
                MeasurementDemoUseCase.TimeRange.LAST_2_YEARS -> 250
                MeasurementDemoUseCase.TimeRange.LAST_4_YEARS -> 500
            }

            showSnackbar(
                messageResId = R.string.dev_tools_toast_generating,
                formatArgs = listOf(count, userName)
            )

            try {
                measurementFacade.generateDemoData(userId, scenario, range, wipe)

                showSnackbar(
                    messageResId = R.string.dev_tools_toast_success,
                    formatArgs = listOf(count, userName)
                )
            } catch (e: Exception) {
                LogManager.e(TAG, "Failed to generate demo data", e)
                showSnackbar(message = "Error: ${e.message}")
            }
        }
    }


    // -------------------------------------------------------------------------
    // Drill-down flow — raw, non-aggregated, fixed time window
    // -------------------------------------------------------------------------

    private val _lastDrillDownPeriodStart = MutableStateFlow<Long?>(null)
    val lastDrillDownPeriodStart: StateFlow<Long?> = _lastDrillDownPeriodStart.asStateFlow()

    fun setLastDrillDownPeriodStart(periodStart: Long?) {
        _lastDrillDownPeriodStart.value = periodStart
    }

    /**
     * Cache of drill-down StateFlows keyed by "$startMillis-$endMillis".
     *
     * Without caching, every call from a Composable returns a new cold Flow that starts
     * with UiState.Loading — causing a visible flicker on the very first frame even when
     * the data is already available in Room. Caching as a StateFlow with Eagerly sharing
     * means the first emission arrives before the collector is even attached.
     */
    private val drillDownFlowCache =
        mutableMapOf<String, StateFlow<UiState<List<AggregatedMeasurement>>>>()

    /**
     * Returns a [StateFlow] for a fixed time window, bypassing the screen filters.
     * Used by drill-down screens that show the individual measurements within a period.
     *
     * The flow is cached per (startMillis, endMillis, level) triple so repeated calls from
     * recompositions or from resolveSelectedMeasurementIds are free after the first access.
     *
     * With the default [AggregationLevel.NONE] every [AggregatedMeasurement] in the result has
     * [AggregatedMeasurement.aggregatedFromCount] == 1; pass another level to get the window's
     * period averages instead, bucketed exactly as the table shows them.
     */
    fun drillDownFlow(
        startMillis: Long,
        endMillis: Long,
        level: AggregationLevel = AggregationLevel.NONE,
    ): StateFlow<UiState<List<AggregatedMeasurement>>> =
        drillDownFlowCache.getOrPut("$startMillis-$endMillis-${level.name}") {
            buildDrillDownFlow(startMillis, endMillis, level)
        }

    private fun buildDrillDownFlow(
        startMillis: Long,
        endMillis: Long,
        level: AggregationLevel,
    ): StateFlow<UiState<List<AggregatedMeasurement>>> =
        selectedUserId.flatMapLatest { uid ->
            if (uid == null) return@flatMapLatest flowOf(UiState.Success(emptyList()))

            measurementFacade.pipeline(
                userId               = uid,
                measurementTypesFlow = measurementTypes,
                startTimeMillisFlow  = flowOf(startMillis),
                endTimeMillisFlow    = flowOf(endMillis),
                typesToSmoothFlow    = flowOf(emptySet()),
                algorithmFlow        = flowOf(SmoothingAlgorithm.NONE),
                alphaFlow            = flowOf(0.5f),
                windowFlow           = flowOf(5),
                maxGapDaysFlow       = flowOf(7),
                aggregationLevelFlow = flowOf(level),
            )
                .map<List<AggregatedMeasurement>, UiState<List<AggregatedMeasurement>>> {
                    UiState.Success(it)
                }
                .onStart { emit(UiState.Loading) }
                .catch { emit(UiState.Error(it.message)) }
        }
            .stateIn(
                scope        = viewModelScope,
                started      = SharingStarted.Eagerly,
                initialValue = UiState.Loading,
            )

    // -------------------------------------------------------------------------
    // Measurement types
    // -------------------------------------------------------------------------

    // Eagerly shared: the pipeline passes this into MeasurementFacade.pipeline() where it is
    // combined with the enriched flow. A WhileSubscribed gap would stall the pipeline.
    val measurementTypes: StateFlow<List<MeasurementType>> =
        measurementFacade.getAllMeasurementTypes()
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    // -------------------------------------------------------------------------
    // Current measurement (detail screen)
    // -------------------------------------------------------------------------

    private val _currentMeasurementId = MutableStateFlow<Int?>(null)

    val currentMeasurementWithValues: StateFlow<MeasurementWithValues?> =
        _currentMeasurementId
            .flatMapLatest { id ->
                if (id == null || id == -1) flowOf(null)
                else measurementFacade.getMeasurementWithValuesById(id)
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun setCurrentMeasurementId(measurementId: Int?) {
        _currentMeasurementId.value = measurementId
    }

    // -------------------------------------------------------------------------
    // Chart smoothing config
    // -------------------------------------------------------------------------

    val selectedSmoothingAlgorithm: StateFlow<SmoothingAlgorithm> =
        chartSmoothingAlgorithm
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SmoothingAlgorithm.NONE)

    val smoothingAlpha: StateFlow<Float> =
        chartSmoothingAlpha
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0.5f)

    val smoothingWindowSize: StateFlow<Int> =
        chartSmoothingWindowSize
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 5)

    val smoothingMaxGapDays: StateFlow<Int> =
        chartSmoothingMaxGapDays
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 7)

// -------------------------------------------------------------------------
// Types to smooth — derived from measurementTypes, always up to date
// -------------------------------------------------------------------------

    // All enabled numeric types are eligible for smoothing.
    // Derived reactively from measurementTypes so it never needs a manual setter.
    val typesToSmoothAndDisplay: StateFlow<Set<Int>> =
        measurementTypes
            .map { types ->
                types
                    .filter { it.isEnabled &&
                            (it.inputType == InputFieldType.FLOAT ||
                                    it.inputType == InputFieldType.INT) }
                    .map { it.id }
                    .toSet()
            }
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())

    // -------------------------------------------------------------------------
    // Last measurement of selected user (used by add-measurement screen pre-fill)
    // -------------------------------------------------------------------------

    val lastMeasurementOfSelectedUser: StateFlow<MeasurementWithValues?> =
        selectedUserId
            .flatMapLatest { uid ->
                if (uid == null) flowOf(null)
                else measurementFacade.getMeasurementsForUser(uid)
                    .map { list -> list.firstOrNull() }
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Id of the measurement saved last for [userId], whatever its date; 0 without any. */
    suspend fun newestMeasurementId(userId: Int): Int =
        measurementFacade.getMeasurementsForUser(userId).first().maxOfOrNull { it.measurement.id } ?: 0

    /** The selected user's measurements in the time range of [screenContextName], unsmoothed, oldest first. */
    suspend fun reportMeasurements(screenContextName: String, level: AggregationLevel): List<AggregatedMeasurement> {
        val uid = selectedUserId.value ?: return emptyList()
        val bounds = timeRangeBoundsFlow(screenContextName).first()
        return measurementFacade.pipeline(
            userId               = uid,
            measurementTypesFlow = measurementTypes,
            startTimeMillisFlow  = flowOf(bounds.first),
            endTimeMillisFlow    = flowOf(bounds.second),
            typesToSmoothFlow    = flowOf(emptySet()),
            algorithmFlow        = flowOf(SmoothingAlgorithm.NONE),
            alphaFlow            = smoothingAlpha,
            windowFlow           = smoothingWindowSize,
            maxGapDaysFlow       = smoothingMaxGapDays,
            aggregationLevelFlow = flowOf(level),
        ).first().sortedBy { it.enriched.measurementWithValues.measurement.timestamp }
    }

    val recentTags: StateFlow<List<Pair<String, Int>>> =
        selectedUserId
            .flatMapLatest { uid -> if (uid == null) flowOf(emptyList()) else measurementFacade.recentTags(uid) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /**
     * How far the selected user has come since the start point of each of their goals.
     *
     * Built from the user's full history rather than from [screenFlow]: each window is
     * `[start, now]`, so switching the chart to "last 7 days" must not shrink it.
     */
    val goalProgressFlow: StateFlow<UiState<List<GoalProgress>>> =
        selectedUserId
            .flatMapLatest<Int?, UiState<List<GoalProgress>>> { uid ->
                if (uid == null || uid == 0) {
                    flowOf(UiState.Success(emptyList()))
                } else {
                    measurementTypes.flatMapLatest { types ->
                        userFacade.observeProgress(
                            userId = uid,
                            types  = types.filter { it.isEnabled && !it.isInternal },
                        ).map { UiState.Success(it) }
                    }
                }
            }
            .catch { e ->
                LogManager.e(TAG, "Error computing start progress", e)
                emit(UiState.Error(e.message))
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UiState.Loading)

    /**
     * The values to pre-fill an empty add-measurement form with — produced by the same carry-over a
     * Bluetooth sync runs, so a manual entry starts out exactly where a scale sync would.
     */
    suspend fun prefillValuesForNewMeasurement(userId: Int, timestamp: Long): List<MeasurementValue> =
        measurementFacade.prefillValuesForNewMeasurement(userId, timestamp)

    // -------------------------------------------------------------------------
    // CRUD
    // -------------------------------------------------------------------------

    fun getMeasurementById(id: Int): Flow<MeasurementWithValues?> =
        measurementFacade.getMeasurementWithValuesById(id)

    /**
     * Fire-and-forget save of a new measurement: owns its coroutine on the internal [viewModelScope] so
     * it completes even if the edit screen is left (e.g. navigated back) mid-save. The result is
     * reported via snackbar (which may appear on the previous screen if the user already navigated).
     */
    fun saveMeasurement(measurement: Measurement, values: List<MeasurementValue>) =
        launchSave(measurement) { measurementFacade.saveMeasurement(measurement, values) }

    /** Like [saveMeasurement] for a stored measurement; values that are not passed stay as they are. */
    fun updateMeasurement(measurement: Measurement, changedValues: List<MeasurementValue>, clearedTypeIds: Set<Int>) =
        launchSave(measurement) { measurementFacade.updateMeasurement(measurement, changedValues, clearedTypeIds) }

    private fun launchSave(measurement: Measurement, save: suspend () -> Result<Int>) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { save() }
            val dateStr = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                .format(Date(measurement.timestamp))
            when {
                // -1 = (userId, timestamp) duplicate signalled by the use case.
                result.getOrNull() == -1 ->
                    showSnackbar(
                        messageResId = R.string.error_duplicate_timestamp,
                        formatArgs = listOf(dateStr),
                    )
                result.isSuccess -> showSnackbar(
                    messageResId = if (measurement.id == 0) R.string.success_measurement_saved
                    else R.string.success_measurement_updated,
                    formatArgs = listOf(dateStr),
                )
                else -> showSnackbar(messageResId = R.string.error_saving_measurement)
            }
        }
    }

    fun imageFile(fileName: String?): File? = MeasurementCrudUseCases.imageFile(appContext, fileName)

    /** Short display text for [source], or null when there is nothing worth showing. */
    fun sourceLabel(source: MeasurementSource): String? = when (source) {
        is MeasurementSource.Ble -> bluetoothFacade.scaleModelName(source.scaleId)
            ?: appContext.getString(R.string.measurement_source_scale)
        MeasurementSource.Manual -> appContext.getString(R.string.measurement_source_manual)
        MeasurementSource.Csv -> appContext.getString(R.string.measurement_source_csv)
        MeasurementSource.Demo -> appContext.getString(R.string.measurement_source_demo)
        is MeasurementSource.Provider -> {
            val app = runCatching {
                val pm = appContext.packageManager
                pm.getApplicationLabel(pm.getApplicationInfo(source.packageName, 0)).toString()
            }.getOrDefault(source.packageName)
            source.service
                ?.split('_')?.joinToString(" ") { part -> part.replaceFirstChar { it.uppercase() } }
                ?.let { appContext.getString(R.string.measurement_source_provider_service, it, app) }
                ?: app
        }
        MeasurementSource.Unknown, is MeasurementSource.Other -> null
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
            val file = File(imageDir().apply { mkdirs() }, fileName)
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it) }
            bitmap.recycle()
            fileName
        }.onFailure { LogManager.e(TAG, "Saving image failed: ${it.message}", it) }
    }

    fun deleteImages(fileNames: Collection<String>) {
        if (fileNames.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            MeasurementCrudUseCases.deleteImageFiles(appContext, fileNames)
        }
    }

    private fun imageDir(): File = MeasurementCrudUseCases.imageDir(appContext)

    private fun undoImageDir(): File = File(appContext.cacheDir, "undo_images")

    private fun copyImages(fileNames: List<String>, from: File, to: File) {
        fileNames.filter(MeasurementCrudUseCases::isImageFileName).forEach { name ->
            val source = File(from, name)
            if (source.exists()) source.copyTo(File(to, name), overwrite = true)
        }
    }

    /**
     * Fire-and-forget delete: owns its coroutine on the internal [viewModelScope] so it completes
     * even if the calling screen is disposed / navigates away immediately afterwards. The result is
     * reported to the UI via the snackbar event stream (no return value needed).
     */
    fun deleteMeasurement(measurement: Measurement) {
        viewModelScope.launch {
            // Capture the measurement with its values before deleting, so it can be restored via Undo
            // (the delete cascades the value rows away).
            val snapshot = getMeasurementById(measurement.id).first()
            val undoImages = snapshot?.values.orEmpty()
                .filter { it.type.inputType == InputFieldType.IMAGE }
                .mapNotNull { it.value.textValue }
            withContext(Dispatchers.IO) { copyImages(undoImages, from = imageDir(), to = undoImageDir()) }
            val result = withContext(Dispatchers.IO) { measurementFacade.deleteMeasurement(measurement) }
            if (result.isSuccess) {
                if (_currentMeasurementId.value == measurement.id) _currentMeasurementId.value = null
                val dateStr = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                    .format(Date(measurement.timestamp))
                showSnackbar(
                    messageResId = R.string.success_measurement_deleted,
                    formatArgs = listOf(dateStr),
                    actionLabelResId = if (snapshot != null) R.string.action_undo else null,
                    onAction = snapshot?.let { snap ->
                        {
                            viewModelScope.launch {
                                withContext(Dispatchers.IO) {
                                    copyImages(undoImages, from = undoImageDir(), to = imageDir())
                                    measurementFacade.restoreMeasurement(
                                        snap.measurement,
                                        snap.values.map { it.value },
                                    )
                                }
                            }
                        }
                    },
                )
            } else {
                showSnackbar(messageResId = R.string.error_deleting_measurement)
            }
        }
    }

    // -------------------------------------------------------------------------
    // Mutation triggers (UI events) — own their coroutine on the internal viewModelScope so they
    // complete even if the calling screen is disposed / navigates away. Feedback flows back to the
    // UI via the existing snackbarEvents stream, not via return values.
    // -------------------------------------------------------------------------

    /**
     * Best-effort batch delete: processes every measurement (no early break), counts failures and
     * reports a summary. Goes through [measurementFacade] directly so it can await per-item results
     * for the count (the single [deleteMeasurement] is fire-and-forget and shows its own snackbar).
     */
    fun deleteMeasurements(measurements: List<Measurement>) {
        if (measurements.isEmpty()) return
        viewModelScope.launch {
            val failed = withContext(Dispatchers.IO) {
                measurements.count { !measurementFacade.deleteMeasurement(it).isSuccess }
            }
            if (failed == 0) {
                showSnackbar(
                    messageResId = R.string.snackbar_items_deleted_successfully,
                    formatArgs = listOf(measurements.size),
                )
            } else {
                showSnackbar(
                    messageResId = R.string.snackbar_items_delete_partial_failure,
                    formatArgs = listOf(failed, measurements.size),
                    duration = SnackbarDuration.Long,
                )
            }
        }
    }

    /**
     * Best-effort batch user reassignment: moves every measurement to [newUserId], counts failures
     * (e.g. a (userId, timestamp) clash with the target user) and reports a summary. Goes through
     * [measurementFacade] directly so it can await per-item results for the count (the single
     * [saveMeasurement] is fire-and-forget and shows its own snackbar).
     */
    fun changeUserForMeasurements(items: List<MeasurementWithValues>, newUserId: Int) {
        if (items.isEmpty()) return
        viewModelScope.launch {
            val failed = withContext(Dispatchers.IO) {
                items.count {
                    // Failed = error (null) or a (userId, timestamp) clash (-1 sentinel) → not moved.
                    val movedId = measurementFacade.updateMeasurement(
                        it.measurement.copy(userId = newUserId),
                    ).getOrNull()
                    movedId == null || movedId <= 0
                }
            }
            if (failed == 0) {
                showSnackbar(
                    messageResId = R.string.snackbar_items_user_changed_successfully,
                    formatArgs = listOf(items.size),
                )
            } else {
                showSnackbar(
                    messageResId = R.string.snackbar_items_move_partial_failure,
                    formatArgs = listOf(failed, items.size),
                    duration = SnackbarDuration.Long,
                )
            }
        }
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    fun findClosestMeasurement(
        selectedTimestamp: Long,
        items: List<MeasurementWithValues>,
    ) = measurementFacade.findClosestMeasurement(selectedTimestamp, items)

    fun evaluateMeasurement(
        type: MeasurementType,
        value: Float,
        userEvaluationContext: UserEvaluationContext,
        measurement: MeasurementWithValues,
        weightKg: Float? = measurementFacade.weightKgOf(measurement),
    ) = measurementFacade.evaluate(type, value, userEvaluationContext, measurement, weightKg)

    fun weightKgOf(measurement: MeasurementWithValues) = measurementFacade.weightKgOf(measurement)

    fun plausibleRangeFor(type: MeasurementType, measurement: MeasurementWithValues) =
        measurementFacade.plausibleRangeFor(type, measurement)

    fun isPlausible(type: MeasurementType, value: Float, source: MeasurementSource?, weightKg: Float?) =
        measurementFacade.isPlausible(type, value, source, weightKg)

    fun plausibleRangeFor(type: MeasurementType, source: MeasurementSource?, weightKg: Float?) =
        measurementFacade.plausibleRangeFor(type, source, weightKg)

    suspend fun hasPhotos(userId: Int, filterByMeasurementIds: List<Int>? = null): Boolean =
        withContext(Dispatchers.IO) { dataManagementFacade.hasPhotos(userId, filterByMeasurementIds) }

    fun performCsvExport(
        userId: Int,
        uri: Uri,
        contentResolver: ContentResolver,
        filterByMeasurementIds: List<Int>? = null,
        includePhotos: Boolean = false,
    ) {
        viewModelScope.launch {
            try {
                val rows = dataManagementFacade
                    .exportUserToCsv(userId, uri, contentResolver, filterByMeasurementIds, includePhotos)
                    .getOrThrow()
                if (rows > 0) showSnackbar(messageResId = R.string.export_successful)
                else showSnackbar(messageResId = R.string.export_error_no_exportable_values)
            } catch (e: Exception) {
                LogManager.e(TAG, "CSV export error", e)
                showSnackbar(
                    messageResId = R.string.export_error_generic,
                    formatArgs   = listOf(e.localizedMessage ?: "Unknown error"),
                )
            }
        }
    }

    // -------------------------------------------------------------------------
    // Init — restore last selected user, then optionally backfill derived values
    // -------------------------------------------------------------------------

    init {
        viewModelScope.launch(Dispatchers.IO) {
            userFacade.restoreOrSelectDefaultUser()
                .onFailure { LogManager.e(TAG, "Failed to restore/select default user: ${it.message}") }
                .also { _isInitialUserLoadComplete.value = true }

            maybeBackfillDerivedValues()
        }
    }

    /**
     * Ensures derived measurement values (e.g. BMI) are present for all users.
     * Runs at most once per app session.
     */
    fun maybeBackfillDerivedValues() {
        if (!didRunDerivedBackfill.compareAndSet(false, true)) return

        viewModelScope.launch(Dispatchers.IO) {
            try {
                val types = withTimeoutOrNull(10.seconds) {
                    measurementFacade.getAllMeasurementTypes().first { it.isNotEmpty() }
                }
                if (types.isNullOrEmpty()) {
                    LogManager.w(TAG, "Backfill skip: no measurement types loaded after 10s")
                    return@launch
                }

                val bmiType = types.firstOrNull { it.key == MeasurementType.BMI } ?: run {
                    LogManager.w(TAG, "Backfill skip: BMI type not found.")
                    return@launch
                }

                val users = withTimeoutOrNull(10.seconds) {
                    allUsers.first { it.isNotEmpty() }
                }
                if (users.isNullOrEmpty()) {
                    LogManager.w(TAG, "Backfill skip: no users loaded after 10s")
                    return@launch
                }

                var totalMeasurements = 0
                var ok = 0
                var usersAffected = 0

                users.forEach { user ->
                    val allForUser = measurementFacade.getMeasurementsForUser(user.id).first()
                    if (allForUser.isEmpty()) return@forEach

                    val hasAnyBmi = allForUser.any { mwv ->
                        mwv.values.any { v ->
                            v.type.id == bmiType.id && (v.value.floatValue ?: 0f) > 0f
                        }
                    }
                    if (hasAnyBmi) return@forEach

                    usersAffected++
                    totalMeasurements += allForUser.size
                    LogManager.i(TAG, "No BMI for userId=${user.id} — recalculating ${allForUser.size} measurements…")
                    showSnackbar(messageResId = R.string.derived_backfill_start, duration = SnackbarDuration.Short)

                    allForUser.forEach { mwv ->
                        try {
                            measurementFacade.recalculateDerivedValuesForMeasurement(mwv.measurement.id)
                            ok++
                        } catch (e: Exception) {
                            LogManager.e(TAG, "Recalc failed for measurementId=${mwv.measurement.id}", e)
                        }
                    }
                }

                if (usersAffected == 0) {
                    LogManager.i(TAG, "Derived backfill not needed for any user.")
                } else {
                    LogManager.i(TAG, "Derived backfill done: $ok/$totalMeasurements processed across $usersAffected users.")
                    showSnackbar(messageResId = R.string.derived_backfill_done, duration = SnackbarDuration.Short)
                }
            } catch (e: Exception) {
                LogManager.e(TAG, "Derived backfill fatal error", e)
            }
        }
    }
}