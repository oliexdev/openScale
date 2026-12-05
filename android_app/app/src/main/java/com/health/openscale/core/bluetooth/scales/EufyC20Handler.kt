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
 * Payload (manufacturer data after the 2-byte company id), as captured from a real C20:
 * - byte 10: flags. 0x01 weight present, 0x04 weight stable, 0x10 impedance measurement
 *   running, 0x20 impedance result present. 0x0D with a zero weight is the idle frame the
 *   scale sends when it wakes up and again after the user stepped off.
 * - bytes 12-13: weight, little endian, 0.01 kg
 * - byte 15: heart rate (not on the C20, kept for firmware that sends it with flag 0x80)
 * - bytes 17-18: impedance, little endian, 0.1 ohm (only in the longer 0x20 frame)
 *
 * One weigh-in: 0x01 (live weight) ... 0x05 (stable) ... 0x15 (measuring) ... 0x25 (impedance).
 * Each publish is stored as a measurement of its own, so this handler publishes once per
 * weigh-in: with impedance when the 0x25 frame arrives, or with the stable weight alone when
 * the scale goes idle (or the scan ends) without one, e.g. when weighed with socks on.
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
        private const val FLAG_IMPEDANCE = 0x20
        // Not seen from a C20; the handler checked this bit before, so it is still accepted.
        private const val FLAG_IMPEDANCE_LEGACY = 0x40
        private const val FLAG_HEART_RATE = 0x80
    }

    override val models = listOf(SUPPORT)

    private val MANUFACTURER_ID = 48228

    // Stable weight of the running weigh-in, waiting for the impedance frame.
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
                // Idle frame: the user stepped off. Keep a stable weight that never got its
                // impedance (socks, wet feet) instead of dropping it.
                return if (pending != null) publishPending("scale idle") else BroadcastAction.IGNORED
            }

            val hasImpedance = (flags and (FLAG_IMPEDANCE or FLAG_IMPEDANCE_LEGACY)) != 0
            if (!hasImpedance) {
                if ((flags and FLAG_STABLE) != 0) {
                    pending = ScaleMeasurement().apply {
                        userId = user.id
                        this[MeasurementType.WEIGHT] = Kg(weightKg)
                    }
                    logD("Eufy C20 stable weight $weightKg kg, waiting for impedance")
                } else {
                    logD("Eufy C20 live weight $weightKg kg")
                }
                return BroadcastAction.CONSUMED_KEEP_SCANNING
            }

            val m = ScaleMeasurement().apply {
                userId = user.id
                dateTime = Date()
                this[MeasurementType.WEIGHT] = Kg(weightKg)
            }
            if ((flags and FLAG_HEART_RATE) != 0 && payload.size >= 16) {
                val hr = payload[15].toInt() and 0xFF
                if (hr != 0) m[MeasurementType.HEART_RATE] = Bpm(hr)
            }
            val impedance = if (payload.size >= 19) {
                (((payload[18].toInt() and 0xFF) shl 8) or (payload[17].toInt() and 0xFF)) / 10.0f
            } else 0.0f

            if (impedance > 0.0f) {
                m[MeasurementType.IMPEDANCE] = Ohm(impedance)
                val sex = if (user.gender == GenderType.MALE) 1 else 0
                val lib = MiScaleLib(sex, user.age, user.bodyHeight)
                m[MeasurementType.BODY_FAT] = Percent(lib.getBodyFat(weightKg, impedance))
                m[MeasurementType.WATER] = Percent(lib.getWater(weightKg, impedance))
                m[MeasurementType.MUSCLE] = Percent(lib.getMuscle(weightKg, impedance))
                m[MeasurementType.BONE] = Kg(lib.getBoneMass(weightKg, impedance))
                m[MeasurementType.LBM] = Kg(lib.getLBM(weightKg, impedance))
                m[MeasurementType.VISCERAL_FAT] = lib.getVisceralFat(weightKg)
                logI("Eufy C20 final: weight=$weightKg kg impedance=$impedance ohm")
            } else {
                logI("Eufy C20 final without impedance: weight=$weightKg kg")
            }

            pending = null
            publish(m)
            return BroadcastAction.CONSUMED_STOP
        } catch (t: Throwable) {
            logE("Eufy C20 advertisement parse error: ${t.message}", t)
            return BroadcastAction.IGNORED
        }
    }

    override fun onConnected(user: ScaleUser) {
        logI("Eufy C20 handler - onConnected (broadcast-only handler)")
    }

    /** The scan ended (timeout or stop) before the impedance frame: keep the stable weight. */
    override fun onDisconnected() {
        if (pending != null) publishPending("scan ended")
    }

    private fun publishPending(reason: String): BroadcastAction {
        val m = pending ?: return BroadcastAction.IGNORED
        pending = null
        m.dateTime = Date()
        logI("Eufy C20 final without impedance ($reason): weight=${m[MeasurementType.WEIGHT]?.value} kg")
        publish(m)
        return BroadcastAction.CONSUMED_STOP
    }
}
