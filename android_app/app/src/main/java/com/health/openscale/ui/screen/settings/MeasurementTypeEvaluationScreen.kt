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
package com.health.openscale.ui.screen.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.health.openscale.R
import com.health.openscale.core.data.Evaluation
import com.health.openscale.core.data.EvaluationBand
import com.health.openscale.core.data.EvaluationChoice
import com.health.openscale.core.data.GenderType
import com.health.openscale.core.data.MeasurementSource
import com.health.openscale.core.data.MeasurementType
import com.health.openscale.core.data.UnitType
import com.health.openscale.core.data.bands
import com.health.openscale.core.model.UserEvaluationContext
import com.health.openscale.core.utils.CalculationUtils
import com.health.openscale.core.utils.LocaleUtils
import com.health.openscale.ui.screen.components.AppPage
import com.health.openscale.ui.screen.components.AppSheet
import com.health.openscale.ui.screen.components.GroupRow
import com.health.openscale.ui.screen.components.HeaderSubtitle
import com.health.openscale.ui.screen.components.NumberStepper
import com.health.openscale.ui.screen.components.PageColumn
import com.health.openscale.ui.screen.components.RadioRow
import com.health.openscale.ui.screen.components.RowGroup
import com.health.openscale.ui.screen.components.RowLabel
import com.health.openscale.ui.screen.components.SectionTitle
import com.health.openscale.ui.screen.components.SegmentedChoice
import com.health.openscale.ui.screen.components.ValueRow
import com.health.openscale.ui.screen.components.ValueWithMark
import com.health.openscale.ui.screen.components.displayText
import com.health.openscale.ui.screen.components.steppedNumber
import com.health.openscale.ui.shared.SharedViewModel

/** The normal range of [type] for the selected user as text. */
@Composable
fun normalRangeText(type: MeasurementType, sharedViewModel: SharedViewModel): String {
    val userContext = sharedViewModel.userEvaluationContext.collectAsStateWithLifecycle().value ?: return ""
    val values = sharedViewModel.currentValues.collectAsStateWithLifecycle().value ?: return ""
    if (!sharedViewModel.isEvaluated(type, values.measurement.source)) return stringResource(R.string.evaluation_none)
    return sharedViewModel.normalRangeOf(type, userContext, values)?.let { LocaleUtils.formatRange(it, type.unit) }
        ?: stringResource(R.string.evaluation_not_for_age)
}

/** Ages from here on count as "and older". */
private const val OPEN_AGE = 120

private class RangeOption(val choice: EvaluationChoice?, val title: String, val description: String? = null)

/** Picks what the values of a type are judged by: one of the known ranges, own ones by age, or nothing. */
@Composable
fun MeasurementTypeEvaluationScreen(
    typeId: Int,
    sharedViewModel: SharedViewModel,
    settingsViewModel: SettingsViewModel,
    onBack: () -> Unit,
) {
    val types by sharedViewModel.measurementTypes.collectAsStateWithLifecycle()
    val type = types.find { it.id == typeId } ?: return
    val userContext by sharedViewModel.userEvaluationContext.collectAsStateWithLifecycle()
    val values by sharedViewModel.currentValues.collectAsStateWithLifecycle()
    var choice by rememberSaveable(stateSaver = ChoiceSaver) { mutableStateOf(type.evaluationOverride) }
    // Kept while the page is open, so trying another range does not lose the own one.
    var ownChoice by rememberSaveable(stateSaver = ChoiceSaver) { mutableStateOf(choice as? EvaluationChoice.Custom) }

    fun choose(newChoice: EvaluationChoice?) {
        choice = newChoice
        if (newChoice is EvaluationChoice.Custom) ownChoice = newChoice
        settingsViewModel.editMeasurementTypes(listOf(type)) { it.copy(evaluationOverride = newChoice) }
    }

    /** Own ranges start from what applied before, or around the last value. */
    fun firstOwnRange(): EvaluationChoice.Custom {
        val default = type.key?.evaluation
        if (default is Evaluation.Bands && default.unit in type.unit.convertibleUnits()) {
            return EvaluationChoice.Custom(default.convertedTo(type.unit))
        }
        val value = values?.values?.find { it.type.id == type.id }?.number
        val range = userContext?.let { context -> values?.let { sharedViewModel.normalRangeOf(type.copy(evaluationOverride = choice), context, it) } }
            ?: value?.let { it * 0.9f..it * 1.1f }
            ?: 0f..100f
        val band = EvaluationBand(0, OPEN_AGE, CalculationUtils.roundTo(range.start), CalculationUtils.roundTo(range.endInclusive))
        return EvaluationChoice.Custom(Evaluation.Bands(type.unit, listOf(band)))
    }

    AppPage(
        title = stringResource(R.string.display_normal_range),
        subtitle = { HeaderSubtitle(type.getDisplayName(LocalContext.current)) },
        onBack = onBack,
    ) {
        PageColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            PersonLine(sharedViewModel) {
                values?.let { all ->
                    val value = all.values.find { it.type.id == type.id }?.copy(type = type.copy(evaluationOverride = choice))
                    if (value != null) ValueWithMark(value.displayText(), sharedViewModel.checkValue(value, all, userContext))
                }
            }
            RowGroup(Modifier.selectableGroup()) {
                rangeOptions(type, sharedViewModel, values?.measurement?.source).forEach { option ->
                    val isOwn = option.choice is EvaluationChoice.Custom
                    val shown = if (isOwn) ownChoice else option.choice
                    val hasRange = if (isOwn) ownChoice != null else option.title != stringResource(R.string.evaluation_none)
                    RadioRow(
                        title = option.title,
                        supporting = option.description,
                        value = if (hasRange) normalRangeText(type.copy(evaluationOverride = shown), sharedViewModel) else null,
                        selected = if (isOwn) choice is EvaluationChoice.Custom else choice == option.choice,
                        onClick = {
                            if (!isOwn) choose(option.choice) else if (choice !is EvaluationChoice.Custom) choose(ownChoice ?: firstOwnRange())
                        },
                    )
                }
            }
            (choice as? EvaluationChoice.Custom)?.let { own ->
                OwnRanges(own.bands.convertedTo(type.unit), userContext, sharedViewModel) { choose(EvaluationChoice.Custom(it)) }
            }
        }
    }
}

private val ChoiceSaver = Saver<EvaluationChoice?, String>(
    save = { it?.encode().orEmpty() },
    restore = { text -> text.takeIf { it.isNotEmpty() }?.let(EvaluationChoice::decode) },
)

@Composable
private fun rangeOptions(type: MeasurementType, sharedViewModel: SharedViewModel, source: MeasurementSource?): List<RangeOption> = buildList {
    // The default can also come from the scale that measured the values.
    val hasDefault = sharedViewModel.isEvaluated(type.copy(evaluationOverride = null), source)
    val default = type.key?.evaluation
    if (hasDefault) {
        add(
            if (default is Evaluation.Formula) RangeOption(null, stringResource(default.label), default.description?.let { stringResource(it) })
            else RangeOption(null, stringResource(R.string.evaluation_standard))
        )
    }
    type.key?.evaluationOptions?.forEach { (id, formula) ->
        add(RangeOption(EvaluationChoice.Predefined(id), stringResource(formula.label), formula.description?.let { stringResource(it) }))
    }
    add(RangeOption(EvaluationChoice.Custom(Evaluation.Bands(type.unit, emptyList())), stringResource(R.string.evaluation_custom)))
    add(RangeOption(if (hasDefault) EvaluationChoice.None else null, stringResource(R.string.evaluation_none)))
}

/** The bands of [ranges], for everyone or by sex; the one that applies to the selected user stands out. */
@Composable
private fun OwnRanges(
    ranges: Evaluation.Bands,
    userContext: UserEvaluationContext?,
    sharedViewModel: SharedViewModel,
    onChange: (Evaluation.Bands) -> Unit,
) {
    val isBySex = ranges.bands.any { it.gender != null }
    val ownBand = userContext?.let { ranges.bandFor(CalculationUtils.ageOn(System.currentTimeMillis(), it.birthDateMillis), it.gender) }
    var opened by remember { mutableStateOf<Pair<GenderType?, Int>?>(null) }

    fun groupOf(gender: GenderType?) = ranges.bands.filter { it.gender == gender }.sortedBy { it.ageMin }
    fun replaceGroup(gender: GenderType?, group: List<EvaluationBand>) =
        onChange(ranges.copy(bands = ranges.bands.filter { it.gender != gender } + group))

    SegmentedChoice(
        options = listOf(false, true),
        selected = isBySex,
        onSelect = { bySex ->
            if (bySex != isBySex) {
                onChange(
                    ranges.copy(
                        bands = if (bySex) GenderType.entries.flatMap { gender -> ranges.bands.map { it.copy(gender = gender) } }
                        else groupOf(userContext?.gender ?: GenderType.MALE).map { it.copy(gender = null) }
                    )
                )
            }
        },
        label = { stringResource(if (it) R.string.evaluation_by_sex else R.string.evaluation_for_all) },
    )
    (if (isBySex) GenderType.entries else listOf(null)).forEach { gender ->
        val group = groupOf(gender)
        if (gender != null) {
            SectionTitle(stringResource(if (gender == GenderType.MALE) R.string.gender_male else R.string.gender_female))
        }
        RowGroup {
            group.forEachIndexed { index, band ->
                ValueRow(
                    title = ageLabel(band),
                    value = LocaleUtils.formatRange(band.low..band.high, ranges.unit),
                    selected = band == ownBand,
                    onClick = { opened = gender to index },
                )
            }
            ValueRow(
                title = stringResource(R.string.evaluation_add_band),
                leading = { Icon(Icons.Default.Add, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                onClick = {
                    replaceGroup(gender, group.withBandAdded(gender))
                    opened = gender to group.size
                },
            )
        }
    }

    opened?.let { (gender, index) ->
        val group = groupOf(gender)
        val band = group.getOrNull(index) ?: return@let
        BandSheet(
            band = band,
            minAge = group.getOrNull(index - 1)?.let { it.ageMin + 1 } ?: 0,
            unit = ranges.unit,
            onChange = { replaceGroup(gender, group.withBandChanged(index, it)) },
            onDelete = if (group.size == 1) null else ({
                opened = null
                replaceGroup(gender, group.withBandRemoved(index))
                sharedViewModel.showSnackbar(
                    messageResId = R.string.evaluation_band_deleted,
                    actionLabelResId = R.string.action_undo,
                    onAction = { onChange(ranges) },
                )
            }),
            onDismiss = { opened = null },
        )
    }
}

// The bands of a group follow each other without gaps, so a change also moves the end of the one before.

private fun List<EvaluationBand>.withBandAdded(gender: GenderType?): List<EvaluationBand> {
    val last = lastOrNull() ?: return listOf(EvaluationBand(0, OPEN_AGE, 0f, 100f, gender))
    val start = when {
        last.ageMax < OPEN_AGE -> last.ageMax + 1
        last.ageMin < 18 -> 18
        else -> minOf(last.ageMin + 10, OPEN_AGE)
    }
    if (start <= last.ageMin) return this
    return dropLast(1) + last.copy(ageMax = start - 1) + last.copy(ageMin = start, ageMax = OPEN_AGE)
}

private fun List<EvaluationBand>.withBandChanged(index: Int, band: EvaluationBand): List<EvaluationBand> = mapIndexed { i, old ->
    when (i) {
        index -> band
        index - 1 -> old.copy(ageMax = band.ageMin - 1)
        else -> old
    }
}

private fun List<EvaluationBand>.withBandRemoved(index: Int): List<EvaluationBand> {
    val removed = this[index]
    return mapIndexedNotNull { i, band ->
        when {
            i == index -> null
            i == index - 1 -> band.copy(ageMax = removed.ageMax)
            index == 0 && i == 1 -> band.copy(ageMin = removed.ageMin)
            else -> band
        }
    }
}

@Composable
private fun ageLabel(band: EvaluationBand): String = when {
    band.ageMax < OPEN_AGE -> stringResource(R.string.evaluation_age_range, band.ageMin, band.ageMax)
    band.ageMin == 0 -> stringResource(R.string.evaluation_every_age)
    else -> stringResource(R.string.evaluation_age_open, band.ageMin)
}

/** Changes apply at once, as long as they make sense. */
@Composable
private fun BandSheet(
    band: EvaluationBand,
    minAge: Int,
    unit: UnitType,
    onChange: (EvaluationBand) -> Unit,
    onDelete: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    var age by rememberSaveable { mutableStateOf(band.ageMin.toString()) }
    var low by rememberSaveable { mutableStateOf(LocaleUtils.numberInput(band.low, unit)) }
    var high by rememberSaveable { mutableStateOf(LocaleUtils.numberInput(band.high, unit)) }
    val ageValue = LocaleUtils.parseNumber(age)?.toInt()?.takeIf { it in minAge..band.ageMax }
    val lowValue = LocaleUtils.parseNumber(low)
    val highValue = LocaleUtils.parseNumber(high)
    val isRange = lowValue != null && highValue != null && lowValue <= highValue

    LaunchedEffect(age, low, high) {
        if (ageValue == null || lowValue == null || highValue == null || !isRange) return@LaunchedEffect
        val changed = band.copy(ageMin = ageValue, low = lowValue, high = highValue)
        if (changed != band) onChange(changed)
    }

    AppSheet(title = ageLabel(band), onDismiss = onDismiss) {
        RowGroup {
            StepperRow(R.string.evaluation_age_from, age, UnitType.NONE, isError = ageValue == null, isInteger = true) { age = it }
            StepperRow(R.string.evaluation_low, low, unit, isError = lowValue == null || !isRange) { low = it }
            StepperRow(R.string.evaluation_high, high, unit, isError = highValue == null || !isRange) { high = it }
            if (onDelete != null) ValueRow(stringResource(R.string.evaluation_delete_band), destructive = true, onClick = onDelete)
        }
    }
}

@Composable
private fun StepperRow(
    @StringRes labelResId: Int,
    text: String,
    unit: UnitType,
    isError: Boolean,
    isInteger: Boolean = false,
    onTextChange: (String) -> Unit,
) {
    val label = stringResource(labelResId)
    GroupRow(contentPadding = PaddingValues(start = 16.dp, top = 4.dp, end = 8.dp, bottom = 4.dp)) {
        RowLabel(label)
        NumberStepper(
            text = text,
            unit = unit.displayName,
            label = label,
            onTextChange = onTextChange,
            onStep = { up -> onTextChange(steppedNumber(text, unit, isInteger, up)) },
            isInteger = isInteger,
            isError = isError,
        )
    }
}
