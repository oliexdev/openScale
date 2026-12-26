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

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.health.openscale.R
import com.health.openscale.core.data.EvaluationState
import com.health.openscale.core.data.InputFieldType
import com.health.openscale.core.data.MeasurementType
import com.health.openscale.core.model.AggregatedMeasurement
import com.health.openscale.core.model.MeasurementWithValues
import com.health.openscale.core.model.UserEvaluationContext
import com.health.openscale.core.model.ValueWithDifference
import com.health.openscale.core.utils.LocaleUtils
import com.health.openscale.ui.components.FullscreenImageViewer
import com.health.openscale.ui.navigation.Routes
import com.health.openscale.ui.screen.components.AppPage
import com.health.openscale.ui.screen.components.HeaderAction
import com.health.openscale.ui.screen.components.HeaderSubtitle
import com.health.openscale.ui.screen.components.MeasurementValueRow
import com.health.openscale.ui.screen.components.PageColumn
import com.health.openscale.ui.screen.components.RangeGauge
import com.health.openscale.ui.screen.components.RowGroup
import com.health.openscale.ui.shared.SharedViewModel
import com.health.openscale.ui.shared.SharedViewModel.UiState
import com.health.openscale.ui.shared.SharedViewModel.ValueCheck

/**
 * One measurement with all its values; a value with a normal range opens to show where it lies.
 *
 * @param onBack also called when the measurement is gone, i.e. deleted or given to another user.
 * @param onShow for a page beside this one that marks the shown measurement: it then has to pass
 *   the id on as [measurementId]. Without it the page remembers the shown measurement itself.
 */
@Composable
fun MeasurementScreen(
    measurementId: Int,
    navController: NavController,
    sharedViewModel: SharedViewModel,
    onBack: () -> Unit,
    closeInsteadOfBack: Boolean = false,
    onShow: ((Int) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val state by sharedViewModel.allMeasurements.collectAsStateWithLifecycle()
    var shownId by rememberSaveable(measurementId) { mutableIntStateOf(measurementId) }
    val show = onShow ?: { shownId = it }
    // By type, so a value stays open while paging through the measurements.
    var expandedTypeIds by rememberSaveable { mutableStateOf(emptyList<Int>()) }
    // Newest first
    val all = (state as? UiState.Success)?.data ?: return
    val index = all.indexOfFirst { it.measurement.id == shownId }
    if (index < 0) {
        LaunchedEffect(Unit) { onBack() }
        return
    }
    val shown = all[index]

    AppPage(
        title = stringResource(R.string.measurement_title),
        modifier = modifier,
        subtitle = { HeaderSubtitle(LocaleUtils.formatMoment(shown.measurement.timestamp)) },
        onBack = onBack,
        closeInsteadOfBack = closeInsteadOfBack,
        actions = {
            NeighbourAction(Icons.AutoMirrored.Filled.KeyboardArrowLeft, R.string.measurement_older, all.getOrNull(index + 1), show)
            NeighbourAction(Icons.AutoMirrored.Filled.KeyboardArrowRight, R.string.measurement_newer, all.getOrNull(index - 1), show)
            HeaderAction(
                Icons.Outlined.Edit,
                stringResource(R.string.action_edit_measurement_desc, LocaleUtils.formatMoment(shown.measurement.timestamp)),
            ) {
                navController.navigate(Routes.measurementForm(shown.measurement.id, shown.measurement.userId))
            }
        },
    ) {
        AnimatedContent(
            targetState = shown,
            contentKey = { it.measurement.id },
            transitionSpec = {
                val direction = if (targetState.measurement.timestamp > initialState.measurement.timestamp) 1 else -1
                (fadeIn() + slideInHorizontally { direction * it / 12 }) togetherWith fadeOut()
            },
        ) { measurement ->
            Values(
                shown = measurement,
                previousTimestamp = all.getOrNull(all.indexOf(measurement) + 1)?.measurement?.timestamp,
                sharedViewModel = sharedViewModel,
                expandedTypeIds = expandedTypeIds,
                onToggle = { expandedTypeIds = if (it in expandedTypeIds) expandedTypeIds - it else expandedTypeIds + it },
            )
        }
    }
}

/** Leaves its place empty without a neighbour, so the other buttons stay where they are. */
@Composable
private fun NeighbourAction(icon: ImageVector, descriptionResId: Int, neighbour: AggregatedMeasurement?, onShow: (Int) -> Unit) {
    if (neighbour == null) Spacer(Modifier.size(48.dp))
    else HeaderAction(icon, stringResource(descriptionResId), MaterialTheme.colorScheme.primary) { onShow(neighbour.measurement.id) }
}

@Composable
private fun Values(
    shown: AggregatedMeasurement,
    previousTimestamp: Long?,
    sharedViewModel: SharedViewModel,
    expandedTypeIds: List<Int>,
    onToggle: (typeId: Int) -> Unit,
) {
    val userContext by sharedViewModel.userEvaluationContext.collectAsStateWithLifecycle()
    val (comments, values) = shown.enriched.valuesWithTrend
        .filter { it.currentValue.type.inputType !in NOT_LISTED }
        .partition { it.currentValue.type.key == MeasurementType.COMMENT }

    PageColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        RowGroup {
            (values + comments).forEach { entry ->
                val typeId = entry.currentValue.type.id
                key(typeId) {
                    ValueWithRange(
                        entry = entry,
                        measurement = shown.enriched.measurementWithValues,
                        userContext = userContext,
                        sharedViewModel = sharedViewModel,
                        isExpanded = typeId in expandedTypeIds,
                        onToggle = { onToggle(typeId) },
                    )
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            val style = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                previousTimestamp?.let {
                    stringResource(R.string.measurement_change_since, LocaleUtils.formatCompactDate(LocaleUtils.toLocalDate(it)))
                }.orEmpty(),
                style = style,
            )
            Text(sharedViewModel.sourceLabel(shown.measurement.source).orEmpty(), style = style)
        }
    }
}

/** Time and source stand around the list, the user is the selected one. */
private val NOT_LISTED = setOf(InputFieldType.DATE, InputFieldType.TIME, InputFieldType.USER, InputFieldType.SOURCE)

@Composable
private fun ValueWithRange(
    entry: ValueWithDifference,
    measurement: MeasurementWithValues,
    userContext: UserEvaluationContext?,
    sharedViewModel: SharedViewModel,
    isExpanded: Boolean,
    onToggle: () -> Unit,
) {
    val value = entry.currentValue
    val type = value.type
    val check = remember(entry, measurement, userContext) { sharedViewModel.checkValue(value, measurement, userContext) }
    val hasDetails = check?.evaluation != null || check?.missedRange != null
    var isPhotoOpen by rememberSaveable { mutableStateOf(false) }

    Column(Modifier.background(MaterialTheme.colorScheme.surfaceContainer)) {
        MeasurementValueRow(
            value = value,
            check = check,
            imageFile = sharedViewModel::imageFile,
            supporting = if (value.value.inherited) stringResource(R.string.value_inherited)
            else entry.difference?.let { LocaleUtils.formatChange(it, type.unit) },
            onClick = if (hasDetails) onToggle else null,
            onPhotoClick = { isPhotoOpen = true },
            trailing = {
                val rotation by animateFloatAsState(if (isExpanded) 180f else 0f)
                if (hasDetails) {
                    Icon(
                        imageVector = Icons.Default.KeyboardArrowDown,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp).rotate(rotation),
                    )
                } else {
                    Spacer(Modifier.size(20.dp))
                }
            },
        )
        AnimatedVisibility(visible = isExpanded && hasDetails) {
            ValueDetails(check, type, Modifier.padding(start = 72.dp, end = 16.dp, bottom = 12.dp))
        }
    }
    if (isPhotoOpen) {
        FullscreenImageViewer(
            file = sharedViewModel.imageFile(value.value.textValue),
            title = type.getDisplayName(LocalContext.current),
            type = type,
            onDismiss = { isPhotoOpen = false },
        )
    }
}

@Composable
private fun ValueDetails(check: ValueCheck?, type: MeasurementType, modifier: Modifier) {
    val evaluation = check?.evaluation
    val problem = when {
        check?.missedRange != null -> stringResource(R.string.eval_out_of_plausible_range, check.missedRange)
        evaluation?.state == EvaluationState.UNDEFINED -> stringResource(R.string.eval_no_age_band)
        else -> null
    }
    if (problem != null) Text(problem, modifier, style = MaterialTheme.typography.bodyMedium)
    else if (evaluation != null) RangeGauge(evaluation, type.unit, modifier)
}
