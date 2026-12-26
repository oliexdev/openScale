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
package com.health.openscale.ui.screen.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.health.openscale.R
import com.health.openscale.core.data.EvaluationState
import com.health.openscale.core.data.InputFieldType
import com.health.openscale.core.data.MeasurementType
import com.health.openscale.core.data.UnitType
import com.health.openscale.core.model.MeasurementValueWithType
import com.health.openscale.core.usecase.GoalProgress
import com.health.openscale.core.usecase.MeasurementEvaluationResult
import com.health.openscale.core.usecase.MeasurementQueryUseCases
import com.health.openscale.core.utils.LocaleUtils
import com.health.openscale.ui.components.MeasurementImageThumbnail
import com.health.openscale.ui.components.RoundMeasurementIcon
import com.health.openscale.ui.shared.SharedViewModel.ValueCheck
import com.health.openscale.ui.theme.evaluation
import java.io.File
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.math.abs

/** The round, coloured icon of a type, as it leads every row. */
@Composable
fun TypeIcon(type: MeasurementType, modifier: Modifier = Modifier, size: Dp = 40.dp) {
    RoundMeasurementIcon(
        icon = type.icon.resource,
        size = size - 18.dp,
        backgroundTint = Color(type.color),
        modifier = modifier,
    )
}

/** The value as text; photos have none. */
fun MeasurementValueWithType.displayText(computed: Boolean = false): String {
    number?.let { return LocaleUtils.formatMeasurement(it, type.unit, computed) }
    return when (type.inputType) {
        InputFieldType.TEXT -> value.textValue
        InputFieldType.DATE -> value.dateValue?.let {
            LocaleUtils.toLocalDate(it).format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))
        }
        InputFieldType.TIME -> value.dateValue?.let(LocaleUtils::formatTime)
        else -> null
    }.orEmpty()
}

/** Longer texts do not fit beside the name of their type and go below it. */
private const val MAX_INLINE_TEXT = 14

/**
 * One value of a measurement as a row of a [RowGroup].
 *
 * @param supporting second line, usually the change; long texts take its place.
 * @param onPhotoClick opens a photo in full size.
 */
@Composable
fun MeasurementValueRow(
    value: MeasurementValueWithType,
    check: ValueCheck?,
    imageFile: (String?) -> File?,
    modifier: Modifier = Modifier,
    supporting: String? = null,
    selected: Boolean = false,
    onClick: (() -> Unit)? = null,
    onPhotoClick: (() -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    val name = value.type.getDisplayName(LocalContext.current)
    val text = value.displayText()
    val isLongText = value.number == null && text.length > MAX_INLINE_TEXT
    val isPhoto = value.type.inputType == InputFieldType.IMAGE
    GroupRow(modifier = modifier, selected = selected, onClick = if (isPhoto) onPhotoClick else onClick) {
        TypeIcon(value.type)
        if (isLongText) {
            Column(Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.bodyLarge)
                Text(
                    text = highlightTags(text),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            RowLabel(name, supporting)
        }
        when {
            isPhoto -> MeasurementImageThumbnail(
                file = imageFile(value.value.textValue),
                contentDescription = stringResource(R.string.content_desc_photo, name),
            )
            !isLongText -> ValueWithMark(text, check)
        }
        trailing?.invoke(this)
    }
}

/** A value and the mark for its evaluation behind it; without a mark the space stays, so values line up. */
@Composable
fun ValueWithMark(
    text: String,
    check: ValueCheck?,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
    markSize: Dp = 10.dp,
) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(text, style = style, maxLines = 1)
        ValueMark(check, markSize)
    }
}

@Composable
fun ValueMark(check: ValueCheck?, size: Dp, modifier: Modifier = Modifier) {
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        when {
            check == null -> Unit
            check.missedRange == null -> EvaluationDot(check.state, size = size)
            else -> Icon(
                imageVector = Icons.Filled.Warning,
                contentDescription = stringResource(R.string.eval_out_of_plausible_range, check.missedRange),
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.requiredSize(size + 4.dp),
            )
        }
    }
}

/** Where a value lies: the normal zone always sits at the same place, only the zone it is in has a colour. */
@Composable
fun RangeGauge(evaluation: MeasurementEvaluationResult, unit: UnitType, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val low = evaluation.lowLimit.takeIf { it > 0f }
    val normalStart = if (low != null) 0.3f else 0f
    val normalEnd = if (low != null) 0.7f else 0.65f
    val zones = listOfNotNull(
        if (low != null) EvaluationState.LOW to normalStart else null,
        EvaluationState.NORMAL to normalEnd - normalStart,
        EvaluationState.HIGH to 1f - normalEnd,
    )
    val position = (normalStart + (normalEnd - normalStart) * (evaluation.value - (low ?: 0f)) / (evaluation.highLimit - (low ?: 0f)))
        .coerceIn(0.03f, 0.97f)

    Column(modifier) {
        Box(Modifier.fillMaxWidth().height(16.dp), contentAlignment = Alignment.CenterStart) {
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                zones.forEach { (state, share) ->
                    val color = colors.evaluation(state).takeIf { state == evaluation.state } ?: colors.outlineVariant
                    Box(Modifier.weight(share).height(6.dp).background(color, CircleShape))
                }
            }
            AtFraction(position) {
                Box(Modifier.size(16.dp).background(colors.surfaceContainer, CircleShape).padding(3.dp).background(colors.onSurface, CircleShape))
            }
        }
        Box(Modifier.fillMaxWidth()) {
            listOf(low to normalStart, evaluation.highLimit to normalEnd).forEach { (limit, fraction) ->
                if (limit != null) {
                    AtFraction(fraction) {
                        Text(
                            text = LocaleUtils.formatValueWithoutUnit(limit.toString(), unit),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

/** Centres [content] on a point of the available width. */
@Composable
private fun AtFraction(fraction: Float, content: @Composable () -> Unit) {
    Layout(content, Modifier.fillMaxWidth()) { measurables, constraints ->
        val placeable = measurables.single().measure(constraints.copy(minWidth = 0))
        layout(constraints.maxWidth, placeable.height) {
            placeable.placeRelative((constraints.maxWidth * fraction).toInt() - placeable.width / 2, 0)
        }
    }
}

/** "3.4 kg to go until 75 kg" */
@Composable
fun GoalProgress.statusText(): String {
    val target = LocaleUtils.formatValueForDisplay(goalValue.toString(), type.unit)
    return if (isReached) stringResource(R.string.overview_goal_reached, target)
    else stringResource(
        R.string.overview_goal_left,
        LocaleUtils.formatValueForDisplay(abs(remainingToGoal).toString(), type.unit),
        target,
    )
}

/** When the goal is reached if the trend goes on; empty once it is reached. */
@Composable
fun GoalProgress.dateText(): String = when {
    isReached -> ""
    expectedDate == null -> stringResource(R.string.overview_goal_no_date)
    else -> stringResource(R.string.overview_goal_date, expectedDate.format(LocaleUtils.dateFormatter("MMMy")))
}

/** [text] with its `#tags` drawn in the primary color. */
@Composable
fun highlightTags(text: String): AnnotatedString {
    val color = MaterialTheme.colorScheme.primary
    return remember(text, color) {
        buildAnnotatedString {
            append(text)
            MeasurementQueryUseCases.TAG_REGEX.findAll(text).forEach {
                addStyle(SpanStyle(color = color), it.range.first, it.range.last + 1)
            }
        }
    }
}
