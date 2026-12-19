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
import com.health.openscale.core.utils.ConverterUtils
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
 * - bytes 6-9: the scale's clock. It stops in the final frame, which the scale repeats unchanged
 *   while it shows the result, so it identifies the weigh-in.
 * - byte 10: flags. 0x01 weight present, 0x04 weight stable, 0x10 impedance measurement
 *   running, 0x20 impedance done, 0x40 heart-rate measurement running, 0x80 heart rate present.
 *   0x10 still set with 0x20 (0x35) means the impedance measurement failed, e.g. with socks on:
 *   the final frame then still carries an impedance value, which must not be used.
 *   0x0D with a zero weight is the idle frame the scale sends when it wakes up and after the user
 *   stepped off.
 * - byte 11: status. 0x80 marks the final frame of a weigh-in; 0x40 in the idle frame.
 * - bytes 12-13: weight, little endian, 0.01 kg
 * - byte 15: heart rate. The first 0xA5 frames can still carry 0; the final frame has the value,
 *   or 0 if the scale could not measure it.
 * - bytes 17-18: impedance, little endian, 0.1 ohm (only in the longer impedance frame)
 *
 * One weigh-in: 0x01 (live) ... 0x05 (stable) ... 0x15 (measuring) ... 0x25 (impedance), then
 * 0x65 ... 0xA5 (heart rate) if heart-rate measurement is switched on in the scale's settings.
 * With socks on it ends 0x15 ... 0x35, without impedance or heart rate. Each publish is stored as
 * a measurement of its own, so the weigh-in is collected in [pending] and published once: on the
 * final frame, or else when the scale goes idle or the scan ends (the final frame was not
 * received).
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
        private const val FLAG_MEASURING = 0x10
        private const val FLAG_IMPEDANCE = 0x20
        private const val FLAG_HEART_RATE = 0x80
        private const val STATUS_FINAL = 0x80
    }

    override val models = listOf(SUPPORT)

    private val MANUFACTURER_ID = 48228

    // The running weigh-in: the stable weight, then impedance and body composition.
    private var pending: ScaleMeasurement? = null

    // The clock of the last final frame published: a new scan started while the scale still shows
    // that result sees the same final frame again.
    private var lastFinalClock: Long? = null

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
            val status = payload[11].toInt() and 0xFF
            val rawWeight = ConverterUtils.fromUnsignedInt16Le(payload, 12)
            val weightKg = rawWeight / 100.0f

            if ((flags and FLAG_WEIGHT) == 0 || rawWeight == 0) {
                // Idle frame: the user stepped off.
                return if (pending != null) publishPending("scale idle") else BroadcastAction.IGNORED
            }

            val final = (status and STATUS_FINAL) != 0
            val clock = ConverterUtils.fromUnsignedInt32Le(payload, 6)
            if (final && clock == lastFinalClock) {
                logD("Eufy C20 final frame of a weigh-in already published, skipped")
                return BroadcastAction.IGNORED
            }

            val impedanceDone = (flags and FLAG_IMPEDANCE) != 0 && (flags and FLAG_MEASURING) == 0
            val impedance = if (impedanceDone && payload.size >= 19) {
                ConverterUtils.fromUnsignedInt16Le(payload, 17) / 10.0f
            } else 0.0f

            if (impedance > 0.0f) {
                val heartRate = pending?.get(MeasurementType.HEART_RATE)
                pending = weightOnly(user, weightKg).apply {
                    heartRate?.let { this[MeasurementType.HEART_RATE] = it }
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
                logD("Eufy C20 impedance $impedance ohm at $weightKg kg, waiting for the final frame")
            } else if ((flags and FLAG_STABLE) != 0 && pending?.get(MeasurementType.IMPEDANCE) == null) {
                pending = weightOnly(user, weightKg)
                logD("Eufy C20 stable weight $weightKg kg, waiting for impedance")
            } else {
                logD("Eufy C20 live weight $weightKg kg")
            }

            // The first 0xA5 frames can still carry 0: keep the heart rate once it is set and wait
            // for the final frame.
            val hr = if ((flags and FLAG_HEART_RATE) != 0 && payload.size >= 16) payload[15].toInt() and 0xFF else 0
            if (hr != 0) {
                pending = (pending ?: weightOnly(user, weightKg)).apply { this[MeasurementType.HEART_RATE] = Bpm(hr) }
            }
            if (final && pending != null) {
                lastFinalClock = clock
                return publishPending("final frame")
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
