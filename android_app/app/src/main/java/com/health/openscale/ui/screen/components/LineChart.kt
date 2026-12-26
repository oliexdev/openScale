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

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import com.health.openscale.core.data.EvaluationState
import com.health.openscale.core.service.TrendPoint
import com.health.openscale.ui.theme.evaluation
import kotlin.math.abs

/**
 * One curve of a [LineChart]. Curves share the time axis, each has its own value scale.
 *
 * @param points What the line runs through, oldest first.
 * @param measured Drawn as dots in addition, for a line that is smoothed.
 * @param deviation Half the height of a band around the line: the usual ups and downs.
 * @param projection End of the dashed line that continues the curve.
 * @param format Label for the highest, the lowest and the projected value.
 */
@Immutable
data class ChartSeries(
    val points: List<TrendPoint>,
    val color: Color,
    val measured: List<TrendPoint> = emptyList(),
    val deviation: Float? = null,
    val projection: TrendPoint? = null,
    val projectionLabel: String = "",
    val goal: Float? = null,
    val normalRange: ClosedFloatingPointRange<Float>? = null,
    val format: (Float) -> String,
)

/**
 * Calm line chart: nothing but the curve until a tap picks a reading, which brings up the extremes
 * and the dates. A second tap on the same reading lets go of it.
 *
 * @param onSelect Null for a chart that cannot be tapped; it always shows the extremes and dates.
 */
@Composable
fun LineChart(
    series: List<ChartSeries>,
    formatDate: (Long) -> String,
    contentDescription: String,
    modifier: Modifier = Modifier,
    selectedTime: Long? = null,
    onSelect: ((Long?) -> Unit)? = null,
    height: Dp = 184.dp,
) {
    val times = remember(series) { series.flatMap { s -> s.points.map { it.time } }.distinct().sorted() }
    if (times.isEmpty()) return
    val firstTime = times.first()
    val lastTime = maxOf(times.last(), series.maxOf { it.projection?.time ?: Long.MIN_VALUE })
    fun fraction(time: Long): Float =
        if (lastTime == firstTime) 0.5f else (time - firstTime).toFloat() / (lastTime - firstTime)

    val colors = MaterialTheme.colorScheme
    val measurer = rememberTextMeasurer()
    val valueStyle = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
    val dateStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.onSurfaceVariant)
    val labelAlpha by animateFloatAsState(if (selectedTime == null && onSelect != null) 0f else 1f)
    val reveal = remember { Animatable(0f) }
    LaunchedEffect(Unit) { reveal.animateTo(1f, tween(durationMillis = 600)) }

    Spacer(
        modifier
            .fillMaxWidth()
            .height(height)
            .semantics { this.contentDescription = contentDescription }
            .pointerInput(times, selectedTime) {
                if (onSelect != null) detectTapGestures { tap ->
                    val nearest = times.minBy { abs(fraction(it) * size.width - tap.x) }
                    onSelect(nearest.takeIf { it != selectedTime })
                }
            }
            .drawWithCache {
                // Room for a value above the curve, and for a value and the dates below it.
                val lineHeight = valueStyle.lineHeight.toPx()
                val top = 8.dp.toPx() + lineHeight
                val bottom = size.height - 8.dp.toPx() - 2 * lineHeight
                fun x(time: Long) = fraction(time) * size.width
                val curves = series.filter { it.points.isNotEmpty() }.map { s ->
                    val scale = ValueScale(s, top, bottom)
                    fun at(point: TrendPoint) = Offset(x(point.time), scale.y(point.value))
                    val path = Path().apply {
                        s.points.forEachIndexed { index, point ->
                            val position = at(point)
                            if (index == 0) moveTo(position.x, position.y) else lineTo(position.x, position.y)
                        }
                    }
                    val band = s.deviation?.let { deviation ->
                        Path().apply {
                            s.points.forEachIndexed { index, point ->
                                val y = scale.y(point.value + deviation)
                                if (index == 0) moveTo(x(point.time), y) else lineTo(x(point.time), y)
                            }
                            s.points.asReversed().forEach { lineTo(x(it.time), scale.y(it.value - deviation)) }
                            close()
                        }
                    }
                    Curve(s, scale, path, band, ::at)
                }
                val dates = listOf(firstTime, lastTime).distinct().map { measurer.measure(formatDate(it), dateStyle) }
                val stroke = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)

                onDrawBehind {
                    curves.forEach { it.drawReferences(this, colors.primary, colors.evaluation(EvaluationState.NORMAL)!!) }
                    if (selectedTime != null) {
                        drawLine(colors.outline, Offset(x(selectedTime), 0f), Offset(x(selectedTime), bottom + top / 2), 1.dp.toPx())
                    }
                    clipRect(left = -stroke.width, top = 0f, right = size.width * reveal.value + stroke.width, bottom = size.height) {
                        curves.forEach { curve ->
                            curve.band?.let { drawPath(it, curve.series.color, alpha = 0.18f) }
                            // Years of daily readings get smaller dots, so the line stays visible.
                            val dotRadius = (size.width / curve.series.measured.size.coerceAtLeast(1)).coerceIn(1.5.dp.toPx(), 3.dp.toPx())
                            val dotAlpha = if (curve.band == null) 1f else 0.5f
                            curve.series.measured.forEach { drawCircle(curve.series.color, dotRadius, curve.at(it), dotAlpha) }
                            drawPath(curve.path, curve.series.color, style = stroke)
                        }
                    }
                    if (reveal.value < 1f) return@onDrawBehind

                    val labelAreas = mutableListOf<Rect>()
                    curves.forEach { curve ->
                        curve.series.projection?.let { end ->
                            val start = curve.at(curve.series.points.last())
                            val stop = curve.at(end)
                            drawLine(
                                color = curve.series.color,
                                start = start,
                                end = stop,
                                strokeWidth = stroke.width,
                                cap = StrokeCap.Round,
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 7.dp.toPx())),
                            )
                            val label = measurer.measure(curve.series.projectionLabel, valueStyle.copy(color = curve.series.color))
                            drawLabel(label, stop, below = stop.y > start.y, labelAreas, background = colors.surface)
                        }
                        val marked = if (selectedTime == null) curve.series.points.last()
                        else curve.series.points.find { it.time == selectedTime }
                        if (marked != null) drawCircle(curve.series.color, 6.dp.toPx(), curve.at(marked))
                    }

                    if (labelAlpha > 0f) {
                        curves.forEach { curve ->
                            val readings = curve.series.measured.ifEmpty { curve.series.points }
                            val highest = readings.maxBy { it.value }
                            val lowest = readings.minBy { it.value }
                            listOfNotNull(highest, lowest.takeIf { it.value < highest.value }).forEach { point ->
                                val label = measurer.measure(curve.series.format(point.value), valueStyle.copy(color = curve.series.color))
                                drawLabel(label, curve.at(point), below = point !== highest, labelAreas, background = colors.surface, alpha = labelAlpha)
                            }
                        }
                        val dateY = size.height - dates.first().size.height
                        drawText(dates.first(), topLeft = Offset(0f, dateY), alpha = labelAlpha)
                        if (dates.size > 1) {
                            drawText(dates.last(), topLeft = Offset(size.width - dates.last().size.width, dateY), alpha = labelAlpha)
                        }
                    }
                }
            }
    )
}

private class Curve(
    val series: ChartSeries,
    private val scale: ValueScale,
    val path: Path,
    val band: Path?,
    val at: (TrendPoint) -> Offset,
) {
    fun drawReferences(scope: DrawScope, goalColor: Color, rangeColor: Color) = with(scope) {
        series.normalRange?.let { range ->
            val upper = scale.y(range.endInclusive.coerceIn(scale.low, scale.high))
            val lower = scale.y(range.start.coerceIn(scale.low, scale.high))
            if (lower > upper) drawRect(rangeColor, Offset(0f, upper), Size(size.width, lower - upper), alpha = 0.14f)
        }
        series.goal?.let { goal ->
            val y = scale.y(goal)
            drawLine(
                color = goalColor,
                start = Offset(0f, y),
                end = Offset(size.width, y),
                strokeWidth = 1.5.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 5.dp.toPx())),
            )
        }
    }
}

/** Fits a curve with everything drawn along it into the height between [top] and [bottom]. */
private class ValueScale(series: ChartSeries, private val top: Float, private val bottom: Float) {
    val low: Float
    val high: Float

    init {
        val values = (series.points + series.measured).map { it.value }
        val deviation = series.deviation ?: 0f
        val least = minOf(values.min(), series.points.minOf { it.value } - deviation)
        val most = maxOf(values.max(), series.points.maxOf { it.value } + deviation)
        // Without this floor a week of 100 g ups and downs would look like a roller coaster.
        val room = (abs(least + most) / 2 * MIN_RELATIVE_RANGE - (most - least)).coerceAtLeast(0f) / 2
        val padding = if (room == 0f && most == least) 1f else room
        val references = listOfNotNull(series.goal, series.projection?.value)
        low = minOf(least - padding, references.minOrNull() ?: Float.MAX_VALUE)
        high = maxOf(most + padding, references.maxOrNull() ?: -Float.MAX_VALUE)
    }

    fun y(value: Float): Float = bottom - (bottom - top) * (value - low) / (high - low)

    private companion object {
        const val MIN_RELATIVE_RANGE = 0.035f
    }
}

/**
 * Text above or below a point, kept inside the chart and outlined so a line behind it does not hurt.
 * Moves to the other side, or stays away, where it would cover one of the labels in [areas].
 */
private fun DrawScope.drawLabel(
    text: TextLayoutResult,
    point: Offset,
    below: Boolean,
    areas: MutableList<Rect>,
    background: Color,
    alpha: Float = 1f,
) {
    val gap = 8.dp.toPx()
    val left = (point.x - text.size.width / 2).coerceIn(0f, (size.width - text.size.width).coerceAtLeast(0f))
    val area = listOf(below, !below)
        .map { Rect(Offset(left, if (it) point.y + gap else point.y - gap - text.size.height), text.size.toSize()) }
        .firstOrNull { area -> areas.none { it.overlaps(area) } }
        ?: return
    areas += area
    drawText(text, background, area.topLeft, alpha, drawStyle = Stroke(4.dp.toPx(), join = StrokeJoin.Round))
    drawText(text, topLeft = area.topLeft, alpha = alpha, drawStyle = Fill)
}
