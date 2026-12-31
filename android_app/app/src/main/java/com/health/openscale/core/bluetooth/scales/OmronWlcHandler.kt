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

import com.health.openscale.R
import com.health.openscale.core.bluetooth.BluetoothEvent.UserInteractionType
import com.health.openscale.core.data.MeasurementType
import com.health.openscale.core.data.MeasurementTypeIcon
import com.health.openscale.core.bluetooth.data.ScaleMeasurement
import com.health.openscale.core.bluetooth.data.ScaleUser
import com.health.openscale.core.bluetooth.libs.OmronBodyCompositionLib
import com.health.openscale.core.bluetooth.libs.OmronSecureLib
import com.health.openscale.core.bluetooth.libs.OmronViva360Settings
import com.health.openscale.core.bluetooth.libs.OmronWlpFrame
import com.health.openscale.core.service.ScannedDeviceInfo
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.security.SecureRandom
import java.text.DateFormat
import java.util.Calendar
import java.util.Locale
import java.util.UUID
import kotlin.math.min
import com.health.openscale.core.data.Kcal
import com.health.openscale.core.data.Kg
import com.health.openscale.core.data.Percent

/**
 * Handler for Omron body composition monitors that speak the WLC ("Wellness Link") transfer
 * protocol — the HBF-702T family and the closely related HBF-222T/227T/228T/230T.
 *
 * These scales do not stream live weights. They store up to 30 measurements per on-device user slot
 * in EEPROM, and the phone reads them out afterwards over a vendor GATT service:
 *
 *  1. unlock the device with a 16-byte key (programming a fresh one if we have none yet, which
 *     requires the scale to be in pairing mode),
 *  2. open a transfer session,
 *  3. read the record ring buffer of the slot bound to the current openScale user,
 *  4. close the session.
 *
 * Nothing is ever written to the device beyond the unlock handshake (and, on the VIVA 360+, the
 * settings that complete a pairing), so a misread cannot corrupt stored measurements. "New" records
 * are the ones stamped later than the newest measurement openScale already holds for this user.
 *
 * The HN-300T2 speaks the same transfer protocol under service 0xFE4A with three differences: it
 * opens the session with a random 4-byte token on the unlock channel (`0x11 <token>`, echoed as
 * `0x91 00 <token>`) instead of a pairing key; commands and responses travel whole on the first
 * write and notify channel; and as its ring depth and the other slots' bases are unknown, only
 * slot 0 is read, from the newest record back over as many records as the index block counts as
 * not yet transferred (bytes 4-7).
 *
 * The VIVA 360+ uses 0xFE4A and the session token too, but continues with an encrypted session
 * ([OmronSecureLib]) that carries the same frames. It has four user slots of known depth, so its
 * records are read like those of the WLC models. It does not accept a new key again after a mere
 * read-out, so the pairing is completed in its settings ([OmronViva360Settings]) and the
 * key is only stored once that has been accepted. Confirmed on an HBF-H132T1-EBK.
 */
class OmronWlcHandler : ScaleDeviceHandler() {

    companion object {
        /**
         * Body age the scale stores alongside a record, on the models whose profile has the
         * field. The identity stays vendor-neutral so a user switching brands keeps one
         * continuous column.
         */
        val METABOLIC_AGE = MeasurementType.deviceInt(
            "metabolic_age", R.string.measurement_type_metabolic_age,
            icon = MeasurementTypeIcon.IC_M_TIMER, color = 0xFF795548.toInt()
        )

        // Share of each segment, as reported by the scale; both arms and both legs come as one value.
        val SUBCUTANEOUS_FAT = MeasurementType.devicePercent(
            "subcutaneous_fat", R.string.measurement_type_subcutaneous_fat,
            icon = MeasurementTypeIcon.IC_BODY_FAT, color = 0xFFFFB74D.toInt()
        )
        val MUSCLE_ARMS = MeasurementType.devicePercent(
            "segmental.skeletal_muscle.arms", R.string.measurement_type_segmental_skeletal_muscle_arms,
            icon = MeasurementTypeIcon.IC_BICEPS, color = 0xFF81C784.toInt()
        )
        val MUSCLE_TORSO = MeasurementType.devicePercent(
            "segmental.skeletal_muscle.torso", R.string.measurement_type_segmental_skeletal_muscle_torso,
            icon = MeasurementTypeIcon.IC_CHEST, color = 0xFF43A047.toInt()
        )
        val MUSCLE_LEGS = MeasurementType.devicePercent(
            "segmental.skeletal_muscle.legs", R.string.measurement_type_segmental_skeletal_muscle_legs,
            icon = MeasurementTypeIcon.IC_THIGH, color = 0xFF2E7D32.toInt()
        )
        val SUBCUTANEOUS_FAT_ARMS = MeasurementType.devicePercent(
            "segmental.subcutaneous_fat.arms", R.string.measurement_type_segmental_subcutaneous_fat_arms,
            icon = MeasurementTypeIcon.IC_BICEPS, color = 0xFFFFCC80.toInt()
        )
        val SUBCUTANEOUS_FAT_TORSO = MeasurementType.devicePercent(
            "segmental.subcutaneous_fat.torso", R.string.measurement_type_segmental_subcutaneous_fat_torso,
            icon = MeasurementTypeIcon.IC_CHEST, color = 0xFFFB8C00.toInt()
        )
        val SUBCUTANEOUS_FAT_LEGS = MeasurementType.devicePercent(
            "segmental.subcutaneous_fat.legs", R.string.measurement_type_segmental_subcutaneous_fat_legs,
            icon = MeasurementTypeIcon.IC_THIGH, color = 0xFFEF6C00.toInt()
        )

        val SVC_OMRON_WLP: UUID = UUID.fromString("ecbe3980-c9a2-11e1-b1bd-0002a5d5c51b")
        val SVC_OMRON_FE4A: UUID = UUID.fromString("0000fe4a-0000-1000-8000-00805f9b34fb")
        val CHR_UNLOCK: UUID = UUID.fromString("b305b680-aee7-11e1-a730-0002a5d5c51b")
        private val CHR_NOTICE: UUID = UUID.fromString("8858eb40-aee8-11e1-bb67-0002a5d5c51b")

        /** Command channels; a command is written across them in 16-byte pieces. */
        val CHR_TX: List<UUID> = listOf(
            UUID.fromString("db5b55e0-aee7-11e1-965e-0002a5d5c51b"),
            UUID.fromString("e0b8a060-aee7-11e1-92f4-0002a5d5c51b"),
            UUID.fromString("0ae12b00-aee8-11e1-a192-0002a5d5c51b"),
            UUID.fromString("10e1ba60-aee8-11e1-89e5-0002a5d5c51b")
        )

        /** Response channels, notified in the same order the command channels are written. */
        val CHR_RX: List<UUID> = listOf(
            UUID.fromString("49123040-aee8-11e1-a74d-0002a5d5c51b"),
            UUID.fromString("4d0bf320-aee8-11e1-a0d9-0002a5d5c51b"),
            UUID.fromString("5128ce60-aee8-11e1-b84b-0002a5d5c51b"),
            UUID.fromString("560f1420-aee8-11e1-8184-0002a5d5c51b")
        )

        /**
         * Size of the block at [OmronBodyCompositionLib.Profile.indexAddress] holding, for each user
         * slot, the ring buffer write pointer (bytes 0-3) and the number of records not yet
         * transferred (bytes 4-7).
         */
        private const val INDEX_BLOCK_SIZE = 8
        private const val UNTRANSFERRED_OFFSET = 4

        /** The pointer occupies the low six bits; the top two are status flags. */
        private const val POINTER_MASK = 0x3F

        /** Give up if the scale stops answering; it is a battery device and may simply walk away. */
        private const val RESPONSE_TIMEOUT_MS = 8_000L

        /** Time for the subscriptions to settle before an encrypted session is opened. */
        internal const val SECURE_SETTLE_MS = 1_500L

        /** The scale answers "pending" to the authorisation request until it is ready. */
        internal const val AUTHORISATION_RETRY_MS = 500L
        private const val AUTHORISATION_ATTEMPTS = 60
        private val AUTHORISATION_REQUEST = byteArrayOf(0x20, 0x01) + ByteArray(18)
        private const val AUTHORISATION_REPLY = 0xA0.toByte()

        private const val KEY_SETTING_PREFIX = "pairingKey_"
        private const val SLOT_SETTING_PREFIX = "userSlot_"

        /**
         * Omron devices advertise as `BLEsmart_<group><model><mac>`, where the two 16-bit hex
         * fields are exactly the device group and model ids the OMRON connect app keys its device
         * table on. Scales live in group 1.
         */
        private const val LOCAL_NAME_PREFIX = "blesmart_"

        /** The VIVA 360+ advertises its product name followed by an underscore ("VIVA 360+_"). */
        private const val VIVA_360_NAME_PREFIX = "viva 360+"

        private val CAPS = setOf(
            DeviceCapability.BODY_COMPOSITION,
            DeviceCapability.HISTORY_READ
        )
        private val HBF_702T = DeviceSupport(
            id = "omron.hbf-702t",
            displayName = "Omron HBF-702T",
            capabilities = CAPS,
            implemented = CAPS,
            tuningProfile = TuningProfile.Conservative,
            linkMode = LinkMode.CONNECT_GATT,
            measurementTypes = listOf(METABOLIC_AGE)
        )
        private val KRD_703T = DeviceSupport(
            id = "omron.krd-703t",
            displayName = "Omron KRD-703T",
            capabilities = CAPS,
            implemented = CAPS,
            tuningProfile = TuningProfile.Conservative,
            linkMode = LinkMode.CONNECT_GATT,
            measurementTypes = listOf(METABOLIC_AGE)
        )
        private val HBF_227T = DeviceSupport(
            id = "omron.hbf-227t",
            displayName = "Omron HBF-227T",
            capabilities = CAPS,
            implemented = CAPS,
            tuningProfile = TuningProfile.Conservative,
            linkMode = LinkMode.CONNECT_GATT,
            measurementTypes = listOf(METABOLIC_AGE)
        )
        private val HBF_228T = DeviceSupport(
            id = "omron.hbf-228t",
            displayName = "Omron HBF-228T",
            capabilities = CAPS,
            implemented = CAPS,
            tuningProfile = TuningProfile.Conservative,
            linkMode = LinkMode.CONNECT_GATT,
            measurementTypes = listOf(METABOLIC_AGE)
        )
        private val HBF_230T = DeviceSupport(
            id = "omron.hbf-230t",
            displayName = "Omron HBF-230T",
            capabilities = CAPS,
            implemented = CAPS,
            tuningProfile = TuningProfile.Conservative,
            linkMode = LinkMode.CONNECT_GATT,
            measurementTypes = listOf(METABOLIC_AGE)
        )
        private val HBF_222T = DeviceSupport(
            id = "omron.hbf-222t",
            displayName = "Omron HBF-222T",
            capabilities = CAPS,
            implemented = CAPS,
            tuningProfile = TuningProfile.Conservative,
            linkMode = LinkMode.CONNECT_GATT,
            measurementTypes = listOf(METABOLIC_AGE)
        )
        private val BCM_500 = DeviceSupport(
            id = "omron.bcm-500",
            displayName = "Omron BCM-500",
            capabilities = CAPS,
            implemented = CAPS,
            tuningProfile = TuningProfile.Conservative,
            linkMode = LinkMode.CONNECT_GATT
        )
        private val VIVA = DeviceSupport(
            id = "omron.viva",
            displayName = "Omron VIVA",
            capabilities = CAPS,
            implemented = CAPS,
            tuningProfile = TuningProfile.Conservative,
            linkMode = LinkMode.CONNECT_GATT
        )

        private val HN_300T2 = DeviceSupport(
            id = "omron.hn-300t2",
            displayName = "Omron HN-300T2",
            capabilities = setOf(DeviceCapability.HISTORY_READ),
            implemented = setOf(DeviceCapability.HISTORY_READ),
            // Responses travel whole on one channel, so the MTU has to be raised (67 granted).
            tuningProfile = TuningProfile.Balanced,
            linkMode = LinkMode.CONNECT_GATT
        )

        private val VIVA_360 = DeviceSupport(
            id = "omron.viva-360",
            displayName = "Omron VIVA 360+",
            capabilities = CAPS,
            implemented = CAPS,
            // Responses travel whole on one channel, so the MTU has to be raised.
            tuningProfile = TuningProfile.Balanced,
            linkMode = LinkMode.CONNECT_GATT,
            measurementTypes = listOf(
                SUBCUTANEOUS_FAT, MUSCLE_ARMS, MUSCLE_TORSO, MUSCLE_LEGS,
                SUBCUTANEOUS_FAT_ARMS, SUBCUTANEOUS_FAT_TORSO, SUBCUTANEOUS_FAT_LEGS
            )
        )

        private val MODELS = listOf(
            HBF_702T, KRD_703T, HBF_227T, HBF_228T, HBF_230T, HBF_222T, BCM_500, VIVA, HN_300T2, VIVA_360
        )

        private data class KnownModel(
            val device: DeviceSupport,
            val profile: OmronBodyCompositionLib.Profile
        )

        private val MODELS_BY_ADVERTISED_ID: Map<Int, KnownModel> = mapOf(
            0x0001_000C to KnownModel(HBF_702T, OmronBodyCompositionLib.PROFILE_HBF_702T),
            0x0001_0011 to KnownModel(KRD_703T, OmronBodyCompositionLib.PROFILE_HBF_702T),
            0x0001_040C to KnownModel(HBF_702T, OmronBodyCompositionLib.PROFILE_HBF_702T),
            0x0001_0009 to KnownModel(HBF_227T, OmronBodyCompositionLib.PROFILE_HBF_32),
            0x0001_000B to KnownModel(HBF_228T, OmronBodyCompositionLib.PROFILE_HBF_32),
            0x0001_000D to KnownModel(HBF_230T, OmronBodyCompositionLib.PROFILE_HBF_32),
            0x0001_0408 to KnownModel(HBF_222T, OmronBodyCompositionLib.PROFILE_HBF_32),
            0x0001_0110 to KnownModel(BCM_500, OmronBodyCompositionLib.PROFILE_HBF_32_NO_BODY_AGE),
            0x0001_0208 to KnownModel(VIVA, OmronBodyCompositionLib.PROFILE_HBF_32_NO_BODY_AGE),
            0x0001_0412 to KnownModel(HN_300T2, OmronBodyCompositionLib.PROFILE_HN_300T2)
        )

        /**
         * Once bonded, Android reports the GAP device name rather than the advertised local name,
         * so the model has to be recognisable from that too.
         */
        private val MODELS_BY_DEVICE_NAME: Map<String, KnownModel> = mapOf(
            "hbf-702t" to KnownModel(HBF_702T, OmronBodyCompositionLib.PROFILE_HBF_702T),
            "krd-703t" to KnownModel(KRD_703T, OmronBodyCompositionLib.PROFILE_HBF_702T),
            "hbf-227t" to KnownModel(HBF_227T, OmronBodyCompositionLib.PROFILE_HBF_32),
            "hbf-228t" to KnownModel(HBF_228T, OmronBodyCompositionLib.PROFILE_HBF_32),
            "hbf-230t" to KnownModel(HBF_230T, OmronBodyCompositionLib.PROFILE_HBF_32),
            "hbf-222t" to KnownModel(HBF_222T, OmronBodyCompositionLib.PROFILE_HBF_32),
            "bcm-500" to KnownModel(BCM_500, OmronBodyCompositionLib.PROFILE_HBF_32_NO_BODY_AGE),
            "viva" to KnownModel(VIVA, OmronBodyCompositionLib.PROFILE_HBF_32_NO_BODY_AGE)
        )

        private val KNOWN_VIVA_360 = KnownModel(VIVA_360, OmronBodyCompositionLib.PROFILE_VIVA_360)

        private val PROFILES: Map<DeviceSupport, OmronBodyCompositionLib.Profile> =
            (MODELS_BY_ADVERTISED_ID.values + MODELS_BY_DEVICE_NAME.values + KNOWN_VIVA_360).associate { it.device to it.profile }

        private fun knownModelFor(deviceName: String): KnownModel? {
            val name = deviceName.trim().lowercase(Locale.US)

            if (name.startsWith(LOCAL_NAME_PREFIX)) {
                val ids = name.removePrefix(LOCAL_NAME_PREFIX)
                if (ids.length >= 8) {
                    val advertisedId = ids.substring(0, 8).toIntOrNull(16)
                    MODELS_BY_ADVERTISED_ID[advertisedId]?.let { return it }
                }
                return null
            }

            if (name.startsWith(VIVA_360_NAME_PREFIX)) return KNOWN_VIVA_360
            return MODELS_BY_DEVICE_NAME[name]
        }

        /**
         * Resolves a scanned name to a supported model, or `null` if it is not one of ours.
         * Exposed for tests.
         */
        internal fun modelFor(deviceName: String): Pair<String, OmronBodyCompositionLib.Profile>? =
            knownModelFor(deviceName)?.let { it.device.displayName to it.profile }
    }

    /** Where the read-out has got to. Every step is driven by the device's previous answer. */
    private enum class Phase {
        IDLE,
        HANDSHAKE,
        SECURE_PAIRING,
        SECURE_ENCRYPTION,
        SECURE_CHALLENGE,
        SECURE_AUTHORISATION,
        UNLOCKING,
        ENTERING_KEY_PROGRAMMING,
        WRITING_KEY,
        STARTING_SESSION,
        PROBING_INDEX,
        PROBING_SLOT,
        READING_SLOT,
        AWAITING_SLOT_CHOICE,
        READING_SETTINGS,
        WRITING_SETTINGS,
        ENDING_SESSION,
        FINISHED
    }

    private var phase = Phase.IDLE
    private var profile: OmronBodyCompositionLib.Profile = OmronBodyCompositionLib.PROFILE_HBF_702T

    /** Partially received response, one entry per notify channel. */
    private val rxChannels = arrayOfNulls<ByteArray>(CHR_RX.size)

    // Chunked EEPROM read in progress.
    private var readAddress = 0
    private var readLength = 0
    private var readCursor = 0
    private val readBuffer = ArrayList<Byte>()
    private var onReadComplete: ((ByteArray) -> Unit)? = null

    // Slot probing state, used only when the current app user is not bound to a slot yet.
    private val slotPreviews = arrayOfNulls<OmronBodyCompositionLib.Record>(4)
    private var probeSlot = 0
    private var probePointers = IntArray(0)

    private var boundSlot = -1
    private var pairingKey: ByteArray? = null
    private var sessionToken: ByteArray? = null

    // Encrypted session; resuming means that it was opened with a stored key.
    private var secure: OmronSecureLib? = null
    private var resuming = false
    private var authorisationAttempts = 0

    // Completion of a new pairing: the key to store afterwards and the writes still to be made.
    private var newKey: ByteArray? = null
    private var pendingWrites: List<OmronViva360Settings.Write> = emptyList()
    private var watchdog: Job? = null

    private val isHn300t2: Boolean
        get() = model == HN_300T2

    /** Models on service 0xFE4A: session token instead of a pairing key, one channel per direction. */
    private val usesSessionToken: Boolean
        get() = isHn300t2 || model == VIVA_360

    private val usesEncryption: Boolean
        get() = model == VIVA_360

    private val service: UUID
        get() = if (usesSessionToken) SVC_OMRON_FE4A else SVC_OMRON_WLP

    override val models = MODELS

    override fun supportFor(device: ScannedDeviceInfo): DeviceSupport? =
        knownModelFor(device.name)?.device

    override fun onConnected(user: ScaleUser) {
        resetSession()

        profile = PROFILES.getValue(model)

        if (!hasCharacteristic(service, CHR_UNLOCK)) {
            userError(R.string.bt_error_omron_service_missing)
            requestDisconnect()
            return
        }

        // Subscribing is also what prompts the scale to start BLE bonding, so it has to happen
        // before the first unlock attempt.
        setNotifyOn(service, CHR_UNLOCK)
        if (usesSessionToken) setNotifyOn(service, CHR_RX[0]) else CHR_RX.forEach { setNotifyOn(service, it) }

        boundSlot = if (profile.userSlotCount == 1) 0 else settingsGetInt(slotSettingKey(user.id), -1)

        if (usesSessionToken) {
            val token = ByteArray(OmronWlpFrame.SESSION_TOKEN_SIZE).also { SecureRandom().nextBytes(it) }
            sessionToken = token
            phase = Phase.HANDSHAKE
            armWatchdog()
            if (usesEncryption) {
                if (hasCharacteristic(service, CHR_NOTICE)) setNotifyOn(service, CHR_NOTICE)
                scope.launch {
                    delay(SECURE_SETTLE_MS)
                    if (phase == Phase.HANDSHAKE && sessionToken === token) {
                        writeUnlockChannel(OmronWlpFrame.sessionToken(token))
                    }
                }
                return
            }
            writeTo(service, CHR_UNLOCK, OmronWlpFrame.sessionToken(token), withResponse = false)
            return
        }

        pairingKey = loadPairingKey()

        val key = pairingKey
        if (key == null) {
            userInfo(R.string.bt_info_omron_pairing_mode_required)
            phase = Phase.ENTERING_KEY_PROGRAMMING
            writeUnlockChannel(OmronWlpFrame.enterKeyProgramming())
        } else {
            phase = Phase.UNLOCKING
            writeUnlockChannel(OmronWlpFrame.unlock(key))
        }
    }

    override fun onDisconnected() {
        if (usesEncryption && phase != Phase.IDLE && phase != Phase.FINISHED && phase != Phase.AWAITING_SLOT_CHOICE) {
            if (resuming && phase == Phase.SECURE_CHALLENGE) {
                // The scale hangs up, rather than refusing, on proof made with a key it does not hold.
                logW("connection closed on the stored key, dropping it")
                forgetPairingKey()
                userWarn(R.string.bt_error_omron_secure_key_rejected)
            } else {
                logW("connection closed in phase $phase")
                userWarn(R.string.bt_error_omron_secure_disconnected)
            }
            phase = Phase.FINISHED
        }
        watchdog?.cancel()
        watchdog = null
    }

    override fun onNotification(characteristic: UUID, data: ByteArray, user: ScaleUser) {
        armWatchdog()

        if (characteristic == CHR_UNLOCK) {
            handleUnlockResponse(data, user)
            return
        }

        val frame = if (usesSessionToken) {
            if (characteristic != CHR_RX[0]) return
            if (usesEncryption) decryptFrame(data) ?: return else data
        } else {
            val channel = CHR_RX.indexOf(characteristic)
            if (channel < 0) return
            rxChannels[channel] = data
            assembleFrame() ?: return
        }

        val response = OmronWlpFrame.parseResponse(frame)
        if (response == null) {
            logW("discarding corrupt response ${frame.toHexPreview(16)}")
            return
        }
        handleResponse(response, user)
    }

    // ---- unlock / pairing ----------------------------------------------------------------------

    private fun handleUnlockResponse(data: ByteArray, user: ScaleUser) {
        if (data.size < 2) return
        val ack = ((data[0].toInt() and 0xFF) shl 8) or (data[1].toInt() and 0xFF)

        when (phase) {
            Phase.HANDSHAKE -> {
                val token = sessionToken
                if (token != null && OmronWlpFrame.sessionEchoMatches(data, token)) {
                    if (usesEncryption) openSecureSession() else openSession()
                } else {
                    failSession(R.string.bt_error_omron_session_failed)
                }
            }

            Phase.SECURE_PAIRING, Phase.SECURE_ENCRYPTION, Phase.SECURE_CHALLENGE, Phase.SECURE_AUTHORISATION ->
                handleSecureResponse(data)

            Phase.UNLOCKING -> if (ack == OmronWlpFrame.ACK_UNLOCKED) {
                openSession()
            } else {
                // The stored key no longer matches — most likely the scale was re-paired with the
                // vendor app. Ask for pairing mode and program a fresh key.
                logW("unlock rejected (ack=0x${ack.toString(16)}), re-pairing")
                userInfo(R.string.bt_info_omron_pairing_mode_required)
                pairingKey = null
                phase = Phase.ENTERING_KEY_PROGRAMMING
                writeUnlockChannel(OmronWlpFrame.enterKeyProgramming())
            }

            Phase.ENTERING_KEY_PROGRAMMING -> if (ack == OmronWlpFrame.ACK_KEY_PROGRAMMING) {
                val key = ByteArray(OmronWlpFrame.KEY_SIZE).also { SecureRandom().nextBytes(it) }
                pairingKey = key
                phase = Phase.WRITING_KEY
                writeUnlockChannel(OmronWlpFrame.writeKey(key))
            } else {
                failSession(R.string.bt_error_omron_pairing_mode_required)
            }

            Phase.WRITING_KEY -> if (ack == OmronWlpFrame.ACK_KEY_WRITTEN) {
                pairingKey?.let { storePairingKey(it) }
                userInfo(R.string.bt_info_omron_paired)
                openSession()
            } else {
                failSession(R.string.bt_error_omron_pairing_failed)
            }

            else -> logW("ignoring unlock-channel data ${data.toHexPreview(8)} in phase $phase")
        }
    }

    // ---- encrypted session ---------------------------------------------------------------------

    private fun openSecureSession() {
        val key = loadPairingKey()
        resuming = key != null
        if (key != null) {
            val session = OmronSecureLib(key).also { secure = it }
            phase = Phase.SECURE_ENCRYPTION
            writeUnlockChannel(session.encryptionRequest())
        } else {
            startSecurePairing()
        }
    }

    private fun startSecurePairing() {
        userInfo(R.string.bt_info_omron_pairing_mode_required)
        val session = OmronSecureLib().also { secure = it }
        phase = Phase.SECURE_PAIRING
        writeUnlockChannel(session.pairingRequest())
    }

    private fun handleSecureResponse(data: ByteArray) {
        val session = secure ?: return
        OmronSecureLib.refusalCode(data)?.let {
            refuseSecureSession(String.format(Locale.US, "0x%02x", it))
            return
        }

        // Anything but the answer to the last request is a late or unrelated notification.
        when (phase) {
            Phase.SECURE_PAIRING -> if (OmronSecureLib.isResponse(data, OmronSecureLib.PAIRING_RESPONSE)) {
                if (session.acceptPairing(data)) {
                    phase = Phase.SECURE_ENCRYPTION
                    writeUnlockChannel(session.encryptionRequest())
                } else {
                    refuseSecureSession("key")
                }
            }

            Phase.SECURE_ENCRYPTION -> if (OmronSecureLib.isResponse(data, OmronSecureLib.ENCRYPTION_RESPONSE)) {
                val request = session.challengeRequest(data)
                if (request != null) {
                    phase = Phase.SECURE_CHALLENGE
                    writeUnlockChannel(request)
                } else {
                    refuseSecureSession("format")
                }
            }

            Phase.SECURE_CHALLENGE -> if (OmronSecureLib.isResponse(data, OmronSecureLib.CHALLENGE_RESPONSE)) {
                if (session.acceptChallenge(data)) {
                    phase = Phase.SECURE_AUTHORISATION
                    authorisationAttempts = 0
                    requestAuthorisation(session)
                } else {
                    refuseSecureSession("challenge")
                }
            }

            Phase.SECURE_AUTHORISATION -> if (OmronSecureLib.isEnvelope(data)) {
                handleAuthorisation(session, session.decrypt(data))
            }

            else -> Unit
        }
    }

    private fun requestAuthorisation(session: OmronSecureLib) {
        authorisationAttempts++
        writeUnlockChannel(session.encrypt(AUTHORISATION_REQUEST))
    }

    /** The answer is `A0 01 <error> <state>`, state 0 meaning pending, 1 granted and 2 denied. */
    private fun handleAuthorisation(session: OmronSecureLib, reply: ByteArray?) {
        if (reply == null) {
            logW("discarding undecryptable authorisation reply")
            return
        }
        val valid = reply.size == 4 && reply[0] == AUTHORISATION_REPLY && reply[2] == 0.toByte()
        val state = if (valid) reply[3].toInt() else -1
        when {
            state == 1 -> {
                if (!resuming) newKey = session.longTermKey
                openSession()
            }

            state == 0 && authorisationAttempts < AUTHORISATION_ATTEMPTS -> scope.launch {
                delay(AUTHORISATION_RETRY_MS)
                if (phase == Phase.SECURE_AUTHORISATION && secure === session) requestAuthorisation(session)
            }

            else -> refuseSecureSession("state $state")
        }
    }

    /** A stored key the scale no longer accepts is dropped and replaced by pairing again. */
    private fun refuseSecureSession(reason: String) {
        logW("encrypted session refused in phase $phase: $reason (resuming=$resuming)")
        if (resuming) {
            resuming = false
            forgetPairingKey()
            startSecurePairing()
            return
        }
        userError(R.string.bt_error_omron_secure_refused, reason)
        phase = Phase.FINISHED
        watchdog?.cancel()
        requestDisconnect()
    }

    private fun decryptFrame(data: ByteArray): ByteArray? {
        OmronSecureLib.refusalCode(data)?.let {
            val reason = String.format(Locale.US, "0x%02x", it)
            logW("encrypted session refused in phase $phase: $reason")
            userError(R.string.bt_error_omron_secure_refused, reason)
            phase = Phase.FINISHED
            watchdog?.cancel()
            requestDisconnect()
            return null
        }
        val frame = secure?.decrypt(data)
        if (frame == null) logW("discarding undecryptable response ${data.toHexPreview(8)} in phase $phase")
        return frame
    }

    private fun openSession() {
        phase = Phase.STARTING_SESSION
        sendCommand(OmronWlpFrame.startTransmission())
    }

    // ---- transfer session ----------------------------------------------------------------------

    private fun handleResponse(response: OmronWlpFrame.Response, user: ScaleUser) {
        when (phase) {
            Phase.STARTING_SESSION -> {
                if (response.type != OmronWlpFrame.TYPE_START) {
                    failSession(R.string.bt_error_omron_session_failed)
                    return
                }
                if (boundSlot in 0 until profile.userSlotCount) {
                    startSlotReadout(boundSlot)
                } else {
                    phase = Phase.PROBING_INDEX
                    readEeprom(profile.indexAddress, INDEX_BLOCK_SIZE) { block ->
                        probePointers = decodeSlotPointers(block)
                        probeSlot = 0
                        probeNextSlot(user)
                    }
                }
            }

            Phase.PROBING_INDEX, Phase.PROBING_SLOT, Phase.READING_SLOT, Phase.READING_SETTINGS -> {
                if (response.type != OmronWlpFrame.TYPE_READ) {
                    failSession(R.string.bt_error_omron_read_failed)
                    return
                }
                // The settings are written back, so they must not contain any padding.
                if (phase == Phase.READING_SETTINGS && (response.short || response.data.size < expectedChunkSize())) {
                    abandonPairing(String.format(Locale.US, "short read %04x", readAddress + readCursor))
                    return
                }
                consumeReadChunk(response.data)
            }

            Phase.WRITING_SETTINGS -> {
                val write = pendingWrites.first()
                if (response.type != OmronWlpFrame.TYPE_WRITE || response.address != write.address || response.result != 0) {
                    abandonPairing(
                        String.format(Locale.US, "write %04x: %04x %02x", write.address, response.type, response.result)
                    )
                    return
                }
                pendingWrites = pendingWrites.drop(1)
                writeNextSetting()
            }

            Phase.ENDING_SESSION -> {
                if (response.result != 0) {
                    logW("device reported result ${response.result} on session end")
                }
                newKey?.let {
                    if (response.type == OmronWlpFrame.TYPE_END && response.result == 0) {
                        storePairingKey(it)
                        userInfo(R.string.bt_info_omron_paired)
                    } else {
                        userWarn(R.string.bt_error_omron_pairing_incomplete, "end ${response.result}")
                    }
                }
                phase = Phase.FINISHED
                watchdog?.cancel()
                requestDisconnect()
            }

            else -> logD("ignoring response 0x${response.type.toString(16)} in phase $phase")
        }
    }

    /**
     * The write pointer names the *next* slot to be filled, so the newest record sits one place
     * behind it. Values outside the ring buffer mean the block could not be interpreted.
     */
    private fun decodeSlotPointers(block: ByteArray): IntArray {
        if (block.size < profile.userSlotCount) return IntArray(0)
        return IntArray(profile.userSlotCount) { slot ->
            val pointer = block[slot].toInt() and POINTER_MASK
            if (pointer > profile.recordsPerSlot) {
                -1
            } else {
                (pointer - 1 + profile.recordsPerSlot) % profile.recordsPerSlot
            }
        }
    }

    private fun probeNextSlot(user: ScaleUser) {
        if (probeSlot >= profile.userSlotCount) {
            presentSlotChoice()
            return
        }

        val slot = probeSlot
        val newest = probePointers.getOrElse(slot) { -1 }
        if (newest < 0) {
            probeSlot++
            probeNextSlot(user)
            return
        }

        phase = Phase.PROBING_SLOT
        readEeprom(profile.recordAddress(slot, newest), profile.recordSize) { record ->
            slotPreviews[slot] = OmronBodyCompositionLib.decodeRecord(record, profile)
            probeSlot++
            probeNextSlot(user)
        }
    }

    private fun presentSlotChoice() {
        phase = Phase.AWAITING_SLOT_CHOICE

        val labels = ArrayList<String>(profile.userSlotCount)
        val indices = IntArray(profile.userSlotCount) { it }
        for (slot in 0 until profile.userSlotCount) {
            val preview = slotPreviews[slot]
            labels += if (preview != null) {
                resolveString(
                    R.string.bt_omron_slot_with_measurement,
                    slot + 1,
                    preview.weightKg,
                    DateFormat.getDateInstance(DateFormat.SHORT).format(preview.timestamp)
                )
            } else {
                resolveString(R.string.bt_omron_slot_empty, slot + 1)
            }
        }

        requestUserInteraction(
            UserInteractionType.CHOOSE_USER,
            Pair(labels.toTypedArray(), indices)
        )
    }

    override suspend fun onUserInteractionFeedback(
        interactionType: UserInteractionType,
        appUserId: Int,
        feedbackData: Any
    ) {
        if (interactionType != UserInteractionType.CHOOSE_USER) return
        if (phase != Phase.AWAITING_SLOT_CHOICE) return

        val slot = feedbackData as? Int
        if (slot == null || slot !in 0 until profile.userSlotCount) {
            logW("CHOOSE_USER feedback is not a valid slot: $feedbackData")
            return
        }

        settingsPutInt(slotSettingKey(appUserId), slot)
        boundSlot = slot
        userInfo(R.string.bt_info_linked_app_user_to_slot, appUserId, slot + 1)
        startSlotReadout(slot)
    }

    private fun startSlotReadout(slot: Int) {
        phase = Phase.READING_SLOT
        if (isHn300t2) {
            readEeprom(profile.indexAddress, INDEX_BLOCK_SIZE) { block -> readUntransferredRecords(slot, block) }
            return
        }
        val length = profile.recordSize * profile.recordsPerSlot
        readEeprom(profile.recordAddress(slot, 0), length) { records ->
            publishRecords(records)
            if (newKey != null) completePairing(slot) else closeSession()
        }
    }

    // ---- completing a pairing ------------------------------------------------------------------

    /** Done after the read-out, when the user's slot is known and the measurements are safe. */
    private fun completePairing(slot: Int) {
        phase = Phase.READING_SETTINGS
        readEeprom(OmronViva360Settings.READ_ADDRESS, OmronViva360Settings.SIZE) { settings ->
            val writes = OmronViva360Settings.completePairing(settings, slot, Calendar.getInstance())
            if (writes == null) {
                // Only the checksummed blocks: the rest holds the users' birth dates.
                val blocks = settings.copyOfRange(24, 48).joinToString("") { String.format(Locale.US, "%02x", it) }
                abandonPairing("settings $blocks")
            } else {
                phase = Phase.WRITING_SETTINGS
                pendingWrites = writes
                writeNextSetting()
            }
        }
    }

    private fun writeNextSetting() {
        val write = pendingWrites.firstOrNull()
        if (write == null) closeSession() else sendCommand(OmronWlpFrame.writeEeprom(write.address, write.data))
    }

    /** Without its completion the scale forgets the key, so there is no point in storing it. */
    private fun abandonPairing(reason: String) {
        logW("pairing not completed: $reason")
        userWarn(R.string.bt_error_omron_pairing_incomplete, reason)
        newKey = null
        pendingWrites = emptyList()
        closeSession()
    }

    /**
     * Reads the records the index block counts as not yet transferred, ending at the newest one.
     * The ring depth is unknown, so records that would wrap past index 0 are left out.
     */
    private fun readUntransferredRecords(slot: Int, block: ByteArray) {
        val pointer = block.getOrNull(slot)?.toInt()?.and(POINTER_MASK) ?: 0
        val untransferred = block.getOrNull(UNTRANSFERRED_OFFSET + slot)?.toInt()?.and(POINTER_MASK) ?: 0
        val newest = pointer - 1
        val count = minOf(untransferred, newest + 1)
        if (untransferred > count) logW("$untransferred records untransferred, only $count read before index 0")
        if (count <= 0) {
            publishRecords(ByteArray(0))
            closeSession()
            return
        }
        readEeprom(profile.recordAddress(slot, newest - count + 1), count * profile.recordSize) { records ->
            publishRecords(records)
            closeSession()
        }
    }

    private fun closeSession() {
        phase = Phase.ENDING_SESSION
        sendCommand(OmronWlpFrame.endTransmission())
    }

    // ---- record publication --------------------------------------------------------------------

    private fun publishRecords(raw: ByteArray) {
        val user = currentAppUser()
        val knownUpTo = lastMeasurementFor(user.id)?.dateTime

        val decoded = ArrayList<OmronBodyCompositionLib.Record>()
        var offset = 0
        while (offset + profile.recordSize <= raw.size) {
            val record = raw.copyOfRange(offset, offset + profile.recordSize)
            OmronBodyCompositionLib.decodeRecord(record, profile)?.let { decoded += it }
            offset += profile.recordSize
        }

        val fresh = decoded
            .filter { knownUpTo == null || it.timestamp.after(knownUpTo) }
            .sortedBy { it.timestamp }

        logI("decoded ${decoded.size} records, ${fresh.size} newer than ${knownUpTo ?: "(none)"}")

        fresh.forEach { publish(it.toMeasurement(user.id)) }

        if (fresh.isEmpty()) {
            userInfo(R.string.bt_info_omron_no_new_measurements)
        } else {
            userInfo(R.string.bt_info_omron_measurements_read, fresh.size)
        }
    }

    private fun OmronBodyCompositionLib.Record.toMeasurement(userId: Int) = ScaleMeasurement(
        userId = userId,
        dateTime = timestamp,
    ).also { m ->
        m[MeasurementType.WEIGHT] = Kg(weightKg)
        m[MeasurementType.BODY_FAT] = Percent(bodyFatPercent ?: 0f)
        m[MeasurementType.MUSCLE] = Percent(skeletalMusclePercent ?: 0f)
        m[MeasurementType.VISCERAL_FAT] = visceralFatLevel ?: 0f
        m[MeasurementType.BMR] = Kcal(bmrKcal?.toFloat() ?: 0f)
        bodyAgeYears?.takeIf { it in 10..99 }?.let { m[METABOLIC_AGE] = it }
        waterPercent?.let { m[MeasurementType.WATER] = Percent(it) }
        boneKg?.let { m[MeasurementType.BONE] = Kg(it) }
        leanMassKg?.let { m[MeasurementType.LBM] = Kg(it) }
        subcutaneousFatPercent?.let { m[SUBCUTANEOUS_FAT] = Percent(it) }
        segmentalMusclePercent?.run {
            arms?.let { m[MUSCLE_ARMS] = Percent(it) }
            torso?.let { m[MUSCLE_TORSO] = Percent(it) }
            legs?.let { m[MUSCLE_LEGS] = Percent(it) }
        }
        segmentalSubcutaneousFatPercent?.run {
            arms?.let { m[SUBCUTANEOUS_FAT_ARMS] = Percent(it) }
            torso?.let { m[SUBCUTANEOUS_FAT_TORSO] = Percent(it) }
            legs?.let { m[SUBCUTANEOUS_FAT_LEGS] = Percent(it) }
        }
    }

    // ---- chunked EEPROM reads ------------------------------------------------------------------

    private fun readEeprom(address: Int, length: Int, onComplete: (ByteArray) -> Unit) {
        readAddress = address
        readLength = length
        readCursor = 0
        readBuffer.clear()
        readBuffer.ensureCapacity(length)
        onReadComplete = onComplete
        requestNextChunk()
    }

    private fun requestNextChunk() {
        if (readCursor >= readLength) {
            val callback = onReadComplete
            onReadComplete = null
            callback?.invoke(readBuffer.toByteArray())
            return
        }
        sendCommand(OmronWlpFrame.readEeprom(readAddress + readCursor, expectedChunkSize()))
    }

    private fun expectedChunkSize(): Int = min(OmronWlpFrame.MAX_READ_BLOCK, readLength - readCursor)

    private fun consumeReadChunk(data: ByteArray) {
        val expected = expectedChunkSize()
        if (expected <= 0) return

        val accepted = min(expected, data.size)
        for (i in 0 until accepted) readBuffer += data[i]
        // A short answer would desynchronise every following address; pad it out as erased memory.
        repeat(expected - accepted) { readBuffer += 0xFF.toByte() }

        readCursor += expected
        requestNextChunk()
    }

    // ---- transport helpers ---------------------------------------------------------------------

    private fun sendCommand(command: ByteArray) {
        armWatchdog()
        if (usesSessionToken) {
            val session = secure
            val payload = if (session != null) session.encrypt(command) else command
            writeTo(service, CHR_TX[0], payload, withResponse = false)
            return
        }
        OmronWlpFrame.toChannelChunks(command).forEachIndexed { index, chunk ->
            if (index < CHR_TX.size) writeTo(service, CHR_TX[index], chunk)
        }
    }

    private fun writeUnlockChannel(payload: ByteArray) {
        armWatchdog()
        writeTo(service, CHR_UNLOCK, payload)
    }

    /** Reassembles a response once every channel it spans has arrived. */
    private fun assembleFrame(): ByteArray? {
        val first = rxChannels[0] ?: return null
        if (first.isEmpty()) return null

        val frameLength = first[0].toInt() and 0xFF
        val needed = OmronWlpFrame.channelsForFrame(frameLength)
        if (needed > rxChannels.size) {
            rxChannels.fill(null)
            return null
        }
        for (i in 0 until needed) if (rxChannels[i] == null) return null

        var frame = ByteArray(0)
        for (i in 0 until needed) frame += rxChannels[i]!!
        rxChannels.fill(null)

        return if (frame.size >= frameLength) frame.copyOf(frameLength) else null
    }

    // ---- session bookkeeping -------------------------------------------------------------------

    private fun resetSession() {
        phase = Phase.IDLE
        sessionToken = null
        secure = null
        resuming = false
        newKey = null
        pendingWrites = emptyList()
        rxChannels.fill(null)
        readBuffer.clear()
        onReadComplete = null
        slotPreviews.fill(null)
        probePointers = IntArray(0)
        probeSlot = 0
    }

    /**
     * Restarted on every byte from the scale. If the conversation stalls — a lost notification, or
     * the scale simply powering down — the session is abandoned instead of hanging the connection.
     */
    private fun armWatchdog() {
        watchdog?.cancel()
        watchdog = scope.launch {
            delay(RESPONSE_TIMEOUT_MS)
            if (phase != Phase.FINISHED && phase != Phase.AWAITING_SLOT_CHOICE) {
                logW("no response for ${RESPONSE_TIMEOUT_MS}ms in phase $phase, aborting")
                if (usesEncryption) {
                    // Without an answer to a stored key, assume that the scale has forgotten it.
                    if (resuming && phase in Phase.SECURE_ENCRYPTION..Phase.SECURE_CHALLENGE) forgetPairingKey()
                    userWarn(R.string.bt_error_omron_secure_timeout)
                    phase = Phase.FINISHED
                } else {
                    userWarn(R.string.bt_error_omron_timeout)
                }
                requestDisconnect()
            }
        }
    }

    private fun failSession(resId: Int) {
        userError(resId)
        phase = Phase.FINISHED
        watchdog?.cancel()
        requestDisconnect()
    }

    // ---- persisted per-device state ------------------------------------------------------------

    private fun deviceKey(): String = getPeripheral()?.address ?: "unknown"

    private fun slotSettingKey(appUserId: Int) = "$SLOT_SETTING_PREFIX${deviceKey()}_$appUserId"

    private fun loadPairingKey(): ByteArray? {
        val hex = settingsGetString(KEY_SETTING_PREFIX + deviceKey()) ?: return null
        if (hex.length != OmronWlpFrame.KEY_SIZE * 2) return null
        return runCatching {
            ByteArray(OmronWlpFrame.KEY_SIZE) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
        }.getOrNull()
    }

    private fun forgetPairingKey() = settingsPutString(KEY_SETTING_PREFIX + deviceKey(), "")

    private fun storePairingKey(key: ByteArray) {
        val hex = key.joinToString("") { String.format(Locale.US, "%02x", it) }
        settingsPutString(KEY_SETTING_PREFIX + deviceKey(), hex)
    }
}
