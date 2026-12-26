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
package com.health.openscale.ui.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.annotation.StringRes
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.VectorGroup
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.compose.ui.graphics.vector.toPath
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.createBitmap
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.preferencesOf
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.state.getAppWidgetState
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.background
import androidx.glance.color.ColorProvider
import androidx.glance.currentState
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.material3.ColorProviders
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.health.openscale.MainActivity
import com.health.openscale.R
import com.health.openscale.core.data.EvaluationState
import com.health.openscale.core.data.IconResource
import com.health.openscale.core.data.MeasurementType
import com.health.openscale.core.facade.MeasurementFacade
import com.health.openscale.core.facade.UserFacade
import com.health.openscale.core.utils.LocaleUtils
import com.health.openscale.core.utils.LogManager
import com.health.openscale.ui.screen.components.displayText
import com.health.openscale.ui.theme.darkScheme
import com.health.openscale.ui.theme.evaluation
import com.health.openscale.ui.theme.lightScheme
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@EntryPoint
@InstallIn(SingletonComponent::class)
interface WidgetEntryPoint {
    fun userFacade(): UserFacade
    fun measurementFacade(): MeasurementFacade
}

/** Stored by ordinal. */
enum class WidgetTheme(@param:StringRes val labelRes: Int) {
    LIGHT(R.string.theme_light),
    DARK(R.string.theme_dark),
    SYSTEM(R.string.theme_system);

    val dayScheme: ColorScheme get() = if (this == DARK) darkScheme else lightScheme
    val nightScheme: ColorScheme get() = if (this == LIGHT) lightScheme else darkScheme

    companion object {
        fun of(ordinal: Int?): WidgetTheme = entries.getOrNull(ordinal ?: SYSTEM.ordinal) ?: SYSTEM
    }
}

object WidgetPrefs {
    val KEY_TYPE = intPreferencesKey("widget_selectedTypeId")
    val KEY_THEME = intPreferencesKey("widget_selectedTheme")
    val KEY_TRIGGER = intPreferencesKey("widget_trigger")
}

/**
 * The latest value of a type, ready to be shown.
 *
 * @property change since the value before; null for the first one.
 */
data class WidgetContent(
    val type: MeasurementType,
    val value: String,
    val change: String?,
    val state: EvaluationState,
    val isPlausible: Boolean,
)

/** @return null if the selected user has no value of the type with [typeId]; without one it is the weight. */
suspend fun loadWidgetContent(userFacade: UserFacade, measurementFacade: MeasurementFacade, typeId: Int?): WidgetContent? {
    val userId = userFacade.observeSelectedUser().first()?.id ?: return null
    val types = measurementFacade.getAllMeasurementTypes().first()
    val type = types.find { it.id == typeId } ?: types.find { it.key == MeasurementType.WEIGHT } ?: return null

    val newestFirst = measurementFacade.getMeasurementsForUser(userId).first()
        .filter { it.valueOf(type.id)?.number != null }
        .sortedByDescending { it.measurement.timestamp }
    val latest = newestFirst.firstOrNull() ?: return null
    val value = latest.valueOf(type.id)!!
    val number = value.number!!
    val previous = newestFirst.getOrNull(1)?.valueOf(type.id)?.number

    return WidgetContent(
        type = type,
        value = value.displayText(),
        change = previous?.let { LocaleUtils.formatChange(number - it, type.unit) },
        state = userFacade.observeUserEvaluationContext().first()
            ?.let { measurementFacade.evaluate(type, number, it, latest)?.state } ?: EvaluationState.UNDEFINED,
        isPlausible = measurementFacade.plausibleRangeFor(type, latest)?.contains(number) != false,
    )
}

/** @param previewTypeId what a preview shows, which has no stored settings yet. */
class MeasurementWidget(private val previewTypeId: Int? = null) : GlanceAppWidget() {

    override val stateDefinition = PreferencesGlanceStateDefinition
    override val sizeMode = SizeMode.Exact

    companion object {
        /** Bump trigger key on all instances to force recomposition. */
        suspend fun refreshAll(context: Context) {
            withContext(Dispatchers.IO) {
                GlanceAppWidgetManager(context).getGlanceIds(MeasurementWidget::class.java).forEach { glanceId ->
                    updateAppWidgetState(context, glanceId) { prefs ->
                        prefs[WidgetPrefs.KEY_TRIGGER] = (prefs[WidgetPrefs.KEY_TRIGGER] ?: 0) + 1
                    }
                    MeasurementWidget().update(context, glanceId)
                }
            }
        }

        suspend fun configure(context: Context, appWidgetId: Int, typeId: Int, theme: WidgetTheme) {
            val glanceId = GlanceAppWidgetManager(context).getGlanceIdBy(appWidgetId)
            updateAppWidgetState(context, glanceId) { prefs ->
                prefs[WidgetPrefs.KEY_TYPE] = typeId
                prefs[WidgetPrefs.KEY_THEME] = theme.ordinal
            }
            MeasurementWidget().update(context, glanceId)
        }
    }

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val entry = EntryPointAccessors.fromApplication(context.applicationContext, WidgetEntryPoint::class.java)
        suspend fun load(typeId: Int?) = withContext(Dispatchers.IO) {
            try {
                loadWidgetContent(entry.userFacade(), entry.measurementFacade(), typeId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                LogManager.e("MeasurementWidget", "Could not load the widget's value", e)
                null
            }
        }
        val initialContent = load(previewTypeId ?: getAppWidgetState<Preferences>(context, id)[WidgetPrefs.KEY_TYPE])

        provideContent {
            val prefs = currentState<Preferences>()
            val typeId = prefs[WidgetPrefs.KEY_TYPE]
            val theme = WidgetTheme.of(prefs[WidgetPrefs.KEY_THEME])
            val content by produceState(initialContent, typeId, prefs[WidgetPrefs.KEY_TRIGGER]) { value = load(typeId) }

            GlanceTheme(ColorProviders(light = theme.dayScheme, dark = theme.nightScheme)) {
                Box(
                    modifier = GlanceModifier
                        .fillMaxSize()
                        .appWidgetBackground()
                        .background(GlanceTheme.colors.surface)
                        .cornerRadius(android.R.dimen.system_app_widget_background_radius)
                        .clickable(actionStartActivity(Intent(context, MainActivity::class.java))),
                    contentAlignment = Alignment.Center,
                ) {
                    content?.let { ValueCard(it, theme) } ?: Text(
                        text = context.getString(R.string.no_measurements_title),
                        style = TextStyle(color = GlanceTheme.colors.onSurface),
                    )
                }
            }
        }
    }
}

@Composable
private fun ValueCard(content: WidgetContent, theme: WidgetTheme) {
    val context = LocalContext.current
    val size = LocalSize.current
    val scale = minOf(size.width / 220.dp, size.height / 96.dp).coerceIn(0.5f, 2f)
    Row(verticalAlignment = Alignment.CenterVertically) {
        val typeColor = Color(content.type.color)
        Box(
            modifier = GlanceModifier.size(48.dp * scale).cornerRadius(24.dp * scale).background(typeColor),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                provider = when (val icon = content.type.icon.resource) {
                    is IconResource.PainterResource -> ImageProvider(icon.id)
                    is IconResource.VectorResource -> ImageProvider(icon.imageVector.toBitmap(sizePx = 96))
                },
                contentDescription = content.type.getDisplayName(context),
                modifier = GlanceModifier.size(30.dp * scale),
            )
        }
        Spacer(GlanceModifier.width(16.dp * scale))
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = content.value,
                    style = TextStyle(fontSize = 26.sp * scale, fontWeight = FontWeight.Medium, color = GlanceTheme.colors.onSurface),
                    maxLines = 1,
                )
                fun mark(pick: (ColorScheme) -> Color?): ColorProvider? =
                    pick(theme.dayScheme)?.let { day -> ColorProvider(day = day, night = pick(theme.nightScheme) ?: day) }
                val (markRes, markColor) = if (content.isPlausible) R.drawable.ic_widget_circle to mark { it.evaluation(content.state) }
                else R.drawable.ic_widget_warning to mark { it.error }
                if (markColor != null) {
                    Spacer(GlanceModifier.width(8.dp * scale))
                    Image(
                        provider = ImageProvider(markRes),
                        contentDescription = null,
                        modifier = GlanceModifier.size((if (content.isPlausible) 10.dp else 16.dp) * scale),
                        colorFilter = ColorFilter.tint(markColor),
                    )
                }
            }
            if (content.change != null) {
                Text(
                    text = content.change,
                    style = TextStyle(fontSize = 16.sp * scale, color = GlanceTheme.colors.onSurfaceVariant),
                    maxLines = 1,
                )
            }
        }
    }
}

/** Widgets only show drawables and bitmaps, so an icon that exists as code has to be painted first. */
private fun ImageVector.toBitmap(sizePx: Int): Bitmap {
    val bitmap = createBitmap(sizePx, sizePx)
    val canvas = Canvas(bitmap).apply { scale(sizePx / viewportWidth, sizePx / viewportHeight) }
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    fun draw(group: VectorGroup): Unit = group.forEach { node ->
        when (node) {
            is VectorGroup -> draw(node)
            is VectorPath -> canvas.drawPath(node.pathData.toPath().apply { fillType = node.pathFillType }.asAndroidPath(), paint)
        }
    }
    draw(root)
    return bitmap
}

class MeasurementWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = MeasurementWidget()

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action != ACTION_PINNED) return
        val appWidgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        val typeId = intent.getIntExtra(EXTRA_TYPE, -1)
        val theme = WidgetTheme.of(intent.getIntExtra(EXTRA_THEME, WidgetTheme.SYSTEM.ordinal))
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                MeasurementWidget.configure(context, appWidgetId, typeId, theme)
            } catch (e: IllegalArgumentException) {
                LogManager.w("MeasurementWidget", "The pinned widget $appWidgetId is gone", e)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        private const val ACTION_PINNED = "com.health.openscale.WIDGET_PINNED"
        private const val EXTRA_TYPE = "type"
        private const val EXTRA_THEME = "theme"

        /** Asks the launcher to put a widget on the home screen; what it shows arrives with the launcher's answer. */
        suspend fun requestPin(context: Context, typeId: Int, theme: WidgetTheme) {
            val onPinned = Intent(context, MeasurementWidgetReceiver::class.java)
                .setAction(ACTION_PINNED)
                .putExtra(EXTRA_TYPE, typeId)
                .putExtra(EXTRA_THEME, theme.ordinal)
            GlanceAppWidgetManager(context).requestPinGlanceAppWidget(
                receiver = MeasurementWidgetReceiver::class.java,
                preview = MeasurementWidget(previewTypeId = typeId),
                previewState = preferencesOf(WidgetPrefs.KEY_TYPE to typeId, WidgetPrefs.KEY_THEME to theme.ordinal),
                // Mutable, because the launcher adds the id of the new widget.
                successCallback = PendingIntent.getBroadcast(
                    context, 0, onPinned, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
                ),
            )
        }
    }
}
