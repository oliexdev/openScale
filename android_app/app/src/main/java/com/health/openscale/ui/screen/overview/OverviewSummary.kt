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
package com.health.openscale.ui.screen.overview

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.health.openscale.R
import com.health.openscale.core.data.EvaluationState
import com.health.openscale.core.data.InputFieldType
import com.health.openscale.core.data.Trend
import com.health.openscale.core.data.UnitType
import com.health.openscale.core.model.MeasurementWithValues
import com.health.openscale.core.model.UserEvaluationContext
import com.health.openscale.core.model.ValueWithDifference
import com.health.openscale.core.usecase.GoalProgress
import com.health.openscale.core.utils.LocaleUtils
import com.health.openscale.ui.components.InheritedValueIcon
import com.health.openscale.ui.screen.components.MeasurementTypeIconBadge
import com.health.openscale.ui.screen.components.cookieShape
import com.health.openscale.ui.screen.components.overshootText
import com.health.openscale.ui.shared.SharedViewModel
import com.health.openscale.ui.theme.card
import com.health.openscale.ui.theme.success
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

/** The value as a number, or null for texts, dates, photos and the like. */
internal val ValueWithDifference.numericValue: Float?
    get() = when (currentValue.type.inputType) {
        InputFieldType.FLOAT -> currentValue.value.floatValue
        InputFieldType.INT   -> currentValue.value.intValue?.toFloat()
        else                 -> null
    }

/**
 * Reduces [points] (time to value, oldest first) to at most [maxPoints] by averaging equal time
 * slices, and scales them to 0..1 in both directions with y pointing down. Empty when there is no
 * line to draw.
 */
internal fun sparklinePoints(points: List<Pair<Long, Float>>, maxPoints: Int = 60): List<Offset> {
    if (points.size < 2) return emptyList()
    val start = points.first().first
    val span  = points.last().first - start
    if (span <= 0L) return emptyList()

    val reduced = if (points.size <= maxPoints) points else points
        .groupBy { (time, _) -> ((time - start) * (maxPoints - 1) / span).toInt() }
        .values
        .map { slice -> slice.map { it.first }.average().toLong() to slice.map { it.second }.average().toFloat() }

    val min   = reduced.minOf { it.second }
    val range = reduced.maxOf { it.second } - min
    return reduced.map { (time, value) ->
        Offset(
            x = (time - start).toFloat() / span,
            y = if (range > 0f) 1f - (value - min) / range else 0.5f,
        )
    }
}

/** What the evaluation says about a value, in words. Null when there is nothing to say. */
@Composable
private fun evaluationLabel(
    sharedViewModel: SharedViewModel,
    value: ValueWithDifference,
    userEvaluationContext: UserEvaluationContext?,
    measurement: MeasurementWithValues,
): Pair<String, Color>? {
    val type    = value.currentValue.type
    val numeric = value.numericValue ?: return null
    val state = remember(value, userEvaluationContext, measurement) {
        userEvaluationContext?.let {
            sharedViewModel.evaluateMeasurement(type, numeric, it, measurement)?.state
        }
    }
    val plausible = remember(type, measurement) { sharedViewModel.plausibleRangeFor(type, measurement) }

    return when {
        state == EvaluationState.UNDEFINED || (plausible != null && numeric !in plausible) ->
            stringResource(R.string.evaluation_state_check) to MaterialTheme.colorScheme.error
        state == EvaluationState.LOW ->
            stringResource(R.string.evaluation_state_low) to MaterialTheme.colorScheme.tertiary
        state == EvaluationState.HIGH ->
            stringResource(R.string.evaluation_state_high) to MaterialTheme.colorScheme.tertiary
        state == EvaluationState.NORMAL ->
            stringResource(R.string.evaluation_state_normal) to MaterialTheme.colorScheme.success
        else -> null
    }
}

/** Change against the previous entry. Empty for a value that was only carried over from it. */
@Composable
private fun ChangeText(value: ValueWithDifference, isAverage: Boolean, large: Boolean = false) {
    val difference = value.difference ?: return
    if (value.trend == Trend.NOT_APPLICABLE || (value.currentValue.value.inherited && !isAverage)) return
    Row(verticalAlignment = Alignment.CenterVertically) {
        val icon = when (value.trend) {
            Trend.UP   -> Icons.Filled.ArrowUpward
            Trend.DOWN -> Icons.Filled.ArrowDownward
            else       -> null
        }
        if (icon != null) {
            // The sign in the text already says it.
            Icon(icon, contentDescription = null, modifier = Modifier.size(if (large) 18.dp else 12.dp))
            Spacer(Modifier.size(3.dp))
        }
        Text(
            text = LocaleUtils.formatValueForDisplay(
                value       = difference.toString(),
                unit        = value.currentValue.type.unit,
                includeSign = value.trend != Trend.NONE,
            ),
            style    = if (large) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodySmall,
            maxLines = 1,
        )
    }
}

/**
 * The overview's headline: the latest value of the main measurement type, its course over the
 * selected time range and, if there is one, the progress towards its goal.
 */
@Composable
internal fun OverviewHeroCard(
    sharedViewModel: SharedViewModel,
    value: ValueWithDifference,
    measurement: MeasurementWithValues,
    dateLabel: String,
    isAverage: Boolean,
    history: List<Pair<Long, Float>>,
    userEvaluationContext: UserEvaluationContext?,
    goalProgress: GoalProgress?,
    onClick: () -> Unit,
    onGoalClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val type       = value.currentValue.type
    val evaluation = evaluationLabel(sharedViewModel, value, userEvaluationContext, measurement)
    val number     = LocaleUtils.formatValueWithoutUnit(value.numericValue.toString(), type.unit)
    val points     = remember(history) { sparklinePoints(history) }

    Card(
        onClick  = onClick,
        modifier = modifier.fillMaxWidth(),
        shape    = RoundedCornerShape(36.dp),
        colors   = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
    ) {
        Box {
            Box(Modifier.matchParentSize()) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = 112.dp, y = (-96).dp)
                        .size(330.dp)
                        .clip(cookieShape(lobes = 9, depth = 0.12f))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f))
                )
            }
            Column(Modifier.padding(horizontal = 22.dp, vertical = 20.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text       = type.getDisplayName(LocalContext.current),
                            style      = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(dateLabel, style = MaterialTheme.typography.bodyMedium)
                    }
                    evaluation?.let { (label, _) ->
                        Text(label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                    }
                }
                Row {
                    Text(
                        text          = if (isAverage) "⌀ $number" else number,
                        modifier      = Modifier.weight(1f, fill = false).alignByBaseline(),
                        autoSize      = TextAutoSize.StepBased(minFontSize = 32.sp, maxFontSize = 104.sp),
                        style         = MaterialTheme.typography.displayLarge.copy(lineHeight = 1.1.em),
                        fontWeight    = FontWeight.Bold,
                        letterSpacing = (-0.03).em,
                        maxLines      = 1,
                    )
                    // Stones and pounds already carry their units in the number.
                    if (type.unit != UnitType.ST) {
                        Text(
                            text       = " ${type.unit.displayName}",
                            modifier   = Modifier.alignByBaseline(),
                            style      = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    if (value.currentValue.value.inherited && !isAverage) InheritedValueIcon()
                }
                ChangeText(value, isAverage, large = true)

                if (points.isNotEmpty()) {
                    Spacer(Modifier.height(12.dp))
                    Sparkline(points, Modifier.fillMaxWidth().height(84.dp))
                    Spacer(Modifier.height(4.dp))
                    SplitRow(
                        start = LocaleUtils.formatCompactDate(LocaleUtils.toLocalDate(history.first().first)),
                        end   = LocaleUtils.formatCompactDate(LocaleUtils.toLocalDate(history.last().first)),
                    )
                }

                if (goalProgress != null) {
                    Spacer(Modifier.height(12.dp))
                    HeroGoal(
                        progress = goalProgress,
                        modifier = Modifier
                            // Only a little: the texts start right at the edges.
                            .clip(RoundedCornerShape(4.dp))
                            .clickable(onClick = onGoalClick)
                            .padding(vertical = 4.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun HeroGoal(progress: GoalProgress, modifier: Modifier = Modifier) {
    fun format(value: Float, signed: Boolean = false) =
        LocaleUtils.formatValueForDisplay(value.toString(), progress.type.unit, includeSign = signed)

    val daysToTarget = progress.daysToTarget
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = if (progress.inGoalSince != null) overshootText(progress, ::format)
                else stringResource(R.string.progress_remaining_to_go, format(abs(progress.remainingToGoal))),
                modifier   = Modifier.weight(1f),
                style      = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                maxLines   = 1,
                overflow   = TextOverflow.Ellipsis,
            )
            Text(
                text = when {
                    progress.inGoalSince != null -> stringResource(
                        R.string.progress_held_for,
                        LocaleUtils.formatElapsed(progress.inGoalSince, progress.today),
                    )
                    daysToTarget != null && daysToTarget > 0 -> stringResource(
                        R.string.progress_time_left,
                        LocaleUtils.formatDays(daysToTarget),
                        LocaleUtils.formatCompactDate(progress.today.plusDays(daysToTarget.toLong())),
                    )
                    else -> ""
                },
                style     = MaterialTheme.typography.bodySmall,
                textAlign = TextAlign.End,
            )
        }
        progress.goalFraction?.let { fraction ->
            val description = stringResource(
                R.string.content_description_goal_progress, (fraction * 100f).roundToInt()
            )
            WavyProgress(
                fraction = fraction,
                modifier = Modifier.fillMaxWidth().height(14.dp).semantics {
                    contentDescription = description
                },
            )
        }
        SplitRow(start = format(progress.startValue), end = format(progress.goalValue))
    }
}

@Composable
private fun SplitRow(start: String, end: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(start, style = MaterialTheme.typography.labelMedium)
        Text(end, style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun Sparkline(points: List<Offset>, modifier: Modifier = Modifier) {
    val color = LocalContentColor.current
    Canvas(modifier) {
        // Room for the dot, which is the widest part of the line.
        val inset = 7.dp.toPx()
        fun position(p: Offset) = Offset(
            x = inset + p.x * (size.width - 2 * inset),
            y = inset + p.y * (size.height - 2 * inset),
        )
        val path = Path()
        points.map(::position).forEachIndexed { i, p ->
            if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
        }
        drawPath(path, color, style = Stroke(4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawCircle(color, radius = inset, center = position(points.last()))
    }
}

/** Material's wavy progress bar, which is internal in the stable releases. */
@Composable
private fun WavyProgress(fraction: Float, modifier: Modifier = Modifier) {
    val color = MaterialTheme.colorScheme.primary
    val track = LocalContentColor.current.copy(alpha = 0.3f)
    val rtl   = LocalLayoutDirection.current == LayoutDirection.Rtl
    Canvas(modifier.graphicsLayer { scaleX = if (rtl) -1f else 1f }) {
        val stroke     = 5.dp.toPx()
        val wavelength = 26.dp.toPx()
        val amplitude  = (size.height - stroke) / 2
        val start      = stroke / 2
        val end        = size.width - stroke / 2
        val split      = start + (end - start) * fraction.coerceIn(0f, 1f)
        val trackStart = split + 2 * stroke

        if (trackStart < end) {
            drawLine(track, Offset(trackStart, center.y), Offset(end, center.y), stroke, StrokeCap.Round)
        }
        val wave = Path().apply {
            moveTo(start, center.y)
            var x = start
            while (x < split) {
                x = minOf(x + 2.dp.toPx(), split)
                lineTo(x, center.y - amplitude * sin(2 * PI.toFloat() * (x - start) / wavelength))
            }
        }
        drawPath(wave, color, style = Stroke(stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

/** The pinned values next to the headline, two per row. */
@Composable
internal fun OverviewValueGrid(
    sharedViewModel: SharedViewModel,
    values: List<ValueWithDifference>,
    measurement: MeasurementWithValues,
    isAverage: Boolean,
    userEvaluationContext: UserEvaluationContext?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val rows = values.chunked(2)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        rows.forEachIndexed { rowIndex, row ->
            Row(
                modifier              = Modifier.height(IntrinsicSize.Max),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                row.forEachIndexed { column, value ->
                    // Only the corners on the outside of the group are fully rounded.
                    fun corner(top: Boolean, start: Boolean) =
                        if ((if (top) rowIndex == 0 else rowIndex == rows.lastIndex) &&
                            (if (start) column == 0 else column == row.lastIndex)
                        ) 28.dp else 10.dp
                    ValueTile(
                        sharedViewModel       = sharedViewModel,
                        value                 = value,
                        measurement           = measurement,
                        isAverage             = isAverage,
                        userEvaluationContext = userEvaluationContext,
                        shape = RoundedCornerShape(
                            topStart    = corner(top = true, start = true),
                            topEnd      = corner(top = true, start = false),
                            bottomStart = corner(top = false, start = true),
                            bottomEnd   = corner(top = false, start = false),
                        ),
                        onClick  = onClick,
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                    )
                }
            }
        }
    }
}

@Composable
private fun ValueTile(
    sharedViewModel: SharedViewModel,
    value: ValueWithDifference,
    measurement: MeasurementWithValues,
    isAverage: Boolean,
    userEvaluationContext: UserEvaluationContext?,
    shape: Shape,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val type       = value.currentValue.type
    val evaluation = evaluationLabel(sharedViewModel, value, userEvaluationContext, measurement)
    val text       = LocaleUtils.formatValueForDisplay(value.numericValue.toString(), type.unit)

    Card(
        onClick  = onClick,
        modifier = modifier,
        shape    = shape,
        colors   = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.card),
    ) {
        Column(
            modifier            = Modifier.fillMaxHeight().padding(14.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                MeasurementTypeIconBadge(type, size = 22.dp)
                Spacer(Modifier.size(10.dp))
                Text(
                    text     = type.getDisplayName(LocalContext.current),
                    style    = MaterialTheme.typography.titleSmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text       = if (isAverage) "⌀ $text" else text,
                    modifier   = Modifier.weight(1f, fill = false),
                    autoSize   = TextAutoSize.StepBased(minFontSize = 14.sp, maxFontSize = 28.sp),
                    style      = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines   = 1,
                )
                if (value.currentValue.value.inherited && !isAverage) InheritedValueIcon()
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { ChangeText(value, isAverage) }
                evaluation?.let { (label, color) ->
                    Text(
                        text       = label,
                        style      = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color      = color,
                        maxLines   = 1,
                    )
                }
            }
        }
    }
}
