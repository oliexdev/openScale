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
package com.health.openscale.ui.screen.insights

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.icu.text.MeasureFormat
import android.icu.util.Measure
import android.icu.util.MeasureUnit
import android.os.ParcelFileDescriptor
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.VectorGroup
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.compose.ui.graphics.vector.toPath
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.graphics.createBitmap
import com.health.openscale.R
import com.health.openscale.core.data.AggregationLevel
import com.health.openscale.core.data.EvaluationState
import com.health.openscale.core.data.IconResource
import com.health.openscale.core.data.MeasurementType
import com.health.openscale.core.data.TimeRangeFilter
import com.health.openscale.core.data.Trend
import com.health.openscale.core.data.UnitType
import com.health.openscale.core.data.User
import com.health.openscale.core.facade.SettingsPreferenceKeys
import com.health.openscale.core.model.AggregatedMeasurement
import com.health.openscale.core.model.MeasurementWithValues
import com.health.openscale.core.utils.LocaleUtils
import com.health.openscale.core.utils.LogManager
import com.health.openscale.ui.screen.components.AppPage
import com.health.openscale.ui.screen.components.OptionSheet
import com.health.openscale.ui.screen.components.PageColumn
import com.health.openscale.ui.screen.components.PrimaryButton
import com.health.openscale.ui.screen.components.RowGroup
import com.health.openscale.ui.screen.components.TonalButton
import com.health.openscale.ui.screen.components.UserAvatar
import com.health.openscale.ui.screen.components.ValueRow
import com.health.openscale.ui.screen.components.rangeTitle
import com.health.openscale.ui.screen.components.shareFile
import com.health.openscale.ui.shared.SharedViewModel
import com.health.openscale.ui.shared.SharedViewModel.PageFilter
import com.health.openscale.ui.theme.normalLight
import com.health.openscale.ui.theme.warningLight
import java.io.File
import java.io.OutputStream
import java.time.Instant
import java.time.LocalDate
import java.time.Period
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class ReportTable(@param:StringRes val labelResId: Int, val level: AggregationLevel?) {
    NONE(R.string.report_table_none, null),
    MONTH(R.string.report_table_month, AggregationLevel.MONTH),
    WEEK(R.string.report_table_week, AggregationLevel.WEEK),
    ALL(R.string.report_table_all, AggregationLevel.NONE),
}

class MeasurementReportData(
    val user: User,
    /** Raw measurements of the period, oldest first. */
    val measurements: List<MeasurementWithValues>,
    /** The types chosen for the report, in display order. */
    val types: List<MeasurementType>,
    val table: ReportTable,
    /** Rows for [table], oldest first. */
    val tableRows: List<AggregatedMeasurement>,
    /** Evaluation per table row index and type id, as the table screen shows it. */
    val evaluations: Map<Pair<Int, Int>, EvaluationState> = emptyMap(),
)

// ── Page ────────────────────────────────────────────────────────────────────────────────────

private class Report(val file: File, val firstPage: Bitmap)

/** Progress report as a PDF to save or to share, with a preview of its first page. */
@Composable
fun ReportScreen(sharedViewModel: SharedViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    val users by sharedViewModel.allUsers.collectAsState()
    val selectedUser by sharedViewModel.selectedUser.collectAsState()
    val types by sharedViewModel.measurementTypes.collectAsState()
    val insightsFilter by remember { sharedViewModel.pageFilter(SettingsPreferenceKeys.INSIGHTS_SCREEN_CONTEXT) }
        .collectAsState(null)
    var pickedUser by remember { mutableStateOf<User?>(null) }
    var pickedRange by rememberSaveable { mutableStateOf<TimeRangeFilter?>(null) }
    var table by rememberSaveable { mutableStateOf(ReportTable.MONTH) }
    var openChoice by remember { mutableStateOf<ReportChoice?>(null) }

    val user = pickedUser ?: selectedUser
    val filter = pickedRange?.let { range ->
        val (start, end) = range.resolveBounds(0, 0)
        PageFilter(range, start, end)
    } ?: insightsFilter
    var isEmpty by remember { mutableStateOf(false) }
    val report by produceState<Report?>(null, user, filter, table, types) {
        value = null
        if (user == null || filter == null || types.isEmpty()) return@produceState
        val measurements = sharedViewModel.reportMeasurements(user, filter.copy(level = AggregationLevel.NONE))
        isEmpty = measurements.isEmpty()
        if (isEmpty) return@produceState
        value = runCatching { createReport(context, sharedViewModel, user, filter, table, types, measurements) }
            .onFailure {
                if (it is CancellationException) throw it
                LogManager.e("ReportScreen", "Report generation failed", it)
                sharedViewModel.showSnackbar(messageResId = R.string.report_error)
            }
            .getOrNull()
    }
    val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(MIME_PDF)) { uri ->
        val file = report?.file
        if (uri != null && file != null) sharedViewModel.saveFileTo(file, uri)
    }

    AppPage(title = stringResource(R.string.report_action), onBack = onBack) {
        PageColumn {
            ReportPreview(report, isEmpty)
            RowGroup {
                if (users.size > 1) {
                    ValueRow(
                        title = stringResource(R.string.measurement_type_user),
                        value = user?.name,
                        onClick = { openChoice = ReportChoice.USER },
                    )
                }
                ValueRow(
                    title = stringResource(R.string.filter_section_time_range),
                    value = filter?.rangeTitle(),
                    onClick = { openChoice = ReportChoice.RANGE },
                )
                ValueRow(
                    title = stringResource(R.string.report_label_table),
                    value = stringResource(table.labelResId),
                    onClick = { openChoice = ReportChoice.TABLE },
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TonalButton(
                    text = stringResource(R.string.report_save),
                    enabled = report != null,
                    onClick = { report?.let { saveLauncher.launch(it.file.name) } },
                    modifier = Modifier.weight(1f),
                )
                PrimaryButton(
                    text = stringResource(R.string.report_share_action),
                    enabled = report != null,
                    onClick = { report?.let { context.shareFile(it.file, MIME_PDF) } },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }

    val closeChoice = { openChoice = null }
    when (openChoice) {
        ReportChoice.USER -> OptionSheet(
            title = stringResource(R.string.measurement_type_user),
            options = users,
            selected = user,
            onSelect = { pickedUser = it },
            onDismiss = closeChoice,
            label = { it.name },
            leading = { UserAvatar(it) },
        )
        ReportChoice.RANGE -> OptionSheet(
            title = stringResource(R.string.filter_section_time_range),
            options = TimeRangeFilter.entries - TimeRangeFilter.CUSTOM,
            selected = filter?.range,
            onSelect = { pickedRange = it },
            onDismiss = closeChoice,
            label = { stringResource(it.displayNameResId) },
        )
        ReportChoice.TABLE -> OptionSheet(
            title = stringResource(R.string.report_label_table),
            options = ReportTable.entries,
            selected = table,
            onSelect = { table = it },
            onDismiss = closeChoice,
            label = { stringResource(it.labelResId) },
        )
        null -> Unit
    }
}

private enum class ReportChoice { USER, RANGE, TABLE }

private const val MIME_PDF = "application/pdf"

@Composable
private fun ReportPreview(report: Report?, isEmpty: Boolean) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainer, MaterialTheme.shapes.extraLarge)
            .padding(20.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.widthIn(max = 280.dp).aspectRatio(PAGE_W / PAGE_H), contentAlignment = Alignment.Center) {
            if (isEmpty) {
                Text(stringResource(R.string.history_no_data), textAlign = TextAlign.Center)
            } else {
                Crossfade(report) { shown ->
                    if (shown == null) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                    } else Image(
                        bitmap = shown.firstPage.asImageBitmap(),
                        contentDescription = stringResource(R.string.report_title),
                        modifier = Modifier.fillMaxSize().shadow(2.dp),
                    )
                }
            }
        }
    }
}

private suspend fun createReport(
    context: Context,
    sharedViewModel: SharedViewModel,
    user: User,
    filter: PageFilter,
    table: ReportTable,
    allTypes: List<MeasurementType>,
    measurements: List<AggregatedMeasurement>,
): Report = withContext(Dispatchers.Default) {
    val raw = measurements.map { it.enriched.measurementWithValues }
    val present = raw.flatMap { m -> m.values.map { it.type.id } }.toSet()
    // What the user sees on the overview, too.
    val types = allTypes.filter {
        it.id in present && it.isEnabled && it.isNumeric && (it.isPinned || it.key == MeasurementType.WEIGHT)
    }
    val rows = table.level?.let { sharedViewModel.reportMeasurements(user, filter.copy(level = it)) }.orEmpty()
    val userContext = sharedViewModel.evaluationContextOf(user)
    val evaluations = buildMap {
        rows.forEachIndexed { index, row ->
            val measurement = row.enriched.measurementWithValues
            types.forEach { type ->
                val state = measurement.valueOf(type.id)?.let { sharedViewModel.checkValue(it, measurement, userContext) }?.state
                if (state != null && state != EvaluationState.UNDEFINED) put(index to type.id, state)
            }
        }
    }
    val file = writeMeasurementReport(context, MeasurementReportData(user, raw, types, table, rows, evaluations))
    Report(file, renderFirstPage(file))
}

private fun renderFirstPage(pdf: File): Bitmap =
    ParcelFileDescriptor.open(pdf, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
        PdfRenderer(descriptor).use { renderer ->
            renderer.openPage(0).use { page ->
                createBitmap((PAGE_W * PREVIEW_SCALE).toInt(), (PAGE_H * PREVIEW_SCALE).toInt()).apply {
                    eraseColor(Color.WHITE)
                    page.render(this, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                }
            }
        }
    }

private const val PREVIEW_SCALE = 2

// ── PDF ─────────────────────────────────────────────────────────────────────────────────────

private const val PAGE_W = 595f // A4 in PostScript points
private const val PAGE_H = 842f
private const val MARGIN = 40f
private const val CONTENT_W = PAGE_W - 2 * MARGIN
private const val FOOTER_TOP = PAGE_H - 40f
private const val DOT_COL = 9f
private const val MAX_TABLE_TYPES = 8

private val INK = 0xFF1A1C1E.toInt()
private val INK_2 = 0xFF5B6168.toInt()
private val INK_3 = 0xFF8C9298.toInt()
private val BRAND = 0xFF1B6585.toInt()
private val BRAND_TINT = 0xFFEAF4FA.toInt()
private val RULE = 0xFFDCE1E6.toInt()
private val ZEBRA = 0xFFF5F7F9.toInt()
private val ICON_INK = 0xFF000000.toInt()


/** Renders the report into the cache and returns the file. */
private fun reportFileName() = "openScale_report_${LocalDate.now()}.pdf"

fun writeMeasurementReport(context: Context, data: MeasurementReportData): File {
    val dir = File(context.cacheDir, "reports").apply { mkdirs() }
    dir.listFiles()?.forEach { it.delete() }
    val file = File(dir, reportFileName())
    // The first pass only counts pages, so the footer can say "page x of y".
    val pages = renderReport(context, data, totalPages = 0, out = null)
    file.outputStream().use { renderReport(context, data, pages, it) }
    return file
}

private fun renderReport(context: Context, data: MeasurementReportData, totalPages: Int, out: OutputStream?): Int {
    val doc = PdfDocument()
    try {
        val today = LocaleUtils.dateFormatter("yMMMd").format(LocalDate.now())
        val pen = Pen(doc, context, totalPages, context.getString(R.string.report_footer, today))
        pen.newPage()
        drawHeader(pen, data, today)
        drawCards(pen, data)
        if (data.table != ReportTable.NONE && data.tableRows.isNotEmpty()) drawTable(pen, data)
        pen.finish()
        out?.let { doc.writeTo(it) }
        return pen.pageNo
    } finally {
        doc.close()
    }
}

private class Pen(
    private val doc: PdfDocument,
    val context: Context,
    private val totalPages: Int,
    private val footerText: String,
) {
    var pageNo = 0
        private set
    private var page: PdfDocument.Page? = null
    val canvas: Canvas get() = page!!.canvas
    var y = MARGIN

    fun newPage() {
        page?.let { closePage(it) }
        pageNo++
        page = doc.startPage(PdfDocument.PageInfo.Builder(PAGE_W.toInt(), PAGE_H.toInt(), pageNo).create())
        y = MARGIN
    }

    fun finish() {
        page?.let { closePage(it) }
        page = null
    }

    fun fits(height: Float) = y + height <= FOOTER_TOP - 14f

    private fun closePage(p: PdfDocument.Page) {
        val c = p.canvas
        c.drawLine(MARGIN, FOOTER_TOP, PAGE_W - MARGIN, FOOTER_TOP, stroke(RULE, 0.5f))
        c.drawText(footerText, MARGIN, FOOTER_TOP + 14f, text(7.5f, INK_3))
        if (totalPages > 0) {
            c.drawText(
                context.getString(R.string.report_page, pageNo, totalPages),
                PAGE_W - MARGIN, FOOTER_TOP + 14f, text(7.5f, INK_3, align = Paint.Align.RIGHT),
            )
        }
        doc.finishPage(p)
    }
}

// ── Sections ────────────────────────────────────────────────────────────────────────────────

private fun drawHeader(pen: Pen, data: MeasurementReportData, today: String) {
    val c = pen.canvas
    val ctx = pen.context
    c.drawRect(0f, 0f, PAGE_W, 6f, fill(BRAND))

    var y = MARGIN + 6f
    c.drawText("OPENSCALE", MARGIN, y, text(8f, BRAND, weight = 700, spacing = 0.2f))
    c.drawText(today, PAGE_W - MARGIN, y, text(8f, INK_3, align = Paint.Align.RIGHT))
    y += 28f
    c.drawText(ctx.getString(R.string.report_title), MARGIN, y, text(23f, INK, weight = 700))
    y += 20f
    c.save()
    c.translate(MARGIN, y - 11f)
    drawImageVector(c, Icons.Filled.DateRange, 14f, BRAND)
    c.restore()
    c.drawText(periodText(data.measurements), MARGIN + 20f, y, text(12.5f, BRAND, weight = 600))
    y += 18f

    val user = data.user
    val birth = LocaleUtils.fromStoredDate(user.birthDate)
    val locale = ctx.resources.configuration.locales[0]
    val age = MeasureFormat.getInstance(locale, MeasureFormat.FormatWidth.WIDE)
        .format(Measure(Period.between(birth, LocalDate.now()).years, MeasureUnit.YEAR))
    val fields = listOf(
        Triple(ctx.getString(R.string.user_detail_label_name), user.name, 1.6f),
        Triple(ctx.getString(R.string.user_detail_label_birth_date), LocaleUtils.dateFormatter("yMMMd").format(birth), 1.2f),
        Triple(ctx.getString(R.string.report_label_age), age, 0.9f),
        Triple(ctx.getString(R.string.user_detail_label_gender), user.gender.getDisplayName(ctx), 0.9f),
        Triple(ctx.getString(R.string.user_detail_label_height), LocaleUtils.formatValueForDisplay(user.heightCm.toString(), UnitType.CM), 0.9f),
        Triple(ctx.getString(R.string.report_label_measurements), data.measurements.size.toString(), 1.0f),
    )
    val cardH = 56f
    c.drawRoundRect(RectF(MARGIN, y, PAGE_W - MARGIN, y + cardH), 10f, 10f, fill(BRAND_TINT))
    val inner = CONTENT_W - 32f
    val totalWeight = fields.sumOf { it.third.toDouble() }.toFloat()
    val labelPaint = text(6.8f, INK_2, weight = 600, spacing = 0.1f)
    val valuePaint = text(11f, INK, weight = 600)
    var x = MARGIN + 16f
    fields.forEach { (label, value, weight) ->
        val w = inner * weight / totalWeight
        c.drawText(fit(label.uppercase(), labelPaint, w - 8f), x, y + 22f, labelPaint)
        c.drawText(fit(value, valuePaint, w - 8f), x, y + 40f, valuePaint)
        x += w
    }
    pen.y = y + cardH + 18f
}

private class Summary(
    val first: Pair<Long, Float>,
    val last: Pair<Long, Float>,
    val min: Pair<Long, Float>,
    val max: Pair<Long, Float>,
    val average: Float,
)

private fun summaryOf(series: List<Pair<Long, Float>>): Summary? =
    if (series.isEmpty()) null
    else Summary(series.first(), series.last(), series.minBy { it.second }, series.maxBy { it.second }, series.map { it.second }.average().toFloat())

/** All chosen types as equal cards, two per row, laid out like the statistics screen. */
private fun drawCards(pen: Pen, data: MeasurementReportData) {
    val cards = data.types.mapNotNull { type -> seriesOf(data, type).takeIf { it.isNotEmpty() }?.let { type to it } }
    val gap = 12f
    val (wide, rest) = cards.partition { it.first.key == MeasurementType.WEIGHT }
    wide.forEach { (type, series) ->
        val h = 210f
        if (!pen.fits(h)) pen.newPage()
        drawCard(pen, data, MARGIN, pen.y, CONTENT_W, h, type, series)
        pen.y += h + gap
    }
    val w = (CONTENT_W - gap) / 2f
    val h = 176f
    rest.chunked(2).forEach { row ->
        if (!pen.fits(h)) pen.newPage()
        row.forEachIndexed { i, (type, series) -> drawCard(pen, data, MARGIN + i * (w + gap), pen.y, w, h, type, series) }
        pen.y += h + gap
    }
    pen.y += 10f
}

private fun drawCard(
    pen: Pen, data: MeasurementReportData, x0: Float, y0: Float, w: Float, h: Float,
    type: MeasurementType, points: List<Pair<Long, Float>>,
) {
    val c = pen.canvas
    val ctx = pen.context
    val s = summaryOf(points) ?: return
    val color = type.color or 0xFF000000.toInt()
    val unit = type.unit.displayName
    fun withUnit(v: Float, sign: Boolean = false) = "${fmt(v, type.unit, sign)} $unit".trim()
    val longDate = LocaleUtils.dateFormatter("yMMMd")
    val shortDate = LocaleUtils.dateFormatter("yyMMdd")
    c.drawRoundRect(RectF(x0, y0, x0 + w, y0 + h), 10f, 10f, stroke(RULE, 0.8f))

    // Header: icon and name on the left, min / max / average on the right.
    drawTypeIcon(c, ctx, type, x0 + 25f, y0 + 25f, 11f)
    val title = text(11f, INK, weight = 600)
    val name = type.getDisplayName(ctx)
    c.drawText(fit(name, title, w - 160f), x0 + 43f, y0 + 29f, title)
    val xr = x0 + w - 14f
    val statPaint = text(7.8f, INK_2, align = Paint.Align.RIGHT)
    val statDatePaint = text(6.4f, INK_3, align = Paint.Align.RIGHT)
    listOf(
        Triple(R.string.statistics_label_min, s.min.second, s.min.first),
        Triple(R.string.statistics_label_max, s.max.second, s.max.first),
        Triple(R.string.statistics_label_average, s.average, null),
    ).forEachIndexed { i, (label, value, at) ->
        val y = y0 + 19f + i * 11f
        val line = "${ctx.getString(label)}: ${withUnit(value)}"
        c.drawText(line, xr, y, statPaint)
        at?.let { c.drawText(shortDate.format(localDate(it)), xr - statPaint.measureText(line) - 5f, y, statDatePaint) }
    }

    // Chart in the type's color, as in the app.
    var lo = points.minOf { it.second }
    var hi = points.maxOf { it.second }
    if (hi - lo < 1e-3f) { lo -= 1f; hi += 1f }
    val step = niceStep((hi - lo) / 3f)
    val tickLo = floor(lo / step) * step
    val tickHi = ceil(hi / step) * step
    val ticks = generateSequence(tickLo) { it + step }.takeWhile { it <= tickHi + step / 2 }.toList()
    val locale = ctx.resources.configuration.locales[0]
    val tickPaint = text(6.6f, INK_3, align = Paint.Align.RIGHT)
    val left = x0 + 18f + ticks.maxOf { tickPaint.measureText(fmtTick(it, step, locale)) }
    val right = x0 + w - 14f
    val top = y0 + 56f
    val bottom = y0 + h - 48f
    fun yOf(v: Float) = bottom - (v - tickLo) / (tickHi - tickLo) * (bottom - top)
    val t0 = points.first().first
    val t1 = points.last().first.coerceAtLeast(t0 + 1)
    fun xOf(t: Long) = left + (t - t0).toFloat() / (t1 - t0) * (right - left)

    ticks.forEach { t ->
        c.drawLine(left, yOf(t), right, yOf(t), stroke(RULE, 0.5f))
        c.drawText(fmtTick(t, step, locale), left - 5f, yOf(t) + 2.3f, tickPaint)
    }
    if (points.size >= 2) {
        val line = Path()
        points.forEachIndexed { i, (t, v) -> if (i == 0) line.moveTo(xOf(t), yOf(v)) else line.lineTo(xOf(t), yOf(v)) }
        val area = Path(line).apply {
            lineTo(xOf(points.last().first), bottom)
            lineTo(xOf(points.first().first), bottom)
            close()
        }
        c.drawPath(area, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, top, 0f, bottom, withAlpha(color, 0x50), withAlpha(color, 0x08), Shader.TileMode.CLAMP)
        })
        c.drawPath(line, stroke(color, 1.6f).apply {
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
        })
    }
    c.drawCircle(xOf(points.last().first), yOf(s.last.second), 2.8f, fill(color))

    // Bottom row: first value, change, latest value, each with its date.
    val by = y0 + h - 24f
    val valuePaint = text(10f, INK, weight = 600)
    val datePaint = text(6.8f, INK_3)
    c.drawText(withUnit(s.first.second), x0 + 14f, by, valuePaint)
    c.drawText(longDate.format(localDate(s.first.first)), x0 + 14f, by + 11f, datePaint)
    c.drawText(withUnit(s.last.second), xr, by, text(10f, INK, weight = 600, align = Paint.Align.RIGHT))
    c.drawText(longDate.format(localDate(s.last.first)), xr, by + 11f, text(6.8f, INK_3, align = Paint.Align.RIGHT))

    val diff = s.last.second - s.first.second
    val change = withUnit(diff, sign = true)
    val changePaint = text(10f, INK, weight = 700)
    val arrow = if (diff == 0f || points.size < 2) null else if (diff < 0f) Icons.Filled.ArrowDownward else Icons.Filled.ArrowUpward
    val width = changePaint.measureText(change) + if (arrow != null) 12f else 0f
    var cx = x0 + w / 2f - width / 2f
    arrow?.let {
        c.save()
        c.translate(cx, by - 9f)
        drawImageVector(c, it, 10f, INK)
        c.restore()
        cx += 12f
    }
    c.drawText(change, cx, by, changePaint)
    if (type.key == MeasurementType.WEIGHT) {
        weeklyRate(ctx, type, points)?.let { c.drawText(it, x0 + w / 2f, by + 11f, text(6.8f, INK_3, align = Paint.Align.CENTER)) }
    }
}

/** Returns whether a value was marked as carried over. */
private fun drawTable(pen: Pen, data: MeasurementReportData) {
    val ctx = pen.context
    val types = data.types.take(MAX_TABLE_TYPES)
    val raw = data.table == ReportTable.ALL
    if (raw || !pen.fits(34f + 25f + 16f * data.tableRows.size)) pen.newPage()
    pen.section(ctx.getString(data.table.labelResId))

    val dateW = 112f
    val colW = (CONTENT_W - dateW) / types.size
    val headerName = text(6.6f, INK_2, weight = 600, spacing = 0.06f, align = Paint.Align.RIGHT)
    val headerUnit = text(6.6f, INK_3, align = Paint.Align.RIGHT)

    fun header() {
        val c = pen.canvas
        val first = if (raw) R.string.report_col_date else R.string.report_label_period
        c.drawText(ctx.getString(first).uppercase(), MARGIN + 6f, pen.y + 10f, text(6.6f, INK_2, weight = 600, spacing = 0.06f))
        types.forEachIndexed { i, type ->
            val xr = MARGIN + dateW + (i + 1) * colW - 6f - DOT_COL
            c.drawText(fit(type.getDisplayName(ctx).uppercase(), headerName, colW - 8f - DOT_COL), xr, pen.y + 10f, headerName)
            c.drawText(type.unit.displayName, xr, pen.y + 19f, headerUnit)
        }
        pen.y += 25f
        c.drawLine(MARGIN, pen.y, PAGE_W - MARGIN, pen.y, stroke(RULE, 0.8f))
    }

    val datePaint = text(8.4f, INK)
    val minorPaint = text(8.4f, INK_3)
    val commentPaint = text(7.6f, INK_2, italic = true)

    header()
    data.tableRows.forEachIndexed { index, row ->
        val m = row.enriched.measurementWithValues
        val comment = if (!raw) null else m.values.firstOrNull { it.type.key == MeasurementType.COMMENT }?.value?.textValue?.takeIf { it.isNotBlank() }
        val commentLayout = comment?.let {
            StaticLayout.Builder.obtain(it, 0, it.length, commentPaint, (CONTENT_W - dateW - 12f).toInt())
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setMaxLines(3)
                .setEllipsize(TextUtils.TruncateAt.END)
                .build()
        }
        val rowH = 25f + (commentLayout?.let { it.height + 2f } ?: 0f)
        if (!pen.fits(rowH)) {
            pen.newPage()
            header()
        }
        val c = pen.canvas
        if (index % 2 == 1) c.drawRect(MARGIN, pen.y, PAGE_W - MARGIN, pen.y + rowH, fill(ZEBRA))
        val base = pen.y + 11.2f
        val (label, minor) = rowLabel(data.table, row)
        c.drawText(label, MARGIN + 6f, base, datePaint)
        c.drawText(minor, MARGIN + 10f + datePaint.measureText(label), base, minorPaint)

        types.forEachIndexed { i, type ->
            val value = m.values.firstOrNull { it.type.id == type.id }?.value ?: return@forEachIndexed
            val v = m.number(type) ?: return@forEachIndexed
            val inherited = raw && value.inherited
            val xr = MARGIN + dateW + (i + 1) * colW - 6f - DOT_COL
            c.drawText(fmt(v, type.unit), xr, base, text(8.4f, if (inherited) INK_3 else INK, align = Paint.Align.RIGHT))
            data.evaluations[index to type.id]?.let { state ->
                c.drawCircle(xr + DOT_COL / 2f + 1f, base - 2.9f, 2.4f, fill((if (state == EvaluationState.NORMAL) normalLight else warningLight).toArgb()))
            }
            // Change to the previous row, as in the table screen; none for a carried-over value.
            val trend = row.enriched.valuesWithTrend.firstOrNull { it.currentValue.type.id == type.id }
            val diff = trend?.difference
            if (!inherited && diff != null && trend.trend != Trend.NOT_APPLICABLE) {
                val diffPaint = text(6.6f, INK_3, align = Paint.Align.RIGHT)
                val diffText = fmt(diff, type.unit, sign = true)
                c.drawText(diffText, xr, base + 9f, diffPaint)
                val arrow = when {
                    diffText.none { it in '1'..'9' } -> null
                    trend.trend == Trend.UP -> Icons.Filled.ArrowUpward
                    trend.trend == Trend.DOWN -> Icons.Filled.ArrowDownward
                    else -> null
                }
                arrow?.let {
                    c.save()
                    c.translate(xr - diffPaint.measureText(diffText) - 7.5f, base + 3.2f)
                    drawImageVector(c, it, 7f, INK_3)
                    c.restore()
                }
            }
        }
        commentLayout?.let {
            c.save()
            c.translate(MARGIN + dateW + 6f, pen.y + 24f)
            it.draw(c)
            c.restore()
        }
        pen.y += rowH
    }
    pen.canvas.drawLine(MARGIN, pen.y, PAGE_W - MARGIN, pen.y, stroke(RULE, 0.8f))
    pen.y += 22f
}

private fun rowLabel(table: ReportTable, row: AggregatedMeasurement): Pair<String, String> {
    val zone = ZoneId.systemDefault()
    return when (table) {
        ReportTable.MONTH -> LocaleUtils.dateFormatter("yMMM").format(localDate(row.periodStartMillis)) to "(${row.aggregatedFromCount})"
        ReportTable.WEEK -> {
            val start = localDate(row.periodStartMillis)
            val end = localDate(row.periodEndMillis - 1)
            "${LocaleUtils.dateFormatter("MMdd").format(start)} – ${LocaleUtils.dateFormatter("yyMMdd").format(end)}" to "(${row.aggregatedFromCount})"
        }
        else -> {
            val dt = Instant.ofEpochMilli(row.enriched.measurementWithValues.measurement.timestamp).atZone(zone)
            LocaleUtils.dateFormatter("yMMdd").format(dt) to LocaleUtils.dateFormatter("jmm").format(dt)
        }
    }
}

private fun Pen.section(title: String) {
    if (!fits(60f)) newPage()
    canvas.drawText(title, MARGIN, y + 13f, text(13f, INK, weight = 700))
    canvas.drawRoundRect(RectF(MARGIN, y + 19f, MARGIN + 24f, y + 21.5f), 1.25f, 1.25f, fill(BRAND))
    y += 34f
}

// ── Helpers ─────────────────────────────────────────────────────────────────────────────────

/** The type's icon on a circle in its color, as in the app. */
private fun drawTypeIcon(c: Canvas, context: Context, type: MeasurementType, cx: Float, cy: Float, radius: Float) {
    c.drawCircle(cx, cy, radius, fill(type.color or 0xFF000000.toInt()))
    val size = radius * 1.25f
    c.save()
    c.translate(cx - size / 2f, cy - size / 2f)
    when (val res = type.icon.resource) {
        is IconResource.PainterResource -> ContextCompat.getDrawable(context, res.id)?.mutate()?.let { d ->
            c.scale(size / 100f, size / 100f)
            d.setTint(ICON_INK)
            d.setBounds(0, 0, 100, 100)
            d.draw(c)
        }
        is IconResource.VectorResource -> drawImageVector(c, res.imageVector, size, ICON_INK)
    }
    c.restore()
}

private fun drawImageVector(c: Canvas, vector: ImageVector, size: Float, color: Int) {
    c.scale(size / vector.viewportWidth, size / vector.viewportHeight)
    val paint = fill(color)
    fun walk(group: VectorGroup) {
        group.forEach { node ->
            when (node) {
                is VectorPath -> c.drawPath(
                    node.pathData.toPath().asAndroidPath().apply {
                        fillType = if (node.pathFillType == PathFillType.EvenOdd) Path.FillType.EVEN_ODD else Path.FillType.WINDING
                    },
                    paint,
                )
                is VectorGroup -> walk(node)
            }
        }
    }
    walk(vector.root)
}

/** Average change per week between the first and the last value, or null for less than a week. */
private fun weeklyRate(context: Context, type: MeasurementType, series: List<Pair<Long, Float>>): String? {
    if (series.size < 2) return null
    val weeks = ChronoUnit.DAYS.between(localDate(series.first().first), localDate(series.last().first)) / 7f
    if (weeks < 1f) return null
    val rate = (series.last().second - series.first().second) / weeks
    return context.getString(R.string.report_per_week, "${fmt(rate, type.unit, sign = true)} ${type.unit.displayName}".trim())
}

private fun seriesOf(data: MeasurementReportData, type: MeasurementType): List<Pair<Long, Float>> =
    data.measurements.mapNotNull { m -> m.number(type)?.let { m.measurement.timestamp to it } }

private fun MeasurementWithValues.number(type: MeasurementType): Float? = valueOf(type.id)?.number

private fun periodText(measurements: List<MeasurementWithValues>): String =
    if (measurements.isEmpty()) ""
    else LocaleUtils.formatPeriod(measurements.first().measurement.timestamp, measurements.last().measurement.timestamp)

private fun localDate(millis: Long): LocalDate =
    Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).toLocalDate()

private fun fmt(v: Float, unit: UnitType, sign: Boolean = false): String {
    val plain = LocaleUtils.formatValueWithoutUnit(v.toString(), unit, fixedDecimals = true)
    // A change that rounds to zero gets no sign ("0.0", not "−0.0"); without includeSign the
    // formatter drops the minus of a negative value, so negatives always ask for the sign.
    val roundsToZero = plain.none { it in '1'..'9' }
    return if ((sign || v < 0f) && !roundsToZero) LocaleUtils.formatValueWithoutUnit(v.toString(), unit, includeSign = true, fixedDecimals = true) else plain
}

private fun pct(v: Float) = LocaleUtils.formatValueWithoutUnit(v.toString(), UnitType.PERCENT, includeSign = true) + " %"

/** Tick labels carry as many decimals as the [step] between them needs ("0.95", not "1"). */
private fun fmtTick(v: Float, step: Float, locale: java.util.Locale): String {
    val decimals = (0..3).firstOrNull { d -> kotlin.math.abs(step * 10f.pow(d) - kotlin.math.round(step * 10f.pow(d))) < 1e-3f } ?: 3
    val text = LocaleUtils.formatNumber(kotlin.math.abs(v).toDouble(), decimals, locale, decimals)
    return if (v < 0f) "−$text" else text
}

private fun niceStep(raw: Float): Float {
    val magnitude = 10f.pow(floor(log10(raw.coerceAtLeast(1e-6f))))
    val f = raw / magnitude
    return magnitude * when {
        f <= 1f -> 1f
        f <= 2f -> 2f
        f <= 2.5f -> 2.5f
        f <= 5f -> 5f
        else -> 10f
    }
}

private fun withAlpha(color: Int, alpha: Int) = (color and 0x00FFFFFF) or (alpha shl 24)

private fun text(
    size: Float,
    color: Int,
    weight: Int = 400,
    italic: Boolean = false,
    align: Paint.Align = Paint.Align.LEFT,
    spacing: Float = 0f,
) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
    textSize = size
    this.color = color
    textAlign = align
    letterSpacing = spacing
    typeface = Typeface.create(Typeface.SANS_SERIF, weight, italic)
}

private fun fill(color: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    this.color = color
    style = Paint.Style.FILL
}

private fun stroke(color: Int, width: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    this.color = color
    style = Paint.Style.STROKE
    strokeWidth = width
}

private fun fit(s: String, p: TextPaint, width: Float) =
    TextUtils.ellipsize(s, p, width.coerceAtLeast(0f), TextUtils.TruncateAt.END).toString()
