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
package com.health.openscale.ui.screen.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.health.openscale.R
import com.health.openscale.core.data.Evaluation
import com.health.openscale.core.data.EvaluationBand
import com.health.openscale.core.data.EvaluationChoice
import com.health.openscale.core.data.EvaluationOption
import com.health.openscale.core.data.EvaluationSubject
import com.health.openscale.core.data.GenderType
import com.health.openscale.core.data.MeasurementType
import com.health.openscale.core.data.UnitType
import com.health.openscale.core.data.User
import com.health.openscale.core.utils.CalculationUtils
import com.health.openscale.core.utils.LocaleUtils
import com.health.openscale.ui.components.LinearGauge
import com.health.openscale.ui.shared.SharedViewModel
import com.health.openscale.ui.shared.TopBarAction
import kotlinx.coroutines.launch

/** Short name of what applies: the default, a picked formula or own ranges. */
@Composable
fun evaluationSummary(default: Evaluation, options: List<EvaluationOption>, choice: EvaluationChoice?): String {
    val picked = (choice as? EvaluationChoice.Predefined)?.let { p -> options.find { it.id == p.id } }
    return when {
        choice is EvaluationChoice.Custom -> stringResource(R.string.evaluation_custom)
        picked != null -> stringResource(picked.formula.label)
        default == Evaluation.None -> stringResource(R.string.evaluation_none)
        else -> stringResource(R.string.evaluation_standard)
    }
}

/** Hands the current choice to the evaluation screen and reads its result back. */
object EvaluationScreenResult {
    const val IN = "evaluation_choice_in"
    const val OUT = "evaluation_choice_out"

    fun encode(choice: EvaluationChoice?): String = choice?.encode().orEmpty()
    fun decode(value: String): EvaluationChoice? = value.takeIf { it.isNotEmpty() }?.let(EvaluationChoice::decode)
}

private enum class Mode { FORMULA, BANDS }

/** Ages from here on count as "and older". */
private const val OPEN_AGE = 120

/**
 * Picks how [typeId]'s values are judged: one of the key's formulas or own age ranges in
 * [unitName]. The result goes back to the type editor, which saves it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MeasurementTypeEvaluationScreen(
    navController: NavController,
    typeId: Int,
    unitName: String,
    sharedViewModel: SharedViewModel,
) {
    val measurementTypes by sharedViewModel.measurementTypes.collectAsState()
    val user by sharedViewModel.selectedUser.collectAsState()
    val key: MeasurementType.Key<*>? = measurementTypes.find { it.id == typeId }?.key
    val default = key?.evaluation ?: Evaluation.None
    // id null = the key's default formula
    val formulas: List<Pair<String?, Evaluation.Formula>> = buildList {
        (default as? Evaluation.Formula)?.let { add(null to it) }
        key?.evaluationOptions?.forEach { add(it.id to it.formula) }
    }
    val defaultBands = (default as? Evaluation.Bands)?.bands.orEmpty()
    val defaultMode = if (default is Evaluation.Formula) Mode.FORMULA else Mode.BANDS

    val initial = remember {
        navController.previousBackStackEntry?.savedStateHandle?.get<String>(EvaluationScreenResult.IN)
            ?.let(EvaluationScreenResult::decode)
    }
    val unit = (initial as? EvaluationChoice.Custom)?.bands?.unit
        ?: default.takeIf { it != Evaluation.None }?.unit
        ?: runCatching { UnitType.valueOf(unitName) }.getOrDefault(UnitType.NONE)

    var mode by remember {
        mutableStateOf(
            when (initial) {
                is EvaluationChoice.Custom -> Mode.BANDS
                is EvaluationChoice.Predefined -> Mode.FORMULA
                null -> defaultMode
            }
        )
    }
    var formulaId by remember { mutableStateOf((initial as? EvaluationChoice.Predefined)?.id ?: formulas.firstOrNull()?.first) }
    val bands = remember {
        mutableStateListOf<EvaluationBand>().apply { addAll((initial as? EvaluationChoice.Custom)?.bands?.bands ?: defaultBands) }
    }
    var bySex by remember { mutableStateOf(bands.any { it.gender != null }) }
    var editing by remember { mutableStateOf<Pair<GenderType?, Int>?>(null) }   // group and index, -1 = new
    var confirmReset by remember { mutableStateOf(false) }

    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val title = stringResource(R.string.evaluation_section_title)
    val deletedText = stringResource(R.string.evaluation_band_deleted)
    val undoText = stringResource(R.string.action_undo)

    fun choice(): EvaluationChoice? = when (mode) {
        Mode.FORMULA -> formulaId?.let(EvaluationChoice::Predefined)
        Mode.BANDS -> when {
            default is Evaluation.Bands && bands.toSet() == defaultBands.toSet() -> null
            default == Evaluation.None && bands.isEmpty() -> null
            else -> EvaluationChoice.Custom(Evaluation.Bands(unit, bands.sortedWith(compareBy({ it.gender }, { it.ageMin }))))
        }
    }
    val valid = mode == Mode.FORMULA || Evaluation.Bands(unit, bands.toList()).problems().isEmpty()
    val isDefault = choice() == null && mode == defaultMode

    fun reset() {
        mode = defaultMode
        formulaId = formulas.firstOrNull()?.first
        bands.clear(); bands.addAll(defaultBands)
        bySex = bands.any { it.gender != null }
    }

    LaunchedEffect(valid, isDefault, mode, formulaId, bands.toList()) {
        sharedViewModel.setTopBarTitle(title)
        sharedViewModel.setTopBarActions(
            listOfNotNull(
                TopBarAction(icon = Icons.Default.RestartAlt, contentDescriptionResId = R.string.evaluation_reset, onClick = { confirmReset = true })
                    .takeUnless { isDefault },
                TopBarAction(icon = Icons.Default.Check, contentDescriptionResId = R.string.dialog_ok, onClick = {
                    if (!valid) return@TopBarAction
                    navController.previousBackStackEntry?.savedStateHandle?.set(
                        EvaluationScreenResult.OUT, EvaluationScreenResult.encode(choice())
                    )
                    navController.popBackStack()
                }),
            )
        )
    }

    fun selectMode(m: Mode) {
        // Own ranges start from what the formula gives the selected user.
        if (m == Mode.BANDS && bands.isEmpty()) {
            val formula = formulas.find { it.first == formulaId }?.second
            val range = user?.let { u -> formula?.takeIf { it.unit == unit }?.range?.invoke(subjectOf(u)) }
            range?.let { bands.add(EvaluationBand(0, OPEN_AGE, it.start, it.endInclusive, null)) }
        }
        mode = m
    }

    fun setBySex(split: Boolean) {
        if (split == bySex) return
        val current = bands.toList()
        bands.clear()
        bands.addAll(
            if (split) current.flatMap { b -> listOf(b.copy(gender = GenderType.MALE), b.copy(gender = GenderType.FEMALE)) }
            else (current.filter { it.gender == GenderType.MALE }.ifEmpty { current }).map { it.copy(gender = null) }
        )
        bySex = split
    }

    fun groupOf(gender: GenderType?) = bands.filter { it.gender == gender }.sortedBy { it.ageMin }
    fun replaceGroup(gender: GenderType?, group: List<EvaluationBand>) {
        bands.removeAll { it.gender == gender }
        bands.addAll(group)
    }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize()) {
            if (formulas.isNotEmpty()) item {
                SegmentedChoice(
                    options = listOf(stringResource(R.string.evaluation_mode_formula), stringResource(R.string.evaluation_mode_bands)),
                    selected = mode.ordinal,
                    onSelect = { selectMode(Mode.entries[it]) },
                )
            }
            if (mode == Mode.FORMULA) {
                formulas.forEach { (id, formula) ->
                    item(key = "formula$id") {
                        ListItem(
                            headlineContent = { Text(stringResource(formula.label)) },
                            supportingContent = formula.description?.let { { Text(stringResource(it)) } },
                            leadingContent = { RadioButton(selected = formulaId == id, onClick = null) },
                            modifier = Modifier.selectable(selected = formulaId == id, role = Role.RadioButton) { formulaId = id },
                        )
                    }
                }
            } else {
                item {
                    SegmentedChoice(
                        options = listOf(stringResource(R.string.evaluation_for_all), stringResource(R.string.evaluation_by_sex)),
                        selected = if (bySex) 1 else 0,
                        onSelect = { setBySex(it == 1) },
                    )
                }
                val scale = sharedScale(bands)
                val genders = if (bySex) listOf(GenderType.MALE, GenderType.FEMALE) else listOf(null)
                genders.forEach { gender ->
                    if (gender != null) item(key = "header$gender") {
                        Text(
                            stringResource(if (gender == GenderType.MALE) R.string.gender_male else R.string.gender_female),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp),
                        )
                    }
                    val group = groupOf(gender)
                    group.forEachIndexed { index, band ->
                        item(key = "band$gender$index") {
                            BandRow(band, unit, scale) { editing = gender to index }
                        }
                    }
                    item(key = "add$gender") {
                        TextButton(onClick = { editing = gender to -1 }, modifier = Modifier.padding(horizontal = 8.dp)) {
                            Icon(Icons.Default.Add, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.evaluation_add_band))
                        }
                    }
                }
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
    }

    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            icon = { Icon(Icons.Default.RestartAlt, contentDescription = null) },
            title = { Text(stringResource(R.string.evaluation_reset_confirm)) },
            text = { Text(stringResource(R.string.evaluation_reset_confirm_text)) },
            confirmButton = {
                TextButton(onClick = { reset(); confirmReset = false }) {
                    Text(stringResource(R.string.evaluation_reset_action), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmReset = false }) { Text(stringResource(R.string.cancel_button)) }
            },
        )
    }

    editing?.let { (gender, index) ->
        val group = groupOf(gender)
        BandSheet(
            group = group,
            index = index,
            gender = gender,
            unit = unit,
            onDismiss = { editing = null },
            onSave = { replaceGroup(gender, it); editing = null },
            onDelete = if (index in group.indices) ({ newGroup ->
                val before = bands.toList()
                replaceGroup(gender, newGroup)
                editing = null
                scope.launch {
                    if (snackbar.showSnackbar(deletedText, undoText, duration = SnackbarDuration.Short) == SnackbarResult.ActionPerformed) {
                        bands.clear(); bands.addAll(before)
                    }
                }
            }) else null,
        )
    }
}

@Composable
private fun SegmentedChoice(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        options.forEachIndexed { i, label ->
            SegmentedButton(
                selected = selected == i,
                onClick = { onSelect(i) },
                shape = SegmentedButtonDefaults.itemShape(i, options.size),
                icon = {},
            ) { Text(label, maxLines = 1) }
        }
    }
}

@Composable
private fun BandRow(band: EvaluationBand, unit: UnitType, scale: ClosedFloatingPointRange<Float>, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(ageLabel(band.ageMin, band.ageMax), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        BandGauge(band.low, band.high, unit, scale)
    }
}

@Composable
private fun BandGauge(low: Float, high: Float, unit: UnitType, scale: ClosedFloatingPointRange<Float>? = null) {
    LinearGauge(
        value = null,
        lowLimit = low,
        highLimit = high,
        scale = scale,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp),
        labelProvider = { LocaleUtils.formatValueForDisplay(it.toString(), unit, includeSign = it < 0f) },
    )
}

/**
 * Edits band [index] of [group] (sorted, gap-free), or appends one for -1. Only the start age
 * is free; the band before ends right below it, so no gaps can arise. The last band also has
 * an end, empty for "and older".
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BandSheet(
    group: List<EvaluationBand>,
    index: Int,
    gender: GenderType?,
    unit: UnitType,
    onDismiss: () -> Unit,
    onSave: (List<EvaluationBand>) -> Unit,
    onDelete: ((List<EvaluationBand>) -> Unit)?,
) {
    val band = group.getOrNull(index)
    val i = if (band == null) group.size else index
    val prev = group.getOrNull(i - 1)
    val isLast = i >= group.lastIndex
    val template = band ?: prev

    var startText by remember {
        mutableStateOf(
            (band?.ageMin ?: prev?.let { if (it.ageMax >= OPEN_AGE) it.ageMin + 10 else it.ageMax + 1 } ?: 0).toString()
        )
    }
    var endText by remember { mutableStateOf(band?.ageMax?.takeIf { it < OPEN_AGE }?.toString().orEmpty()) }
    var low by remember { mutableStateOf(template?.low?.let(::plain).orEmpty()) }
    var high by remember { mutableStateOf(template?.high?.let(::plain).orEmpty()) }

    val start = startText.trim().toIntOrNull()
    val end = if (isLast) endText.trim().takeIf { it.isNotEmpty() }?.toIntOrNull() ?: OPEN_AGE.takeIf { endText.isBlank() } else band?.ageMax
    val minStart = prev?.let { it.ageMin + 1 } ?: 0
    val maxStart = end ?: OPEN_AGE
    val startError = start == null || start !in minStart..maxStart
    val endError = isLast && end == null
    val lo = low.trim().replace(',', '.').toFloatOrNull()?.takeIf { it.isFinite() }
    val hi = high.trim().replace(',', '.').toFloatOrNull()?.takeIf { it.isFinite() }
    val limitsError = lo != null && hi != null && hi < lo
    val ok = !startError && !endError && lo != null && hi != null && !limitsError

    fun saved(): List<EvaluationBand> {
        val g = group.toMutableList()
        val nb = EvaluationBand(start!!, end!!, lo!!, hi!!, gender)
        if (band == null) g.add(nb) else g[i] = nb
        if (i > 0) g[i - 1] = g[i - 1].copy(ageMax = start - 1)
        return g
    }

    fun deleted(): List<EvaluationBand> {
        val g = group.toMutableList()
        g.removeAt(i)
        if (i > 0) g[i - 1] = g[i - 1].copy(ageMax = band!!.ageMax)
        return g
    }

    val intKeyboard = KeyboardOptions(keyboardType = KeyboardType.Number)
    val decimalKeyboard = KeyboardOptions(keyboardType = KeyboardType.Decimal)
    val unitSuffix: @Composable (() -> Unit)? = unit.displayName.takeIf { it.isNotEmpty() }?.let { { Text(it) } }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.padding(horizontal = 24.dp).padding(bottom = 24.dp).imePadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (start != null && end != null && !startError) ageLabel(start, end) else "",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f),
                )
                onDelete?.let {
                    IconButton(onClick = { it(deleted()) }) {
                        Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.delete_button_label))
                    }
                }
            }
            if (lo != null && hi != null && !limitsError) BandGauge(lo, hi, unit)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = startText, onValueChange = { startText = it },
                    label = { Text(stringResource(R.string.evaluation_age_from)) },
                    singleLine = true, keyboardOptions = intKeyboard, modifier = Modifier.weight(1f),
                    isError = startError,
                    supportingText = if (startError) ({ Text(stringResource(R.string.evaluation_error_age_between, minStart, maxStart)) }) else null,
                )
                OutlinedTextField(
                    value = if (isLast) endText else band?.ageMax?.toString().orEmpty(),
                    onValueChange = { endText = it },
                    label = { Text(stringResource(R.string.evaluation_age_to)) },
                    placeholder = { Text("∞") },
                    enabled = isLast,
                    singleLine = true, keyboardOptions = intKeyboard, modifier = Modifier.weight(1f),
                    isError = endError,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = low, onValueChange = { low = it },
                    label = { Text(stringResource(R.string.evaluation_low)) },
                    singleLine = true, keyboardOptions = decimalKeyboard, suffix = unitSuffix,
                    modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    value = high, onValueChange = { high = it },
                    label = { Text(stringResource(R.string.evaluation_high)) },
                    singleLine = true, keyboardOptions = decimalKeyboard, suffix = unitSuffix,
                    modifier = Modifier.weight(1f), isError = limitsError,
                    supportingText = if (limitsError) ({ Text(stringResource(R.string.evaluation_error_limits)) }) else null,
                )
            }
            Button(enabled = ok, onClick = { onSave(saved()) }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.dialog_ok))
            }
        }
    }
}

@Composable
private fun ageLabel(min: Int, max: Int): String =
    if (max >= OPEN_AGE) stringResource(R.string.evaluation_age_open, min)
    else stringResource(R.string.evaluation_age_range, min, max)

private fun ageOf(user: User) = CalculationUtils.ageOn(System.currentTimeMillis(), user.birthDate)

private fun subjectOf(user: User) = EvaluationSubject(ageOf(user), user.gender, user.heightCm)

/** One scale for all [bands], so their normal ranges shift against each other. */
private fun sharedScale(bands: List<EvaluationBand>): ClosedFloatingPointRange<Float> {
    if (bands.isEmpty()) return 0f..1f
    val low = bands.minOf { it.low }
    val high = bands.maxOf { it.high }
    val margin = ((high - low) * 0.25f).coerceAtLeast(0.1f)
    return (if (low >= 0f) (low - margin).coerceAtLeast(0f) else low - margin)..(high + margin)
}

private fun plain(value: Float): String = value.toString().removeSuffix(".0")
