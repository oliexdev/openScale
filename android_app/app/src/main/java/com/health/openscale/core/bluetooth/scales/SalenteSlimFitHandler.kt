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

import android.bluetooth.le.ScanResult
import android.os.SystemClock
import com.health.openscale.core.bluetooth.data.ScaleMeasurement
import com.health.openscale.core.bluetooth.data.ScaleUser
import com.health.openscale.core.bluetooth.libs.StandardImpedanceLib
import com.health.openscale.core.data.MeasurementType
import com.health.openscale.core.data.Ohm
import com.health.openscale.core.data.Kg
import com.health.openscale.core.data.Percent
import com.health.openscale.core.service.ScannedDeviceInfo
import com.health.openscale.core.utils.ConverterUtils
import java.util.Date

/**
 * Broadcast-only handler for Senssun OEM scales that advertise via non-connectable
 * `ADV_NONCONN_IND`:
 * - Salente SlimFit: product ID `0317`, advertised as `F7A`
 * - Grifema GA2001 / Kmart Anko: product ID `0311`, advertised as `IF_B7`
 *
 * Manufacturer Specific Data (AD `0xFF`, company ID `0x0100`, 17-byte payload):
 * - `[0]`      protocol/subtype (`0x02`)
 * - `[1..2]`   product ID (`03 17` or `03 11`)
 * - `[3..8]`   device MAC address (display order)
 * - `[9]`      display division (`0x01` = 0.1 kg; the Kmart Anko sends `0x02`)
 * - `[10..11]` weight, uint16 BE in 0.01 kg (`0xFFFF` = overload)
 * - `[12..13]` bioimpedance, uint16 BE (`0` until BIA completes); in Ω for `0317`, unit unknown for
 *   `0311`
 * - `[14]`     high nibble: stability (`0xA` = stable, `0x0` = live); low nibble: unit (`1` = kg)
 * - `[15]`     rolling sequence counter
 * - `[16]`     additive checksum: `sum(payload[9..15]) & 0xFF`
 *
 * Weight locks (`0xA`) ~2 s before impedance arrives. Without electrode contact the locked weight
 * is published on its own after [IMPEDANCE_TIMEOUT_MS], or as soon as the user steps off.
 * Body composition is derived via [StandardImpedanceLib]; for `0311` only the weight is published.
 */
class SalenteSlimFitHandler : ScaleDeviceHandler() {

    companion object {
        private const val COMPANY_ID = 0x0100
        private const val PAYLOAD_SIZE = 17
        private const val PRODUCT_SLIMFIT = 0x0317
        private const val PRODUCT_GA2001 = 0x0311
        private const val UNIT_KG = 0x1
        private const val IMPEDANCE_TIMEOUT_MS = 8000L
        private val SLIMFIT = DeviceSupport(
            id = "salente.slimfit",
            displayName = "Salente SlimFit",
            capabilities = setOf(
                DeviceCapability.LIVE_WEIGHT_STREAM,
                DeviceCapability.BODY_COMPOSITION,
            ),
            implemented = setOf(
                DeviceCapability.LIVE_WEIGHT_STREAM,
                DeviceCapability.BODY_COMPOSITION,
            ),
            linkMode = LinkMode.BROADCAST_ONLY,
        )

        private val GA2001 = DeviceSupport(
            id = "grifema.ga2001",
            displayName = "Grifema GA2001 / Senssun IF_B7",
            capabilities = setOf(
                DeviceCapability.LIVE_WEIGHT_STREAM,
                DeviceCapability.BODY_COMPOSITION,
            ),
            implemented = setOf(DeviceCapability.LIVE_WEIGHT_STREAM),
            linkMode = LinkMode.BROADCAST_ONLY,
            // The weight locks only ~15 s after stepping on.
            tuningProfile = TuningProfile.Conservative,
        )

        private fun isPayload(payload: ByteArray?, product: Int): Boolean =
            payload != null && payload.size == PAYLOAD_SIZE &&
                ConverterUtils.fromUnsignedInt16Be(payload, 1) == product
    }

    private var hasPublished = false
    private var stableSince: Long? = null
    private var lockedWeight: Float? = null

    override val models = listOf(SLIMFIT, GA2001)

    private val product: Int
        get() = if (model == GA2001) PRODUCT_GA2001 else PRODUCT_SLIMFIT

    override fun supportFor(device: ScannedDeviceInfo): DeviceSupport? {
        val payload = device.manufacturerData?.get(COMPANY_ID)
        val name = device.name.trim()
        return when {
            name.equals("F7A", ignoreCase = true) && isPayload(payload, PRODUCT_SLIMFIT) -> SLIMFIT
            name.equals("IF_B7", ignoreCase = true) && isPayload(payload, PRODUCT_GA2001) -> GA2001
            else -> null
        }
    }

    override fun onAdvertisement(result: ScanResult, user: ScaleUser): BroadcastAction {
        if (hasPublished) {
            logD("Already published")
            return BroadcastAction.IGNORED
        }
        val payload = result.scanRecord?.manufacturerSpecificData?.get(COMPANY_ID)
            ?.takeIf { isPayload(it, product) }
        if (payload == null) {
            logD("No matching payload under company ID 0x0100")
            return BroadcastAction.IGNORED
        }

        var sum = 0
        for (i in 9..15) {
            sum = (sum + (payload[i].toInt() and 0xFF)) and 0xFF
        }
        if (sum != (payload[16].toInt() and 0xFF)) {
            logW(
                "Checksum does not match (expected: 0x%02X, got: 0x%02X)"
                    .format(sum, payload[16].toInt() and 0xFF)
            )
            return BroadcastAction.IGNORED
        }
        val packetAddress = (3..8).joinToString(":") { "%02X".format(payload[it].toInt() and 0xFF) }
        if (!result.device.address.equals(packetAddress, ignoreCase = true)) {
            logW("Device address does not match packets (Device address: ${result.device.address}, packet device address: $packetAddress)")
            return BroadcastAction.IGNORED
        }

        // Only kg frames are verified; other units could be misread as kg.
        val unit = payload[14].toInt() and 0x0F
        if (unit != UNIT_KG) {
            logW("Unsupported unit $unit; ignoring")
            return BroadcastAction.IGNORED
        }

        val rawWeight = ConverterUtils.fromUnsignedInt16Be(payload, 10)
        val weight = rawWeight / 100.0f

        val stable = (payload[14].toInt() ushr 4) and 0x0F
        if (stable != 0xA) {
            val locked = lockedWeight
            if (locked != null && rawWeight == 0) {
                logI("Stepped off before impedance, publishing weight only")
                return publishWeightOnly(locked, user)
            }
            logD("Weight not stable, continuing")
            stableSince = null
            return BroadcastAction.CONSUMED_KEEP_SCANNING
        }

        if (rawWeight == 0xFFFF || weight <= 0f || weight > 300f) {
            logW("Implausible weight ($weight kg); ignoring")
            stableSince = null
            lockedWeight = null
            return BroadcastAction.CONSUMED_KEEP_SCANNING
        }
        lockedWeight = weight

        // The scale repeats the locked weight with impedance 0 until BIA completes (~2 s) or gives up.
        val impedance = ConverterUtils.fromUnsignedInt16Be(payload, 12)
        if (impedance <= 0) {
            val now = SystemClock.elapsedRealtime()
            val since = stableSince ?: now.also { stableSince = it }
            logD("Impedance 0, first stable frame: $since, now: $now")
            if (now - since > IMPEDANCE_TIMEOUT_MS) {
                logI("No impedance after timeout, publishing weight only")
                return publishWeightOnly(weight, user)
            }
            return BroadcastAction.CONSUMED_KEEP_SCANNING
        }

        // The unit of this field is unknown for product 0311, so it must not be stored as ohms.
        if (model == GA2001) {
            logI("Raw impedance code $impedance, publishing weight only")
            return publishWeightOnly(weight, user)
        }

        val measurement = weightMeasurement(weight, user)
        measurement[MeasurementType.IMPEDANCE] = Ohm(impedance.toFloat())
        if (user.age > 0 && user.bodyHeight > 0) {
            val lib = StandardImpedanceLib(
                gender = user.gender,
                age = user.age,
                weightKg = weight.toDouble(),
                heightM = user.bodyHeight / 100.0,
                impedance = impedance.toDouble(),
            )
            measurement[MeasurementType.BODY_FAT] = Percent(lib.totalFatPercentage.toFloat())
            measurement[MeasurementType.WATER] = Percent(lib.totalBodyWaterPercentage.toFloat())
            measurement[MeasurementType.MUSCLE] = Percent(lib.skeletalMusclePercentage.toFloat())
            measurement[MeasurementType.BONE] = Kg(lib.boneMassKg.toFloat())
            measurement[MeasurementType.LBM] = Kg(lib.fatFreeMassKg.toFloat())
        } else {
            logW("User body parameters not set, skipping body composition calculation.")
        }

        logI("Measurement done, publishing")
        return publishOnce(measurement)
    }

    private fun publishWeightOnly(weight: Float, user: ScaleUser): BroadcastAction =
        publishOnce(weightMeasurement(weight, user))

    private fun weightMeasurement(weight: Float, user: ScaleUser) = ScaleMeasurement().apply {
        userId = user.id
        dateTime = Date()
        this[MeasurementType.WEIGHT] = Kg(weight)
    }

    private fun publishOnce(measurement: ScaleMeasurement): BroadcastAction {
        publish(measurement)
        hasPublished = true
        return BroadcastAction.CONSUMED_STOP
    }

    override fun onDisconnected() {
        hasPublished = false
        stableSince = null
        lockedWeight = null
    }
}
