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
package com.health.openscale.core.usecase

import android.app.Application
import android.content.pm.PackageInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.health.openscale.core.data.ActivityLevel
import com.health.openscale.core.data.AmputationPart
import com.health.openscale.core.data.BmrFormulaOption
import com.health.openscale.core.data.BodyFatFormulaOption
import com.health.openscale.core.data.GenderType
import com.health.openscale.core.data.InputFieldType
import com.health.openscale.core.data.Limb
import com.health.openscale.core.data.Measurement
import com.health.openscale.core.data.MeasurementType
import com.health.openscale.core.data.MeasurementValue
import com.health.openscale.core.data.User
import com.health.openscale.core.database.AppDatabase
import com.health.openscale.core.database.DatabaseRepository
import com.health.openscale.core.facade.SettingsFacadeImpl
import com.health.openscale.core.facade.SettingsPreferenceKeys
import com.health.openscale.testutil.RoomTestSupport
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Tests inserting, updating (only edited values are touched) and restoring measurements
 * against in-memory Room (Robolectric).
 * Assertions target specific measurement types since recalculation adds derived values.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MeasurementCrudUseCasesTest {

    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private lateinit var db: AppDatabase
    private lateinit var repo: DatabaseRepository
    private lateinit var crud: MeasurementCrudUseCases
    private var userId = 0
    private var weightId = 0
    private var waistId = 0
    private var neckId = 0
    private lateinit var settings: SettingsFacadeImpl

    @Before
    fun setUp() = runBlocking {
        db = RoomTestSupport.inMemory(app)
        repo = RoomTestSupport.repositoryFor(db)
        repo.insertAllMeasurementTypes(MeasurementType.seedRows())
        settings = RoomTestSupport.settingsFacadeFor(
            CoroutineScope(SupervisorJob() + Dispatchers.IO),
            File(app.cacheDir, "crud-${System.nanoTime()}.preferences_pb"),
        )
        crud = RoomTestSupport.measurementCrudFor(app, repo, settings)

        val types = repo.getAllMeasurementTypes().first()
        weightId = types.first { it.key == MeasurementType.WEIGHT }.id
        waistId = types.first { it.key == MeasurementType.WAIST }.id
        neckId = types.first { it.key == MeasurementType.NECK }.id

        userId = repo.insertUser(
            User(
                name = "u", birthDate = 0L, gender = GenderType.MALE, heightCm = 175f,
                activityLevel = ActivityLevel.MODERATE, useAssistedWeighing = false,
            )
        ).toInt()
    }

    @After
    fun tearDown() = db.close()

    @Test
    fun saveMeasurement_insert_persistsValues() = runBlocking {
        val id = crud.saveMeasurement(
            Measurement(userId = userId, timestamp = 1_000L),
            listOf(MeasurementValue(measurementId = 0, typeId = weightId, floatValue = 70f)),
        ).getOrThrow()

        assertThat(id).isGreaterThan(0)
        val values = repo.getValuesForMeasurement(id).first()
        assertThat(values.any { it.typeId == weightId && it.floatValue == 70f }).isTrue()
    }

    private suspend fun typeId(key: MeasurementType.Key<*>) =
        repo.getAllMeasurementTypes().first().first { it.key == key }.id

    private suspend fun valuesOf(id: Int, typeId: Int) =
        repo.getValuesForMeasurement(id).first().filter { it.typeId == typeId }

    /** Saves [weightKg] and [others], then corrects the weight to [correctedKg] like the edit dialog does. */
    private suspend fun saveThenCorrectWeight(weightKg: Float, correctedKg: Float, vararg others: MeasurementValue): Int {
        val id = crud.saveMeasurement(
            Measurement(userId = userId, timestamp = 1_700_000_000_000L),
            listOf(MeasurementValue(measurementId = 0, typeId = weightId, floatValue = weightKg), *others),
        ).getOrThrow()
        val weightRow = repo.getValuesForMeasurement(id).first().single { it.typeId == weightId }
        crud.updateMeasurement(
            Measurement(id = id, userId = userId, timestamp = 1_700_000_000_000L),
            listOf(weightRow.copy(floatValue = correctedKg)),
        ).getOrThrow()
        return id
    }

    @Test
    fun saveMeasurement_insert_replacesASuppliedBmr_withOneCalculatedRow() = runBlocking {
        val bmrId = typeId(MeasurementType.BMR)

        val id = crud.saveMeasurement(
            Measurement(userId = userId, timestamp = 1_700_000_000_000L),
            listOf(
                MeasurementValue(measurementId = 0, typeId = weightId, floatValue = 70f),
                MeasurementValue(measurementId = 0, typeId = bmrId, floatValue = 2000f),
            ),
        ).getOrThrow()

        // Mifflin-St Jeor, male, 70 kg, 175 cm, 53 y: 700 + 1093.75 - 265 + 5
        assertThat(valuesOf(id, bmrId).single().floatValue!!).isWithin(0.05f).of(1533.75f)
    }

    /** Saves 70 kg for the test user (175 cm, 53 y) as [gender] and returns the non-Asian Gallagher body fat. */
    private suspend fun gallagherBodyFat(gender: GenderType): Float {
        settings.setSelectedBodyFatFormula(BodyFatFormulaOption.GALLAGHER_2000_NON_ASIAN)
        repo.updateUser(repo.getUserById(userId).first()!!.copy(gender = gender))
        val id = crud.saveMeasurement(
            Measurement(userId = userId, timestamp = 1_700_000_000_000L),
            listOf(MeasurementValue(measurementId = 0, typeId = weightId, floatValue = 70f)),
        ).getOrThrow()
        return valuesOf(id, typeId(MeasurementType.BODY_FAT)).single().floatValue!!
    }

    @Test
    fun saveMeasurement_gallagherNonAsian_appliesTheMaleTerms() = runBlocking {
        // 64.5 - 848 / 22.86 + 0.079 * 53 - 16.4 + 0.05 * 53 + 39 / 22.86
        assertThat(gallagherBodyFat(GenderType.MALE)).isWithin(0.05f).of(19.54f)
    }

    @Test
    fun saveMeasurement_gallagherNonAsian_leavesThemOutForWomen() = runBlocking {
        // 64.5 - 848 / 22.86 + 0.079 * 53
        assertThat(gallagherBodyFat(GenderType.FEMALE)).isWithin(0.05f).of(31.58f)
    }

    /** Saves 32.5 kg for a 10-year-old (140 cm) as [gender] and returns the Deurenberg (1991) body fat. */
    private suspend fun deurenbergChildBodyFat(gender: GenderType): Float {
        settings.setSelectedBodyFatFormula(BodyFatFormulaOption.DEURENBERG_1991)
        // Born 2013-11-09, weighed 2023-11-14
        repo.updateUser(
            repo.getUserById(userId).first()!!.copy(gender = gender, birthDate = 1_384_000_000_000L, heightCm = 140f)
        )
        val id = crud.saveMeasurement(
            Measurement(userId = userId, timestamp = 1_700_000_000_000L),
            listOf(MeasurementValue(measurementId = 0, typeId = weightId, floatValue = 32.5f)),
        ).getOrThrow()
        return valuesOf(id, typeId(MeasurementType.BODY_FAT)).single().floatValue!!
    }

    @Test
    fun saveMeasurement_deurenberg1991_usesTheChildrensEquationForBoys() = runBlocking {
        // 1.51 * 16.58 - 0.70 * 10 - 3.6 + 1.4
        assertThat(deurenbergChildBodyFat(GenderType.MALE)).isWithin(0.05f).of(15.84f)
    }

    @Test
    fun saveMeasurement_deurenberg1991_usesTheChildrensEquationForGirls() = runBlocking {
        // 1.51 * 16.58 - 0.70 * 10 + 1.4
        assertThat(deurenbergChildBodyFat(GenderType.FEMALE)).isWithin(0.05f).of(19.44f)
    }

    @Test
    fun selectedBodyFatFormula_removedDeurenberg1992_isReadAsDeurenberg1991() = runBlocking {
        settings.saveSetting(SettingsPreferenceKeys.BODY_FAT_FORMULA_OPTION.name, "DEURENBERG_1992")

        assertThat(settings.selectedBodyFatFormula.first()).isEqualTo(BodyFatFormulaOption.DEURENBERG_1991)
    }

    @Test
    fun updateMeasurement_formulaValueReplacesItsRowInsteadOfAddingOne() = runBlocking {
        settings.setSelectedBodyFatFormula(BodyFatFormulaOption.DEURENBERG_1991)
        val fat = repo.getAllMeasurementTypes().first().first { it.key == MeasurementType.BODY_FAT }
        // With a formula on, the type is derived and the edit dialog no longer sends it.
        repo.updateMeasurementType(fat.copy(isDerived = true))

        val id = saveThenCorrectWeight(80f, 90f)

        assertThat(valuesOf(id, fat.id)).hasSize(1)
    }

    @Test
    fun updateMeasurement_bmrFollowsTheCorrectedWeight() = runBlocking {
        val bmrId = typeId(MeasurementType.BMR)

        val id = saveThenCorrectWeight(80f, 90f)

        assertThat(valuesOf(id, bmrId).single().floatValue!!).isWithin(0.05f).of(1733.75f)
    }

    @Test
    fun saveMeasurement_bmrUsesLeanBodyMass_withKatchMcArdle() = runBlocking {
        settings.setSelectedBmrFormula(BmrFormulaOption.KATCH_MCARDLE)
        val bmrId = typeId(MeasurementType.BMR)

        val id = crud.saveMeasurement(
            Measurement(userId = userId, timestamp = 1_700_000_000_000L),
            listOf(
                MeasurementValue(measurementId = 0, typeId = weightId, floatValue = 80f),
                MeasurementValue(measurementId = 0, typeId = typeId(MeasurementType.LBM), floatValue = 60f),
            ),
        ).getOrThrow()

        assertThat(valuesOf(id, bmrId).single().floatValue!!).isWithin(0.05f).of(370f + 21.6f * 60f)
    }

    @Test
    fun updateMeasurement_bmrUsesLeanBodyMass_evenIfDisabled() = runBlocking {
        settings.setSelectedBmrFormula(BmrFormulaOption.KATCH_MCARDLE)
        val bmrId = typeId(MeasurementType.BMR)
        val lbm = repo.getAllMeasurementTypes().first().first { it.key == MeasurementType.LBM }
        repo.updateMeasurementType(lbm.copy(isEnabled = false))

        val id = saveThenCorrectWeight(80f, 90f, MeasurementValue(measurementId = 0, typeId = lbm.id, floatValue = 60f))

        assertThat(valuesOf(id, bmrId).single().floatValue!!).isWithin(0.05f).of(370f + 21.6f * 60f)
    }

    @Test
    fun previewFormulas_tellsWhatEachFormulaGivesOrMisses() = runBlocking<Unit> {
        val facade = RoomTestSupport.facadesFor(app, repo, settings).measurementFacade
        val id = crud.saveMeasurement(
            Measurement(userId = userId, timestamp = 1_700_000_000_000L),
            listOf(
                MeasurementValue(measurementId = 0, typeId = weightId, floatValue = 70f),
                MeasurementValue(measurementId = 0, typeId = waistId, floatValue = 90f),
                MeasurementValue(measurementId = 0, typeId = typeId(MeasurementType.BODY_FAT), floatValue = 33f),
            ),
        ).getOrThrow()
        val fat = repo.getAllMeasurementTypes().first().first { it.key == MeasurementType.BODY_FAT }

        val previews = facade.previewFormulas(fat, repo.getMeasurementWithValuesById(id).first()!!).associateBy { it.option }

        assertThat(previews.keys).containsExactlyElementsIn(BodyFatFormulaOption.entries)
        assertThat(previews.getValue(BodyFatFormulaOption.OFF).value).isEqualTo(33f)
        // 1.281 * 22.86 - 10.13
        assertThat(previews.getValue(BodyFatFormulaOption.EDDY_1976).value!!).isWithin(0.05f).of(19.15f)
        val navy = previews.getValue(BodyFatFormulaOption.US_NAVY)
        assertThat(navy.value).isNull()
        assertThat(navy.missing).containsExactly(MeasurementType.NECK)
        assertThat(valuesOf(id, fat.id).single().floatValue).isEqualTo(33f)
    }

    @Test
    fun updateMeasurement_appliesValueDiff() = runBlocking {
        // initial: WEIGHT + WAIST
        val id = crud.saveMeasurement(
            Measurement(userId = userId, timestamp = 2_000L),
            listOf(
                MeasurementValue(measurementId = 0, typeId = weightId, floatValue = 70f),
                MeasurementValue(measurementId = 0, typeId = waistId, floatValue = 90f),
            ),
        ).getOrThrow()
        val weightValueId = repo.getValuesForMeasurement(id).first().first { it.typeId == weightId }.id

        // update: change WEIGHT, clear WAIST, add NECK
        crud.updateMeasurement(
            Measurement(id = id, userId = userId, timestamp = 2_000L),
            listOf(
                MeasurementValue(id = weightValueId, measurementId = id, typeId = weightId, floatValue = 72f),
                MeasurementValue(measurementId = 0, typeId = neckId, floatValue = 38f),
            ),
            clearedTypeIds = setOf(waistId),
        ).getOrThrow()

        val after = repo.getValuesForMeasurement(id).first()
        assertThat(after.none { it.typeId == waistId }).isTrue()                       // deleted
        assertThat(after.first { it.typeId == weightId }.floatValue).isWithin(1e-3f).of(72f) // updated
        assertThat(after.any { it.typeId == neckId && it.floatValue == 38f }).isTrue()  // inserted
    }

    @Test
    fun updateMeasurement_keepsTheValueOfADisabledType() = runBlocking {
        val impedanceId = typeId(MeasurementType.IMPEDANCE) // disabled by default, so not in the edit dialog
        val impedance = MeasurementValue(measurementId = 0, typeId = impedanceId, floatValue = 512f)

        val id = saveThenCorrectWeight(80f, 90f, impedance)

        assertThat(valuesOf(id, impedanceId).singleOrNull()?.floatValue).isEqualTo(512f)
    }

    @Test
    fun updateMeasurement_withoutChangedNumbers_leavesOtherValuesUntouched() = runBlocking {
        val commentId = typeId(MeasurementType.COMMENT)
        val dateType = repo.insertMeasurementType(
            MeasurementType(identity = "user.checkup", name = "Checkup", inputType = InputFieldType.DATE)
        ).toInt()
        val user = insertAmputee()
        val id = crud.saveMeasurement(
            Measurement(userId = user, timestamp = 1_700_000_000_000L),
            listOf(
                MeasurementValue(measurementId = 0, typeId = weightId, floatValue = 80f),
                MeasurementValue(measurementId = 0, typeId = dateType, dateValue = 123L),
            ),
        ).getOrThrow()
        val before = repo.getValuesForMeasurement(id).first()

        crud.updateMeasurement(
            Measurement(id = id, userId = user, timestamp = 1_700_000_000_000L),
            listOf(MeasurementValue(measurementId = 0, typeId = commentId, textValue = "note")),
        ).getOrThrow()

        val after = repo.getValuesForMeasurement(id).first()
        assertThat(after.filter { it.typeId != commentId }).containsExactlyElementsIn(before)
        assertThat(after.single { it.typeId == commentId }.textValue).isEqualTo("note")
    }

    @Test
    fun saveMeasurement_formulaWithoutResult_keepsTheMeasuredValue() = runBlocking {
        settings.setSelectedBodyFatFormula(BodyFatFormulaOption.US_NAVY) // needs waist and neck
        val fatId = typeId(MeasurementType.BODY_FAT)

        val id = crud.saveMeasurement(
            Measurement(userId = userId, timestamp = 1_700_000_000_000L),
            listOf(
                MeasurementValue(measurementId = 0, typeId = weightId, floatValue = 80f),
                MeasurementValue(measurementId = 0, typeId = fatId, floatValue = 22f),
            ),
        ).getOrThrow()

        assertThat(valuesOf(id, fatId).single().floatValue).isEqualTo(22f)
    }

    /** A user whose missing leg makes the scale show 81.4 % of the full weight. */
    private suspend fun insertAmputee(): Int = repo.insertUser(
        User(
            name = "a", birthDate = 0L, gender = GenderType.MALE, heightCm = 175f,
            activityLevel = ActivityLevel.MODERATE, useAssistedWeighing = false,
            amputations = mapOf(Limb.LEFT_LEG to AmputationPart.FULL_LEG),
        )
    ).toInt()

    @Test
    fun updateMeasurement_userChange_convertsTheAmputationCorrection() = runBlocking {
        val amputee = insertAmputee()
        val otherAmputee = insertAmputee()
        val timestamp = 1_700_000_000_000L
        val bmiId = typeId(MeasurementType.BMI)
        val id = crud.saveMeasurement(
            Measurement(userId = userId, timestamp = timestamp),
            listOf(MeasurementValue(measurementId = 0, typeId = weightId, floatValue = 81.4f)),
        ).getOrThrow()

        crud.updateMeasurement(Measurement(id = id, userId = amputee, timestamp = timestamp)).getOrThrow()
        assertThat(valuesOf(id, weightId).single().floatValue!!).isWithin(0.01f).of(100f)
        assertThat(valuesOf(id, bmiId).single().floatValue!!).isWithin(0.01f).of(32.65f)

        crud.updateMeasurement(Measurement(id = id, userId = otherAmputee, timestamp = timestamp)).getOrThrow()
        assertThat(valuesOf(id, weightId).single().floatValue!!).isWithin(0.01f).of(100f)

        crud.updateMeasurement(Measurement(id = id, userId = userId, timestamp = timestamp)).getOrThrow()
        assertThat(valuesOf(id, weightId).single().floatValue!!).isWithin(0.01f).of(81.4f)
    }

    @Test
    fun updateMeasurement_userChange_doesNotBringBackAClearedWeight() = runBlocking {
        val timestamp = 1_700_000_000_000L
        val id = crud.saveMeasurement(
            Measurement(userId = userId, timestamp = timestamp),
            listOf(MeasurementValue(measurementId = 0, typeId = weightId, floatValue = 81.4f)),
        ).getOrThrow()

        crud.updateMeasurement(
            Measurement(id = id, userId = insertAmputee(), timestamp = timestamp),
            clearedTypeIds = setOf(weightId),
        ).getOrThrow()

        assertThat(valuesOf(id, weightId)).isEmpty()
    }

    @Test
    fun moveToUser_carriesOverFromTheNewUsersHistory() = runBlocking<Unit> {
        val other = repo.insertUser(repo.getUserById(userId).first()!!.copy(id = 0, name = "o")).toInt()
        suspend fun save(user: Int, timestamp: Long, vararg values: MeasurementValue) =
            crud.saveMeasurement(Measurement(userId = user, timestamp = timestamp), values.toList()).getOrThrow()
        save(other, 1_000L, MeasurementValue(measurementId = 0, typeId = waistId, floatValue = 90f))
        val id = save(
            userId, 2_000L,
            MeasurementValue(measurementId = 0, typeId = weightId, floatValue = 81.4f),
            MeasurementValue(measurementId = 0, typeId = waistId, floatValue = 70f, inherited = true),
            MeasurementValue(measurementId = 0, typeId = neckId, floatValue = 35f, inherited = true),
        )

        crud.moveToUser(repo.getMeasurementWithValuesById(id).first()!!, other).getOrThrow()

        assertThat(repo.getMeasurementsWithValuesForUser(other).first().map { it.measurement.id }).contains(id)
        assertThat(valuesOf(id, weightId).single().floatValue).isEqualTo(81.4f)
        assertThat(valuesOf(id, waistId).single().run { floatValue to inherited }).isEqualTo(90f to true)
        assertThat(valuesOf(id, neckId)).isEmpty()
    }

    @Test
    fun restoreMeasurement_bringsBackTheStoredValues() = runBlocking<Unit> {
        val user = insertAmputee()
        val id = crud.saveMeasurement(
            Measurement(userId = user, timestamp = 1_700_000_000_000L),
            listOf(MeasurementValue(measurementId = 0, typeId = weightId, floatValue = 81.4f)),
        ).getOrThrow()
        val snapshot = repo.getMeasurementWithValuesById(id).first()!!
        crud.deleteMeasurement(snapshot.measurement).getOrThrow()

        val restoredId = crud.restoreMeasurement(snapshot.measurement, snapshot.values.map { it.value }).getOrThrow()

        val restored = repo.getValuesForMeasurement(restoredId).first()
        assertThat(restored.map { it.typeId to it.floatValue })
            .containsExactlyElementsIn(snapshot.values.map { it.value.typeId to it.value.floatValue })
    }

    @Test
    fun saveMeasurement_insert_duplicateTimestamp_returnsSentinelWithoutOrphanValues() = runBlocking {
        val firstId = crud.saveMeasurement(
            Measurement(userId = userId, timestamp = 5_000L),
            listOf(MeasurementValue(measurementId = 0, typeId = weightId, floatValue = 70f)),
        ).getOrThrow()
        assertThat(firstId).isGreaterThan(0)
        val valuesBefore = repo.getValuesForMeasurement(firstId).first()

        // A second new measurement at the same (userId, timestamp) is a duplicate → -1 sentinel.
        val result = crud.saveMeasurement(
            Measurement(userId = userId, timestamp = 5_000L),
            listOf(MeasurementValue(measurementId = 0, typeId = weightId, floatValue = 99f)),
        )

        assertThat(result.getOrThrow()).isEqualTo(-1)
        // Original untouched, and no orphan values (e.g. measurementId = -1) were written.
        assertThat(repo.getValuesForMeasurement(firstId).first()).hasSize(valuesBefore.size)
        assertThat(repo.getValuesForMeasurement(-1).first()).isEmpty()
    }

    @Test
    fun updateMeasurement_editWeight_recalculatesDerivedWithoutChurningIds() = runBlocking {
        val bmiId = repo.getAllMeasurementTypes().first().first { it.key == MeasurementType.BMI }.id

        val id = crud.saveMeasurement(
            Measurement(userId = userId, timestamp = 3_000L),
            listOf(MeasurementValue(measurementId = 0, typeId = weightId, floatValue = 70f)),
        ).getOrThrow()

        val bmiBefore = repo.getValuesForMeasurement(id).first().first { it.typeId == bmiId }
        assertThat(bmiBefore.floatValue!!).isWithin(0.1f).of(22.86f) // 70 / 1.75^2

        val weightValueId = repo.getValuesForMeasurement(id).first().first { it.typeId == weightId }.id
        crud.updateMeasurement(
            Measurement(id = id, userId = userId, timestamp = 3_000L),
            listOf(MeasurementValue(id = weightValueId, measurementId = id, typeId = weightId, floatValue = 80f)),
        ).getOrThrow()

        val bmiAfter = repo.getValuesForMeasurement(id).first().first { it.typeId == bmiId }
        assertThat(bmiAfter.floatValue!!).isWithin(0.1f).of(26.12f) // 80 / 1.75^2
        // Derived row updated in place, not deleted+recreated.
        assertThat(bmiAfter.id).isEqualTo(bmiBefore.id)
    }

    /** Installs a stand-in sync app, so SyncUseCases actually fires its intents. */
    private fun installSyncApp() {
        Shadows.shadowOf(app.packageManager).installPackage(
            PackageInfo().apply { packageName = "com.health.openscale.sync" }
        )
    }

    /** The "values" extra of the next sync intent of [mode] sent to the sync app. */
    private fun nextSyncValues(mode: String): String {
        val shadowApp = Shadows.shadowOf(app)
        while (true) {
            val intent = shadowApp.nextStartedService ?: error("no $mode sync intent was sent")
            if (intent.getStringExtra("mode") == mode) return intent.getStringExtra("values").orEmpty()
        }
    }

    @Test
    fun saveMeasurement_syncIntents_carryTheDerivedValues() = runBlocking {
        // The sync app must see the stored measurement, derived values included — the same thing
        // it reads through the ContentProvider. The edit dialog never passes derived values in.
        installSyncApp()

        val id = crud.saveMeasurement(
            Measurement(userId = userId, timestamp = 4_000L),
            listOf(MeasurementValue(measurementId = 0, typeId = weightId, floatValue = 70f)),
        ).getOrThrow()
        assertThat(nextSyncValues("insert")).contains("\"identity\":\"builtin.bmi\"")

        val weightValueId = repo.getValuesForMeasurement(id).first().first { it.typeId == weightId }.id
        crud.updateMeasurement(
            Measurement(id = id, userId = userId, timestamp = 4_000L),
            listOf(MeasurementValue(id = weightValueId, measurementId = id, typeId = weightId, floatValue = 80f)),
        ).getOrThrow()
        assertThat(nextSyncValues("update")).contains("\"identity\":\"builtin.bmi\"")
    }

    @Test
    fun updateMeasurement_editTimestampOntoExisting_returnsSentinelAndLeavesDataUnchanged() = runBlocking {
        val m1 = crud.saveMeasurement(
            Measurement(userId = userId, timestamp = 1_000L),
            listOf(MeasurementValue(measurementId = 0, typeId = weightId, floatValue = 60f)),
        ).getOrThrow()
        val m2 = crud.saveMeasurement(
            Measurement(userId = userId, timestamp = 2_000L),
            listOf(MeasurementValue(measurementId = 0, typeId = weightId, floatValue = 80f)),
        ).getOrThrow()
        val m2WeightValueId = repo.getValuesForMeasurement(m2).first().first { it.typeId == weightId }.id

        // Move m2 onto m1's timestamp → violates the unique (userId, timestamp) index → -1 sentinel.
        val result = crud.updateMeasurement(
            Measurement(id = m2, userId = userId, timestamp = 1_000L),
            listOf(MeasurementValue(id = m2WeightValueId, measurementId = m2, typeId = weightId, floatValue = 81f)),
        )

        assertThat(result.getOrThrow()).isEqualTo(-1)
        // m2 keeps its timestamp; m1 untouched.
        assertThat(db.measurementDao().getMeasurementById(m2)!!.timestamp).isEqualTo(2_000L)
        assertThat(repo.getValuesForMeasurement(m1).first().first { it.typeId == weightId }.floatValue)
            .isWithin(1e-3f).of(60f)
    }

    // --- Photo files (IMAGE values store only the file name in textValue) ---

    private suspend fun insertPhotoType(): MeasurementType {
        val id = repo.insertMeasurementType(
            MeasurementType(identity = "user.photo_front", name = "Photo front", inputType = InputFieldType.IMAGE)
        ).toInt()
        return repo.getAllMeasurementTypes().first().first { it.id == id }
    }

    private fun createPhoto(): String {
        val name = "${UUID.randomUUID()}.jpg"
        MeasurementCrudUseCases.imageDir(app).mkdirs()
        MeasurementCrudUseCases.imageFile(app, name)!!.writeBytes(byteArrayOf(1, 2, 3))
        return name
    }

    private fun photoExists(name: String) = MeasurementCrudUseCases.imageFile(app, name)!!.exists()

    private suspend fun saveWithPhoto(photoTypeId: Int, photo: String, timestamp: Long = 5_000L): Int =
        crud.saveMeasurement(
            Measurement(userId = userId, timestamp = timestamp),
            listOf(MeasurementValue(measurementId = 0, typeId = photoTypeId, textValue = photo)),
        ).getOrThrow()

    @Test
    fun updateMeasurement_replacedPhoto_deletesOldFile() = runBlocking {
        val photoType = insertPhotoType()
        val oldPhoto = createPhoto()
        val id = saveWithPhoto(photoType.id, oldPhoto)
        val valueId = repo.getValuesForMeasurement(id).first().first { it.typeId == photoType.id }.id

        val newPhoto = createPhoto()
        crud.updateMeasurement(
            Measurement(id = id, userId = userId, timestamp = 5_000L),
            listOf(MeasurementValue(id = valueId, measurementId = id, typeId = photoType.id, textValue = newPhoto)),
        ).getOrThrow()

        assertThat(photoExists(oldPhoto)).isFalse()
        assertThat(photoExists(newPhoto)).isTrue()
    }

    @Test
    fun updateMeasurement_removedPhoto_deletesFile() = runBlocking {
        val photoType = insertPhotoType()
        val photo = createPhoto()
        val id = saveWithPhoto(photoType.id, photo)

        crud.updateMeasurement(
            Measurement(id = id, userId = userId, timestamp = 5_000L),
            listOf(MeasurementValue(measurementId = id, typeId = weightId, floatValue = 70f)),
            clearedTypeIds = setOf(photoType.id),
        ).getOrThrow()

        assertThat(photoExists(photo)).isFalse()
    }

    @Test
    fun updateMeasurement_keepsThePhotoOfADisabledType() = runBlocking {
        val photoType = insertPhotoType()
        val photo = createPhoto()
        val id = saveWithPhoto(photoType.id, photo)
        repo.updateMeasurementType(photoType.copy(isEnabled = false))

        crud.updateMeasurement(
            Measurement(id = id, userId = userId, timestamp = 5_000L),
            listOf(MeasurementValue(measurementId = id, typeId = weightId, floatValue = 70f)),
        ).getOrThrow()

        assertThat(valuesOf(id, photoType.id).singleOrNull()?.textValue).isEqualTo(photo)
        assertThat(photoExists(photo)).isTrue()
    }

    @Test
    fun deleteMeasurement_deletesPhotoFile() = runBlocking {
        val photoType = insertPhotoType()
        val photo = createPhoto()
        val id = saveWithPhoto(photoType.id, photo)

        crud.deleteMeasurement(db.measurementDao().getMeasurementById(id)!!).getOrThrow()

        assertThat(photoExists(photo)).isFalse()
    }

    @Test
    fun restoreMeasurement_bringsBackThePhotoOfADeleteThatCanBeUndone() = runBlocking {
        val photoType = insertPhotoType()
        val photo = createPhoto()
        val snapshot = repo.getMeasurementWithValuesById(saveWithPhoto(photoType.id, photo)).first()!!

        crud.deleteMeasurement(snapshot.measurement, canUndo = true).getOrThrow()
        assertThat(photoExists(photo)).isFalse()

        val restoredId = crud.restoreMeasurement(snapshot.measurement, snapshot.values.map { it.value }).getOrThrow()

        assertThat(valuesOf(restoredId, photoType.id).single().textValue).isEqualTo(photo)
        assertThat(photoExists(photo)).isTrue()
    }

    @Test
    fun backfillDerivedValues_calculatesOnlyForUsersWithoutAnyBmi() = runBlocking {
        val bmiId = typeId(MeasurementType.BMI)
        val updated = repo.insertUser(repo.getUserById(userId).first()!!.copy(id = 0, name = "updated")).toInt()
        // Written past the repository, as the migration from an old version does.
        suspend fun insertWeight(userId: Int, timestamp: Long): Int {
            val id = db.measurementDao().insert(Measurement(userId = userId, timestamp = timestamp)).toInt()
            db.measurementValueDao().insert(MeasurementValue(measurementId = id, typeId = weightId, floatValue = 70f))
            return id
        }
        val withoutBmi = listOf(insertWeight(updated, 1_000L), insertWeight(updated, 2_000L))
        val leftAlone = insertWeight(userId, 1_000L)
        crud.saveMeasurement(
            Measurement(userId = userId, timestamp = 2_000L),
            listOf(MeasurementValue(measurementId = 0, typeId = weightId, floatValue = 70f)),
        ).getOrThrow()

        var starts = 0
        assertThat(crud.backfillDerivedValues { starts++ }.getOrThrow()).isTrue()

        withoutBmi.forEach { assertThat(valuesOf(it, bmiId)).hasSize(1) }
        assertThat(valuesOf(leftAlone, bmiId)).isEmpty()
        assertThat(crud.backfillDerivedValues { starts++ }.getOrThrow()).isFalse()
        assertThat(starts).isEqualTo(1)
    }

    @Test
    fun deleteUserAndPurge_deletePhotoFiles() = runBlocking {
        val photoType = insertPhotoType()
        val settings = RoomTestSupport.settingsFacadeFor(
            CoroutineScope(SupervisorJob() + Dispatchers.IO),
            File(app.cacheDir, "crud-user-${System.nanoTime()}.preferences_pb"),
        )
        val userUseCases = UserUseCases(
            app, repo, settings, SyncUseCases(app, MeasurementTypeCrudUseCases(repo, app))
        )
        val purged = createPhoto()
        saveWithPhoto(photoType.id, purged, timestamp = 6_000L)
        userUseCases.purgeMeasurementsForUser(userId).getOrThrow()
        assertThat(photoExists(purged)).isFalse()

        val deleted = createPhoto()
        saveWithPhoto(photoType.id, deleted, timestamp = 7_000L)
        userUseCases.deleteUser(repo.getAllUsers().first().first { it.id == userId }).getOrThrow()
        assertThat(photoExists(deleted)).isFalse()
    }

    @Test
    fun deleteType_deletesPhotoFiles() = runBlocking {
        val photoType = insertPhotoType()
        val photo = createPhoto()
        saveWithPhoto(photoType.id, photo)

        MeasurementTypeCrudUseCases(repo, app).delete(photoType).getOrThrow()

        assertThat(photoExists(photo)).isFalse()
    }

    @Test
    fun imageFile_rejectsNamesOutsideTheImageDirectory() {
        assertThat(MeasurementCrudUseCases.imageFile(app, "../openScale.db")).isNull()
        assertThat(MeasurementCrudUseCases.imageFile(app, "notes.txt")).isNull()
        assertThat(MeasurementCrudUseCases.imageFile(app, null)).isNull()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun saveImage_downscalesToTheLongSideLimitAndStoresUnderAValidName() {
        runBlocking {
            val source = File(app.cacheDir, "big-${System.nanoTime()}.png")
            source.outputStream().use {
                Bitmap.createBitmap(3200, 1600, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it)
            }

            val name = crud.saveImage(Uri.fromFile(source)).getOrThrow()

            assertThat(MeasurementCrudUseCases.isImageFileName(name)).isTrue()
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(MeasurementCrudUseCases.imageFile(app, name)!!.path, bounds)
            assertThat(bounds.outWidth).isEqualTo(1600)
            assertThat(bounds.outHeight).isEqualTo(800)
        }
    }
}
