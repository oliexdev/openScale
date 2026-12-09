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
import com.health.openscale.core.bluetooth.data.ScaleMeasurement
import com.health.openscale.core.bluetooth.data.ScaleUser
import com.health.openscale.core.bluetooth.libs.BenboAmD6Lib
import com.health.openscale.core.bluetooth.libs.OkOkV2Lib
import com.health.openscale.core.data.Kcal
import com.health.openscale.core.data.Kg
import com.health.openscale.core.data.MeasurementType
import com.health.openscale.core.data.Ohm
import com.health.openscale.core.data.Percent
import com.health.openscale.core.service.ScannedDeviceInfo

/**
 * Broadcast-only driver for the BENBO AM-D6 (`Bb-AM-D6-4`).
 *
 * The scale stays quiet until somebody steps on it, then emits 0xFF10 manufacturer
 * frames containing weight, an impedance field and a stable bit. No GATT link is
 * needed. Body composition is derived with the same vendor model openScale already
 * uses for other broadcast scales; the impedance field may be calibrated by the
 * scale rather than being a raw BIA resistance, so hardware validation is needed.
 */
class BenboAmD6Handler : ScaleDeviceHandler() {

    companion object {
        private val SUPPORT = DeviceSupport(
            id = "benbo.am-d6",
            displayName = "BENBO AM-D6",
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
    }

    override val models = listOf(SUPPORT)

    override fun supportFor(device: ScannedDeviceInfo): DeviceSupport? {
        if (!device.name.trim().startsWith("Bb-AM-D6", ignoreCase = true)) return null
        val payload = device.manufacturerData?.get(BenboAmD6Lib.MANUFACTURER_ID) ?: return null
        return if (BenboAmD6Lib.parse(payload) != null) SUPPORT else null
    }

    override fun onAdvertisement(result: ScanResult, user: ScaleUser): BroadcastAction {
        val payload = result.scanRecord?.manufacturerSpecificData
            ?.get(BenboAmD6Lib.MANUFACTURER_ID) ?: return BroadcastAction.IGNORED
        val frame = BenboAmD6Lib.parse(payload) ?: return BroadcastAction.IGNORED
        if (!frame.stable) return BroadcastAction.IGNORED

        publish(ScaleMeasurement().apply {
            userId = user.id
            this[MeasurementType.WEIGHT] = Kg(frame.weightKg)
            this[MeasurementType.IMPEDANCE] = Ohm(frame.impedanceOhm)
            if (user.age > 5 && frame.impedanceOhm > 0f) {
                val lib = OkOkV2Lib(
                    user.age,
                    if (user.gender.isMale()) 1 else 0,
                    user.bodyHeight,
                )
                this[MeasurementType.WATER] = Percent(lib.getWater(frame.weightKg, frame.impedanceOhm))
                this[MeasurementType.VISCERAL_FAT] = lib.getVisceralFat(frame.weightKg, frame.impedanceOhm)
                this[MeasurementType.BODY_FAT] = Percent(lib.getBodyFat(frame.weightKg, frame.impedanceOhm))
                this[MeasurementType.MUSCLE] = Percent(lib.getMuscle(frame.weightKg, frame.impedanceOhm))
                this[MeasurementType.LBM] = Kg(lib.getLBM(frame.weightKg, frame.impedanceOhm))
                this[MeasurementType.BONE] = Kg(lib.getBoneMass(frame.weightKg, frame.impedanceOhm))
                this[MeasurementType.BMR] = Kcal(lib.getBMR(frame.weightKg))
                this[MeasurementType.PROTEIN] = Percent(lib.getProtein(frame.weightKg, frame.impedanceOhm))
            }
        })
        return BroadcastAction.CONSUMED_STOP
    }
}
