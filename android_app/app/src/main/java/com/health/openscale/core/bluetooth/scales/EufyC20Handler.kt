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

import android.bluetooth.le.ScanResult
import android.util.SparseArray
import androidx.core.util.isEmpty
import androidx.core.util.size
import com.health.openscale.core.data.MeasurementType
import com.health.openscale.core.bluetooth.data.ScaleMeasurement
import com.health.openscale.core.bluetooth.data.ScaleUser
import com.health.openscale.core.bluetooth.libs.MiScaleLib
import com.health.openscale.core.data.GenderType
import com.health.openscale.core.service.ScannedDeviceInfo
import java.util.Date
import java.util.Locale
import com.health.openscale.core.data.Bpm
import com.health.openscale.core.data.Kg
import com.health.openscale.core.data.Ohm
import com.health.openscale.core.data.Percent

/**
 * Eufy Smart Scale C20 (T9130), broadcast only.
 *
 * Payload (manufacturer data after the 2-byte company id), as captured from real C20s:
 * - byte 10: flags. 0x01 weight present, 0x04 weight stable, 0x10 impedance measurement
 *   running, 0x20 impedance done (0x60 with heart-rate measurement on), 0x80 heart rate present.
 *   0x0D with a zero weight is the idle frame the scale sends when it wakes up and after the user
 *   stepped off.
 * - bytes 12-13: weight, little endian, 0.01 kg
 * - byte 15: heart rate
 * - bytes 17-18: impedance, little endian, 0.1 ohm (only in the longer impedance frame)
 *
 * One weigh-in: 0x01 (live) ... 0x05 (stable) ... 0x15 (measuring) ... 0x25 or 0x65 (impedance),
 * then 0xA5 (heart rate) if heart-rate measurement is switched on in the scale's settings. Each
 * publish is stored as a measurement of its own, so the weigh-in is collected in [pending] and
 * published once: on the heart-rate frame, or when the scale goes idle or the scan ends (no heart
 * rate, or no impedance, e.g. with socks on).
 */
class EufyC20Handler : ScaleDeviceHandler() {
    companion object {
        private val SUPPORT = DeviceSupport(
            id = "eufy.c20_t9130",
            displayName = "Eufy C20 (T9130)",
            capabilities = setOf(
                DeviceCapability.LIVE_WEIGHT_STREAM,
                DeviceCapability.BODY_COMPOSITION,
                DeviceCapability.HISTORY_READ
            ),
            implemented = setOf(
                DeviceCapability.LIVE_WEIGHT_STREAM,
                DeviceCapability.BODY_COMPOSITION
            ),
            tuningProfile = TuningProfile.Conservative,
            linkMode = LinkMode.BROADCAST_ONLY
        )

        private const val FLAG_WEIGHT = 0x01
        private const val FLAG_STABLE = 0x04
        private const val FLAG_IMPEDANCE = 0x20 or 0x40
        private const val FLAG_HEART_RATE = 0x80
    }

    override val models = listOf(SUPPORT)

    private val MANUFACTURER_ID = 48228

    // The running weigh-in: the stable weight, then impedance and body composition.
    private var pending: ScaleMeasurement? = null

    private fun extractManufacturerIds(m: Any?): Iterable<Int> = when (m) {
        is Map<*, *> -> m.keys.filterIsInstance<Int>()
        is SparseArray<*> -> (0 until m.size).map { m.keyAt(it) }
        is List<*> -> m.mapNotNull {
            if (it is Pair<*, *>) (it.first as? Int) else null
        }
        else -> emptyList()
    }


    override fun supportFor(device: ScannedDeviceInfo): DeviceSupport? {
        val m = device.manufacturerData
        if (m != null && extractManufacturerIds(m).any { it == MANUFACTURER_ID }) return SUPPORT
        val un = device.name.uppercase(Locale.US)
        if (un.startsWith("EUFY") && (un.contains("C20") || un.contains("T9130"))) {
            return SUPPORT
        }
        return null
    }


    override fun onAdvertisement(result: ScanResult, user: ScaleUser): BroadcastAction {
        val msdRaw = result.scanRecord?.manufacturerSpecificData ?: return BroadcastAction.IGNORED
        val msd = msdRaw as? SparseArray<*> ?: return BroadcastAction.IGNORED
        if (msd.isEmpty()) return BroadcastAction.IGNORED
        val values = (0 until msd.size).mapNotNull { msd.valueAt(it) as? ByteArray }

        val payload = values.firstOrNull { it.size >= 14 } ?: return BroadcastAction.IGNORED

        try {
            val flags = payload[10].toInt() and 0xFF
            val rawWeight = ((payload[13].toInt() and 0xFF) shl 8) or (payload[12].toInt() and 0xFF)
            val weightKg = rawWeight / 100.0f

            if ((flags and FLAG_WEIGHT) == 0 || rawWeight == 0) {
                // Idle frame: the user stepped off.
                return if (pending != null) publishPending("scale idle") else BroadcastAction.IGNORED
            }

            if ((flags and FLAG_HEART_RATE) != 0) {
                val m = pending ?: weightOnly(user, weightKg)
                val hr = if (payload.size >= 16) payload[15].toInt() and 0xFF else 0
                if (hr != 0) m[MeasurementType.HEART_RATE] = Bpm(hr)
                pending = m
                return publishPending("heart rate")
            }

            val impedance = if ((flags and FLAG_IMPEDANCE) != 0 && payload.size >= 19) {
                (((payload[18].toInt() and 0xFF) shl 8) or (payload[17].toInt() and 0xFF)) / 10.0f
            } else 0.0f

            if (impedance > 0.0f) {
                pending = weightOnly(user, weightKg).apply {
                    this[MeasurementType.IMPEDANCE] = Ohm(impedance)
                    val sex = if (user.gender == GenderType.MALE) 1 else 0
                    val lib = MiScaleLib(sex, user.age, user.bodyHeight)
                    this[MeasurementType.BODY_FAT] = Percent(lib.getBodyFat(weightKg, impedance))
                    this[MeasurementType.WATER] = Percent(lib.getWater(weightKg, impedance))
                    this[MeasurementType.MUSCLE] = Percent(lib.getMuscle(weightKg, impedance))
                    this[MeasurementType.BONE] = Kg(lib.getBoneMass(weightKg, impedance))
                    this[MeasurementType.LBM] = Kg(lib.getLBM(weightKg, impedance))
                    this[MeasurementType.VISCERAL_FAT] = lib.getVisceralFat(weightKg)
                }
                logD("Eufy C20 impedance $impedance ohm at $weightKg kg, waiting for heart rate or idle")
            } else if ((flags and FLAG_STABLE) != 0 && pending?.get(MeasurementType.IMPEDANCE) == null) {
                pending = weightOnly(user, weightKg)
                logD("Eufy C20 stable weight $weightKg kg, waiting for impedance")
            } else {
                logD("Eufy C20 live weight $weightKg kg")
            }
            return BroadcastAction.CONSUMED_KEEP_SCANNING
        } catch (t: Throwable) {
            logE("Eufy C20 advertisement parse error: ${t.message}", t)
            return BroadcastAction.IGNORED
        }
    }

    override fun onConnected(user: ScaleUser) {
        logI("Eufy C20 handler - onConnected (broadcast-only handler)")
    }

    /** The scan ended (timeout or stop) before the weigh-in was published: keep what was measured. */
    override fun onDisconnected() {
        if (pending != null) publishPending("scan ended")
    }

    private fun weightOnly(user: ScaleUser, weightKg: Float) = ScaleMeasurement().apply {
        userId = user.id
        this[MeasurementType.WEIGHT] = Kg(weightKg)
    }

    private fun publishPending(reason: String): BroadcastAction {
        val m = pending ?: return BroadcastAction.IGNORED
        pending = null
        m.dateTime = Date()
        logI(
            "Eufy C20 final ($reason): weight=${m[MeasurementType.WEIGHT]?.value} kg " +
                "impedance=${m[MeasurementType.IMPEDANCE]?.value} hr=${m[MeasurementType.HEART_RATE]?.value}"
        )
        publish(m)
        return BroadcastAction.CONSUMED_STOP
    }
}
