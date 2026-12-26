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

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.health.openscale.R
import com.health.openscale.core.data.ActivityLevel
import com.health.openscale.core.data.AmputationPart
import com.health.openscale.core.data.GenderType
import com.health.openscale.core.data.Limb
import com.health.openscale.core.data.MeasurementType
import com.health.openscale.core.data.MeasurementTypeIcon
import com.health.openscale.core.data.UnitType
import com.health.openscale.core.data.User
import com.health.openscale.core.data.UserGoals
import com.health.openscale.core.data.UserIcon
import com.health.openscale.core.usecase.GoalProgress
import com.health.openscale.core.utils.CalculationUtils
import com.health.openscale.core.utils.ConverterUtils
import com.health.openscale.core.utils.LocaleUtils
import com.health.openscale.ui.screen.components.AppPage
import com.health.openscale.ui.screen.components.AppSheet
import com.health.openscale.ui.screen.components.GroupRow
import com.health.openscale.ui.screen.components.HeaderAction
import com.health.openscale.ui.screen.components.NumberStepper
import com.health.openscale.ui.screen.components.OptionSheet
import com.health.openscale.ui.screen.components.PageColumn
import com.health.openscale.ui.screen.components.PageMaxWidth
import com.health.openscale.ui.screen.components.PagePadding
import com.health.openscale.ui.screen.components.PillTextField
import com.health.openscale.ui.screen.components.PrimaryButton
import com.health.openscale.ui.screen.components.RowGroup
import com.health.openscale.ui.screen.components.RowLabel
import com.health.openscale.ui.screen.components.SectionTitle
import com.health.openscale.ui.screen.components.SegmentedChoice
import com.health.openscale.ui.screen.components.SwitchRow
import com.health.openscale.ui.screen.components.TonalButton
import com.health.openscale.ui.screen.components.TypeIcon
import com.health.openscale.ui.screen.components.UserAvatar
import com.health.openscale.ui.screen.components.ValueRow
import com.health.openscale.ui.screen.components.dateText
import com.health.openscale.ui.screen.components.statusText
import com.health.openscale.ui.screen.dialog.DateInputDialog
import com.health.openscale.ui.screen.dialog.DeleteConfirmationDialog
import com.health.openscale.ui.shared.SharedViewModel
import com.health.openscale.ui.theme.lineColor
import java.time.LocalDate
import java.util.Locale

private val HeightRangeCm = 40f..250f

/**
 * Everything about one user. Changes to a stored user apply at once; a new one is stored with the
 * button at the bottom.
 *
 * @param userId -1 for a new user.
 */
@Composable
fun UserDetailScreen(
    userId: Int,
    sharedViewModel: SharedViewModel,
    settingsViewModel: SettingsViewModel,
    onBack: () -> Unit,
) {
    val users by sharedViewModel.allUsers.collectAsStateWithLifecycle()
    val isNew = userId == -1
    var draft by rememberSaveable(stateSaver = DraftSaver) { mutableStateOf(NewUser) }
    // Nobody should get a sex or an age they did not enter: body values are calculated from both.
    var hasGender by rememberSaveable { mutableStateOf(!isNew) }
    var hasBirthDate by rememberSaveable { mutableStateOf(!isNew) }
    var isHeightValid by rememberSaveable { mutableStateOf(true) }
    val user = if (isNew) draft else users.find { it.id == userId } ?: return
    var name by rememberSaveable { mutableStateOf(user.name) }
    var isDeleteDialogOpen by rememberSaveable { mutableStateOf(false) }

    fun edit(change: (User) -> User) {
        if (isNew) draft = change(draft) else settingsViewModel.editUser(userId, change)
    }

    AppPage(
        title = if (isNew) stringResource(R.string.user_detail_add_user_title) else user.name,
        onBack = onBack,
        closeInsteadOfBack = isNew,
        actions = {
            if (!isNew && users.size > 1) {
                HeaderAction(Icons.Outlined.Delete, stringResource(R.string.user_settings_content_description_delete)) { isDeleteDialogOpen = true }
            }
        },
    ) {
        PageColumn(Modifier.weight(1f)) {
            val nameLabel = stringResource(R.string.user_detail_label_name)
            PillTextField(
                text = name,
                onTextChange = { text ->
                    name = text
                    if (isNew || text.isNotBlank()) edit { it.copy(name = text.trim()) }
                },
                label = nameLabel,
                placeholder = nameLabel,
                containerColor = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier.fillMaxWidth(),
            )
            AvatarRow(user) { icon -> edit { it.copy(icon = icon) } }
            SegmentedChoice(
                options = GenderType.entries,
                selected = user.gender.takeIf { hasGender },
                onSelect = { gender ->
                    hasGender = true
                    if (gender != null) edit { it.copy(gender = gender) }
                },
                label = { it?.getDisplayName(LocalContext.current).orEmpty() },
            )
            RowGroup {
                BirthDateRow(user, hasBirthDate) { date ->
                    hasBirthDate = true
                    edit { it.copy(birthDate = date) }
                }
                HeightRow(user, sharedViewModel, onValid = { isHeightValid = it }) { height -> edit { it.copy(heightCm = height) } }
                ActivityRow(user) { level -> edit { it.copy(activityLevel = level) } }
                SwitchRow(
                    title = stringResource(R.string.user_detail_label_assisted_weighting),
                    supporting = stringResource(R.string.user_assisted_weighing_hint),
                    checked = user.useAssistedWeighing,
                    onCheckedChange = { isOn -> edit { it.copy(useAssistedWeighing = isOn) } },
                )
                AmputationRow(user) { amputations -> edit { it.copy(amputations = amputations) } }
            }
            if (!isNew) Goals(user, sharedViewModel)
        }
        if (isNew) {
            PrimaryButton(
                text = stringResource(R.string.user_create),
                enabled = user.name.isNotBlank() && hasGender && hasBirthDate && isHeightValid,
                onClick = {
                    settingsViewModel.createUser(user)
                    onBack()
                },
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .widthIn(max = PageMaxWidth)
                    .padding(horizontal = PagePadding, vertical = 12.dp),
            )
        }
    }

    if (isDeleteDialogOpen) {
        DeleteConfirmationDialog(
            onDismissRequest = { isDeleteDialogOpen = false },
            onConfirm = {
                settingsViewModel.deleteUser(user)
                onBack()
            },
            title = stringResource(R.string.dialog_title_delete_user, user.name),
            text = stringResource(R.string.dialog_text_delete_user),
        )
    }
}

private val NewUser
    get() = User(
        name = "",
        birthDate = LocaleUtils.toStoredDate(LocalDate.now().minusYears(30)),
        gender = GenderType.MALE,
        heightCm = 170f,
        activityLevel = ActivityLevel.MILD,
        useAssistedWeighing = false,
    )

private val DraftSaver = listSaver<User, Any>(
    save = { user ->
        listOf(
            user.name, user.icon.name, user.birthDate, user.gender.name, user.heightCm, user.activityLevel.name, user.useAssistedWeighing,
            ArrayList(user.amputations.flatMap { (limb, part) -> listOf(limb.name, part.name) }),
        )
    },
    restore = { saved ->
        User(
            name = saved[0] as String,
            icon = UserIcon.valueOf(saved[1] as String),
            birthDate = saved[2] as Long,
            gender = GenderType.valueOf(saved[3] as String),
            heightCm = saved[4] as Float,
            activityLevel = ActivityLevel.valueOf(saved[5] as String),
            useAssistedWeighing = saved[6] as Boolean,
            amputations = (saved[7] as List<*>).chunked(2).associate { (limb, part) ->
                Limb.valueOf(limb as String) to AmputationPart.valueOf(part as String)
            },
        )
    },
)

@Composable
private fun AvatarRow(user: User, onSelect: (UserIcon) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.SpaceBetween) {
        UserIcon.entries.forEach { icon ->
            val isSelected = icon == user.icon
            UserAvatar(
                name = user.name,
                icon = icon,
                size = 44.dp,
                containerColor = animateColorAsState(if (isSelected) colors.primary else colors.surfaceContainer).value,
                contentColor = if (isSelected) colors.onPrimary else colors.onSurfaceVariant,
                modifier = Modifier.clip(CircleShape).selectable(isSelected, role = Role.RadioButton, onClick = { onSelect(icon) }),
            )
        }
    }
}

@Composable
private fun BirthDateRow(user: User, isKnown: Boolean, onChange: (Long) -> Unit) {
    val title = stringResource(R.string.user_detail_label_birth_date)
    val date = LocaleUtils.fromStoredDate(user.birthDate)
    var isOpen by rememberSaveable { mutableStateOf(false) }
    ValueRow(
        title = title,
        supporting = if (isKnown) LocaleUtils.formatAge(CalculationUtils.ageOn(System.currentTimeMillis(), user.birthDate)) else null,
        value = if (isKnown) date.format(LocaleUtils.dateFormatter("dMMMy")) else "–",
        onClick = { isOpen = true },
    )
    if (isOpen) {
        DateInputDialog(
            title = title,
            initialTimestamp = LocaleUtils.startOfDay(date),
            measurementIcon = MeasurementTypeIcon.IC_DATE,
            iconBackgroundColor = MaterialTheme.colorScheme.secondaryContainer,
            onDismiss = { isOpen = false },
            onConfirm = { onChange(LocaleUtils.toStoredDate(LocaleUtils.toLocalDate(it))) },
            isSelectable = { it <= LocalDate.now() },
        )
    }
}

/** Always stored in cm; the unit only says how it is entered. */
@Composable
private fun HeightRow(user: User, sharedViewModel: SharedViewModel, onValid: (Boolean) -> Unit, onChange: (Float) -> Unit) {
    val title = stringResource(R.string.user_detail_label_height)
    // Whoever measures their waist in inches does so with their height as well.
    val waistUnit = sharedViewModel.measurementTypes.collectAsStateWithLifecycle().value.find { it.key == MeasurementType.WAIST }?.unit
    var chosenUnit by rememberSaveable { mutableStateOf<UnitType?>(null) }
    val unit = chosenUnit ?: waistUnit ?: UnitType.CM
    val otherUnit = if (unit == UnitType.CM) UnitType.INCH else UnitType.CM

    fun textOf(cm: Float) = LocaleUtils.formatNumber(
        ConverterUtils.convertFloatValueUnit(cm, UnitType.CM, unit).toDouble(), maxFraction = 1, locale = Locale.getDefault(),
    )
    var text by rememberSaveable(unit) { mutableStateOf(textOf(user.heightCm)) }
    val isValid = LocaleUtils.parseNumber(text)?.let { ConverterUtils.convertFloatValueUnit(it, unit, UnitType.CM) in HeightRangeCm } == true

    fun set(newText: String) {
        text = newText
        val height = LocaleUtils.parseNumber(newText)?.let { ConverterUtils.convertFloatValueUnit(it, unit, UnitType.CM) }
        onValid(height != null && height in HeightRangeCm)
        if (height != null && height in HeightRangeCm) onChange(height)
    }

    GroupRow(contentPadding = PaddingValues(start = 16.dp, top = 4.dp, end = 8.dp, bottom = 4.dp)) {
        RowLabel(title)
        NumberStepper(
            text = text,
            unit = unit.displayName,
            label = title,
            onTextChange = ::set,
            onStep = { up ->
                val step = if (unit == UnitType.CM) 1f else 0.5f
                val number = (LocaleUtils.parseNumber(text) ?: 0f) + if (up) step else -step
                set(LocaleUtils.formatNumber(number.coerceAtLeast(0f).toDouble(), maxFraction = 1, locale = Locale.getDefault()))
            },
            isError = !isValid,
            onUnitClick = { chosenUnit = otherUnit },
            unitClickLabel = stringResource(R.string.user_height_unit_change, unit.displayName, otherUnit.displayName),
        )
    }
}

@Composable
private fun ActivityRow(user: User, onSelect: (ActivityLevel) -> Unit) {
    val title = stringResource(R.string.user_detail_label_activity_level)
    var isOpen by rememberSaveable { mutableStateOf(false) }
    ValueRow(title, value = stringResource(user.activityLevel.displayNameResId), onClick = { isOpen = true })
    if (isOpen) {
        OptionSheet(
            title = title,
            options = ActivityLevel.entries,
            selected = user.activityLevel,
            onSelect = onSelect,
            onDismiss = { isOpen = false },
            label = { stringResource(it.displayNameResId) },
        )
    }
}

@Composable
private fun AmputationRow(user: User, onChange: (Map<Limb, AmputationPart>) -> Unit) {
    val title = stringResource(R.string.amputation_correction_label)
    val amputations = user.amputations
    var isOpen by rememberSaveable { mutableStateOf(false) }
    ValueRow(
        title = title,
        value = if (amputations.size > 1) stringResource(R.string.items_selected_count, amputations.size) else AmputationPart.toSummaryString(amputations),
        onClick = { isOpen = true },
    )
    if (isOpen) {
        AppSheet(title = title, onDismiss = { isOpen = false }) {
            Limb.entries.forEach { limb ->
                SectionTitle(stringResource(limb.displayNameResId))
                FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    (listOf(null) + limb.parts).forEach { part ->
                        FilterChip(
                            selected = amputations[limb] == part,
                            onClick = { onChange(if (part == null) amputations - limb else amputations + (limb to part)) },
                            label = { Text(stringResource(part?.displayNameResId ?: R.string.amputation_none)) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun Goals(user: User, sharedViewModel: SharedViewModel) {
    val types by sharedViewModel.measurementTypes.collectAsStateWithLifecycle()
    val goals by remember(user.id) { sharedViewModel.getAllGoalsForUser(user.id) }.collectAsStateWithLifecycle(emptyList())
    val progress by remember(user.id) { sharedViewModel.goalProgressOf(user.id) }.collectAsStateWithLifecycle(emptyList())
    val freeTypes = types.filter { type ->
        type.isNumeric && type.isEnabled && !type.isDerived && goals.none { it.measurementTypeId == type.id }
    }
    var isTypeSheetOpen by rememberSaveable { mutableStateOf(false) }
    var openedTypeId by rememberSaveable { mutableStateOf<Int?>(null) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (goals.isNotEmpty()) {
            SectionTitle(stringResource(R.string.overview_goals))
            RowGroup {
                types.forEach { type ->
                    val goal = goals.find { it.measurementTypeId == type.id } ?: return@forEach
                    GoalRow(type, goal, progress.find { it.type.id == type.id }) { openedTypeId = type.id }
                }
            }
        }
        if (freeTypes.isNotEmpty()) {
            TonalButton(stringResource(R.string.goal_add), icon = Icons.Default.Add, onClick = { isTypeSheetOpen = true })
        }
    }
    if (isTypeSheetOpen) {
        OptionSheet(
            title = stringResource(R.string.goal_add),
            options = freeTypes,
            selected = null,
            onSelect = { openedTypeId = it.id },
            onDismiss = { isTypeSheetOpen = false },
            label = { it.getDisplayName(LocalContext.current) },
            leading = { TypeIcon(it) },
        )
    }
    types.find { it.id == openedTypeId }?.let { type ->
        UserGoalSheet(user.id, type, goals.find { it.measurementTypeId == type.id }, sharedViewModel, onDismiss = { openedTypeId = null })
    }
}

/** @param progress null as long as there is no reading to compare with. */
@Composable
private fun GoalRow(type: MeasurementType, goal: UserGoals, progress: GoalProgress?, onClick: () -> Unit) {
    GroupRow(onClick = onClick, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)) {
        TypeIcon(type)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val small = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(type.getDisplayName(LocalContext.current), Modifier.weight(1f))
                if (progress != null) Text(progress.dateText(), style = small)
            }
            if (progress != null) {
                val fraction = if (progress.isReached) 1f else progress.goalFraction ?: 0f
                LinearProgressIndicator(
                    progress = { fraction },
                    color = MaterialTheme.colorScheme.lineColor(type.color),
                    trackColor = MaterialTheme.colorScheme.outlineVariant,
                    gapSize = 0.dp,
                    drawStopIndicator = {},
                    modifier = Modifier.fillMaxWidth().height(6.dp),
                )
            }
            Text(progress?.statusText() ?: LocaleUtils.formatMeasurement(goal.goalValue, type.unit), style = small)
        }
    }
}
