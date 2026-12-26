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

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.health.openscale.R
import com.health.openscale.core.data.InputFieldType
import com.health.openscale.core.data.MeasurementType
import com.health.openscale.core.data.MeasurementTypeIcon
import com.health.openscale.core.data.UserGoals
import com.health.openscale.core.usecase.GoalProgress
import com.health.openscale.core.utils.LocaleUtils
import com.health.openscale.ui.screen.components.AppSheet
import com.health.openscale.ui.screen.components.HeaderAction
import com.health.openscale.ui.screen.components.NumberStepper
import com.health.openscale.ui.screen.components.PrimaryButton
import com.health.openscale.ui.screen.components.RowGroup
import com.health.openscale.ui.screen.components.ValueRow
import com.health.openscale.ui.screen.components.dateText
import com.health.openscale.ui.screen.components.steppedNumber
import com.health.openscale.ui.screen.dialog.DateInputDialog
import com.health.openscale.ui.shared.SharedViewModel
import java.time.LocalDate

/** Sets or changes the goal of a user for one type. */
@Composable
fun UserGoalSheet(userId: Int, type: MeasurementType, goal: UserGoals?, sharedViewModel: SharedViewModel, onDismiss: () -> Unit) {
    var text by rememberSaveable { mutableStateOf(goal?.let { LocaleUtils.numberInput(it.goalValue, type.unit) }.orEmpty()) }
    var start by rememberSaveable { mutableLongStateOf(goal?.startDate ?: LocaleUtils.startOfDay(LocalDate.now())) }
    var target by rememberSaveable { mutableStateOf(goal?.goalTargetDate) }

    val value = LocaleUtils.parseNumber(text)
    val draft = UserGoals(userId, type.id, value ?: 0f, target, start)
    val preview by remember(draft) { sharedViewModel.previewProgress(draft, type) }.collectAsStateWithLifecycle(null)
    val isInOrder = target?.let { LocaleUtils.fromStoredDate(it) > LocaleUtils.toLocalDate(start) } != false

    // A new goal starts from where the user stands now.
    LaunchedEffect(preview?.currentValue) {
        val current = preview?.currentValue
        if (goal == null && text.isEmpty() && current != null) text = LocaleUtils.numberInput(current, type.unit)
    }

    AppSheet(title = "${stringResource(R.string.measurement_type_label_goal)}: ${type.getDisplayName(LocalContext.current)}", onDismiss = onDismiss) {
        NumberStepper(
            type = type,
            text = text,
            onTextChange = { text = it },
            onStep = { up -> text = steppedNumber(text, type.unit, type.inputType == InputFieldType.INT, up, decimalStep = 0.5f) },
            isLarge = true,
        )
        RowGroup {
            DateRow(stringResource(R.string.goal_start_date_label), LocaleUtils.toLocalDate(start), onChange = { start = LocaleUtils.startOfDay(it) })
            DateRow(
                title = stringResource(R.string.goal_target_date_label),
                date = target?.let { LocaleUtils.fromStoredDate(it) },
                onChange = { target = LocaleUtils.toStoredDate(it) },
                onClear = { target = null },
            )
        }
        Column {
            if (!isInOrder) Text(stringResource(R.string.goal_end_before_start), color = MaterialTheme.colorScheme.error)
            preview?.takeIf { value != null }?.let { Outlook(it) }
        }
        PrimaryButton(
            text = stringResource(R.string.report_save),
            enabled = value != null && isInOrder,
            onClick = {
                sharedViewModel.saveUserGoal(draft)
                onDismiss()
            },
        )
        if (goal != null) {
            TextButton(
                onClick = {
                    onDismiss()
                    sharedViewModel.deleteUserGoal(userId, type.id)
                    sharedViewModel.showSnackbar(
                        messageResId = R.string.toast_goal_deleted,
                        actionLabelResId = R.string.action_undo,
                        onAction = { sharedViewModel.saveUserGoal(goal) },
                    )
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.goal_delete), color = MaterialTheme.colorScheme.error) }
        }
    }
}

/** The pace the target date asks for, and when the current one gets there. */
@Composable
private fun Outlook(progress: GoalProgress) {
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    val days = progress.daysToTarget ?: 0
    if (days > 0 && !progress.isReached) {
        val perWeek = LocaleUtils.formatChange(progress.remainingToGoal / days * 7, progress.type.unit)
        Text(stringResource(R.string.report_per_week, perWeek), color = color)
    }
    if (!progress.isReached && progress.expectedDate != null) {
        Text(stringResource(R.string.goal_forecast, progress.dateText()), color = color)
    }
}

@Composable
private fun DateRow(title: String, date: LocalDate?, onChange: (LocalDate) -> Unit, onClear: (() -> Unit)? = null) {
    var isOpen by rememberSaveable { mutableStateOf(false) }
    ValueRow(
        title = title,
        value = date?.format(LocaleUtils.dateFormatter("dMMMy")) ?: stringResource(R.string.text_none),
        trailing = if (date != null && onClear != null) {
            { HeaderAction(Icons.Default.Close, stringResource(R.string.clear_button), onClick = onClear) }
        } else null,
        onClick = { isOpen = true },
    )
    if (isOpen) {
        DateInputDialog(
            title = title,
            initialTimestamp = LocaleUtils.startOfDay(date ?: LocalDate.now()),
            measurementIcon = MeasurementTypeIcon.IC_DATE,
            iconBackgroundColor = MaterialTheme.colorScheme.secondaryContainer,
            onDismiss = { isOpen = false },
            onConfirm = { onChange(LocaleUtils.toLocalDate(it)) },
        )
    }
}
