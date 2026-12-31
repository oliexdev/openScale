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
package com.health.openscale.ui.screen.scale

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.health.openscale.R
import com.health.openscale.core.bluetooth.BluetoothEvent
import com.health.openscale.core.bluetooth.BluetoothEvent.UserInteractionType
import com.health.openscale.core.data.ConnectionStatus
import com.health.openscale.core.data.MeasurementType
import com.health.openscale.core.data.User
import com.health.openscale.core.utils.LocaleUtils
import com.health.openscale.ui.screen.components.AppPage
import com.health.openscale.ui.screen.components.AppSheet
import com.health.openscale.ui.screen.components.HeaderSubtitle
import com.health.openscale.ui.screen.components.PageButtons
import com.health.openscale.ui.screen.components.PageColumn
import com.health.openscale.ui.screen.components.PillTextField
import com.health.openscale.ui.screen.components.PrimaryButton
import com.health.openscale.ui.screen.components.RowGroup
import com.health.openscale.ui.screen.components.UserAvatar
import com.health.openscale.ui.screen.components.ValueRow
import com.health.openscale.ui.shared.SharedViewModel
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull

private enum class WeighingStep { CHOOSE_HOLDER, CONNECTING, STEP_ON, LOADING, CHOOSE_USER, ENTER_CODE, NOTHING_NEW, NO_CONNECTION }

/** Connects to the saved scale and leads through the weigh-in. It is closed from outside once measurements arrived. */
@Composable
fun WeighingScreen(
    sharedViewModel: SharedViewModel,
    bluetoothViewModel: BluetoothViewModel,
    onClose: () -> Unit,
) {
    val access = rememberBluetoothAccess(bluetoothViewModel)
    val scale by bluetoothViewModel.savedDevice.collectAsStateWithLifecycle()
    val status by bluetoothViewModel.connectionStatus.collectAsStateWithLifecycle()
    val message by bluetoothViewModel.deviceMessage.collectAsStateWithLifecycle()
    val error by bluetoothViewModel.connectionError.collectAsStateWithLifecycle()
    val question by bluetoothViewModel.pendingUserInteractionEvent.collectAsStateWithLifecycle()
    val incoming by bluetoothViewModel.incomingMeasurements.collectAsStateWithLifecycle()
    val isDeveloperMode by bluetoothViewModel.developerModeEnabled.collectAsStateWithLifecycle(false)
    val selectedUser by sharedViewModel.selectedUser.collectAsStateWithLifecycle()
    val users by sharedViewModel.allUsers.collectAsStateWithLifecycle()
    val user = selectedUser ?: return

    var holderId by rememberSaveable { mutableStateOf<Int?>(null) }
    var attempt by rememberSaveable { mutableIntStateOf(0) }
    var hasEnded by rememberSaveable { mutableStateOf(false) }
    var isNothingNew by rememberSaveable { mutableStateOf(false) }
    var isCodeSent by rememberSaveable { mutableStateOf(false) }
    val holder = users.find { it.id == holderId }
    val isActive = status == ConnectionStatus.CONNECTED || status == ConnectionStatus.BROADCAST_LISTENING

    fun connect() {
        hasEnded = false
        isNothingNew = false
        isCodeSent = false
        sharedViewModel.setPendingReferenceUserForBle(holder)
        if (!isActive) bluetoothViewModel.connectToSavedDevice()
        attempt++
    }

    fun cancel() {
        sharedViewModel.setPendingReferenceUserForBle(null)
        bluetoothViewModel.clearPendingUserInteraction()
        bluetoothViewModel.disconnectDevice()
        onClose()
    }

    val canConnect = access == BluetoothAccess.READY && scale != null && (!user.useAssistedWeighing || holder != null)
    LaunchedEffect(canConnect) { if (canConnect && !hasEnded) connect() }
    LaunchedEffect(status, attempt) {
        if (attempt == 0 || status != ConnectionStatus.FAILED && status != ConnectionStatus.DISCONNECTED) return@LaunchedEffect
        // Right after connect() the old status still stands, and the last measurement may still be on its way into the database.
        delay(1.seconds)
        hasEnded = true
    }
    LaunchedEffect(Unit) { bluetoothViewModel.savedMeasurements.collect { if (it.isEmpty()) isNothingNew = true } }
    BackHandler { cancel() }

    val step = when {
        user.useAssistedWeighing && holder == null -> WeighingStep.CHOOSE_HOLDER
        question?.interactionType == UserInteractionType.CHOOSE_USER -> WeighingStep.CHOOSE_USER
        question?.interactionType == UserInteractionType.ENTER_CONSENT -> WeighingStep.ENTER_CODE
        incoming.count { it != null } > 1 -> WeighingStep.LOADING
        isActive -> WeighingStep.STEP_ON
        hasEnded -> if (isNothingNew) WeighingStep.NOTHING_NEW else WeighingStep.NO_CONNECTION
        else -> WeighingStep.CONNECTING
    }
    // The scale only asks for the code again if it did not accept the last one.
    val isCodeRejected = step == WeighingStep.ENTER_CODE && isCodeSent

    AppPage(
        title = scale?.label ?: stringResource(R.string.measurement_source_scale),
        subtitle = if (isDeveloperMode) ({
            HeaderSubtitle(stringResource(R.string.developer_banner_active), MaterialTheme.colorScheme.error)
        }) else null,
        onBack = ::cancel,
        closeInsteadOfBack = true,
    ) {
        if (access != BluetoothAccess.READY) {
            BluetoothAccessRequest(access)
            return@AppPage
        }
        ScaleStatus(
            badge = when (step) {
                WeighingStep.CONNECTING -> ScaleBadge.SEARCHING
                WeighingStep.CHOOSE_HOLDER, WeighingStep.NOTHING_NEW, WeighingStep.NO_CONNECTION -> ScaleBadge.IDLE
                else -> ScaleBadge.CONNECTED
            },
            title = when (step) {
                WeighingStep.CHOOSE_HOLDER -> stringResource(R.string.weighing_holder, user.name)
                WeighingStep.CONNECTING -> stringResource(R.string.weighing_connecting)
                WeighingStep.STEP_ON -> stringResource(R.string.weighing_step_on)
                WeighingStep.LOADING -> stringResource(R.string.weighing_loading)
                WeighingStep.CHOOSE_USER -> stringResource(R.string.weighing_who)
                WeighingStep.ENTER_CODE -> stringResource(R.string.dialog_bt_interaction_title_enter_consent)
                WeighingStep.NOTHING_NEW -> stringResource(R.string.weighing_nothing_new)
                WeighingStep.NO_CONNECTION -> stringResource(R.string.weighing_no_connection)
            },
            text = when (step) {
                WeighingStep.CHOOSE_HOLDER -> null
                WeighingStep.CONNECTING -> message ?: stringResource(R.string.scale_wake_up)
                WeighingStep.STEP_ON -> message ?: stringResource(R.string.weighing_connected)
                WeighingStep.LOADING -> stringResource(R.string.saved_measurements_message, incoming.count { it != null })
                WeighingStep.CHOOSE_USER -> stringResource(R.string.weighing_who_hint)
                WeighingStep.ENTER_CODE ->
                    if (isCodeRejected) null else stringResource(R.string.dialog_bt_interaction_desc_enter_consent_default)
                WeighingStep.NOTHING_NEW -> stringResource(R.string.weighing_nothing_new_hint)
                WeighingStep.NO_CONNECTION -> message ?: stringResource(R.string.scale_wake_up)
            },
            error = if (isCodeRejected) stringResource(R.string.bt_error_ucp_not_authorized) else error,
        ) {
            Column(Modifier.fillMaxWidth().padding(top = 24.dp)) {
                when (step) {
                    WeighingStep.CHOOSE_HOLDER -> HolderChoice(users.filter { it.id != user.id && !it.useAssistedWeighing }) { holderId = it.id }
                    WeighingStep.CHOOSE_USER -> question?.let { event ->
                        ScaleUserChoice(event) {
                            isCodeSent = false
                            bluetoothViewModel.provideUserInteractionFeedback(event.interactionType, it)
                        }
                    }
                    WeighingStep.ENTER_CODE -> CodeInput(isCodeRejected) {
                        isCodeSent = true
                        bluetoothViewModel.provideUserInteractionFeedback(UserInteractionType.ENTER_CONSENT, it)
                    }
                    else -> Unit
                }
            }
        }
        if (step == WeighingStep.NO_CONNECTION || step == WeighingStep.NOTHING_NEW) {
            PageButtons { PrimaryButton(stringResource(R.string.weighing_try_again), ::connect) }
        }
    }
}

/** Whoever holds a baby or a pet on the scale; their own weight is taken off. */
@Composable
private fun HolderChoice(holders: List<User>, onChoose: (User) -> Unit) {
    if (holders.isEmpty()) {
        Text(
            text = stringResource(R.string.error_no_reference_users_available),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
    RowGroup { holders.forEach { holder -> ValueRow(holder.name, leading = { UserAvatar(holder) }, onClick = { onChoose(holder) }) } }
}

/** The users the scale knows, each with the number the scale has for them. */
@Composable
private fun ScaleUserChoice(event: BluetoothEvent.UserInteractionRequired, onChoose: (Int) -> Unit) {
    val (names, numbers) = event.data as? Pair<*, *> ?: (null to null)
    if (names !is Array<*> || numbers !is IntArray || names.isEmpty() || names.size != numbers.size) {
        Text(stringResource(R.string.dialog_bt_error_loading_user_list_empty), color = MaterialTheme.colorScheme.error)
        return
    }
    RowGroup { names.forEachIndexed { index, name -> ValueRow(name.toString(), onClick = { onChoose(numbers[index]) }) } }
}

@Composable
private fun ColumnScope.CodeInput(isRejected: Boolean, onEnter: (Int) -> Unit) {
    var code by rememberSaveable { mutableStateOf("") }
    Column(Modifier.align(Alignment.CenterHorizontally).width(200.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        PillTextField(
            text = code,
            onTextChange = { text -> code = text.filter { it.isDigit() } },
            label = stringResource(R.string.dialog_bt_label_consent_code),
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            keyboardType = KeyboardType.Number,
            textAlign = TextAlign.Center,
            isError = isRejected && code.isEmpty(),
            modifier = Modifier.fillMaxWidth(),
        )
        PrimaryButton(stringResource(R.string.confirm_button), { code.toIntOrNull()?.let(onEnter) }, enabled = code.toIntOrNull() != null)
    }
}

/** What the scale has just sent; the place to correct whose measurement it is. */
@Composable
fun WeighedScreen(measurementIds: List<Int>, sharedViewModel: SharedViewModel, onBack: () -> Unit) {
    val users by sharedViewModel.allUsers.collectAsStateWithLifecycle()
    val measurements by remember(measurementIds) {
        combine(measurementIds.map(sharedViewModel::getMeasurementById)) { found -> found.filterNotNull() }
    }.collectAsStateWithLifecycle(null)
    val shown = measurements?.sortedByDescending { it.measurement.timestamp } ?: return
    var openedId by rememberSaveable { mutableStateOf<Int?>(null) }

    if (shown.isEmpty()) {
        LaunchedEffect(Unit) { onBack() }
        return
    }
    AppPage(
        title = pluralStringResource(R.plurals.measurement_count, shown.size, shown.size),
        subtitle = { HeaderSubtitle(stringResource(R.string.weighed_from_scale)) },
        onBack = onBack,
    ) {
        PageColumn {
            RowGroup {
                shown.forEach { item ->
                    val user = users.find { it.id == item.measurement.userId } ?: return@forEach
                    val weight = item.values.find { it.type.key == MeasurementType.WEIGHT }
                    ValueRow(
                        title = user.name,
                        supporting = LocaleUtils.formatMoment(item.measurement.timestamp),
                        value = weight?.let { LocaleUtils.formatMeasurement(it.value.floatValue ?: 0f, it.type.unit) },
                        leading = { UserAvatar(user) },
                        onClick = { openedId = item.measurement.id },
                    )
                }
            }
        }
    }
    shown.find { it.measurement.id == openedId }?.let { item ->
        AppSheet(title = stringResource(R.string.weighed_who), onDismiss = { openedId = null }) {
            RowGroup {
                users.forEach { user ->
                    ValueRow(
                        title = user.name,
                        selected = user.id == item.measurement.userId,
                        leading = { UserAvatar(user) },
                        onClick = {
                            openedId = null
                            if (user.id != item.measurement.userId) sharedViewModel.changeUserForMeasurements(listOf(item.measurement.id), user.id)
                        },
                    )
                }
            }
            RowGroup {
                ValueRow(
                    title = stringResource(R.string.weighed_delete),
                    destructive = true,
                    onClick = {
                        openedId = null
                        sharedViewModel.deleteMeasurement(item.measurement)
                    },
                )
            }
        }
    }
}
