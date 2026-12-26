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

import android.Manifest
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.health.openscale.R
import com.health.openscale.core.data.MeasurementTypeIcon
import com.health.openscale.core.data.SupportedLanguage
import com.health.openscale.core.data.ThemeMode
import com.health.openscale.core.utils.LocaleUtils
import com.health.openscale.ui.screen.components.AppPage
import com.health.openscale.ui.screen.components.PageColumn
import com.health.openscale.ui.screen.components.RadioRow
import com.health.openscale.ui.screen.components.RowGroup
import com.health.openscale.ui.screen.components.SegmentedChoice
import com.health.openscale.ui.screen.components.SwitchRow
import com.health.openscale.ui.screen.components.TextSheet
import com.health.openscale.ui.screen.components.ValueRow
import com.health.openscale.ui.screen.dialog.TimeInputDialog
import com.health.openscale.ui.shared.SharedViewModel
import com.health.openscale.ui.widget.MeasurementWidgetConfigActivity
import java.text.Collator
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.launch

@Composable
fun AppearanceScreen(sharedViewModel: SharedViewModel, onBack: (() -> Unit)?) {
    val scope = rememberCoroutineScope()
    val themeMode by sharedViewModel.themeMode.collectAsStateWithLifecycle(ThemeMode.SYSTEM)
    val useDynamicColor by sharedViewModel.useDynamicColor.collectAsStateWithLifecycle(false)
    val useHighContrast by sharedViewModel.useHighContrast.collectAsStateWithLifecycle(false)
    val usePureBlack by sharedViewModel.usePureBlack.collectAsStateWithLifecycle(false)
    val isHapticOn by sharedViewModel.hapticOnMeasurement.collectAsStateWithLifecycle(false)

    AppPage(stringResource(R.string.settings_appearance_title), onBack = onBack) {
        PageColumn {
            SegmentedChoice(
                options = ThemeMode.entries,
                selected = themeMode,
                onSelect = { scope.launch { sharedViewModel.setThemeMode(it) } },
                label = { stringResource(it.displayNameResId) },
            )
            RowGroup {
                SwitchRow(
                    title = stringResource(R.string.settings_dynamic_color_label),
                    checked = useDynamicColor,
                    onCheckedChange = { scope.launch { sharedViewModel.setUseDynamicColor(it) } },
                )
                SwitchRow(
                    title = stringResource(R.string.settings_high_contrast_label),
                    checked = useHighContrast,
                    onCheckedChange = { scope.launch { sharedViewModel.setHighContrast(it) } },
                )
                SwitchRow(
                    title = stringResource(R.string.settings_pure_black_label),
                    supporting = stringResource(R.string.settings_pure_black_hint),
                    checked = usePureBlack,
                    onCheckedChange = { isOn ->
                        scope.launch {
                            // Without a chosen mode, pure black alone would decide between light and dark.
                            sharedViewModel.setThemeMode(themeMode)
                            sharedViewModel.setUsePureBlack(isOn)
                        }
                    },
                )
            }
            RowGroup {
                SwitchRow(
                    title = stringResource(R.string.settings_haptics_label),
                    checked = isHapticOn,
                    onCheckedChange = { scope.launch { sharedViewModel.setHapticOnMeasurement(it) } },
                )
            }
            val context = LocalContext.current
            if (remember { AppWidgetManager.getInstance(context).isRequestPinAppWidgetSupported }) {
                RowGroup {
                    ValueRow(
                        title = stringResource(R.string.widget_title),
                        supporting = stringResource(R.string.widget_hint),
                        onClick = { context.startActivity(Intent(context, MeasurementWidgetConfigActivity::class.java)) },
                    )
                }
            }
        }
    }
}

@Composable
fun LanguageScreen(sharedViewModel: SharedViewModel, onBack: (() -> Unit)?) {
    val scope = rememberCoroutineScope()
    val activity = LocalActivity.current as ComponentActivity
    val selectedCode by sharedViewModel.appLanguageCode.collectAsStateWithLifecycle(null)
    val languages = remember { SupportedLanguage.entries.sortedWith(compareBy(Collator.getInstance()) { it.nativeDisplayName }) }

    fun select(code: String?) {
        if (code == selectedCode) return
        scope.launch {
            sharedViewModel.setAppLanguageCode(code)
            LocaleUtils.updateAppLocale(activity, code)
        }
    }

    AppPage(stringResource(R.string.settings_language_label), onBack = onBack) {
        PageColumn(Modifier.selectableGroup()) {
            RowGroup {
                RadioRow(stringResource(R.string.theme_system), selected = selectedCode == null, onClick = { select(null) })
            }
            RowGroup {
                languages.forEach { language ->
                    RadioRow(language.nativeDisplayName, selected = language.code == selectedCode, onClick = { select(language.code) })
                }
            }
        }
    }
}

@Composable
fun ReminderScreen(sharedViewModel: SharedViewModel, settingsViewModel: SettingsViewModel, onBack: (() -> Unit)?) {
    val context = LocalContext.current
    val isEnabled by sharedViewModel.reminderEnabled.collectAsStateWithLifecycle(false)
    val text by sharedViewModel.reminderText.collectAsStateWithLifecycle("")
    val hour by sharedViewModel.reminderHour.collectAsStateWithLifecycle(0)
    val minute by sharedViewModel.reminderMinute.collectAsStateWithLifecycle(0)
    val days by sharedViewModel.reminderDays.collectAsStateWithLifecycle(emptySet())

    var isAllowed by remember { mutableStateOf(true) }
    fun checkPermission() {
        isAllowed = NotificationManagerCompat.from(context).areNotificationsEnabled()
    }
    // Also when coming back from the system settings.
    LifecycleResumeEffect(Unit) {
        checkPermission()
        onPauseOrDispose {}
    }
    val permissionRequest = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { checkPermission() }

    AppPage(stringResource(R.string.settings_reminder_title), onBack = onBack) {
        PageColumn {
            RowGroup {
                SwitchRow(
                    title = stringResource(R.string.settings_reminder_enable_label),
                    supporting = stringResource(R.string.reminder_only_without_measurement),
                    checked = isEnabled,
                    onCheckedChange = { isOn ->
                        settingsViewModel.changeReminder {
                            if (isOn && days.isEmpty()) sharedViewModel.setReminderDays(DayOfWeek.entries.map { it.name }.toSet())
                            sharedViewModel.setReminderEnabled(isOn)
                        }
                        if (isOn && !isAllowed && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            permissionRequest.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    },
                )
                if (isEnabled && !isAllowed) {
                    ValueRow(
                        title = stringResource(R.string.reminder_allow_notifications),
                        supporting = stringResource(R.string.reminder_notifications_blocked),
                        supportingColor = MaterialTheme.colorScheme.error,
                        onClick = {
                            context.startActivity(
                                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                            )
                        },
                    )
                }
            }
            if (isEnabled) {
                DayRow(days) { day ->
                    val changed = if (day in days) days - day else days + day
                    if (changed.isEmpty()) {
                        sharedViewModel.showSnackbar(messageResId = R.string.reminder_needs_a_day)
                    } else {
                        settingsViewModel.changeReminder { sharedViewModel.setReminderDays(changed) }
                    }
                }
                RowGroup {
                    ReminderTimeRow(hour, minute) { newHour, newMinute ->
                        settingsViewModel.changeReminder {
                            sharedViewModel.setReminderHour(newHour)
                            sharedViewModel.setReminderMinute(newMinute)
                        }
                    }
                    var isTextSheetOpen by rememberSaveable { mutableStateOf(false) }
                    val title = stringResource(R.string.settings_reminder_text_label)
                    val shownText = text.ifBlank { stringResource(R.string.reminder_default_text) }
                    ValueRow(title, value = shownText, onClick = { isTextSheetOpen = true })
                    if (isTextSheetOpen) {
                        TextSheet(title, shownText, onDismiss = { isTextSheetOpen = false }, onSave = { newText ->
                            settingsViewModel.changeReminder { sharedViewModel.setReminderText(newText) }
                        })
                    }
                }
            }
        }
    }
}

@Composable
private fun DayRow(selectedDays: Set<String>, onToggle: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        weekDays().forEach { day ->
            val isOn = day.name in selectedDays
            val color by animateColorAsState(if (isOn) colors.primary else colors.surfaceContainer)
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .padding(1.dp)
                    .clip(CircleShape)
                    .background(color)
                    .toggleable(isOn, role = Role.Checkbox, onValueChange = { onToggle(day.name) }),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(day.shortNameResId),
                    style = MaterialTheme.typography.labelLarge,
                    color = if (isOn) colors.onPrimary else colors.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun ReminderTimeRow(hour: Int, minute: Int, onChange: (hour: Int, minute: Int) -> Unit) {
    val title = stringResource(R.string.settings_reminder_time_label)
    var isOpen by rememberSaveable { mutableStateOf(false) }
    ValueRow(title, value = LocaleUtils.formatTime(todayAt(hour, minute)), onClick = { isOpen = true })
    if (isOpen) {
        TimeInputDialog(
            title = title,
            initialTimestamp = todayAt(hour, minute),
            measurementIcon = MeasurementTypeIcon.IC_TIME,
            iconBackgroundColor = MaterialTheme.colorScheme.secondaryContainer,
            onDismiss = { isOpen = false },
            onConfirm = { timestamp ->
                val time = Instant.ofEpochMilli(timestamp).atZone(ZoneId.systemDefault())
                onChange(time.hour, time.minute)
            },
        )
    }
}

/** The days of the week, starting as the calendar of the device does. */
internal fun weekDays(): List<DayOfWeek> = LocaleUtils.systemWeekFields().firstDayOfWeek.let { first -> List(7) { first.plus(it.toLong()) } }

internal val DayOfWeek.shortNameResId: Int
    get() = when (this) {
        DayOfWeek.MONDAY -> R.string.monday_short
        DayOfWeek.TUESDAY -> R.string.tuesday_short
        DayOfWeek.WEDNESDAY -> R.string.wednesday_short
        DayOfWeek.THURSDAY -> R.string.thursday_short
        DayOfWeek.FRIDAY -> R.string.friday_short
        DayOfWeek.SATURDAY -> R.string.saturday_short
        DayOfWeek.SUNDAY -> R.string.sunday_short
    }

internal fun todayAt(hour: Int, minute: Int): Long =
    LocalDate.now().atTime(hour, minute).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
