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

import com.health.openscale.R
import com.health.openscale.core.data.MeasurementType
import com.health.openscale.core.bluetooth.data.ScaleMeasurement
import com.health.openscale.core.bluetooth.data.ScaleUser
import com.health.openscale.core.service.ScannedDeviceInfo
import com.health.openscale.core.utils.ConverterUtils
import com.health.openscale.core.utils.LogManager
import java.time.DateTimeException
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Calendar
import java.util.Date
import java.util.UUID
import com.health.openscale.core.data.Kg
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Handler for RENPHO ES-WBE28 (GATT; mix of standard and vendor-specific behavior).
 *
 * Port of the legacy `BluetoothRenphoScale` to the modern handler architecture.
 * - Enables NOTIFY/INDICATE on several characteristics
 * - Writes current time and user profile data
 * - Sends vendor "magic" sequences to kick the device into measurement mode
 * - Parses weight from a proprietary encoding published on 0x2A9D
 *
 * Notes:
 * - Body Composition measurement (0x2A9C) is device-specific here and left as TODO.
 * - The sequencing below relies on the adapter's I/O pacing; no explicit state machine needed.
 */
class RenphoHandler : ScaleDeviceHandler() {

    companion object {
        private const val TAG = "RenphoHandler"

        private val ES_WBE28 = DeviceSupport(
            id = "renpho.es-wbe28",
            displayName = "RENPHO ES-WBE28",
            capabilities = setOf(
                DeviceCapability.TIME_SYNC,
                DeviceCapability.USER_SYNC,
                DeviceCapability.BODY_COMPOSITION
            ),
            implemented = setOf(
                DeviceCapability.TIME_SYNC,
                DeviceCapability.USER_SYNC
            ),
            linkMode = LinkMode.CONNECT_GATT
        )

        /** ES-WBE28 units that advertise as `QN-Scale` with the Weight Scale service; weight only. */
        private val ES_WBE28_QN = DeviceSupport(
            id = "renpho.es-wbe28_qn",
            displayName = "RENPHO ES-WBE28 (QN-Scale)",
            capabilities = setOf(DeviceCapability.BODY_COMPOSITION),
            implemented = emptySet(),
            linkMode = LinkMode.CONNECT_GATT
        )
    }

    private val isQnScale: Boolean
        get() = model == ES_WBE28_QN
    private var pendingWeight: ScaleMeasurement? = null
    private var pendingLiveTime: Date? = null
    private var weightTimeout: Job? = null
    private var weightPublished = false

    // --- Services (16-bit base UUIDs) -----------------------------------------

    private val SERV_BODY_COMP     = uuid16(0x181B)
    private val SERV_USER_DATA     = uuid16(0x181C)
    private val SERV_WEIGHT_SCALE  = uuid16(0x181D)
    private val SERV_CUR_TIME      = uuid16(0x1805)

    // --- Characteristics (incl. vendor/custom) --------------------------------

    // Custom #0 under Body Composition service
    private val CHAR_CUSTOM0_NOTIFY = uuid16(0xFFE1)     // notify
    private val CHAR_CUSTOM0        = uuid16(0xFFE2)     // write

    // Custom #1 under User Data service (actually UCP 0x2A9F used as both write/indicate)
    private val CHAR_CUSTOM1_NOTIFY = uuid16(0x2A9F)     // indicate
    private val CHAR_CUSTOM1        = uuid16(0x2A9F)     // write

    // Body Composition service (standard UUIDs, but payload is vendor-specific on this device)
    private val CHAR_BODY_COMP_FEAT = uuid16(0x2A9B)     // read
    private val CHAR_BODY_COMP_MEAS = uuid16(0x2A9C)     // indicate

    // User Data (standard)
    private val CHAR_GENDER         = uuid16(0x2A8C)     // 0x00 male, 0x01 female
    private val CHAR_HEIGHT         = uuid16(0x2A8E)     // uint16 (cm, LE)
    private val CHAR_BIRTH          = uuid16(0x2A85)     // Year(2 LE), Month(1), Day(1)
    private val CHAR_AGE            = uuid16(0x2A80)     // uint8
    private val CHAR_ATHLETE        = uuid16(0x2AFF)     // {0x0D,0x00}=athlete, {0x03,0x00}=non-athlete

    // Weight Scale (standard UUID but proprietary encoding on this device)
    private val CHAR_WEIGHT         = uuid16(0x2A9D)     // notify

    // Current Time service
    private val CHAR_CUR_TIME       = uuid16(0x2A2B)     // write + (notify on some stacks)
    private val CHAR_ICCEDK         = uuid16(0xFFF1)     // vendor notify (service unknown; used as in legacy)

    // --- "Magic" payloads observed on the legacy driver -----------------------

    private val MAGIC0 = byteArrayOf(0x10, 0x01, 0x00, 0x11) // write to FFE2
    private val MAGIC1 = byteArrayOf(0x03, 0x00, 0x01, 0x04) // write to FFE2

    // UCP magic (looked like "consent") – legacy always sent [0x02, 0xAA, 0x0F, 0x27]
    // 0x02 = UDS_CP_CONSENT, index 0xAA, consent 0x270F (9999).
    private val MAGIC_UCP = byteArrayOf(0x02, 0xAA.toByte(), 0x0F, 0x27)

    // -------------------------------------------------------------------------

    override val models = listOf(ES_WBE28, ES_WBE28_QN)

    /**
     * Recognize Renpho by name or by a mix of advertised services.
     * We keep this moderately strict to avoid grabbing unrelated scales.
     */
    override fun supportFor(device: ScannedDeviceInfo): DeviceSupport? {
        val nameLc = device.name.lowercase()
        val svc = device.serviceUuids.toSet()

        val hasQN = svc.contains(uuid16(0xFFE0)) || svc.contains(uuid16(0xFFF0))
        val looksRenphoByName = nameLc.contains("renpho-scale")

        // Never claim Renpho when QN services are present
        if (hasQN) return null
        if (nameLc == "qn-scale" && SERV_WEIGHT_SCALE in svc) return ES_WBE28_QN
        if (!looksRenphoByName) return null

        return ES_WBE28
    }

    /** QN-Scale only needs user consent before subscribing to the measurements. */
    @Synchronized
    override fun onConnected(user: ScaleUser) {
        clearPendingWeight()
        weightPublished = false

        if (isQnScale) {
            setNotifyOn(SERV_USER_DATA, CHAR_CUSTOM1_NOTIFY)
            writeTo(SERV_USER_DATA, CHAR_CUSTOM1, MAGIC_UCP)
        } else {
            configureLegacyScale(user)
        }
        setNotifyOn(SERV_WEIGHT_SCALE, CHAR_WEIGHT)
        setNotifyOn(SERV_BODY_COMP, CHAR_BODY_COMP_MEAS)
        userInfo(R.string.bt_info_step_on_scale)
    }

    private fun configureLegacyScale(user: ScaleUser) {
        // Notifications / indications first (best practice)
        setNotifyOn(SERV_CUR_TIME, CHAR_CUR_TIME)
        setNotifyOn(SERV_USER_DATA, CHAR_CUSTOM1_NOTIFY)     // UCP indication
        setNotifyOn(SERV_CUR_TIME, CHAR_ICCEDK)              // vendor notify (service unknown; legacy used 0x1805)
        setNotifyOn(SERV_BODY_COMP, CHAR_CUSTOM0_NOTIFY)     // vendor notify

        // Sync time (Current Time characteristic format, LE year first)
        writeTo(SERV_CUR_TIME, CHAR_CUR_TIME, buildCurrentTimePayload())

        // Vendor handshakes
        writeTo(SERV_BODY_COMP, CHAR_CUSTOM0, MAGIC0)
        writeTo(SERV_BODY_COMP, CHAR_CUSTOM0, MAGIC1)
        writeTo(SERV_USER_DATA, CHAR_CUSTOM1, MAGIC_UCP)

        // Write user data (best-effort; device appears to accept these anytime)
        writeUserProfile(user)

        // Optional: read feature flags
        readFrom(SERV_BODY_COMP, CHAR_BODY_COMP_FEAT)
    }

    /**
     * Dispatch incoming notifications.
     * We only parse weight here, body composition is device-specific and left as TODO.
     */
    override fun onNotification(characteristic: UUID, data: ByteArray, user: ScaleUser) {
        when (characteristic) {
            CHAR_WEIGHT -> if (isQnScale) handleQnWeight(data) else handleWeightNotification(data, user)
            CHAR_BODY_COMP_MEAS -> {
                if (isQnScale && data.size >= 4) publishPendingWeight()
                // TODO: parse RENPHO vendor body composition (non-standard payload)
                LogManager.d(TAG, "BodyComp indication (vendor-specific) len=${data.size}")
            }
            CHAR_CUR_TIME, CHAR_ICCEDK, CHAR_CUSTOM0_NOTIFY, CHAR_CUSTOM1_NOTIFY -> {
                // No special handling needed; these are just part of the handshake/noise.
                LogManager.d(TAG, "Notify from ${characteristic} len=${data.size}")
            }
            CHAR_BODY_COMP_FEAT -> {
                LogManager.d(TAG, "read body comp feat len=${data.size}")
            }
            else -> LogManager.d(TAG, "Unhandled notify chr=$characteristic len=${data.size}")
        }
    }

    // --- Parsing ---------------------------------------------------------------

    /**
     * Legacy found weight on 0x2A9D in a proprietary layout:
     * - data[0] must be 0x2E to indicate a valid frame
     * - weight_kg = ((data[2] << 8) | data[1]) / 20.0f
     */
    private fun handleWeightNotification(value: ByteArray, user: ScaleUser) {
        if (value.size < 3) return
        if (value[0] != 0x2E.toByte()) return

        val raw = (value[2].toInt() and 0xFF shl 8) or (value[1].toInt() and 0xFF)
        val weightKg = raw / 20.0f

        LogManager.d(TAG, "RENPHO weight frame → raw=$raw, kg=$weightKg")

        val m = ScaleMeasurement().apply { this[MeasurementType.WEIGHT] = Kg(weightKg) }
        publish(m)
    }

    // QN-Scale can finish the weigh-in with a composition indication instead of a final weight.
    @Synchronized
    private fun handleQnWeight(data: ByteArray) {
        if (data.size < 3) return
        val flags = data[0].toInt() and 0xff
        val raw = ConverterUtils.fromUnsignedInt16Le(data, 1)
        // Zero ends the weigh-in. A moving weight (0x0E/0x0F) starts a new one.
        if (raw == 0 || (flags and 0xfe) == 0x0e) {
            if (raw == 0) publishPendingWeight() else clearPendingWeight()
            weightPublished = false
            return
        }
        if (weightPublished) return
        // The scale clock can be hours off. Use phone time from the first measuring
        // frame (0x4E/0x4F). A final frame (0x2E/0x2F) on its own may be history.
        val isFinal = (flags and 0x60) == 0x20
        val liveTime = when {
            (flags and 0x40) != 0 -> pendingLiveTime ?: Date()
            isFinal -> pendingLiveTime
            else -> null
        }
        val reading = ScaleMeasurement().apply {
            this[MeasurementType.WEIGHT] = if ((flags and 1) == 0) Kg(raw / 20f) else Kg.fromLb(raw / 10f)
            dateTime = liveTime ?: weightTimestamp(data)
        }
        clearPendingWeight()
        pendingWeight = reading
        pendingLiveTime = liveTime
        if (isFinal) {
            publishPendingWeight()
        } else {
            weightTimeout = scope.launch {
                delay(8_000)
                publishPendingWeight(reading)
            }
        }
    }

    override fun onDisconnected() = publishPendingWeight()

    @Synchronized
    private fun publishPendingWeight(expected: ScaleMeasurement? = null) {
        val reading = pendingWeight ?: return
        if (expected != null && expected !== reading) return
        clearPendingWeight()
        weightPublished = true
        publish(reading)
    }

    private fun clearPendingWeight() {
        weightTimeout?.cancel()
        weightTimeout = null
        pendingWeight = null
        pendingLiveTime = null
    }

    // Stored readings include a Bluetooth Date Time. An unknown or invalid date is omitted.
    private fun weightTimestamp(data: ByteArray): Date? {
        if (data.size < 10 || (data[0].toInt() and 2) == 0) return null
        val year = ConverterUtils.fromUnsignedInt16Le(data, 3)
        if (year !in 1582..9999) return null
        fun field(i: Int) = data[i].toInt() and 0xff
        return try {
            val time = LocalDateTime.of(year, field(5), field(6), field(7), field(8), field(9))
            Date.from(time.atZone(ZoneId.systemDefault()).toInstant())
        } catch (_: DateTimeException) {
            null
        }
    }

    // --- Helpers ---------------------------------------------------------------

    /**
     * Build a Current Time payload:
     * Year(LSB,MSB), Month(1..12), Day(1..31), Hour, Minute, Second,
     * DayOfWeek(1=Mon..7=Sun), Fractions(0), AdjustReason(0)
     */
    private fun buildCurrentTimePayload(now: Date = Date()): ByteArray {
        val cal = Calendar.getInstance().apply { time = now }
        val year = cal.get(Calendar.YEAR)
        val month = cal.get(Calendar.MONTH) + 1
        val day = cal.get(Calendar.DAY_OF_MONTH)
        val hour = cal.get(Calendar.HOUR_OF_DAY)
        val minute = cal.get(Calendar.MINUTE)
        val second = cal.get(Calendar.SECOND)
        val dow = ((cal.get(Calendar.DAY_OF_WEEK) + 5) % 7) + 1

        return byteArrayOf(
            (year and 0xFF).toByte(), ((year shr 8) and 0xFF).toByte(),
            month.toByte(),
            day.toByte(),
            hour.toByte(),
            minute.toByte(),
            second.toByte(),
            dow.toByte(),
            0x00,  // Fractions256
            0x00   // AdjustReason
        )
    }

    /**
     * Write user profile fields using standard UDS characteristics the device accepts:
     * - Gender (0 male, 1 female)
     * - Height (cm, uint16 LE)
     * - Date of Birth (Year(LE), Month, Day)
     * - Age (uint8)
     * - Athlete flag ({0x0D,0x00} athlete; {0x03,0x00} non-athlete)
     */
    private fun writeUserProfile(u: ScaleUser) {
        // Gender
        val gender = if (u.gender.isMale()) 0 else 1
        writeTo(SERV_USER_DATA, CHAR_GENDER, byteArrayOf(gender.toByte()))

        // Height: assume bodyHeight already in cm (legacy converted using measure unit)
        val heightCm = u.bodyHeight.toInt().coerceIn(0, 300)
        writeTo(
            SERV_USER_DATA, CHAR_HEIGHT,
            byteArrayOf((heightCm and 0xFF).toByte(), ((heightCm shr 8) and 0xFF).toByte())
        )

        // Date of birth
        val cal = Calendar.getInstance().apply { time = u.birthday }
        val year = cal.get(Calendar.YEAR)
        val month = cal.get(Calendar.MONTH) + 1
        val day = cal.get(Calendar.DAY_OF_MONTH)
        writeTo(
            SERV_USER_DATA, CHAR_BIRTH,
            byteArrayOf(
                (year and 0xFF).toByte(), ((year shr 8) and 0xFF).toByte(),
                month.toByte(),
                day.toByte()
            )
        )

        // Age
        val age = u.age.coerceIn(0, 120)
        writeTo(SERV_USER_DATA, CHAR_AGE, byteArrayOf(age.toByte()))

        // Athlete mapping (legacy: HEAVY/EXTREME → athlete)
        val athlete = when (u.activityLevel.toInt()) {
            // ActivityLevel enum mapping is app-specific; typical: 0..n
            // Use a conservative mapping:
            3, 4 -> byteArrayOf(0x0D, 0x00) // heavy, extreme
            else -> byteArrayOf(0x03, 0x00) // non-athlete
        }
        writeTo(SERV_USER_DATA, CHAR_ATHLETE, athlete)
    }
}
