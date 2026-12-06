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
package com.health.openscale.core.bluetooth.scales

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.health.openscale.R
import com.health.openscale.core.data.MeasurementType
import com.health.openscale.core.bluetooth.data.ScaleMeasurement
import com.health.openscale.core.bluetooth.data.ScaleUser
import com.health.openscale.core.bluetooth.libs.BodyMiScaleLib
import com.health.openscale.core.bluetooth.libs.MiScaleLib
import com.health.openscale.core.data.GenderType
import com.health.openscale.core.service.ScannedDeviceInfo
import com.health.openscale.core.utils.ConverterUtils
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import com.health.openscale.core.data.Kcal
import com.health.openscale.core.data.Kg
import com.health.openscale.core.data.Ohm
import com.health.openscale.core.data.Percent

/**
 * Xiaomi Mi Scale (v1/v2) handler for the modern GATT stack.
 *
 * Goals:
 * - Clean separation between v1 and v2 (primary service per variant).
 * - Avoid duplicate writes/subscribes across services to reduce "not found" noise.
 * - Add a history fallback for firmwares that ignore the "only last" marker.
 * - Keep logic resilient (best-effort writes, clear logs).
 *
 * Empirical expectations:
 * - v1 (Mi Scale): history/time under 0x181D (Weight Service).
 * - v2 (Mi Body Composition Scale): history/time under 0x181B (Body Composition Service).
 * - Vendor config (0x1530/0x1542) for unit setting exists only on v2.
 * - 0x2A9D (Weight Measurement) is often absent on Mi → optional.
 * - Clones may omit the vendor history characteristic entirely and deliver live weight
 *   only via the standard 0x2A9D characteristic.
 */
class MiScaleHandler : ScaleDeviceHandler() {

    // ----- Variant detection -----
    private enum class Variant { V1, V2 }

    /**
     * Protocol variant of the current GATT session. Owned by [onConnected], which derives it
     * from the discovered GATT table via [detectVariantFromGatt].
     */
    private var variant: Variant = Variant.V1

    // GATT UUIDs
    private val SERVICE_BODY_COMP = uuid16(0x181B)
    private val SERVICE_WEIGHT    = uuid16(0x181D)
    private val CHAR_CURRENT_TIME = uuid16(0x2A2B)
    private val CHAR_WEIGHT_MEAS  = uuid16(0x2A9D) // usually absent on Mi
    private val CHAR_BODY_COMP_MEAS = uuid16(0x2A9C) // service-presence probe only

    // Mi vendor service (v2 only)
    private val SERVICE_MI_CFG    = UUID.fromString("00001530-0000-3512-2118-0009af100700")
    private val CHAR_MI_CONFIG    = UUID.fromString("00001542-0000-3512-2118-0009af100700")

    // Mi history stream (notify + control)
    private val CHAR_MI_HISTORY   = UUID.fromString("00002a2f-0000-3512-2118-0009af100700")

    // Protocol constants
    private val ENABLE_HISTORY_MAGIC = byteArrayOf(0x01, 0x96.toByte(), 0x8A.toByte(), 0xBD.toByte(), 0x62)

    // Session state
    private val histBuf = java.io.ByteArrayOutputStream()
    private var historyMode = false
    private var importedHistory = 0
    private var pendingHistoryCount = -1
    private var warnedHistoryStatusBits = false

    // Timers
    private var historyFallbackJob: Job? = null

    /**
     * How long to wait for the scale's count response before requesting ALL records. The init
     * writes are only queued when the timer is armed, so it starts before the "only last" request
     * goes out; on a real MIBFS the response arrives ~1.6 s after connect. Firing too early makes
     * the scale replay its whole memory (hundreds of records at ~0.2 s each), delaying new
     * measurements by minutes.
     */
    private val HISTORY_FALLBACK_DELAY_MS = 5_000L

    // ----- Body-composition algorithm selection (per-scale setting) -----

    private val SETTINGS_KEY_ALGORITHM = "body_comp_algorithm"

    /**
     * Which library derives body composition from this scale's mono-frequency impedance.
     * [XIAOMI] is openScale's reverse-engineered Mi Fit port ([MiScaleLib]); [BODYMISCALE_SCIENCE]
     * is the peer-reviewed estimator ported from the bodymiscale Home Assistant integration
     * ([BodyMiScaleLib]).
     */
    private enum class BodyCompAlgorithm { XIAOMI, BODYMISCALE_SCIENCE }

    private fun readBodyCompAlgorithm(): BodyCompAlgorithm =
        runCatching { BodyCompAlgorithm.valueOf(settingsGetString(SETTINGS_KEY_ALGORITHM) ?: "") }
            .getOrDefault(BodyCompAlgorithm.XIAOMI)

    /**
     * A titled radio-button group backed by a string setting. Reads the persisted value for
     * [key] (falling back to [defaultValue]) and writes the selection back on each change.
     * Each option is a stored value paired with its label string resource.
     */
    @Composable
    protected fun SettingRadioGroup(
        @StringRes titleRes: Int,
        key: String,
        options: List<Pair<String, Int>>,
        defaultValue: String,
        @StringRes descriptionRes: Int? = null,
    ) {
        val persisted = settingsGetString(key) ?: defaultValue
        var selected by remember(persisted) { mutableStateOf(persisted) }

        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = stringResource(titleRes),
                style = MaterialTheme.typography.titleSmall,
            )
            options.forEach { (value, labelRes) ->
                val onSelect = {
                    selected = value
                    settingsPutString(key, value)
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .selectable(selected = selected == value, onClick = onSelect),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = selected == value, onClick = onSelect)
                    Text(stringResource(labelRes))
                }
            }
            if (descriptionRes != null) {
                Text(
                    text = stringResource(descriptionRes),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    @Composable
    override fun DeviceConfigurationUi() {
        SettingRadioGroup(
            titleRes = R.string.mi_body_comp_algorithm_label,
            key = SETTINGS_KEY_ALGORITHM,
            options = listOf(
                BodyCompAlgorithm.XIAOMI.name to R.string.mi_algorithm_xiaomi,
                BodyCompAlgorithm.BODYMISCALE_SCIENCE.name to R.string.mi_algorithm_bodymiscale_science,
            ),
            defaultValue = BodyCompAlgorithm.XIAOMI.name,
            descriptionRes = R.string.mi_algorithm_description,
        )
    }

    // ----- Capability & detection -----

    companion object {
        private val CAPS_V1 = setOf(
            DeviceCapability.LIVE_WEIGHT_STREAM,
            DeviceCapability.HISTORY_READ,
            DeviceCapability.TIME_SYNC
        )
        private val CAPS_V2 = setOf(
            DeviceCapability.LIVE_WEIGHT_STREAM,
            DeviceCapability.HISTORY_READ,
            DeviceCapability.TIME_SYNC,
            DeviceCapability.UNIT_CONFIG,
            DeviceCapability.BODY_COMPOSITION
        )
        private val MI_SCALE_V1 = DeviceSupport(
            id = "xiaomi.mi_scale_v1",
            displayName = "Xiaomi Mi Scale v1",
            capabilities = CAPS_V1,
            implemented = CAPS_V1,
            linkMode = LinkMode.CONNECT_GATT
        )
        private val MI_SCALE_V2 = DeviceSupport(
            id = "xiaomi.mi_scale_v2",
            displayName = "Xiaomi Mi Scale v2",
            capabilities = CAPS_V2,
            implemented = CAPS_V2,
            linkMode = LinkMode.CONNECT_GATT
        )
    }

    override val models = listOf(MI_SCALE_V1, MI_SCALE_V2)

    override fun supportFor(device: ScannedDeviceInfo): DeviceSupport? {
        val name = device.name.uppercase(Locale.ROOT)
        val services = device.serviceUuids

        val isKnownName = when {
            name.startsWith("MIBCS") || name.startsWith("MIBFS") -> true
            name == "MI SCALE2" || name.startsWith("MI_SCALE") -> true
            else -> false
        }
        if (!isKnownName) return null

        val looksV2 = services.any { it == SERVICE_MI_CFG } ||
                name == "MIBCS" || name == "MIBFS" || name == "MI SCALE2"
        // Scan-time guess only. The advertised name is ambiguous — the weight-only XMTZC04HM
        // advertises "MI SCALE2" exactly like a real v2 — so this may over-promise v2
        // capabilities until [onConnected] derives the real variant from the GATT table.
        return if (looksV2) MI_SCALE_V2 else MI_SCALE_V1
    }

    /**
     * Authoritative variant detection from the discovered GATT table.
     *
     * The preferred probe is the Mi history characteristic (0x2A2F vendor UUID) under each
     * candidate primary service. Clones may omit the vendor characteristic while still serving
     * the standard service (live weight then arrives via 0x2A9D), so plain service presence
     * acts as a fallback. Returns null only when neither the Body Composition (0x181B) nor
     * the Weight Scale (0x181D) service exists — the connect sequence cannot work then and
     * should abort loudly instead of waiting forever for notifications that never arrive.
     */
    private fun detectVariantFromGatt(): Variant? = when {
        hasCharacteristic(SERVICE_BODY_COMP, CHAR_MI_HISTORY) -> Variant.V2
        hasCharacteristic(SERVICE_WEIGHT, CHAR_MI_HISTORY) -> Variant.V1
        serviceIsPresent(SERVICE_BODY_COMP) -> {
            logW("0x181B present but without the Mi history characteristic; assuming v2 clone (history import unavailable)")
            Variant.V2
        }
        serviceIsPresent(SERVICE_WEIGHT) -> {
            logW("0x181D present but without the Mi history characteristic; assuming v1 clone (history import unavailable)")
            Variant.V1
        }
        else -> null
    }

    /**
     * Best-effort service presence. The transport only exposes characteristic lookup, so probe
     * the standard characteristics a Mi (or clone) may serve under [service], then fall back to
     * the raw GATT table when the peripheral is accessible.
     */
    private fun serviceIsPresent(service: UUID): Boolean {
        val knownChars = listOf(CHAR_MI_HISTORY, CHAR_CURRENT_TIME, CHAR_WEIGHT_MEAS, CHAR_BODY_COMP_MEAS)
        if (knownChars.any { hasCharacteristic(service, it) }) return true
        return getPeripheral()?.services?.any { it.uuid == service } == true
    }

    // ----- Connect sequence -----

    override fun onConnected(user: ScaleUser) {
        // Derive the variant from the actual GATT table before any I/O. The advertised name is
        // ambiguous: the weight-only Mi Smart Scale 2 (XMTZC04HM) advertises "MI SCALE2"
        // and even carries the 0x1530 vendor service, but serves only 0x181D — no 0x181B.
        // Trusting the scan-time heuristic there makes v2 mode subscribe/write against a
        // non-existent service and hang forever in "waiting for measurement".
        val detected = detectVariantFromGatt()
        if (detected == null) {
            logW("Neither the 0x181B nor the 0x181D service is present; unsupported device or failed discovery")
            userError(R.string.bt_error_mi_scale_service_missing)
            requestDisconnect()
            return
        }
        variant = detected
        logI("Connected (${variant.name} from GATT table); init sequence")

        // The device list still shows the scan-time guess, which is derived from the advertised
        // name and is wrong for the weight-only XMTZC04HM. Say so once per connection so the
        // missing body composition does not look like a bug. Name only: the advertised service
        // UUIDs of the scan are not available here.
        val advertisedName = getPeripheral()?.name?.uppercase(Locale.ROOT).orEmpty()
        val advertisedAsV2 = advertisedName == "MIBCS" || advertisedName == "MIBFS" ||
                advertisedName == "MI SCALE2"
        val downgraded = advertisedAsV2 && variant == Variant.V1
        if (downgraded) {
            logW("Advertised as v2 ($advertisedName) but the GATT table is v1; weight only")
        }

        // Choose primary/alternate by variant to avoid cross-service chatter.
        val svcPrimary   = if (variant == Variant.V2) SERVICE_BODY_COMP else SERVICE_WEIGHT
        val svcAlternate = if (variant == Variant.V2) SERVICE_WEIGHT    else SERVICE_BODY_COMP

        // v2: set unit via vendor cfg (best-effort).
        if (variant == Variant.V2) runCatching { sendUnitV2(user) }

        // Current time: prefer primary, fallback to alternate.
        writeCurrentTimePreferPrimary(svcPrimary, svcAlternate)

        if (variant == Variant.V1) {
            // ---- v1: match legacy order exactly ----
            // 1) Magic first
            writeTo(svcPrimary, CHAR_MI_HISTORY, ENABLE_HISTORY_MAGIC, withResponse = true)
            // 2) Then subscribe history (and optional weight measurement)
            setNotifyOn(svcPrimary, CHAR_MI_HISTORY)
            runCatching { setNotifyOn(svcPrimary, CHAR_WEIGHT_MEAS) }
            // 3) Request only-last
            val uniq = unique16()
            val onlyLast = byteArrayOf(
                0x01, 0xFF.toByte(), 0xFF.toByte(),
                (uniq shr 8).toByte(), (uniq and 0xFF).toByte()
            )
            writeTo(svcPrimary, CHAR_MI_HISTORY, onlyLast, withResponse = true)
            // 4) Trigger transfer
            writeTo(svcPrimary, CHAR_MI_HISTORY, byteArrayOf(0x02), withResponse = true)

        } else {
            // ---- v2: keep robust modern order (same as legacy v2 effectively) ----
            setNotifyOn(svcPrimary, CHAR_MI_HISTORY)
           // runCatching { setNotifyOn(svcPrimary, CHAR_WEIGHT_MEAS) } // optional
            writeTo(svcPrimary, CHAR_MI_HISTORY, ENABLE_HISTORY_MAGIC, withResponse = true)

            val uniq = unique16()
            val onlyLast = byteArrayOf(
                0x01, 0xFF.toByte(), 0xFF.toByte(),
                (uniq shr 8).toByte(), (uniq and 0xFF).toByte()
            )
            writeTo(svcPrimary, CHAR_MI_HISTORY, onlyLast, withResponse = true)
            writeTo(svcPrimary, CHAR_MI_HISTORY, byteArrayOf(0x02), withResponse = true)
        }

        historyMode = true
        pendingHistoryCount = -1
        importedHistory = 0
        warnedHistoryStatusBits = false
        userInfo(R.string.bt_info_waiting_for_measurement)
        // Must come after the "waiting" message: the GATT ops above are only queued, so both
        // messages land within the snackbar collector's 150 ms debounce, which keeps only the last.
        if (downgraded) userWarn(R.string.bt_warn_mi_scale_variant_downgraded)

        // Arm fallback in case firmware ignores the "only last" count response.
        armHistoryFallbackTimer(svcPrimary, svcAlternate)
    }

    override fun onDisconnected() {
        historyFallbackJob?.cancel(); historyFallbackJob = null
        histBufReset()
        historyMode = false
        importedHistory = 0
        pendingHistoryCount = -1
        warnedHistoryStatusBits = false
    }

    // ----- Writes -----

    /** v2-only: set unit via vendor config (ignore failures on clones). */
    private fun sendUnitV2(user: ScaleUser) {
        // [0x06, 0x04, 0x00, unit]
        val unit = user.scaleUnit.toInt().coerceIn(0, 2).toByte()
        val cmd = byteArrayOf(0x06, 0x04, 0x00, unit)
        writeTo(SERVICE_MI_CFG, CHAR_MI_CONFIG, cmd, withResponse = true)
        logD("Unit set (v2): ${cmd.toHexPreview(16)}")
    }

    /** Prefer writing Current Time to the primary service; fallback to alternate if needed. */
    private fun writeCurrentTimePreferPrimary(primarySvc: UUID, alternateSvc: UUID) {
        val c = Calendar.getInstance()
        val year = c.get(Calendar.YEAR)
        val payload = byteArrayOf(
            (year and 0xFF).toByte(), ((year shr 8) and 0xFF).toByte(),
            (c.get(Calendar.MONTH) + 1).toByte(),
            c.get(Calendar.DAY_OF_MONTH).toByte(),
            c.get(Calendar.HOUR_OF_DAY).toByte(),
            c.get(Calendar.MINUTE).toByte(),
            c.get(Calendar.SECOND).toByte(),
            0x00, 0x00, 0x01
        )

        val primaryOk = runCatching {
            writeTo(primarySvc, CHAR_CURRENT_TIME, payload, withResponse = true)
        }.isSuccess

        if (!primaryOk) {
            runCatching {
                writeTo(alternateSvc, CHAR_CURRENT_TIME, payload, withResponse = true)
            }.onSuccess {
                logD("Current time written (alternate).")
            }.onFailure {
                logI("Current time write failed on both services: ${it.message}")
            }
        } else {
            logD("Current time written (primary).")
        }
    }

    // ----- Notifications / parsing -----

    override fun onNotification(characteristic: UUID, data: ByteArray, user: ScaleUser) {
        if (data.isEmpty()) return
        if (characteristic == CHAR_CURRENT_TIME) return // ignore echoes

        if (characteristic == CHAR_MI_HISTORY) {
            handleHistoryNotify(data, user)
            return
        }

        if (characteristic == CHAR_WEIGHT_MEAS) {
            handleWeightMeasNotify(data, user)
            return
        }

        // Some firmwares may leak data elsewhere; log a small preview.
        logD("Notify $characteristic len=${data.size} ${data.toHexPreview(24)}")
    }

    private fun handleHistoryNotify(d: ByteArray, user: ScaleUser) {
        // STOP (0x03)
        if (d.size == 1 && d[0] == 0x03.toByte()) {
            flushHistory()

            // ACK stop + uniq; try both services to be service-agnostic.
            writeToServiceOf(d, byteArrayOf(0x03))
            val uniq = unique16()
            val ack  = byteArrayOf(0x04, 0xFF.toByte(), 0xFF.toByte(), (uniq shr 8).toByte(), (uniq and 0xFF).toByte())
            writeToServiceOf(d, ack)

            logI("History import done: $importedHistory record(s). Announced=$pendingHistoryCount")
            historyMode = false
            return
        }

        // Response to "only last" or "all": 0x01, the record count, then the echo of the request's
        // bytes 1..4. Current firmware sends a 16-bit count (7 bytes, e.g. 01 43 00 FF FF 00 01 for
        // the request 01 FF FF 00 01); the original v1 documented a single count byte (6 bytes).
        if (d.size >= 6 && d[0] == 0x01.toByte()) {
            val wideCount = d.size >= 7
            val count = if (wideCount) (d[1].toInt() and 0xFF) or ((d[2].toInt() and 0xFF) shl 8)
                        else d[1].toInt() and 0xFF
            val echo = if (wideCount) 3 else 2
            val marker = (d[echo].toInt() and 0xFF) shl 8 or (d[echo + 1].toInt() and 0xFF)
            if (marker == 0xFFFF || marker == 0x0000) {
                pendingHistoryCount = count
                histBufReset() // Discard any stale bytes (e.g. magic-echo) before history data arrives.
                logI("History count announced (marker=${marker.toString(16)}): $pendingHistoryCount")
            } else {
                // Control response (e.g. magic-echo) with unrecognized marker — discard, not history data.
                logD("Ignoring control response (marker=${marker.toString(16)}, len=${d.size}): ${d.toHexPreview(16)}")
            }
            return
        }

        // Live frames (13B) or combined (26B)
        if (d.size == 13 || d.size == 26) {
            if (d.size == 13) {
                if (parseLive13(d, user) && historyMode) importedHistory++
            } else {
                val a = d.copyOfRange(0, 13)
                val b = d.copyOfRange(13, 26)
                val okA = parseLive13(a, user)
                val okB = parseLive13(b, user)
                if (historyMode) importedHistory += (if (okA) 1 else 0) + (if (okB) 1 else 0)
            }
            return
        }

        // Otherwise treat as history chunk(s) → 10-byte aligned records.
        appendHistoryChunk(d)
    }

     private fun handleWeightMeasNotify(d: ByteArray, user: ScaleUser) {
        // 10‑byte frame (same layout as history10)
        if (variant == Variant.V1 && d.size == 10) {
            parseHistory10(d, user)
            return
        }

        // Other lengths: debug only
        logD("WeightMeas notify len=${d.size} ${d.toHexPreview(24)}")
    }

    /** v2 live frame (13 bytes). With/without impedance. Publishes stabilized frames only. */
    private fun parseLive13(d: ByteArray, user: ScaleUser): Boolean {
        if (d.size != 13) return false

        val c0 = d[0].toInt() and 0xFF
        val c1 = d[1].toInt() and 0xFF
        val isLbs   = (c0 and 0x01) != 0
        val isCatty = (c1 and 0x40) != 0
        val stable  = (c1 and 0x20) != 0
        val removed = (c1 and 0x80) != 0
        val hasImp  = (c1 and 0x02) != 0

        if (!stable || removed) return false

        val year   = ((d[3].toInt() and 0xFF) shl 8) or (d[2].toInt() and 0xFF)
        val month  = d[4].toInt() and 0xFF
        val day    = d[5].toInt() and 0xFF
        val hour   = d[6].toInt() and 0xFF
        val minute = d[7].toInt() and 0xFF

        val weightRaw = ((d[12].toInt() and 0xFF) shl 8) or (d[11].toInt() and 0xFF)
        val native = if (isLbs || isCatty) weightRaw / 100.0f else weightRaw / 200.0f

        val dt = parseMinuteDate(year, month, day, hour, minute) ?: return false
        val ts = (dt.time / 1000).toInt()
        val lastTs = getLastImportedTimestamp(user.id)
        if (ts <= lastTs) return false

        val m = ScaleMeasurement().apply {
            dateTime = dt
            this[MeasurementType.WEIGHT] = Kg.from(native, user.scaleUnit)
            userId = user.id
        }

        if (hasImp) {
            val imp = ((d[10].toInt() and 0xFF) shl 8) or (d[9].toInt() and 0xFF)
            if (imp > 0) {
                // Store the raw impedance so body composition can be recomputed later.
                m[MeasurementType.IMPEDANCE] = Ohm(imp.toFloat())
                when (readBodyCompAlgorithm()) {
                    BodyCompAlgorithm.XIAOMI -> applyXiaomiComposition(m, imp.toFloat(), user)
                    BodyCompAlgorithm.BODYMISCALE_SCIENCE -> applyBodyMiScaleComposition(m, imp.toFloat(), user)
                }
            }
        }

        publish(m)
        updateLastImportedTimestamp(user.id, ts)

        return true
    }

    /** openScale's reverse-engineered Mi Fit algorithm (the original-app parity path). */
    private fun applyXiaomiComposition(m: ScaleMeasurement, impedance: Float, user: ScaleUser) {
        val sex = if (user.gender == GenderType.MALE) 1 else 0
        val lib = MiScaleLib(sex, user.age, user.bodyHeight)
        m[MeasurementType.WATER] = Percent(lib.getWater((m[MeasurementType.WEIGHT]?.value ?: 0f), impedance))
        m[MeasurementType.VISCERAL_FAT] = lib.getVisceralFat((m[MeasurementType.WEIGHT]?.value ?: 0f))
        m[MeasurementType.BODY_FAT] = Percent(lib.getBodyFat((m[MeasurementType.WEIGHT]?.value ?: 0f), impedance))
        m[MeasurementType.MUSCLE] = Percent(lib.getMuscle((m[MeasurementType.WEIGHT]?.value ?: 0f), impedance))
        m[MeasurementType.LBM] = Kg(lib.getLBM((m[MeasurementType.WEIGHT]?.value ?: 0f), impedance))
        m[MeasurementType.BONE] = Kg(lib.getBoneMass((m[MeasurementType.WEIGHT]?.value ?: 0f), impedance))
    }

    /**
     * Scientific estimator; see [BodyMiScaleLib] for attribution and formula sources.
     *
     * Fields follow the same units as [applyXiaomiComposition]: fat/water/muscle/protein are
     * percentages of body weight, bone/lbm are kg, bmr is kcal/day. Muscle mass (kg) is
     * converted to a percentage to match the schema and the Xiaomi path.
     */
    private fun applyBodyMiScaleComposition(m: ScaleMeasurement, impedance: Float, user: ScaleUser) {
        val lib = BodyMiScaleLib(user.gender, user.age, user.bodyHeight)

        val lbmKg   = lib.getLbm((m[MeasurementType.WEIGHT]?.value ?: 0f), impedance)
        val fatPct  = lib.getFat((m[MeasurementType.WEIGHT]?.value ?: 0f), lbmKg)
        val boneKg  = lib.getBoneMass(lbmKg)
        val muscleKg = lib.getMuscleMass((m[MeasurementType.WEIGHT]?.value ?: 0f), fatPct, boneKg)

        m[MeasurementType.BODY_FAT] = Percent(fatPct)
        m[MeasurementType.WATER] = Percent(lib.getWater(fatPct))
        m[MeasurementType.MUSCLE] = Percent(if ((m[MeasurementType.WEIGHT]?.value ?: 0f) > 0f) muscleKg / (m[MeasurementType.WEIGHT]?.value ?: 0f) * 100f else 0f)
        m[MeasurementType.LBM] = Kg(lbmKg)
        m[MeasurementType.BONE] = Kg(boneKg)
        m[MeasurementType.PROTEIN] = Percent(lib.getProtein((m[MeasurementType.WEIGHT]?.value ?: 0f), lbmKg))
        m[MeasurementType.BMR] = Kcal(lib.getBmr((m[MeasurementType.WEIGHT]?.value ?: 0f)))
        m[MeasurementType.VISCERAL_FAT] = lib.getVisceralFat((m[MeasurementType.WEIGHT]?.value ?: 0f))
    }

    /** History record (10 bytes): [status][weightLE(2)][yearLE(2)][mon][day][h][m][s] */
    private fun parseHistory10(d: ByteArray, user: ScaleUser): Boolean {
        if (d.size != 10) return false
        val status = d[0].toInt() and 0xFF
        val isLbs   = (status and 0x01) != 0
        val isCatty = (status and 0x10) != 0
        val stable  = (status and 0x20) != 0
        val removed = (status and 0x80) != 0
        if (!stable || removed) return false

        // Warn once if unknown bits show up (not harmful).
        if (!warnedHistoryStatusBits && ((status and 0x02) != 0 || (status and 0x04) != 0)) {
            logW("History status had unexpected bits (1/2) — ignoring (no impedance in 10B format).")
            warnedHistoryStatusBits = true
        }

        val weightRaw = ((d[2].toInt() and 0xFF) shl 8) or (d[1].toInt() and 0xFF)
        val native = if (isLbs || isCatty) weightRaw / 100.0f else weightRaw / 200.0f

        val year   = ((d[4].toInt() and 0xFF) shl 8) or (d[3].toInt() and 0xFF)
        val month  = d[5].toInt() and 0xFF
        val day    = d[6].toInt() and 0xFF
        val hour   = d[7].toInt() and 0xFF
        val minute = d[8].toInt() and 0xFF

        val dt = parseMinuteDate(year, month, day, hour, minute) ?: return false
        if (!plausible(dt)) return false

        val ts = (dt.time / 1000).toInt()
        val lastTs = getLastImportedTimestamp(user.id)
        if (ts <= lastTs) return false

        val m = ScaleMeasurement().apply {
            dateTime = dt
            this[MeasurementType.WEIGHT] = Kg.from(native, user.scaleUnit)
            userId = user.id
        }
        publish(m)
        updateLastImportedTimestamp(user.id, ts)
        return true
    }

    private fun appendHistoryChunk(chunk: ByteArray) {
        if (chunk.size < 2) return
        histBuf.write(chunk, 0, chunk.size)

        val buf = histBuf.toByteArray()
        val full = (buf.size / 10) * 10
        if (full >= 10) {
            var ok = 0
            var off = 0
            val user = currentAppUser()
            while (off < full) {
                if (parseHistory10(buf.copyOfRange(off, off + 10), user)) ok++
                off += 10
            }
            if (ok > 0) importedHistory += ok
            histBufReset()
            if (buf.size > full) histBuf.write(buf, full, buf.size - full) // keep remainder
        }
    }

    private fun flushHistory() {
        val leftover = histBuf.toByteArray()
        if (leftover.isNotEmpty() && leftover.size % 10 == 0) {
            var ok = 0
            var off = 0
            val user = currentAppUser()
            while (off < leftover.size) {
                if (parseHistory10(leftover.copyOfRange(off, off + 10), user)) ok++
                off += 10
            }
            if (ok > 0) importedHistory += ok
        }
        histBufReset()
    }

    // ----- Helpers -----

    private fun histBufReset() {
        try { histBuf.reset() } catch (_: Exception) {}
    }

    private fun unique16(): Int = currentAppUser().id

    private fun parseMinuteDate(y: Int, m: Int, d: Int, h: Int, min: Int): Date? =
        runCatching {
            val sdf = SimpleDateFormat("yyyy/MM/dd/HH/mm", Locale.US)
            sdf.timeZone = TimeZone.getDefault()
            sdf.parse("$y/$m/$d/$h/$min")
        }.getOrNull()

    private fun plausible(date: Date, years: Int = 20): Boolean {
        val now = Calendar.getInstance()
        val max = (now.clone() as Calendar).apply { add(Calendar.YEAR, years) }.time
        val min = (now.clone() as Calendar).apply { add(Calendar.YEAR, -years) }.time
        return date.after(min) && date.before(max)
    }

    /**
     * Write a small payload back to the history characteristic, regardless of which service
     * the firmware uses. Tries 0x181B first (v2 default), then 0x181D (v1 default).
     * Avoids dependency on a GATT "hasChar" API.
     */
    private fun writeToServiceOf(_rx: ByteArray, payload: ByteArray) {
        runCatching { writeTo(SERVICE_BODY_COMP, CHAR_MI_HISTORY, payload, withResponse = true) }
            .onFailure {
                runCatching { writeTo(SERVICE_WEIGHT, CHAR_MI_HISTORY, payload, withResponse = true) }
            }
    }

    /** Arm one-shot fallback if 0x01<count> response did not arrive. */
    private fun armHistoryFallbackTimer(svcPrimary: UUID, svcAlternate: UUID) {
        historyFallbackJob?.cancel()
        historyFallbackJob = scope.launch {
            delay(HISTORY_FALLBACK_DELAY_MS)
            if (!historyMode || pendingHistoryCount >= 0) return@launch

            logW("No history count response on primary; attempting fallback (ALL records).")

            val uniq2 = unique16()
            val all = byteArrayOf(0x01, 0x00, 0x00, (uniq2 shr 8).toByte(), (uniq2 and 0xFF).toByte())

            runCatching {
                writeTo(svcPrimary, CHAR_MI_HISTORY, ENABLE_HISTORY_MAGIC, withResponse = true)
                writeTo(svcPrimary, CHAR_MI_HISTORY, all, withResponse = true)
                writeTo(svcPrimary, CHAR_MI_HISTORY, byteArrayOf(0x02), withResponse = true)
            }.onFailure { logI("Primary fallback write failed: ${it.message}") }

            runCatching {
                setNotifyOn(svcAlternate, CHAR_MI_HISTORY)
                writeTo(svcAlternate, CHAR_MI_HISTORY, ENABLE_HISTORY_MAGIC, withResponse = true)
                writeTo(svcAlternate, CHAR_MI_HISTORY, all, withResponse = true)
                writeTo(svcAlternate, CHAR_MI_HISTORY, byteArrayOf(0x02), withResponse = true)
            }.onFailure { logI("Alternate fallback write failed: ${it.message}") }
        }
    }


    private fun getLastImportedTimestamp(userId: Int): Int {
        return settingsGetInt("last_imported_ts_$userId", 0)
    }

    private fun updateLastImportedTimestamp(userId: Int, timestamp: Int) {
        settingsPutInt("last_imported_ts_$userId", timestamp)
    }
}
