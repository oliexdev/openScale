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

import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.health.openscale.core.data.InputFieldType
import com.health.openscale.core.data.Measurement
import com.health.openscale.core.data.MeasurementSource
import com.health.openscale.core.data.MeasurementType
import com.health.openscale.core.data.MeasurementValue
import com.health.openscale.core.data.UnitType
import com.health.openscale.core.facade.MeasurementFacade
import com.health.openscale.core.model.MeasurementWithValues
import com.health.openscale.core.utils.ConverterUtils
import com.health.openscale.core.utils.LocaleUtils
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.File
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The form for a new measurement or a stored one; what was typed survives a rotation. */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class MeasurementFormViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val measurementFacade: MeasurementFacade,
) : ViewModel() {

    /**
     * @property texts What the fields show, by type id: numbers as typed, photos as file names.
     *   An empty field has no entry.
     * @property untouched The same before any input: the stored values, or for a new measurement
     *   those of the one before it.
     */
    data class Form(
        val userId: Int,
        val timestamp: Long,
        val texts: Map<Int, String>,
        val untouched: Map<Int, String>,
    ) {
        fun isUntouched(typeId: Int) = texts[typeId] == untouched[typeId]
    }

    /** Why a number cannot be saved. Without a [plausibleRange] it is no number at all. */
    data class Problem(val plausibleRange: String?)

    sealed interface Submission {
        /** For a stored measurement only the edited values. */
        data class Ready(
            val measurement: Measurement,
            val values: List<MeasurementValue>,
            val clearedTypeIds: Set<Int>,
        ) : Submission

        data class Invalid(val type: MeasurementType, val problem: Problem) : Submission

        /** The user already has a measurement at that time. */
        data object TimeTaken : Submission
    }

    private val measurementId: Int = savedStateHandle["measurementId"] ?: -1
    val isNew = measurementId <= 0

    private var stored: MeasurementWithValues? = null
    val storedMeasurement: Measurement? get() = stored?.measurement

    private var opened: Form? = null
    private val _form = MutableStateFlow<Form?>(null)

    /** Null while loading. */
    val form: StateFlow<Form?> = _form.asStateFlow()

    val types: StateFlow<List<MeasurementType>> =
        measurementFacade.getAllMeasurementTypes()
            .map { types -> types.filter { it.isEnabled } }
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** The calculated values as they would be saved now, by type id. */
    val calculated: StateFlow<Map<Int, Float>> =
        combine(_form.filterNotNull(), types, ::Pair)
            .mapLatest { (form, types) -> calculate(form, types) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    /** Tags the user already wrote into comments, with how often. */
    val recentTags: StateFlow<List<Pair<String, Int>>> =
        _form.filterNotNull().map { it.userId }.distinctUntilChanged()
            .flatMapLatest { measurementFacade.recentTags(it) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Where the camera puts the photo it is taking, and for which type; it outlives this screen's composition. */
    var photoInProgress: Pair<Int, File>? = null

    private val addedImages = mutableSetOf<String>()

    init {
        viewModelScope.launch {
            if (!isNew) stored = measurementFacade.getMeasurementWithValuesById(measurementId).first() ?: return@launch
            val userId = stored?.measurement?.userId ?: savedStateHandle["userId"] ?: -1
            val timestamp = stored?.measurement?.timestamp ?: System.currentTimeMillis()
            val texts = textsBeforeInput(userId, timestamp)
            opened = Form(userId, timestamp, texts, untouched = texts)
            _form.value = opened
        }
    }

    private suspend fun textsBeforeInput(userId: Int, timestamp: Long): Map<Int, String> {
        val types = measurementFacade.getAllMeasurementTypes().first().filter { it.isEnabled && !it.isDerived }.associateBy { it.id }
        val values = stored?.values?.map { it.value }
            ?: measurementFacade.prefillValuesForNewMeasurement(userId, timestamp)
        return buildMap {
            values.forEach { value ->
                val type = types[value.typeId] ?: return@forEach
                val text = when (type.inputType) {
                    InputFieldType.FLOAT -> value.floatValue?.let { LocaleUtils.numberInput(it, type.unit) }
                    InputFieldType.INT -> value.intValue?.toString()
                    InputFieldType.TEXT, InputFieldType.IMAGE -> value.textValue
                    else -> null
                }
                if (!text.isNullOrBlank()) put(type.id, text)
            }
        }
    }

    fun hasUnsavedChanges(form: Form): Boolean =
        form.texts != form.untouched || form.userId != opened?.userId || form.timestamp != opened?.timestamp

    fun setText(type: MeasurementType, text: String) = _form.update { form ->
        form?.copy(texts = if (text.isBlank()) form.texts - type.id else form.texts + (type.id to text))
    }

    /** One step up or down, as fine as people note the unit. */
    fun step(type: MeasurementType, up: Boolean) {
        val current = _form.value?.texts?.get(type.id)?.let(LocaleUtils::parseNumber)
        if (current == null && type.key == MeasurementType.WEIGHT) {
            val start = ConverterUtils.convertFloatValueUnit(FIRST_WEIGHT_KG, UnitType.KG, type.unit)
            return setText(type, LocaleUtils.numberInput(start, type.unit))
        }
        val direction = if (up) 1 else -1
        if (type.inputType == InputFieldType.INT) {
            return setText(type, ((current ?: 0f).toInt() + direction).coerceAtLeast(0).toString())
        }
        val next = when (type.unit) {
            UnitType.ST -> {
                val (stones, pounds) = ConverterUtils.decimalStToStLb((current ?: 0f).toDouble())
                ConverterUtils.stLbToStDecimal(stones, pounds + direction).toFloat()
            }
            UnitType.CM -> (current ?: 0f) + direction * 0.5f
            UnitType.KCAL -> (current ?: 0f) + direction * 10f
            else -> (current ?: 0f) + direction * 0.1f
        }
        setText(type, LocaleUtils.numberInput(next.coerceAtLeast(0f), type.unit))
    }

    fun setUser(userId: Int) = move(userId = userId)

    fun setTimestamp(timestamp: Long) = move(timestamp = timestamp)

    /** A new measurement then follows another one, so fields without input take over its values. */
    private fun move(userId: Int? = null, timestamp: Long? = null) {
        val moved = _form.value?.let { it.copy(userId = userId ?: it.userId, timestamp = timestamp ?: it.timestamp) } ?: return
        _form.value = moved
        if (!isNew) return
        viewModelScope.launch {
            val untouched = textsBeforeInput(moved.userId, moved.timestamp)
            _form.update { form ->
                form?.copy(
                    texts = untouched.filterKeys(form::isUntouched) + form.texts.filterKeys { !form.isUntouched(it) },
                    untouched = untouched,
                )
            }
        }
    }

    /** Stores the picture and shows it in the form; false if that failed. */
    suspend fun setImage(type: MeasurementType, uri: Uri): Boolean =
        measurementFacade.saveImage(uri)
            .onSuccess { name ->
                addedImages += name
                setText(type, name)
            }
            .isSuccess

    fun problemOf(type: MeasurementType, form: Form): Problem? {
        val text = form.texts[type.id] ?: return null
        // A stored value, e.g. an imported one, may stay as it is.
        if (!type.isNumeric || type.isDerived || !isNew && form.isUntouched(type.id)) return null
        val number = LocaleUtils.parseNumber(text) ?: return Problem(null)
        val source = stored?.measurement?.source ?: MeasurementSource.Manual
        val weightKg = types.value.find { it.key == MeasurementType.WEIGHT }?.let { weight ->
            form.texts[weight.id]?.let(LocaleUtils::parseNumber)
                ?.let { ConverterUtils.convertFloatValueUnit(it, weight.unit, UnitType.KG) }
        }
        if (measurementFacade.isPlausible(type, number, source, weightKg)) return null
        return Problem(measurementFacade.plausibleRangeFor(type, source, weightKg)?.format(type.unit).orEmpty())
    }

    /** Checks the form; null while it is loading. */
    suspend fun submit(): Submission? {
        val form = _form.value ?: return null
        types.value.forEach { type -> problemOf(type, form)?.let { return Submission.Invalid(type, it) } }

        val isTimeTaken = measurementFacade.getMeasurementsForUser(form.userId).first()
            .any { it.measurement.timestamp == form.timestamp && it.measurement.id != measurementId }
        if (isTimeTaken) return Submission.TimeTaken

        addedImages -= form.texts.values.toSet()
        return Submission.Ready(
            measurement = measurementOf(form),
            values = editedValues(form, types.value),
            clearedTypeIds = if (isNew) emptySet() else form.untouched.keys - form.texts.keys,
        )
    }

    private fun measurementOf(form: Form) = Measurement(
        id = stored?.measurement?.id ?: 0,
        userId = form.userId,
        timestamp = form.timestamp,
        source = stored?.measurement?.source ?: MeasurementSource.Manual,
    )

    private fun editedValues(form: Form, types: List<MeasurementType>): List<MeasurementValue> =
        types.filter { !it.isDerived && (isNew || !form.isUntouched(it.id)) }.mapNotNull { type ->
            val text = form.texts[type.id]?.trim() ?: return@mapNotNull null
            val number = if (type.isNumeric) LocaleUtils.parseNumber(text) ?: return@mapNotNull null else null
            MeasurementValue(
                id = stored?.values?.find { it.type.id == type.id }?.value?.id ?: 0,
                measurementId = 0,
                typeId = type.id,
                floatValue = number.takeIf { type.inputType == InputFieldType.FLOAT },
                intValue = number.takeIf { type.inputType == InputFieldType.INT }?.toInt(),
                textValue = text.takeIf { !type.isNumeric },
                inherited = isNew && type.isNumeric && type.key != MeasurementType.WEIGHT && form.isUntouched(type.id),
            )
        }

    private suspend fun calculate(form: Form, types: List<MeasurementType>): Map<Int, Float> {
        val storedValues = stored?.values.orEmpty()
        val editedTypeIds = types.filter { !form.isUntouched(it.id) }.map { it.id }.toSet()
        val isMoved = form.userId != opened?.userId || form.timestamp != opened?.timestamp
        // Saving leaves the calculated values alone, too, as long as none of their inputs changed.
        if (!isNew && !isMoved && types.none { it.isNumeric && it.id in editedTypeIds }) {
            return storedValues.filter { it.type.isDerived }.mapNotNull { value -> value.number?.let { value.type.id to it } }.toMap()
        }
        return measurementFacade.previewCalculatedValues(
            measurement = measurementOf(form),
            editedValues = editedValues(form, types),
            storedValues = storedValues.map { it.value }.filter { it.typeId !in editedTypeIds },
        )
    }

    override fun onCleared() = measurementFacade.deleteImages(addedImages)

    private companion object {
        const val FIRST_WEIGHT_KG = 70f
    }
}
