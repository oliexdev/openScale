/*
 * openScale
 * Copyright (C) 2026 olie.xdev <olie.xdeveloper@googlemail.com>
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
package com.health.openscale.ui.screen.measurement

import android.app.Application
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.health.openscale.core.data.ActivityLevel
import com.health.openscale.core.data.GenderType
import com.health.openscale.core.data.Measurement
import com.health.openscale.core.data.MeasurementSource
import com.health.openscale.core.data.MeasurementType
import com.health.openscale.core.data.MeasurementValue
import com.health.openscale.core.data.UnitType
import com.health.openscale.core.data.User
import com.health.openscale.core.database.AppDatabase
import com.health.openscale.core.database.DatabaseRepository
import com.health.openscale.core.facade.MeasurementFacade
import com.health.openscale.testutil.MainDispatcherRule
import com.health.openscale.testutil.RoomTestSupport
import com.health.openscale.ui.screen.measurement.MeasurementFormViewModel.Form
import com.health.openscale.ui.screen.measurement.MeasurementFormViewModel.Submission
import java.io.File
import java.util.Locale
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

/** Tests what the measurement form shows, refuses and hands over for saving, against in-memory Room. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MeasurementFormViewModelTest {

    @get:Rule
    val mainRule = MainDispatcherRule(UnconfinedTestDispatcher())

    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val systemLocale = Locale.getDefault()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var db: AppDatabase
    private lateinit var repo: DatabaseRepository
    private lateinit var facade: MeasurementFacade
    private lateinit var types: Map<MeasurementType.Key<*>?, MeasurementType>
    private var viewModel: MeasurementFormViewModel? = null
    private var alice = 0
    private var bob = 0

    @Before
    fun setUp() = runBlocking<Unit> {
        Locale.setDefault(Locale.US)
        db = RoomTestSupport.inMemory(app)
        repo = RoomTestSupport.repositoryFor(db)
        val settings = RoomTestSupport.settingsFacadeFor(scope, File(app.cacheDir, "form-${System.nanoTime()}.preferences_pb"))
        facade = RoomTestSupport.facadesFor(app, repo, settings).measurementFacade
        repo.insertAllMeasurementTypes(MeasurementType.seedRows().map { it.copy(isEnabled = true) })
        types = repo.getAllMeasurementTypes().first().associateBy { it.key }
        alice = repo.insertUser(user("Alice")).toInt()
        bob = repo.insertUser(user("Bob")).toInt()
    }

    @After
    fun tearDown() {
        viewModel?.viewModelScope?.cancel()
        scope.cancel()
        db.close()
        Locale.setDefault(systemLocale)
    }

    private fun user(name: String) = User(
        name = name, birthDate = 0L, gender = GenderType.MALE, heightCm = 200f,
        activityLevel = ActivityLevel.MODERATE, useAssistedWeighing = false,
    )

    private val weight get() = types.getValue(MeasurementType.WEIGHT)
    private val waist get() = types.getValue(MeasurementType.WAIST)
    private val comment get() = types.getValue(MeasurementType.COMMENT)
    private val bmi get() = types.getValue(MeasurementType.BMI)

    private suspend fun store(userId: Int, timestamp: Long, weightKg: Float, waistCm: Float, note: String? = null): Int =
        facade.saveMeasurement(
            Measurement(userId = userId, timestamp = timestamp, source = MeasurementSource.Csv),
            listOfNotNull(
                MeasurementValue(measurementId = 0, typeId = weight.id, floatValue = weightKg),
                MeasurementValue(measurementId = 0, typeId = waist.id, floatValue = waistCm),
                note?.let { MeasurementValue(measurementId = 0, typeId = comment.id, textValue = it) },
            ),
        ).getOrThrow()

    private suspend fun open(measurementId: Int = -1, userId: Int = alice): MeasurementFormViewModel {
        val opened = MeasurementFormViewModel(SavedStateHandle(mapOf("measurementId" to measurementId, "userId" to userId)), facade)
        viewModel = opened
        opened.awaitForm { true }
        withTimeout(5_000) { opened.types.first { it.isNotEmpty() } }
        return opened
    }

    private suspend fun MeasurementFormViewModel.awaitForm(condition: (Form) -> Boolean): Form =
        withTimeout(5_000) { form.first { it != null && condition(it) }!! }

    private suspend fun MeasurementFormViewModel.submitReady() = submit() as Submission.Ready

    @Test
    fun newMeasurement_startsWithTheLastValues_andMarksUntouchedOnesAsInherited() = runBlocking<Unit> {
        store(alice, 1_000L, 80f, 90f, note = "written for that day")
        val form = open()

        assertThat(form.awaitForm { true }.texts).containsExactly(weight.id, "80.0", waist.id, "90.0")
        assertThat(form.hasUnsavedChanges(form.awaitForm { true })).isFalse()

        val ready = form.submitReady()
        assertThat(ready.measurement.id).isEqualTo(0)
        assertThat(ready.measurement.source).isEqualTo(MeasurementSource.Manual)
        assertThat(ready.values.associate { it.typeId to it.inherited }).containsExactly(weight.id, false, waist.id, true)
    }

    @Test
    fun changingTheUser_keepsInput_andTakesOverTheRestFromTheOtherUser() = runBlocking<Unit> {
        store(alice, 1_000L, 80f, 90f)
        store(bob, 1_000L, 70f, 75f)
        val form = open()
        form.setText(weight, "71.5")

        form.setUser(bob)

        val moved = form.awaitForm { it.texts[waist.id] == "75.0" }
        assertThat(moved.texts).containsExactly(weight.id, "71.5", waist.id, "75.0")
        assertThat(form.submitReady().measurement.userId).isEqualTo(bob)
    }

    @Test
    fun editing_handsOverOnlyWhatChanged() = runBlocking<Unit> {
        val id = store(alice, 1_000L, 80f, 90f, note = "old")
        val form = open(id)
        form.setText(weight, "81")
        form.setText(comment, "")

        val ready = form.submitReady()

        assertThat(ready.measurement).isEqualTo(Measurement(id, alice, 1_000L, MeasurementSource.Csv))
        assertThat(ready.values.map { it.typeId to it.floatValue }).containsExactly(weight.id to 81f)
        assertThat(ready.clearedTypeIds).containsExactly(comment.id)
    }

    @Test
    fun implausibleNumbers_areRefused_unlessTheyWereStored() = runBlocking<Unit> {
        val imported = store(alice, 1_000L, 700f, 90f)
        val form = open(imported)
        assertThat(form.submit()).isInstanceOf(Submission.Ready::class.java)

        form.setText(weight, "701")

        val invalid = form.submit() as Submission.Invalid
        assertThat(invalid.type.id).isEqualTo(weight.id)
        assertThat(invalid.problem.plausibleRange).isNotEmpty()

        form.setText(weight, "7.0.1")
        assertThat((form.submit() as Submission.Invalid).problem.plausibleRange).isNull()
    }

    @Test
    fun aTimeThatIsTaken_isRefused_butNotTheMeasurementsOwn() = runBlocking<Unit> {
        store(alice, 1_000L, 80f, 90f)
        val second = store(alice, 2_000L, 81f, 90f)
        val form = open(second)
        assertThat(form.submit()).isInstanceOf(Submission.Ready::class.java)

        form.setTimestamp(1_000L)

        assertThat(form.submit()).isEqualTo(Submission.TimeTaken)
    }

    @Test
    fun calculatedValues_followTheInput_withoutStoringAnything() = runBlocking<Unit> {
        val id = store(alice, 1_000L, 80f, 90f)
        val form = open(id)
        assertThat(withTimeout(5_000) { form.calculated.first { it[bmi.id] == 20f } }).isNotEmpty()

        form.setText(weight, "100")

        assertThat(withTimeout(5_000) { form.calculated.first { it[bmi.id] == 25f } }).isNotEmpty()
        assertThat(repo.getValuesForMeasurement(id).first().first { it.typeId == bmi.id }.floatValue).isEqualTo(20f)
    }

    @Test
    fun steps_matchTheUnit() = runBlocking<Unit> {
        val form = open()
        fun stepped(type: MeasurementType, from: String, up: Boolean): String? {
            form.setText(type, from)
            form.step(type, up)
            return form.form.value?.texts?.get(type.id)
        }

        assertThat(stepped(weight, "78.4", up = true)).isEqualTo("78.5")
        assertThat(stepped(waist, "90", up = false)).isEqualTo("89.5")
        assertThat(stepped(waist, "0.2", up = false)).isEqualTo("0.0")
        assertThat(stepped(types.getValue(MeasurementType.HEART_RATE), "60", up = true)).isEqualTo("61")
        // 11 st 13 lb + 1 lb = 12 st
        assertThat(stepped(weight.copy(unit = UnitType.ST), "11.929", up = true)).isEqualTo("12.0")
    }

    @Test
    fun numbers_areReadAndWrittenInTheLanguageOfTheUser() = runBlocking<Unit> {
        store(alice, 1_000L, 80.25f, 90f)
        Locale.setDefault(Locale.GERMANY)
        val form = open()
        assertThat(form.awaitForm { true }.texts[weight.id]).isEqualTo("80,25")

        listOf("81,5", "81.5", "٨١٫٥").forEach { typed ->
            form.setText(weight, typed)
            assertThat(form.submitReady().values.first { it.typeId == weight.id }.floatValue).isEqualTo(81.5f)
        }
    }
}
