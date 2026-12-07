/*
 * openScale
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

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import com.patrykandpatrick.vico.compose.cartesian.CartesianDrawingContext
import com.patrykandpatrick.vico.compose.cartesian.axis.HorizontalAxis
import com.patrykandpatrick.vico.compose.cartesian.data.CartesianValueFormatter
import com.patrykandpatrick.vico.compose.common.component.TextComponent
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.roundToLong

// Vico reports zoom-scaled spacing in pixels per x step. The model's x values are epoch days.
private val CartesianDrawingContext.daysPerPixel: Double
    get() = ranges.xStep / layerDimensions.xSpacing

private fun CartesianDrawingContext.dateScale(): ChartDateScale =
    chartDateScale(minOf(ranges.maxX - ranges.minX, layerBounds.width * daysPerPixel))

internal class ChartDateItemPlacer(
    private val label: TextComponent,
    private val formatter: CartesianValueFormatter,
) : HorizontalAxis.ItemPlacer by HorizontalAxis.ItemPlacer.aligned() {
    override fun getLabelValues(
        context: CartesianDrawingContext,
        visibleXRange: ClosedFloatingPointRange<Double>,
        fullXRange: ClosedFloatingPointRange<Double>,
        maxLabelWidth: Float,
    ): List<Double> = with(context) {
        val labelRange = maxOf(visibleXRange.start, fullXRange.start)..
            minOf(visibleXRange.endInclusive, fullXRange.endInclusive)
        dateScale().fittingTickDays(
            visibleDays = labelRange,
            dataDays = ranges.minX..ranges.maxX,
            estimatedGapDays = maxLabelWidth * daysPerPixel,
        ) { day ->
            val text = formatter.format(this, day, null)
            label.getWidth(this, text) * daysPerPixel
        }
    }
}

@Composable
internal fun rememberChartDateFormatter(): CartesianValueFormatter {
    val locale = LocalConfiguration.current.locales[0]
    return remember(locale) {
        val formatters = ChartDateScale.entries.associateWith {
            DateTimeFormatter.ofPattern(it.labelPattern, locale)
        }
        CartesianValueFormatter { context, value, _ ->
            val scale = (context as? CartesianDrawingContext)?.dateScale() ?: ChartDateScale.DAY
            formatters.getValue(scale).format(LocalDate.ofEpochDay(value.roundToLong()))
        }
    }
}
