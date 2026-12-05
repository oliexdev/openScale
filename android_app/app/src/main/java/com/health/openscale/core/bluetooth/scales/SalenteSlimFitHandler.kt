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
 * Broadcast-only handler for the Salente SlimFit smart scale (Senssun OEM, product ID `0317`,
 * advertised as `F7A` via non-connectable `ADV_NONCONN_IND`).
 *
 * Manufacturer Specific Data (AD `0xFF`, company ID `0x0100`, 17-byte payload):
 * - `[0]`      protocol/subtype (`0x02`)
 * - `[1..2]`   product ID (`03 17`)
 * - `[3..8]`   device MAC address (display order)
 * - `[9]`      display division (`0x01` = 0.1 kg)
 * - `[10..11]` weight, uint16 BE in 0.01 kg (`0xFFFF` = overload)
 * - `[12..13]` bioimpedance, uint16 BE in Ω (`0` until BIA completes)
 * - `[14]`     high nibble: stability (`0xA` = stable, `0x0` = live); low nibble: unit (`1` = kg)
 * - `[15]`     rolling sequence counter
 * - `[16]`     additive checksum: `sum(payload[9..15]) & 0xFF`
 *
 * Weight locks (`0xA`) ~2 s before impedance arrives; falls back to weight-only after
 * [IMPEDANCE_TIMEOUT_MS]. Body composition is derived via [StandardImpedanceLib].
 */
class SalenteSlimFitHandler : ScaleDeviceHandler() {

    companion object {
        private const val IMPEDANCE_TIMEOUT_MS = 8000L
    }


    private var hasPublished = false
    private var stableSince: Long? = null


    override fun supportFor(device: ScannedDeviceInfo): DeviceSupport? {
        val name = device.name.uppercase().trim()
        if (name == "F7A") {
            // This handler supports the device. Return a description.
            return DeviceSupport(
                displayName = "Salente SlimFit",
                capabilities = setOf(
                    DeviceCapability.LIVE_WEIGHT_STREAM,
                    DeviceCapability.BODY_COMPOSITION
                ),
                implemented = setOf(
                    DeviceCapability.LIVE_WEIGHT_STREAM,
                    DeviceCapability.BODY_COMPOSITION
                ),
                linkMode = LinkMode.BROADCAST_ONLY
            )
        }

        // This handler does not support the device.
        return null

    }


    override fun onAdvertisement(result: ScanResult, user: ScaleUser): BroadcastAction {
        if (hasPublished) {
            logD("Already published")
            return BroadcastAction.IGNORED
        }
        val manufacturerSpecificData = result.scanRecord?.manufacturerSpecificData
        if (manufacturerSpecificData == null) {
            logD("No manufacturer specific data present")
            return BroadcastAction.IGNORED
        }
        // Scale reports 0x0100 as company ID
        val payload = manufacturerSpecificData.get(0x0100)
        if (payload == null) {
            logD("No payload under company ID 0x0100")
            return BroadcastAction.IGNORED
        }

        // All observable packets have 17 bytes
        if (payload.size != 17) {
            logD("Wrong packet size (expected: 17, got: ${payload.size})")
            return BroadcastAction.IGNORED
        }

        //Product ID
        if (payload[1] != 0x03.toByte() || payload[2] != 0x17.toByte()) {
            logD(
                "Wrong product id (expected: 0x03 0x17, got: 0x%02X 0x%02X)"
                    .format(payload[1].toInt() and 0xFF, payload[2].toInt() and 0xFF)
            )
            return BroadcastAction.IGNORED
        }


        //Checksum & packet validation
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


        //Check if weight is stable
        val stable = (payload[14].toInt() ushr 4) and 0x0F
        if (stable != 0xA) {
            logD("Weight not stable, continuing")
            stableSince = null
            return BroadcastAction.CONSUMED_KEEP_SCANNING
        }
        logD("Weight stable, waiting for impedance")


        //Get stable weight
        val rawWeight = ConverterUtils.fromUnsignedInt16Be(payload, 10)
        val weight = rawWeight / 100.0f

        if (rawWeight == 0xFFFF || weight <= 0f || weight > 300f) {
            logW("Implausible weight ($weight kg); ignoring")
            stableSince = null
            return BroadcastAction.CONSUMED_KEEP_SCANNING
        }

        val measurement = ScaleMeasurement().apply {
            userId = user.id
            dateTime = Date()
            this[MeasurementType.WEIGHT] = Kg(weight)
        }

        //Scale is reporting weight until the impedance is measured (> 0) or timeout (approx 12s)
        val impedance = ConverterUtils.fromUnsignedInt16Be(payload, 12)
        if (impedance <= 0) {
            val now = SystemClock.elapsedRealtime()
            if (stableSince == null)
                stableSince = now
            logD("Impedance 0, first measurement: $stableSince, now: $now")
            if ((now - stableSince!!) > IMPEDANCE_TIMEOUT_MS) {
                logI("Weight only measurement done, publishing")
                publish(measurement)
                hasPublished = true
                return BroadcastAction.CONSUMED_STOP
            }
            return BroadcastAction.CONSUMED_KEEP_SCANNING
        }

        //Calculate body composition if user has body data
        measurement[MeasurementType.IMPEDANCE] = Ohm(impedance.toFloat())
        if (user.age <= 0 || user.bodyHeight <= 0) {
            logW("User body parameters not set, skipping body composition calculation.")
            logI("Measurement done, publishing")
            publish(measurement)
            hasPublished = true
            return BroadcastAction.CONSUMED_STOP
        }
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

        logI("Measurement done, publishing")
        publish(measurement)
        hasPublished = true
        return BroadcastAction.CONSUMED_STOP
    }

    override fun onDisconnected() {
        hasPublished = false
        stableSince = null
    }
}