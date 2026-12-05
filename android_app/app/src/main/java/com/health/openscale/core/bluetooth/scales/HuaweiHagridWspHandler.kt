/*
 * openScale
 * Copyright (C) 2026 openScale contributors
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
package com.health.openscale.core.bluetooth.scales

import android.util.SparseArray
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Key
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.health.openscale.R
import com.health.openscale.core.data.MeasurementType
import com.health.openscale.core.bluetooth.data.ScaleMeasurement
import com.health.openscale.core.bluetooth.data.ScaleUser
import com.health.openscale.core.bluetooth.libs.HuaweiHagridSecretProvider
import com.health.openscale.core.bluetooth.libs.HuaweiHagridWspLib
import com.health.openscale.core.data.GenderType
import com.health.openscale.core.service.ScannedDeviceInfo
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt
import com.health.openscale.core.data.Bpm
import com.health.openscale.core.data.Kcal
import com.health.openscale.core.data.Kg
import com.health.openscale.core.data.Ohm
import com.health.openscale.core.data.Percent
import com.health.openscale.core.bluetooth.libs.HuaweiScale3BodyComposition

/**
 * Huawei/Honor Hagrid WSP scale handler.
 *
 * Authentication uses only CAK/C1/C2 values explicitly configured in driver
 * settings. This handler intentionally does not contain Huawei Health key
 * extraction, Frida, root, APK, or native white-box logic.
 */
class HuaweiHagridWspHandler(
    private val secretProvider: HuaweiHagridSecretProvider =
        HuaweiHagridSecretProvider.DriverSettings(
            cakKey = SETTINGS_KEY_CAK_HEX,
            c1Key = SETTINGS_KEY_C1_HEX,
            c2Key = SETTINGS_KEY_C2_HEX
        ),
    private val randomBytes: (Int) -> ByteArray = { size ->
        ByteArray(size).also { SecureRandom().nextBytes(it) }
    }
) : ScaleDeviceHandler() {

    private val svcUserData = uuid16(0x181C)
    private val svcCurrentTime = uuid16(0x1805)
    private val svcBodyComposition = uuid16(0x181B)
    private val svcWeightScale = uuid16(0x181D)

    private val chrRequestAuth = UUID.fromString("02b2a08e-f8b0-4047-b1fd-f4e0efeee679")
    private val chrAuthToken = UUID.fromString("32330a04-15d9-421a-91c5-2a2d5c7525c9")
    private val chrSendWorkKey = UUID.fromString("a3d330f8-b84f-4f48-a78c-f8d1e33b597a")
    private val chrBindRequest = UUID.fromString("42596cbe-d291-4da3-8ca6-d1ae5d1c9174")
    private val chrSetUserInfo = UUID.fromString("8cc61d7d-66c0-4802-89c3-38c5a163592e")
    private val chrGetManagerInfo = UUID.fromString("4338c65e-ed8e-4085-bbea-a25e33ca6b54")
    private val chrCurrentTime = uuid16(0x2A2B)
    private val chrProductInfo = UUID.fromString("75143e79-f878-4a00-a628-edc40509de7e")
    private val chrScaleVersion = UUID.fromString("1f5d3d5c-496d-4290-af03-c7a8d5419741")
    private val chrGetWeightUnit = UUID.fromString("7e6dbc73-42e7-45b9-a6ec-6aa2d7834695")
    private val chrMeasurementStatusPoll = UUID.fromString("bfc36f6e-4150-4a4b-9052-3d359e52962e")
    private val chrMeasurementStatusResult = UUID.fromString("ba216311-1787-472b-bef6-3eb29e62293e")
    private val chrWeightMeasurement = uuid16(0x2A9D)
    private val chrBodyCompositionMeasurement = uuid16(0x2A9C)
    private val chrRealtimeWeight = UUID.fromString("46797c17-d639-488d-9476-4789e8472878")
    private val chrHistoryWeight = UUID.fromString("0212f42a-5f19-4bc1-ba52-d7ec7ccb71a4")

    private val accumulators = ConcurrentHashMap<UUID, HuaweiHagridWspLib.FrameAccumulator>()
    private var reportedProfile: HuaweiHagridWspLib.HagridProductProfile? = null
    private val productProfile: HuaweiHagridWspLib.HagridProductProfile
        get() = reportedProfile ?: HuaweiHagridWspLib.productProfileForMarker(MODEL_MARKERS.getValue(model.id))
    private var pendingCapabilityBits: HuaweiHagridWspLib.HagridCapabilityBits? = null
    private var configuredSecrets: HuaweiHagridWspLib.HagridSecrets? = null
    private var pendingRandA: ByteArray? = null
    private var pendingRandB: ByteArray? = null
    private var session: HuaweiHagridWspLib.HagridSession? = null
    private var handshakeState = HandshakeState.IDLE
    private var currentUserInfoSync: ScaleUser? = null
    private var userInfoSyncGeneration = 0
    private var lastManagerInfo: HuaweiHagridWspLib.HagridManagerInfo? = null
    private var pendingProfileSyncAfterManagerInfo: ScaleUser? = null
    private var managerInfoReadGeneration = 0
    private var historyReadActive = false
    private var historyReadCount = 0
    private val publishedHistoryKeys = mutableSetOf<String>()
    private var measurementStatusPollingActive = false
    private var measurementStatusPollCount = 0
    private var measurementStatusPollJob: Job? = null
    private var measurementStatusReady = false
    private var postStatusMeasurementReadsStarted = false
    private var pendingRealtimeMeasurement: HuaweiHagridWspLib.HagridWeightMeasurement? = null
    private var pendingRealtimeUser: ScaleUser? = null
    private var measurementCycleCompleted = false
    private var measurementPublished = false
    private var rearmPollingJob: Job? = null
    private var rearmPollOutstanding = false

    @Composable
    override fun DeviceConfigurationUi() {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = stringResource(R.string.huawei_hagrid_secrets_title),
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                text = stringResource(R.string.huawei_hagrid_secrets_description),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            SecretHexField("CAK", SETTINGS_KEY_CAK_HEX)
            SecretHexField("C1", SETTINGS_KEY_C1_HEX)
            SecretHexField("C2", SETTINGS_KEY_C2_HEX)
        }
    }

    @Composable
    private fun SecretHexField(label: String, key: String) {
        val persistedValue = settingsGetString(key) ?: ""
        var inputValue by remember(persistedValue) { mutableStateOf(persistedValue) }
        var lastSavedValue by remember(persistedValue) { mutableStateOf(persistedValue) }
        val isValid = inputValue.length == 32
        val showError = inputValue.isNotEmpty() && !isValid
        val isSaved = inputValue.isNotEmpty() && isValid && inputValue == lastSavedValue

        LaunchedEffect(inputValue) {
            when {
                inputValue.isEmpty() && lastSavedValue.isNotEmpty() -> {
                    settingsPutString(key, "")
                    lastSavedValue = ""
                }
                isValid && inputValue != lastSavedValue -> {
                    settingsPutString(key, inputValue)
                    lastSavedValue = inputValue
                }
            }
        }

        OutlinedTextField(
            value = inputValue,
            onValueChange = { newValue ->
                val filtered = newValue
                    .filter { it.isDigit() || it.lowercaseChar() in 'a'..'f' }
                    .uppercase(Locale.US)
                if (filtered.length <= 32) {
                    inputValue = filtered
                }
            },
            label = { Text(label) },
            modifier = Modifier.fillMaxWidth(),
            leadingIcon = { Icon(Icons.Default.Key, contentDescription = null) },
            singleLine = true,
            isError = showError,
            visualTransformation = PasswordVisualTransformation(),
            supportingText = {
                Row(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = when {
                            showError -> stringResource(R.string.huawei_hagrid_secret_invalid)
                            isSaved -> stringResource(R.string.huawei_hagrid_secret_saved)
                            else -> ""
                        },
                        color = if (showError) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.primary
                        }
                    )
                    Spacer(modifier = Modifier.weight(1f))
                    Text("${inputValue.length}/32")
                }
            }
        )
    }

    override val models = listOf(
        HUAWEI_SCALE_2_PRO,
        HUAWEI_SCALE_3_PRO,
        HUAWEI_SCALE_3,
        HONOR_SCALE_2,
        HUAWEI_WSP_SCALE,
    )

    override fun supportFor(device: ScannedDeviceInfo): DeviceSupport? {
        val marker = findProductMarker(device) ?: return null
        return when (HuaweiHagridWspLib.productProfileForMarker(marker).family) {
            HuaweiHagridWspLib.HagridProductFamily.SCALE_2_PRO -> HUAWEI_SCALE_2_PRO
            HuaweiHagridWspLib.HagridProductFamily.SCALE_3_PRO -> HUAWEI_SCALE_3_PRO
            HuaweiHagridWspLib.HagridProductFamily.SCALE_3 -> HUAWEI_SCALE_3
            HuaweiHagridWspLib.HagridProductFamily.HONOR_SCALE_2 -> HONOR_SCALE_2
            HuaweiHagridWspLib.HagridProductFamily.DOBBY,
            HuaweiHagridWspLib.HagridProductFamily.UNKNOWN -> HUAWEI_WSP_SCALE
        }
    }

    override fun onConnected(user: ScaleUser) {
        reportedProfile = null
        pendingCapabilityBits = findCapabilityBits()
        accumulators.clear()
        pendingRandA = null
        pendingRandB = null
        session = null
        stopMeasurementStatusPolling()
        stopRearmPolling()
        configuredSecrets = loadConfiguredSecrets()
        handshakeState = if (configuredSecrets == null) {
            HandshakeState.PROBE_ONLY
        } else {
            HandshakeState.WAITING_AUTH_CHALLENGE
        }
        currentUserInfoSync = null
        userInfoSyncGeneration++
        lastManagerInfo = null
        pendingProfileSyncAfterManagerInfo = null
        managerInfoReadGeneration++
        historyReadActive = false
        historyReadCount = 0
        publishedHistoryKeys.clear()
        postStatusMeasurementReadsStarted = false
        pendingRealtimeMeasurement = null
        pendingRealtimeUser = null
        measurementCycleCompleted = false
        measurementPublished = false
        measurementStatusReady = false

        setNotifyIfPresent(svcUserData, chrRequestAuth)
        setNotifyIfPresent(svcUserData, chrAuthToken)
        setNotifyIfPresent(svcUserData, chrSendWorkKey)
        setNotifyIfPresent(svcUserData, chrBindRequest)
        setNotifyIfPresent(svcUserData, chrSetUserInfo)
        setNotifyIfPresent(svcUserData, chrGetManagerInfo)
        setNotifyIfPresent(svcCurrentTime, chrCurrentTime)
        setNotifyIfPresent(svcCurrentTime, chrProductInfo)
        setNotifyIfPresent(svcCurrentTime, chrScaleVersion)
        setNotifyIfPresent(svcCurrentTime, chrGetWeightUnit)
        setNotifyIfPresent(svcCurrentTime, chrMeasurementStatusPoll)
        setNotifyIfPresent(svcCurrentTime, chrMeasurementStatusResult)
        setNotifyIfPresent(svcBodyComposition, chrBodyCompositionMeasurement)
        setNotifyIfPresent(svcWeightScale, chrWeightMeasurement)
        setNotifyIfPresent(svcBodyComposition, chrRealtimeWeight)
        setNotifyIfPresent(svcBodyComposition, chrHistoryWeight)

        userInfo(R.string.bt_info_step_on_scale)
        logI(
            if (configuredSecrets == null) {
                "Huawei Hagrid WSP secrets missing; using probe-only mode"
            } else {
                "Huawei Hagrid WSP secrets configured; starting authentication"
            }
        )
        logDeviceProfile("model")

        writeWspPlainIfPresent(svcUserData, chrRequestAuth, ByteArray(0))
        if (configuredSecrets == null) {
            writeWspPlainIfPresent(svcCurrentTime, chrCurrentTime, HuaweiHagridWspLib.currentTimePayload())
        }
    }

    override fun onNotification(characteristic: UUID, data: ByteArray, user: ScaleUser) {
        if (HuaweiHagridWspLib.hasNotificationFramePrefix(data)) {
            val frameCopy = data.copyOf()
            val accumulator = accumulators.computeIfAbsent(characteristic) {
                HuaweiHagridWspLib.FrameAccumulator()
            }

            val payload = accumulator.ingest(frameCopy) ?: return
            handleWspNotification(characteristic, payload, accumulator.lastCompletedEncrypted, user)
            return
        }

        handleRawNotification(characteristic, data, user)
    }

    override fun onDisconnected() {
        logI("Huawei Hagrid disconnected")
        stopMeasurementStatusPolling()
        stopRearmPolling()
        accumulators.clear()
        pendingRandA = null
        pendingRandB = null
        session = null
        configuredSecrets = null
        currentUserInfoSync = null
        userInfoSyncGeneration++
        lastManagerInfo = null
        pendingProfileSyncAfterManagerInfo = null
        managerInfoReadGeneration++
        historyReadActive = false
        historyReadCount = 0
        publishedHistoryKeys.clear()
        postStatusMeasurementReadsStarted = false
        pendingRealtimeMeasurement = null
        pendingRealtimeUser = null
        measurementCycleCompleted = false
        measurementStatusReady = false
        handshakeState = HandshakeState.IDLE
    }

    private fun handleWspNotification(
        characteristic: UUID,
        rawPayload: ByteArray,
        encrypted: Boolean,
        user: ScaleUser
    ) {
        val payload = if (encrypted) {
            val activeSession = session
            if (activeSession == null) {
                logW("Encrypted Hagrid notification before work key: chr=${characteristicLabel(characteristic)} len=${rawPayload.size}")
                return
            }
            runCatching { HuaweiHagridWspLib.decryptPayload(rawPayload.copyOf(), activeSession.workKey) }
                .getOrElse { error ->
                    logW("Failed to decrypt Hagrid notification chr=${characteristicLabel(characteristic)}: ${error.message}")
                    return
                }
        } else {
            rawPayload.copyOf()
        }

        logD(
            "Huawei Hagrid WSP notification chr=${characteristicLabel(characteristic)} " +
                "encrypted=$encrypted rawLen=${rawPayload.size} plainLen=${payload.size}"
        )

        when (characteristic) {
            chrRealtimeWeight,
            chrBindRequest,
            chrBodyCompositionMeasurement,
            chrWeightMeasurement -> handleRealtimePayload(payload, user)

            chrRequestAuth -> handleAuthChallenge(payload)
            chrAuthToken -> handleAuthResponse(payload)
            chrSendWorkKey -> handleWorkKeyAck(payload, user)
            chrSetUserInfo -> handleUserInfoAck(payload)
            chrGetManagerInfo -> handleManagerInfoPayload(payload)
            chrProductInfo -> handleProductInfoPayload(payload)
            chrScaleVersion -> handleScaleVersionPayload(payload)
            chrGetWeightUnit -> handleWeightUnitPayload(payload)
            chrMeasurementStatusPoll,
            chrMeasurementStatusResult -> handleMeasurementStatusPayload(payload, user)
            chrHistoryWeight -> handleHistoryWeightPayload(payload, user)
            chrCurrentTime -> logD("Huawei Hagrid time-sync ack len=${payload.size}")
            else -> logD("Unhandled Hagrid WSP notification chr=${characteristicLabel(characteristic)} len=${payload.size}")
        }
    }

    private fun handleRawNotification(characteristic: UUID, payload: ByteArray, user: ScaleUser) {
        when (characteristic) {
            chrWeightMeasurement -> handleStandardWeightPayload(payload, user)
            chrBodyCompositionMeasurement -> handleStandardBodyCompositionPayload(payload, user)
            chrRealtimeWeight,
            chrBindRequest -> handleRealtimePayload(payload, user)
            chrSetUserInfo -> handleUserInfoAck(payload)
            chrGetManagerInfo -> handleManagerInfoPayload(payload)
            chrProductInfo -> handleProductInfoPayload(payload)
            chrScaleVersion -> handleScaleVersionPayload(payload)
            chrGetWeightUnit -> handleWeightUnitPayload(payload)
            chrMeasurementStatusPoll,
            chrMeasurementStatusResult -> handleMeasurementStatusPayload(payload, user)
            chrHistoryWeight -> handleHistoryWeightPayload(payload, user)
            else -> logD("Unhandled Hagrid raw notification chr=${characteristicLabel(characteristic)} len=${payload.size}")
        }
    }

    private fun handleAuthChallenge(payload: ByteArray) {
        // Some firmwares append a status byte after the 16-byte challenge
        // (e.g. Scale 3 fw 2.0.0.70 sends 17 bytes: randA || 0x00).
        if (payload.size < 16) {
            logW("Ignoring invalid Hagrid auth challenge length=${payload.size}")
            return
        }

        val secrets = configuredSecrets
        if (secrets == null) {
            logD("Hagrid auth challenge received without configured secrets; staying probe-only")
            writeWspPlainIfPresent(svcBodyComposition, chrRealtimeWeight, ByteArray(0))
            return
        }

        val randA = payload.copyOfRange(0, 16)
        val randB = randomBytes(16)
        require(randB.size == 16) { "randomBytes(16) returned ${randB.size} bytes" }
        pendingRandA = randA
        pendingRandB = randB
        handshakeState = HandshakeState.AUTH_TOKEN_SENT

        val authPayload = HuaweiHagridWspLib.buildAuthTokenPayload(randA, randB, secrets.cak)
        logI("Sending Huawei Hagrid auth token (${authPayload.size} bytes)")
        writeWspPlainIfPresent(svcUserData, chrAuthToken, authPayload)
    }

    private fun handleAuthResponse(payload: ByteArray) {
        val secrets = configuredSecrets
        val randA = pendingRandA
        val randB = pendingRandB
        if (secrets == null || randA == null || randB == null) {
            logW("Hagrid auth response received without pending auth state")
            return
        }

        if (!HuaweiHagridWspLib.isValidAuthResponsePayload(payload, randA, randB, secrets.cak)) {
            handshakeState = HandshakeState.AUTH_FAILED
            logW("Huawei Hagrid auth response verification failed (${payload.size} bytes)")
            return
        }

        if (address.isBlank()) {
            handshakeState = HandshakeState.AUTH_FAILED
            logW("Cannot derive Huawei Hagrid root key without Bluetooth address")
            return
        }

        val rootKey = runCatching {
            HuaweiHagridWspLib.deriveHagridRootKey(
                secrets.c1,
                secrets.c2,
                HuaweiHagridWspLib.hagridC3FromBluetoothAddress(address)
            )
        }.getOrElse { error ->
            handshakeState = HandshakeState.AUTH_FAILED
            logW("Cannot derive Huawei Hagrid root key: ${error.message}")
            return
        }

        val workKey = randomBytes(16)
        val iv = randomBytes(16)
        require(workKey.size == 16) { "randomBytes(16) returned ${workKey.size} bytes for workKey" }
        require(iv.size == 16) { "randomBytes(16) returned ${iv.size} bytes for work-key IV" }
        session = HuaweiHagridWspLib.HagridSession(randA.copyOf(), randB.copyOf(), rootKey, workKey.copyOf())
        handshakeState = HandshakeState.WORK_KEY_SENT

        logI("Huawei Hagrid auth verified; sending encrypted work key")
        writeWspFramesIfPresent(
            svcUserData,
            chrSendWorkKey,
            HuaweiHagridWspLib.buildSendWorkKeyFrames(workKey, rootKey, iv)
        )
    }

    private fun handleWorkKeyAck(payload: ByteArray, user: ScaleUser) {
        val status = payload.firstOrNull()?.toInt()?.and(0xFF)
        if (status != 0x00) {
            handshakeState = HandshakeState.AUTH_FAILED
            logW("Huawei Hagrid work key rejected: status=${status ?: -1}")
            return
        }

        logI("Huawei Hagrid work key accepted; syncing time and selected profile")
        writeWspPlainIfPresent(svcCurrentTime, chrCurrentTime, HuaweiHagridWspLib.currentTimePayload())
        readManagerInfoBeforeProfileSync(user)
    }

    private fun readManagerInfoBeforeProfileSync(user: ScaleUser) {
        if (!hasCharacteristic(svcUserData, chrGetManagerInfo)) {
            beginUserProfileSync(user)
            return
        }

        pendingProfileSyncAfterManagerInfo = user
        val generation = ++managerInfoReadGeneration
        writeWspPlainIfPresent(svcUserData, chrGetManagerInfo, ByteArray(0))
        scope.launch {
            delay(MANAGER_INFO_TIMEOUT_MS)
            if (pendingProfileSyncAfterManagerInfo?.id == user.id && managerInfoReadGeneration == generation) {
                logW("Huawei Hagrid manager-info read timed out; using local HUID")
                pendingProfileSyncAfterManagerInfo = null
                beginUserProfileSync(user)
            }
        }
    }

    private fun beginUserProfileSync(selectedUser: ScaleUser) {
        if (!sendEncryptedUserInfo(selectedUser)) {
            handshakeState = HandshakeState.READY
            sendPostUserReads()
            return
        }

        currentUserInfoSync = selectedUser
        handshakeState = HandshakeState.USER_INFO_SENT
        val generation = ++userInfoSyncGeneration
        scope.launch {
            delay(USER_INFO_ACK_TIMEOUT_MS)
            if (
                handshakeState == HandshakeState.USER_INFO_SENT &&
                userInfoSyncGeneration == generation &&
                currentUserInfoSync?.id == selectedUser.id
            ) {
                logW("Huawei Hagrid set-user-info ack timed out; continuing with post-auth reads")
                currentUserInfoSync = null
                handshakeState = HandshakeState.READY
                sendPostUserReads()
            }
        }
    }

    private fun sendEncryptedUserInfo(user: ScaleUser): Boolean {
        val activeSession = session
        if (activeSession == null) {
            logW("Cannot send Huawei Hagrid user-info without an active work key")
            return false
        }
        if (!hasCharacteristic(svcUserData, chrSetUserInfo)) {
            logD("Characteristic missing, skip encrypted Huawei Hagrid user-info write")
            return false
        }

        val info = buildUserInfo(user)
        val plaintext = HuaweiHagridWspLib.buildUserInfoPayload(info)
        val iv = randomBytes(16)
        require(iv.size == 16) { "randomBytes(16) returned ${iv.size} bytes for user-info IV" }

        logD(
            "Sending encrypted Huawei Hagrid user-info: userId=${user.id} " +
                "payloadLen=${plaintext.size} huidPresent=${info.huid.isNotBlank()}"
        )
        HuaweiHagridWspLib.buildEncryptedWriteFrames(plaintext, activeSession.workKey, iv)
            .forEach { frame -> writeTo(svcUserData, chrSetUserInfo, frame, withResponse = true) }
        return true
    }

    private fun handleUserInfoAck(payload: ByteArray) {
        val status = payload.firstOrNull()?.toInt()?.and(0xFF)
        val accepted = status == 0x00
        if (accepted) {
            logI("Huawei Hagrid set-user-info accepted")
        } else {
            logW("Huawei Hagrid set-user-info returned status=${status ?: -1}")
        }

        if (handshakeState == HandshakeState.USER_INFO_SENT) {
            currentUserInfoSync = null
            handshakeState = HandshakeState.READY
            sendPostUserReads()
        }
    }

    private fun sendPostUserReads() {
        postStatusMeasurementReadsStarted = false
        measurementStatusReady = false
        measurementCycleCompleted = false
        pendingRealtimeMeasurement = null
        pendingRealtimeUser = null

        // Start realtime acquisition as soon as the authenticated profile is ready.
        logI("Huawei Hagrid: starting realtime-weight stream after profile sync")
        sendRealtimeMeasurementRequest()
        startMeasurementStatusPolling()

        writeWspPlainIfPresent(svcCurrentTime, chrProductInfo, ByteArray(0))
        writeWspPlainIfPresent(svcUserData, chrGetManagerInfo, ByteArray(0))
        writeWspPlainIfPresent(svcCurrentTime, chrScaleVersion, ByteArray(0))
        writeWspPlainIfPresent(svcCurrentTime, chrGetWeightUnit, ByteArray(0))
    }

    private fun buildUserInfo(user: ScaleUser): HuaweiHagridWspLib.HagridUserInfo {
        val lastWeight = lastMeasurementFor(user.id)?.get(MeasurementType.WEIGHT)?.value
        val configuredWeight = when {
            lastWeight != null && lastWeight.isFinite() && lastWeight > 0f -> lastWeight
            user.initialWeight.isFinite() && user.initialWeight > 0f -> user.initialWeight
            else -> 0f
        }
        val heightCm = if (user.bodyHeight.isFinite() && user.bodyHeight > 0f) {
            user.bodyHeight.roundToInt().coerceIn(0, 0xFFFF)
        } else {
            0
        }

        // Scale 3 uses inverted gender encoding (male=1, female=0), while the
        // other Hagrid families retain the original encoding (male=0, female=1).
        val gender = if (isScale3Profile()) {
            if (user.gender == GenderType.MALE) 1 else 0
        } else {
            if (user.gender == GenderType.MALE) 0 else 1
        }

        return HuaweiHagridWspLib.HagridUserInfo(
            huid = lastManagerInfo?.huid?.takeIf { it.isNotBlank() } ?: localSyntheticHuid(),
            uid = "u:%08X".format(Locale.US, user.id),
            gender = gender,
            ageYears = user.age.coerceIn(0, 255),
            heightCm = heightCm,
            weightKg = configuredWeight,
        )
    }

    private fun localSyntheticHuid(): String {
        val compactAddress = address
            .filter { it != ':' && it != '-' }
            .uppercase(Locale.US)
            .takeIf { it.length == 12 }
            ?: "000000000000"
        return "openscale:$compactAddress"
    }

    private fun handleRealtimePayload(payload: ByteArray, user: ScaleUser) {
        val parsed = HuaweiHagridWspLib.parseRealtimeMeasurement(payload)
        if (parsed == null || parsed.weightKg <= 0f) {
            logD("Ignoring unsupported Hagrid realtime payload len=${payload.size}")
            return
        }

        userInfo(R.string.bluetooth_scale_info_measuring_weight, parsed.weightKg)

        // Other Hagrid families keep realtime notifications progress-only.
        if (!isScale3Profile()) {
            return
        }

        if (measurementCycleCompleted) {
            return
        }

        pendingRealtimeMeasurement = parsed
        pendingRealtimeUser = user

        val publishedNow = publishPendingRealtimeMeasurement()
        logD(
            "Hagrid realtime measurement parsed len=${parsed.rawLength} " +
                "lowCount=${parsed.lowFrequencyImpedance.size} highCount=${parsed.highFrequencyImpedance.size} " +
                "saved=${if (measurementPublished) "published" else "pending"}"
        )

        // Normally status=0 arrives ~20-25 s later. If it raced ahead of the
        // realtime packet, complete the protocol cycle now.
        if (publishedNow && measurementStatusReady) {
            finishMeasurementCycle()
        }
    }

    private fun publishPendingRealtimeMeasurement(): Boolean {
        if (measurementPublished) {
            return false
        }

        val parsed = pendingRealtimeMeasurement ?: return false
        val user = pendingRealtimeUser ?: return false

        measurementPublished = true
        logI(
            "Huawei Hagrid: publishing complete realtime payload immediately " +
                "weight=${"%.2f".format(Locale.US, parsed.weightKg)}"
        )

        // Realtime packet timestamps are scale-local and can carry a stale or incorrect clock.
        // Use the phone receive time for live measurements; history keeps the parsed timestamp.
        publishHagridMeasurement(parsed, user, dateTimeOverride = Date())
        return true
    }

    private fun finishMeasurementCycle() {
        if (measurementCycleCompleted) return

        measurementCycleCompleted = true
        measurementStatusReady = true
        pendingRealtimeMeasurement = null
        pendingRealtimeUser = null
        stopMeasurementStatusPolling()
        logI("Huawei Hagrid: measurement cycle completed")
        startRearmPolling()

        // History is optional; request it once after publishing the live result.
        if (hasCharacteristic(svcBodyComposition, chrHistoryWeight)) {
            historyReadActive = true
            historyReadCount = 0
            scope.launch {
                delay(250L)
                if (handshakeState == HandshakeState.READY && measurementCycleCompleted) {
                    logD("Huawei Hagrid: requesting history after completed measurement")
                    writeWspPlainIfPresent(svcBodyComposition, chrHistoryWeight, ByteArray(0))
                }
            }
        }
    }

    private fun handleHistoryWeightPayload(payload: ByteArray, user: ScaleUser) {
        val parsed = HuaweiHagridWspLib.parseHistoryMeasurement(payload)
        if (parsed == null || parsed.weightKg <= 0f) {
            historyReadActive = false
            logD("Hagrid history read finished or unsupported len=${payload.size}")
            return
        }

        historyReadActive = true
        historyReadCount += 1
        val key = parsed.historyDedupeKey
        val shouldPublish = key == null || publishedHistoryKeys.add(key)
        if (shouldPublish) {
            publishHagridMeasurement(parsed, user)
        } else {
            logD("Skipped duplicate Hagrid history measurement")
        }

        val complete = parsed.isHistoryComplete == true
        if (!complete && historyReadCount < MAX_HISTORY_RECORDS) {
            writeWspPlainIfPresent(svcBodyComposition, chrHistoryWeight, byteArrayOf(0x00))
        } else {
            historyReadActive = false
            logD(
                "Hagrid history read stopped: complete=$complete count=$historyReadCount " +
                    "saved=${publishedHistoryKeys.size}"
            )
        }
    }

    private fun publishHagridMeasurement(
        parsed: HuaweiHagridWspLib.HagridWeightMeasurement,
        user: ScaleUser,
        dateTimeOverride: Date? = null
    ) {
        val low = parsed.representativeLowOhm ?: 0.0
        val high = parsed.representativeHighOhm ?: low

        val isScale3 = isScale3Profile()

        // The Scale 3 reports its low-frequency BIA sample in 0.1-ohm units, which the generic
        // hagridImpedanceOhm() heuristic ("below 4000 is already ohms") misreads: a real 350 Ω
        // arrives as 3500 and is kept as 3500 Ω. Convert it for this family explicitly, and store
        // the very same number the composition model is fed — a stored impedance that does not
        // match the value the body composition was derived from cannot be interpreted later.
        val scale3ModelImpedanceOhm = parsed.lowFrequencyImpedance
            .firstOrNull()
            ?.takeIf { it > 0 }
            ?.div(10.0)

        val publishedLow = if (isScale3) scale3ModelImpedanceOhm ?: low else low
        val sex = when (user.gender) {
            GenderType.MALE -> HuaweiScale3BodyComposition.Sex.MALE
            GenderType.FEMALE -> HuaweiScale3BodyComposition.Sex.FEMALE
        }

        val composition = if (isScale3) {
            HuaweiScale3BodyComposition.calculate(
                heightCm = user.bodyHeight,
                weightKg = parsed.weightKg,
                ageYears = user.age,
                sex = sex,
                impedanceOhm = scale3ModelImpedanceOhm ?: 0.0,
            )
        } else {
            null
        }

        when {
            composition != null -> {
                logI(
                    "Huawei Scale 3 composition: z=${"%.1f".format(Locale.US, composition.impedanceOhm)} " +
                        "fat=${"%.1f".format(Locale.US, composition.bodyFatPercent)} " +
                        "water=${"%.1f".format(Locale.US, composition.waterPercent)} " +
                        "smmKg=${"%.2f".format(Locale.US, composition.skeletalMuscleKg)} " +
                        "bone=${"%.2f".format(Locale.US, composition.boneMineralKg)} " +
                        "lbm=${"%.2f".format(Locale.US, composition.leanBodyMassKg)} " +
                        "protein=${"%.1f".format(Locale.US, composition.proteinPercent)} " +
                        "bmr=${composition.bmrKcal.toInt()} " +
                        "vfl=${composition.visceralFatLevel.toInt()}"
                )
            }
            !isScale3 -> {
                logD(
                    "Huawei Hagrid body-composition model skipped for family=${productProfile.family}"
                )
            }
            else -> {
                logW("Huawei Scale 3 composition unavailable for current profile/measurement")
            }
        }

        val measurement = ScaleMeasurement(
            userId = user.id,
            dateTime = dateTimeOverride ?: parsed.timestamp ?: Date(),
        ).apply {
            this[MeasurementType.WEIGHT] = Kg(parsed.weightKg)
            this[MeasurementType.BODY_FAT] = Percent(
                composition?.bodyFatPercent
                    ?: parsed.fatPercent.takeIf { it > 0f && it < 80f }
                    ?: 0f
            )
            this[MeasurementType.WATER] = Percent(composition?.waterPercent ?: 0f)
            this[MeasurementType.MUSCLE] = Percent(composition?.skeletalMusclePercent ?: 0f)
            this[MeasurementType.VISCERAL_FAT] = composition?.visceralFatLevel ?: 0f
            this[MeasurementType.BONE] = Kg(composition?.boneMineralKg ?: 0f)
            this[MeasurementType.LBM] = Kg(composition?.leanBodyMassKg ?: 0f)
            this[MeasurementType.BMR] = Kcal(composition?.bmrKcal ?: 0f)
            parsed.heartRateBpm?.let { this[MeasurementType.HEART_RATE] = Bpm(it) }
            this[MeasurementType.IMPEDANCE] = Ohm(high.toFloat())
            this[MeasurementType.IMPEDANCE_LOW] = Ohm(publishedLow.toFloat())
            this[MeasurementType.PROTEIN] = Percent(composition?.proteinPercent ?: 0f)
        }

        logI(
            "Publishing Huawei Hagrid measurement: lowCount=${parsed.lowFrequencyImpedance.size} " +
                "highCount=${parsed.highFrequencyImpedance.size}"
        )
        publish(measurement)
    }

    private fun handleStandardWeightPayload(payload: ByteArray, user: ScaleUser) {
        val parsed = HuaweiHagridWspLib.parseStandardWeightMeasurement(payload)
        val weight = parsed?.weightKg
        if (weight == null || weight <= 0f) {
            logD("Ignoring unsupported standard weight payload len=${payload.size}")
            return
        }

        publish(
            ScaleMeasurement(
                userId = user.id,
                dateTime = parsed.timestamp ?: Date(),
            ).apply { this[MeasurementType.WEIGHT] = Kg(weight) }
        )
    }

    private fun handleStandardBodyCompositionPayload(payload: ByteArray, user: ScaleUser) {
        val parsed = HuaweiHagridWspLib.parseStandardBodyCompositionMeasurement(payload)
        if (parsed == null) {
            logD("Ignoring unsupported standard body-composition payload len=${payload.size}")
            return
        }
        if (parsed.weightKg == null && parsed.fatPercent == null && parsed.impedanceOhm == null) {
            return
        }

        publish(
            ScaleMeasurement(
                userId = user.id,
                dateTime = parsed.timestamp ?: Date(),
            ).apply {
                this[MeasurementType.WEIGHT] = Kg(parsed.weightKg ?: 0f)
                this[MeasurementType.BODY_FAT] = Percent(parsed.fatPercent?.takeIf { it > 0f && it < 80f } ?: 0f)
                this[MeasurementType.MUSCLE] = Percent(parsed.musclePercent?.takeIf { it > 0f && it < 100f } ?: 0f)
                this[MeasurementType.IMPEDANCE] = Ohm((parsed.impedanceOhm ?: 0.0).toFloat())
            }
        )
    }

    private fun handleManagerInfoPayload(payload: ByteArray) {
        val parsed = HuaweiHagridWspLib.parseManagerInfo(payload)
        if (parsed == null) {
            logD("Ignoring unsupported Hagrid manager-info payload len=${payload.size}")
            return
        }
        lastManagerInfo = parsed
        logD("Huawei Hagrid manager-info read len=${parsed.rawLength} huidPresent=${parsed.huid.isNotBlank()}")

        pendingProfileSyncAfterManagerInfo?.let { user ->
            pendingProfileSyncAfterManagerInfo = null
            beginUserProfileSync(user)
        }
    }

    private fun handleProductInfoPayload(payload: ByteArray) {
        val parsed = HuaweiHagridWspLib.parseProductInfo(payload)
        if (parsed == null) {
            logD("Ignoring unsupported Hagrid product-info payload len=${payload.size}")
            return
        }
        val reported = HuaweiHagridWspLib.productProfileForMarker(parsed.smartProductId)
        // The 4-char product id is coarser than the scan marker and can be shared
        // across families (a Scale 3 fw 2.0.0.70 reports "M0CJ", which also maps
        // to DOBBY). Never let it downgrade a specific scan-derived profile.
        if (!isGenericProductFamily(productProfile.family) &&
            isGenericProductFamily(reported.family)
        ) {
            logD(
                "Huawei Hagrid: keeping ${productProfile.family} scan profile; " +
                    "product-info id=${parsed.smartProductId} maps to generic ${reported.family}"
            )
            return
        }
        reportedProfile = reported
        logDeviceProfile("product-info")
    }

    private fun handleScaleVersionPayload(payload: ByteArray) {
        val parsed = HuaweiHagridWspLib.parseScaleVersion(payload)
        if (parsed == null) {
            logD("Ignoring unsupported Hagrid scale-version payload len=${payload.size}")
            return
        }
        logD("Huawei Hagrid scale version=${parsed.version} len=${parsed.rawLength}")
    }

    private fun handleWeightUnitPayload(payload: ByteArray) {
        val parsed = HuaweiHagridWspLib.parseWeightUnit(payload)
        if (parsed == null) {
            logD("Ignoring unsupported Hagrid weight-unit payload len=${payload.size}")
            return
        }
        logD("Huawei Hagrid weight unit=${parsed.label} raw=${parsed.raw}")
    }

    private fun handleMeasurementStatusPayload(payload: ByteArray, user: ScaleUser) {
        val status = payload.firstOrNull()?.toInt()?.and(0xFF)
        logD("Huawei Hagrid measurement-status len=${payload.size} status=${status ?: -1}")

        if (handshakeState != HandshakeState.READY) {
            return
        }

        if (measurementCycleCompleted) {
            rearmPollOutstanding = false

            when (status) {
                0x01 -> {
                    logI("Huawei Hagrid: new measurement activity detected; rearming current BLE session")
                    rearmMeasurementCycle(user)
                }

                0x00 -> {
                    logD("Huawei Hagrid: scale remains idle after completed measurement")
                }
            }
            return
        }

        when (status) {
            0x00 -> {
                measurementStatusReady = true

                if (!isScale3Profile()) {
                    stopMeasurementStatusPolling()
                    sendPostMeasurementReads()
                    return
                }

                if (measurementPublished) {
                    logI("Huawei Hagrid: measurement completion confirmed after realtime publish")
                    finishMeasurementCycle()
                } else if (publishPendingRealtimeMeasurement()) {
                    logI("Huawei Hagrid: fallback publish at measurement completion")
                    finishMeasurementCycle()
                } else {
                    // Ready can race ahead of the realtime notification.
                    sendPostMeasurementReads()
                }
            }

            0x01 -> {
                measurementStatusReady = false
            }
        }
    }

    private fun startRearmPolling() {
        if (!hasCharacteristic(svcCurrentTime, chrMeasurementStatusPoll)) {
            return
        }

        stopRearmPolling()
        rearmPollingJob = scope.launch {
            while (
                handshakeState == HandshakeState.READY &&
                measurementCycleCompleted
            ) {
                if (!rearmPollOutstanding) {
                    rearmPollOutstanding = true
                    writeWspPlainIfPresent(
                        svcCurrentTime,
                        chrMeasurementStatusPoll,
                        ByteArray(0),
                        withResponse = true
                    )
                }

                delay(REARM_POLL_TIMEOUT_MS)
                if (rearmPollOutstanding) {
                    logD("Huawei Hagrid: rearm status poll timed out; retrying")
                    rearmPollOutstanding = false
                }
            }
        }
    }

    private fun stopRearmPolling() {
        rearmPollingJob?.cancel()
        rearmPollingJob = null
        rearmPollOutstanding = false
    }

    private fun rearmMeasurementCycle(user: ScaleUser) {
        stopRearmPolling()

        measurementCycleCompleted = false
        measurementPublished = false
        measurementStatusReady = false
        postStatusMeasurementReadsStarted = false
        pendingRealtimeMeasurement = null
        pendingRealtimeUser = null
        historyReadActive = false
        historyReadCount = 0

        userInfo(R.string.bt_info_step_on_scale)
        sendRealtimeMeasurementRequest()
        startMeasurementStatusPolling()
    }

    private fun startMeasurementStatusPolling() {
        if (!hasCharacteristic(svcCurrentTime, chrMeasurementStatusPoll)) {
            sendMeasurementDataRequests()
            return
        }

        measurementStatusPollingActive = true
        measurementStatusReady = false
        measurementStatusPollCount = 0
        sendMeasurementStatusPoll()

        measurementStatusPollJob?.cancel()
        measurementStatusPollJob = scope.launch {
            while (
                measurementStatusPollingActive &&
                !measurementStatusReady &&
                measurementStatusPollCount < MAX_STATUS_POLLS
            ) {
                delay(MEASUREMENT_STATUS_POLL_INTERVAL_MS)
                if (measurementStatusPollingActive && !measurementStatusReady) {
                    sendMeasurementStatusPoll()
                }
            }
            if (measurementStatusPollingActive && !measurementStatusReady) {
                logW("Huawei Hagrid measurement status timed out; requesting measurements directly")
                sendMeasurementDataRequests()
            }
        }
    }

    private fun stopMeasurementStatusPolling() {
        measurementStatusPollingActive = false
        measurementStatusPollJob?.cancel()
        measurementStatusPollJob = null
        measurementStatusPollCount = 0
    }

    private fun sendMeasurementStatusPoll() {
        measurementStatusPollCount += 1
        writeWspPlainIfPresent(
            svcCurrentTime,
            chrMeasurementStatusPoll,
            ByteArray(0),
            withResponse = true
        )
    }

    private fun sendMeasurementDataRequests() {
        stopMeasurementStatusPolling()

        if (handshakeState != HandshakeState.READY || measurementCycleCompleted) {
            return
        }

        sendPostMeasurementReads()
    }

    private fun sendPostMeasurementReads() {
        if (handshakeState != HandshakeState.READY || measurementCycleCompleted) {
            return
        }
        if (postStatusMeasurementReadsStarted) {
            return
        }

        postStatusMeasurementReadsStarted = true

        if (isScale3Profile()) {
            logI("Huawei Hagrid: measurement ready; requesting final realtime weight")
            sendRealtimeMeasurementRequest()
        }

        if (hasCharacteristic(svcBodyComposition, chrHistoryWeight)) {
            historyReadActive = true
            historyReadCount = 0
            writeWspPlainIfPresent(svcBodyComposition, chrHistoryWeight, ByteArray(0))
        }
    }

    private fun sendRealtimeMeasurementRequest() {
        if (handshakeState != HandshakeState.READY) {
            return
        }
        if (measurementCycleCompleted) {
            return
        }

        writeWspPlainIfPresent(svcBodyComposition, chrRealtimeWeight, ByteArray(0))
    }

    private fun setNotifyIfPresent(service: UUID, characteristic: UUID) {
        if (hasCharacteristic(service, characteristic)) {
            setNotifyOn(service, characteristic)
        }
    }

    private fun writeWspPlainIfPresent(
        service: UUID,
        characteristic: UUID,
        payload: ByteArray,
        withResponse: Boolean = true
    ) {
        if (!hasCharacteristic(service, characteristic)) return
        HuaweiHagridWspLib.buildWriteFrames(payload, encrypted = false)
            .forEach { frame -> writeTo(service, characteristic, frame, withResponse) }
    }

    private fun writeWspFramesIfPresent(
        service: UUID,
        characteristic: UUID,
        frames: List<ByteArray>
    ) {
        if (!hasCharacteristic(service, characteristic)) return
        frames.forEach { frame -> writeTo(service, characteristic, frame, withResponse = true) }
    }

    private fun loadConfiguredSecrets(): HuaweiHagridWspLib.HagridSecrets? =
        runCatching {
            secretProvider.load(
                getString = { key -> settingsGetString(key) },
                warn = { message -> logW(message) }
            )
        }
            .onFailure { logW("Invalid Huawei Hagrid secret settings: ${it.message}") }
            .getOrNull()

    private fun isScale3Profile(): Boolean =
        productProfile.family == HuaweiHagridWspLib.HagridProductFamily.SCALE_3

    private fun isGenericProductFamily(family: HuaweiHagridWspLib.HagridProductFamily): Boolean =
        family == HuaweiHagridWspLib.HagridProductFamily.UNKNOWN ||
            family == HuaweiHagridWspLib.HagridProductFamily.DOBBY

    private fun logDeviceProfile(source: String) {
        val bits = pendingCapabilityBits
        val highFrequency = bits?.supportsHighFrequencyImpedance
            ?: productProfile.expectedHighFrequencyImpedance
        val highFrequencySource = if (bits != null) "advertisement" else "profile"
        logD(
            "Huawei Hagrid profile source=$source family=${productProfile.family} " +
                "display=${productProfile.displayName} highFrequency=$highFrequency " +
                "highFrequencySource=$highFrequencySource"
        )
    }

    private fun findProductMarker(device: ScannedDeviceInfo): String? {
        extractProductMarker(device.name)?.let { return it }
        asciiFromManufacturerData(device.manufacturerData).forEach { text ->
            extractProductMarker(text)?.let { return it }
        }
        asciiFromServiceData(device.serviceData.values).forEach { text ->
            extractProductMarker(text)?.let { return it }
        }
        return null
    }

    private fun findCapabilityBits(): HuaweiHagridWspLib.HagridCapabilityBits? {
        val record = advertisement?.scanRecord ?: return null
        val texts = buildList {
            record.deviceName?.let { add(it) }
            addAll(asciiFromManufacturerData(record.manufacturerSpecificData))
            addAll(asciiFromServiceData(record.serviceData?.values.orEmpty()))
        }

        for (text in texts) {
            val match = CAPABILITY_PATTERN.find(text) ?: continue
            HuaweiHagridWspLib.parseCapabilityBits(match.groupValues[1])?.let { return it }
        }
        return null
    }

    private fun extractProductMarker(raw: String?): String? {
        val text = raw?.uppercase(Locale.US) ?: return null
        return PRODUCT_MARKERS.firstOrNull { marker -> text.contains(marker) }
    }

    private fun asciiFromManufacturerData(data: SparseArray<ByteArray>?): List<String> {
        if (data == null) return emptyList()
        return buildList {
            for (index in 0 until data.size()) {
                val bytes = data.valueAt(index) ?: continue
                add(bytes.toAsciiString())
            }
        }
    }

    private fun asciiFromServiceData(data: Collection<ByteArray>): List<String> =
        data.map { it.toAsciiString() }

    private fun ByteArray.toAsciiString(): String =
        map { byte ->
            val value = byte.toInt() and 0xFF
            if (value in 0x20..0x7E) value.toChar() else ' '
        }.joinToString(separator = "")

    private fun characteristicLabel(characteristic: UUID): String =
        when (characteristic) {
            chrRequestAuth -> "request-auth"
            chrAuthToken -> "auth-token"
            chrSendWorkKey -> "send-work-key"
            chrBindRequest -> "bind-request"
            chrSetUserInfo -> "set-user-info"
            chrGetManagerInfo -> "get-manager-info"
            chrCurrentTime -> "current-time"
            chrProductInfo -> "product-info"
            chrScaleVersion -> "scale-version"
            chrGetWeightUnit -> "weight-unit"
            chrMeasurementStatusPoll -> "measurement-status-poll"
            chrMeasurementStatusResult -> "measurement-status-result"
            chrWeightMeasurement -> "weight-measurement"
            chrBodyCompositionMeasurement -> "body-composition-measurement"
            chrRealtimeWeight -> "realtime-weight"
            chrHistoryWeight -> "history-weight"
            else -> characteristic.toString()
        }

    private enum class HandshakeState {
        IDLE,
        PROBE_ONLY,
        WAITING_AUTH_CHALLENGE,
        AUTH_TOKEN_SENT,
        WORK_KEY_SENT,
        USER_INFO_SENT,
        READY,
        AUTH_FAILED
    }

    companion object {
        const val SETTINGS_KEY_CAK_HEX = "ble/huawei_hagrid/cak_hex"
        const val SETTINGS_KEY_C1_HEX = "ble/huawei_hagrid/c1_hex"
        const val SETTINGS_KEY_C2_HEX = "ble/huawei_hagrid/c2_hex"

        private const val MANAGER_INFO_TIMEOUT_MS = 2500L
        private const val USER_INFO_ACK_TIMEOUT_MS = 3000L
        private const val MEASUREMENT_STATUS_POLL_INTERVAL_MS = 3000L
        private const val REARM_POLL_TIMEOUT_MS = 3000L
        private const val MAX_STATUS_POLLS = 30
        private const val MAX_HISTORY_RECORDS = 64

        private val HAGRID_CAPS = setOf(
            DeviceCapability.BODY_COMPOSITION,
            DeviceCapability.TIME_SYNC,
            DeviceCapability.USER_SYNC,
            DeviceCapability.HISTORY_READ,
            DeviceCapability.LIVE_WEIGHT_STREAM,
            DeviceCapability.UNIT_CONFIG
        )
        private val HAGRID_IMPLEMENTED = setOf(
            DeviceCapability.TIME_SYNC,
            DeviceCapability.LIVE_WEIGHT_STREAM,
            DeviceCapability.BODY_COMPOSITION,
            DeviceCapability.HISTORY_READ,
        )

        private fun hagridSupport(id: String, displayName: String) = DeviceSupport(
            id = id,
            displayName = displayName,
            capabilities = HAGRID_CAPS,
            implemented = HAGRID_IMPLEMENTED,
            tuningProfile = TuningProfile.Conservative,
            linkMode = LinkMode.CONNECT_GATT
        )

        private val HUAWEI_SCALE_2_PRO = hagridSupport("huawei.scale_2_pro", "HUAWEI Scale 2 Pro")
        private val HUAWEI_SCALE_3_PRO = hagridSupport("huawei.scale_3_pro", "HUAWEI Scale 3 Pro")
        private val HUAWEI_SCALE_3 = hagridSupport("huawei.scale_3", "HUAWEI Scale 3")
        private val HONOR_SCALE_2 = hagridSupport("honor.scale_2", "HONOR Scale 2")
        private val HUAWEI_WSP_SCALE = hagridSupport("huawei.wsp_scale", "Huawei/Honor WSP Scale")

        // Session start profile per model (generic model: only DOBBY markers map to it).
        private val MODEL_MARKERS = mapOf(
            HUAWEI_SCALE_2_PRO.id to "007B",
            HUAWEI_SCALE_3_PRO.id to "M00F",
            HUAWEI_SCALE_3.id to "M00D",
            HONOR_SCALE_2.id to "N001",
            HUAWEI_WSP_SCALE.id to "M0CJ",
        )

        private val PRODUCT_MARKERS = listOf(
            "HUAWEI SCALE 2 PRO",
            "HAG-B19",
            "HAGRID-B19",
            "HUAWEI SCALE 3 PRO",
            "HAGRID-B29",
            "HAGRID2021-B19",
            "HUAWEI SCALE 3",
            "HEM-B19",
            "HERM-B19",
            "HONOR SCALE 2",
            "LUP-B19",
            "LUPIN-B19HN",
            "DOBBY-B19",
            "M00F",
            "M00D",
            "M0CJ",
            "N001",
            "007B",
        )

        private val CAPABILITY_PATTERN =
            Regex("""(?i)(?:capacity|capability|caps?)[:=]([0-9a-f]+)""")
    }
}
