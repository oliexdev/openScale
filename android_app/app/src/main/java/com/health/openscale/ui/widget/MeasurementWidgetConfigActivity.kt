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

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.state.getAppWidgetState
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewModelScope
import com.health.openscale.R
import com.health.openscale.core.data.MeasurementType
import com.health.openscale.core.facade.MeasurementFacade
import com.health.openscale.core.facade.SettingsFacade
import com.health.openscale.core.facade.UserFacade
import com.health.openscale.ui.screen.components.AppPage
import com.health.openscale.ui.screen.components.EvaluationDot
import com.health.openscale.ui.screen.components.OptionSheet
import com.health.openscale.ui.screen.components.PageColumn
import com.health.openscale.ui.screen.components.PageMaxWidth
import com.health.openscale.ui.screen.components.PagePadding
import com.health.openscale.ui.screen.components.PrimaryButton
import com.health.openscale.ui.screen.components.RowGroup
import com.health.openscale.ui.screen.components.SegmentedChoice
import com.health.openscale.ui.screen.components.TypeIcon
import com.health.openscale.ui.screen.components.ValueRow
import com.health.openscale.ui.theme.OpenScaleTheme
import com.health.openscale.ui.widget.MeasurementWidgetConfigActivity
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Sets up the widget the launcher asks for; started from within the app it adds a new one. */
@AndroidEntryPoint
class MeasurementWidgetConfigActivity : ComponentActivity() {

    @Inject
    lateinit var settingsFacade: SettingsFacade

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val appWidgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        val isPinning = appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID
        val result = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
        // Until it is confirmed: the launcher then drops the widget.
        setResult(RESULT_CANCELED, result)

        setContent {
            OpenScaleTheme(settingsFacade) {
                val stored by produceState<Preferences?>(null) {
                    value = if (isPinning) emptyPreferences() else {
                        val glanceId = GlanceAppWidgetManager(applicationContext).getGlanceIdBy(appWidgetId)
                        getAppWidgetState(applicationContext, PreferencesGlanceStateDefinition, glanceId)
                    }
                }
                WidgetConfigScreen(
                    stored = stored ?: return@OpenScaleTheme,
                    onBack = ::finish,
                    onSave = { typeId, theme ->
                        lifecycleScope.launch {
                            if (isPinning) MeasurementWidgetReceiver.requestPin(this@MeasurementWidgetConfigActivity, typeId, theme)
                            else MeasurementWidget.configure(this@MeasurementWidgetConfigActivity, appWidgetId, typeId, theme)
                            setResult(RESULT_OK, result)
                            finish()
                        }
                    },
                )
            }
        }
    }
}

@HiltViewModel
class MeasurementWidgetConfigViewModel @Inject constructor(
    private val userFacade: UserFacade,
    private val measurementFacade: MeasurementFacade,
) : ViewModel() {
    val types = measurementFacade.getAllMeasurementTypes()
        .map { types -> types.filter { it.isEnabled && it.isNumeric && !it.isInternal } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    suspend fun contentOf(type: MeasurementType): WidgetContent? = loadWidgetContent(userFacade, measurementFacade, type.id)
}

@Composable
private fun WidgetConfigScreen(stored: Preferences, onBack: () -> Unit, onSave: (typeId: Int, theme: WidgetTheme) -> Unit) {
    val viewModel: MeasurementWidgetConfigViewModel = hiltViewModel()
    val types by viewModel.types.collectAsStateWithLifecycle()
    var typeId by rememberSaveable { mutableStateOf(stored[WidgetPrefs.KEY_TYPE]) }
    var theme by rememberSaveable { mutableStateOf(WidgetTheme.of(stored[WidgetPrefs.KEY_THEME])) }
    var isChoosingType by rememberSaveable { mutableStateOf(false) }
    val type = types.find { it.id == typeId } ?: types.find { it.key == MeasurementType.WEIGHT } ?: types.firstOrNull()
    val valueLabel = stringResource(R.string.history_choose_value)

    Surface(Modifier.fillMaxSize()) {
        AppPage(title = stringResource(R.string.widget_title), onBack = onBack, modifier = Modifier.navigationBarsPadding()) {
            if (type == null) return@AppPage
            PageColumn(Modifier.weight(1f)) {
                WidgetPreview(type, theme, viewModel)
                RowGroup { ValueRow(valueLabel, value = type.getDisplayName(LocalContext.current), onClick = { isChoosingType = true }) }
                SegmentedChoice(
                    options = listOf(WidgetTheme.SYSTEM, WidgetTheme.LIGHT, WidgetTheme.DARK),
                    selected = theme,
                    onSelect = { theme = it },
                    label = { stringResource(it.labelRes) },
                )
            }
            PrimaryButton(
                text = stringResource(if (WidgetPrefs.KEY_TYPE in stored) R.string.report_save else R.string.measurement_add_photo),
                onClick = { onSave(type.id, theme) },
                modifier = Modifier.align(Alignment.CenterHorizontally).widthIn(max = PageMaxWidth).padding(horizontal = PagePadding, vertical = 12.dp),
            )
        }
    }

    if (isChoosingType) {
        OptionSheet(
            title = valueLabel,
            options = types,
            selected = type,
            onSelect = { typeId = it.id },
            onDismiss = { isChoosingType = false },
            label = { it.getDisplayName(LocalContext.current) },
            leading = { TypeIcon(it) },
        )
    }
}

/** The widget as it will look, on a stand-in for the home screen. */
@Composable
private fun WidgetPreview(type: MeasurementType, theme: WidgetTheme, viewModel: MeasurementWidgetConfigViewModel) {
    val content by produceState<WidgetContent?>(null, type) { value = viewModel.contentOf(type) }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(220.dp)
            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.5f), RoundedCornerShape(20.dp)),
        contentAlignment = Alignment.Center,
    ) {
        MaterialTheme(colorScheme = if (isSystemInDarkTheme()) theme.nightScheme else theme.dayScheme) {
            Surface(shape = RoundedCornerShape(28.dp), modifier = Modifier.animateContentSize()) {
                Row(
                    modifier = Modifier.heightIn(min = 96.dp).padding(horizontal = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    TypeIcon(type, size = 48.dp)
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(content?.value ?: "–", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Medium)
                            content?.let { EvaluationDot(it.state) }
                        }
                        content?.change?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                }
            }
        }
    }
}
