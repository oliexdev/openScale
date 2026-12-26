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
package com.health.openscale.ui.shared

import android.app.Application
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.health.openscale.core.data.ActivityLevel
import com.health.openscale.core.data.AggregationLevel
import com.health.openscale.core.data.GenderType
import com.health.openscale.core.data.Measurement
import com.health.openscale.core.data.MeasurementType
import com.health.openscale.core.data.MeasurementValue
import com.health.openscale.core.data.TimeRangeFilter
import com.health.openscale.core.data.User
import com.health.openscale.core.data.UserGoals
import com.health.openscale.core.database.AppDatabase
import com.health.openscale.core.database.DatabaseRepository
import com.health.openscale.core.model.EnrichedMeasurement
import com.health.openscale.core.model.MeasurementWithValues
import com.health.openscale.core.usecase.GoalProgress
import com.health.openscale.core.usecase.MeasurementAggregationUseCase
import com.health.openscale.core.usecase.MeasurementTypeCrudUseCases
import com.health.openscale.core.usecase.SyncUseCases
import com.health.openscale.testutil.FakeBluetoothFacade
import com.health.openscale.testutil.MainDispatcherRule
import com.health.openscale.testutil.RoomTestSupport
import com.health.openscale.ui.shared.SharedViewModel.PageFilter
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Integration tests for [SharedViewModel] against the REAL facades wired to in-memory Room +
 * a test DataStore (Robolectric, no device, no production change). Uses an unconfined Main
 * dispatcher so the `stateIn` pipelines run, and awaits the Room/DataStore-backed flows.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SharedViewModelTest {

    @get:Rule
    val mainRule = MainDispatcherRule(UnconfinedTestDispatcher())

    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private lateinit var db: AppDatabase
    private lateinit var repo: DatabaseRepository
    private lateinit var vm: SharedViewModel
    private lateinit var scope: CoroutineScope

    private fun user(name: String) = User(
        name = name, birthDate = 0L, gender = GenderType.MALE, heightCm = 175f,
        activityLevel = ActivityLevel.MODERATE, useAssistedWeighing = false,
    )

    @Before
    fun setUp() {
        db = RoomTestSupport.inMemory(app)
        repo = RoomTestSupport.repositoryFor(db)
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val settings = RoomTestSupport.settingsFacadeFor(
            scope, File(app.cacheDir, "shared-${System.nanoTime()}.preferences_pb")
        )
        val facades = RoomTestSupport.facadesFor(app, repo, settings)
        val sync = SyncUseCases(app, MeasurementTypeCrudUseCases(repo, ApplicationProvider.getApplicationContext()))
        vm = SharedViewModel(
            facades.userFacade, facades.measurementFacade, facades.dataManagementFacade, settings, sync,
            FakeBluetoothFacade(), app,
        )
        // Start-up selects a default user; doing so late would replace the user a test selects.
        runBlocking { withTimeout(5_000) { vm.allMeasurements.first { it is SharedViewModel.UiState.Success } } }
    }

    @After
    fun tearDown() {
        // Leaked coroutines would touch Dispatchers.Main while the next test's rule swaps it.
        vm.viewModelScope.cancel()
        scope.cancel()
        db.close()
    }

    @Test
    fun allUsers_reflectsSeededUsers() {
        runBlocking {
            repo.insertUser(user("Alice"))
            repo.insertUser(user("Bob"))

            val users = withTimeout(5_000) { vm.allUsers.first { it.size == 2 } }
            assertThat(users.map { it.name }).containsExactly("Alice", "Bob")
        }
    }

    @Test
    fun selectUser_updatesSelectedUser() {
        runBlocking {
            repo.insertUser(user("Alice"))
            val idBob = repo.insertUser(user("Bob")).toInt()

            vm.selectUser(idBob)

            val selected = withTimeout(5_000) { vm.selectedUser.first { it?.id == idBob } }
            assertThat(selected?.name).isEqualTo("Bob")
            assertThat(withTimeout(5_000) { vm.selectedUserId.first { it == idBob } }).isEqualTo(idBob)
        }
    }

    @Test
    fun screenFlow_emitsSuccessWithAggregatedData_forSelectedUser() {
        runBlocking {
            repo.insertAllMeasurementTypes(MeasurementType.seedRows())
            val uid = repo.insertUser(user("Alice")).toInt()
            val weightTypeId = repo.getAllMeasurementTypes().first()
                .first { it.key == MeasurementType.WEIGHT }.id
            val measurementId = repo.insertMeasurement(
                Measurement(userId = uid, timestamp = System.currentTimeMillis())
            ).toInt()
            repo.insertMeasurementValue(
                MeasurementValue(measurementId = measurementId, typeId = weightTypeId, floatValue = 72.5f)
            )

            vm.selectUser(uid)

            // screenFlow emits a transient Success(emptyList()) while selectedUserId is still null
            // (before selectUser propagates); wait for the first Success that actually carries data.
            // The time range defaults to ALL_DAYS, so the inserted measurement is always in range.
            val state = withTimeout(5_000) {
                vm.screenFlow("overview")
                    .first { it is SharedViewModel.UiState.Success && it.data.isNotEmpty() }
            }
            val data = (state as SharedViewModel.UiState.Success).data
            assertThat(data).isNotEmpty()
        }
    }

    /**
     * Seeds one user with weight measurements [daysAgo] days apart and a goal carrying a start
     * point at the older of the two. Returns the user id.
     */
    private suspend fun seedUserWithStartPoint(
        startValue: Float = 85.4f,
        currentValue: Float = 82.0f,
        elapsedDays: Long = 30,
        goalValue: Float = 78f,
    ): Int {
        repo.insertAllMeasurementTypes(MeasurementType.seedRows())
        val uid = repo.insertUser(user("Alice")).toInt()
        val weightTypeId = repo.getAllMeasurementTypes().first()
            .first { it.key == MeasurementType.WEIGHT }.id

        val dayMillis = 24L * 60 * 60 * 1000
        val startMillis = System.currentTimeMillis() - elapsedDays * dayMillis
        listOf(startMillis to startValue, System.currentTimeMillis() to currentValue)
            .forEach { (ts, value) ->
                val id = repo.insertMeasurement(Measurement(userId = uid, timestamp = ts)).toInt()
                repo.insertMeasurementValue(
                    MeasurementValue(measurementId = id, typeId = weightTypeId, floatValue = value)
                )
            }

        repo.insertUserGoal(
            UserGoals(
                userId = uid,
                measurementTypeId = weightTypeId,
                goalValue = goalValue,
                startDate = startMillis,
            )
        )
        return uid
    }

    @Test
    fun goalProgressFlow_isEmpty_whileTheUserKeepsNoGoals() {
        runBlocking {
            repo.insertAllMeasurementTypes(MeasurementType.seedRows())
            val uid = repo.insertUser(user("Alice")).toInt()
            vm.selectUser(uid)

            val state = withTimeout(5_000) {
                vm.goalProgressFlow.first { it is SharedViewModel.UiState.Success }
            }
            assertThat((state as SharedViewModel.UiState.Success).data).isEmpty()
        }
    }

    @Test
    fun goalProgressFlow_reportsProgressForTheStartedGoal() {
        runBlocking {
            val uid = seedUserWithStartPoint()
            vm.selectUser(uid)

            val progress = withTimeout(5_000) { awaitProgress() }.single()

            assertThat(progress.startDate).isEqualTo(progress.today.minusDays(30))
            assertThat(progress.delta).isWithin(0.01f).of(-3.4f)
            assertThat(progress.currentValue).isWithin(0.01f).of(82.0f)
            assertThat(progress.goalFraction!!).isWithin(0.01f).of(3.4f / 7.4f)
        }
    }

    /**
     * The regression that matters: each window is [start, now] by definition, so narrowing a
     * screen's time filter must not shrink it.
     */
    @Test
    fun goalProgressFlow_isUnaffectedByTheActiveTimeRangeFilter() {
        runBlocking {
            val uid = seedUserWithStartPoint()
            vm.selectUser(uid)

            val before = withTimeout(5_000) { awaitProgress() }.single()

            vm.saveSetting("overview_screen_time_range", TimeRangeFilter.LAST_7_DAYS.name)

            val after = withTimeout(5_000) { awaitProgress() }.single()

            assertThat(after.startDate).isEqualTo(before.startDate)
            assertThat(after.delta).isWithin(0.01f).of(before.delta)
        }
    }

    private suspend fun awaitProgress(): List<GoalProgress> =
        vm.goalProgressFlow
            .first { it is SharedViewModel.UiState.Success && it.data.isNotEmpty() }
            .let { (it as SharedViewModel.UiState.Success).data }

    @Test
    fun screenFlow_overview_keepsCommentAndPhotoValues() {
        runBlocking {
            repo.insertAllMeasurementTypes(MeasurementType.seedRows())
            val uid = repo.insertUser(user("Alice")).toInt()
            val types = repo.getAllMeasurementTypes().first()
            val weight = types.first { it.key == MeasurementType.WEIGHT }.id
            val comment = types.first { it.key == MeasurementType.COMMENT }.id
            val photo = types.first { it.key == MeasurementType.PHOTO }.id
            val mId = repo.insertMeasurement(Measurement(userId = uid, timestamp = System.currentTimeMillis())).toInt()
            repo.insertMeasurementValue(MeasurementValue(measurementId = mId, typeId = weight, floatValue = 72.5f))
            repo.insertMeasurementValue(MeasurementValue(measurementId = mId, typeId = comment, textValue = "hello"))
            repo.insertMeasurementValue(
                MeasurementValue(measurementId = mId, typeId = photo, textValue = "0b7e1c2a-7d3f-4e61-9a55-1f2e3d4c5b6a.jpg")
            )

            vm.selectUser(uid)
            val state = withTimeout(5_000) {
                vm.screenFlow("overview").first { it is SharedViewModel.UiState.Success && it.data.isNotEmpty() }
            }
            val shown = (state as SharedViewModel.UiState.Success).data.single().enriched.valuesWithTrend
                .map { it.currentValue.type.id }
            assertThat(shown).containsAtLeast(weight, comment, photo)
        }
    }

    @Test
    fun saveUserGoal_replacesTheGoalOfTheSameType() = runBlocking {
        repo.insertAllMeasurementTypes(MeasurementType.seedRows())
        val userId = repo.insertUser(user("Alice")).toInt()
        val type = repo.getAllMeasurementTypes().first().first { it.key == MeasurementType.WEIGHT }.id
        val goal = UserGoals(userId = userId, measurementTypeId = type, goalValue = 75f, startDate = 0L)

        vm.saveUserGoal(goal)
        withTimeout(5_000) { repo.getAllGoalsForUser(userId).first { goals -> goals.any { it.goalValue == 75f } } }
        vm.saveUserGoal(goal.copy(goalValue = 72f))

        val goals = withTimeout(5_000) { repo.getAllGoalsForUser(userId).first { goals -> goals.any { it.goalValue == 72f } } }
        assertThat(goals.filter { it.measurementTypeId == type }).hasSize(1)
    }

    @Test
    fun measurementIdsOf_groupedRows_findsExactlyTheShownMeasurements() {
        fun at(date: String) = LocalDate.parse(date).atTime(8, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val measurements = listOf("2026-10-20", "2026-11-05", "2026-11-28", "2026-12-07").mapIndexed { index, date ->
            EnrichedMeasurement(MeasurementWithValues(Measurement(id = index + 1, userId = 1, timestamp = at(date)), emptyList()), emptyList())
        }
        val aggregation = MeasurementAggregationUseCase()
        val all = aggregation.aggregate(measurements, AggregationLevel.NONE)

        // A single measurement per month still makes a row without an id.
        val open = PageFilter(level = AggregationLevel.MONTH)
        val months = aggregation.aggregate(measurements, AggregationLevel.MONTH)
        assertThat(open.measurementIdsOf(months, all)).containsExactly(1, 2, 3, 4)
        assertThat(open.measurementIdsOf(months.take(1), all)).containsExactly(4)

        // The range begins within November, so the row of that month leaves the 5th out.
        val sinceMidNovember = open.copy(startMillis = at("2026-11-26"))
        assertThat(sinceMidNovember.measurementIdsOf(months.take(2), all)).containsExactly(3, 4)
    }
}
