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
import com.health.openscale.core.bluetooth.libs.StandardImpedanceLib
import com.health.openscale.core.service.ScannedDeviceInfo
import com.health.openscale.core.utils.LogManager
import java.util.Date
import java.util.Locale
import java.util.UUID
import com.health.openscale.core.data.Kcal
import com.health.openscale.core.data.Kg
import com.health.openscale.core.data.Ohm
import com.health.openscale.core.data.Percent

/**
 * SWAN / Icomon / YG (aka "MGB") handler.
 *
 * Protocol summary:
 * - Service 0xFFB0
 *   - Char 0xFFB1: config (Write)
 *   - Char 0xFFB2: control/data (Notify)
 *
 * Session flow (observed):
 * 1) Enable NOTIFY on 0xFFB2.
 * 2) Send a few "config" writes on 0xFFB1:
 *    - 0xF7 00 00 00  (init)
 *    - 0xFA 00 00 00  (init)
 *    - 0xFB <sex> <age> <height_cm>
 *    - 0xFD <yy> <mm> <dd>
 *    - 0xFC <HH> <MM> <SS>
 *    - 0xFE 06 <unit> 00
 * 3) Ask user to step on the scale.
 *
 * Two wire variants share this service/characteristic pair, distinguished by frame size:
 *
 * Composite frames (NOTIFY on 0xFFB2, 20 bytes):
 *  - First part:  header AC 02|03 FF … → contains weight, fat (and other fields we ignore)
 *  - Second part: header 01 00 …       → contains muscle, bone, water (+ misc)
 * We collect both parts to publish one complete ScaleMeasurement.
 *
 * Streaming frames (NOTIFY on 0xFFB2, 8 bytes, e.g. Dr Trust Smart 505):
 *  `AC 02 [b2] [b3] [b4] [b5] [b6] [chk]`, checksum = (b2+b3+b4+b5+b6) & 0xFF. Byte 6 is a
 *  type/state flag: 0xCE = live weight (settling, ignored), 0xCA = final weight (same payload as
 *  the preceding 0xCE, flag flipped), 0xCB = impedance, 0xCC = config echo/status (ignored).
 *  Weight is a big-endian u16 in b2:b3 (0.01 kg) with b4==0 && b5==0. Impedance is a big-endian
 *  u16 in b4:b5, only valid when b2==0xFD && b3==0x01 (0xFD 0x00 opens the block, 0xFD 0xFF marks
 *  impedance-unavailable; both are ignored). We latch weight and impedance as they stream in and
 *  publish once both are present.
 *
 * Some "SWAN" scales stream this same framing with the weight field in **0.1 kg** units: they can
 * be told apart by the advertised manufacturer company id 0x02AC. [supportFor] recognizes the
 * combination and returns the separate model [SWAN_DECI_KG].
 */
class MGBHandler : ScaleDeviceHandler() {

    // -- UUIDs --
    private val SERVICE: UUID = uuid16(0xFFB0)
    private val CHAR_CFG: UUID = uuid16(0xFFB1)   // write
    private val CHAR_CTRL: UUID = uuid16(0xFFB2)  // notify

    // Pending measurement until 2nd composite frame arrives
    private var pending: ScaleMeasurement? = null

    // Streaming-variant session state, latched until both are present
    private var streamingWeightRaw: Int? = null
    private var streamingImpedanceOhm: Int? = null
    private var streamingPublished = false

    override val models = listOf(MGB, SWAN_DECI_KG)

    // Most scales send weights in 0.01 kg units, "SWAN" units advertising company id 0x02AC in 0.1 kg.
    private val weightDivisor: Float
        get() = if (model == SWAN_DECI_KG) 10f else 100f

    override fun supportFor(device: ScannedDeviceInfo): DeviceSupport? {
        val name = device.name.lowercase(Locale.ROOT)

        // Checked first: this name+company-id combination identifies the deci-kg streaming
        // variant, which must be scaled differently than every other member of the family.
        val mgbDeciKg = name.startsWith("swan") &&
                (device.manufacturerData?.indexOfKey(SWAN_DECI_KG_COMPANY_ID) ?: -1) >= 0

        val nameMatch = name.startsWith("swan") || (name == "icomon") || (name == "yg")

        val serviceMatch = device.serviceUuids.any { it == SERVICE }

        if (!nameMatch && !serviceMatch) return null

        return if (mgbDeciKg) SWAN_DECI_KG else MGB
    }

    // -- Session bootstrap --
    override fun onConnected(user: ScaleUser) {
        // 1) Notifications on data characteristic
        setNotifyOn(SERVICE, CHAR_CTRL)

        // 2) Write initialization/config sequence
        //    The adapter paces I/O for us; just queue in order.

        // Magic inits
        writeCfg(0xF7, 0, 0, 0)
        writeCfg(0xFA, 0, 0, 0)

        // User: sex (1=male, 2=female), age, height(cm)
        val sexByte = if (user.gender.isMale()) 1 else 2
        val age = user.age
        val heightCm = user.bodyHeight.toInt().coerceAtLeast(0)
        writeCfg(0xFB, sexByte, age, heightCm)

        // Date (yy since 2000, mm, dd)
        val now = java.util.Calendar.getInstance()
        val yy = (now.get(java.util.Calendar.YEAR) - 2000).coerceIn(0, 99)
        val mm = now.get(java.util.Calendar.MONTH) + 1 // 1..12
        val dd = now.get(java.util.Calendar.DAY_OF_MONTH)
        writeCfg(0xFD, yy, mm, dd)

        // Time (HH, MM, SS)
        val HH = now.get(java.util.Calendar.HOUR_OF_DAY)
        val MM = now.get(java.util.Calendar.MINUTE)
        val SS = now.get(java.util.Calendar.SECOND)
        writeCfg(0xFC, HH, MM, SS)

        // Units: 0xFE, 6, unit, 0
        // Note: ScaleUser.scaleUnit.toInt() matches legacy mapping (KG=1, LB=2, ST=3)
        writeCfg(0xFE, 6, user.scaleUnit.toInt(), 0)

        // 3) Inform user
        userInfo(R.string.bt_info_step_on_scale)
    }

    // -- Notifications --
    override fun onNotification(characteristic: UUID, data: ByteArray, user: ScaleUser) {
        if (characteristic != CHAR_CTRL) return
        when (data.size) {
            20 -> onCompositeFrame(data)
            8 -> {
                if (streamingPublished) return

                parseFinalWeightRaw(data)?.let { raw ->
                    streamingWeightRaw = raw
                    logD("streaming final weight raw=$raw")
                    tryPublishStreaming(user)
                    return
                }

                parseImpedanceOhm(data)?.let { ohm ->
                    streamingImpedanceOhm = ohm
                    logD("streaming impedance=$ohm Ω")
                    tryPublishStreaming(user)
                }
            }
            else -> return
        }
    }

    override fun onDisconnected() {
        streamingWeightRaw = null
        streamingImpedanceOhm = null
        streamingPublished = false
    }

    // -- Composite (20-byte) variant --

    private fun onCompositeFrame(data: ByteArray) {
        val b0 = data[0].toUByte().toInt()
        val b1 = data[1].toUByte().toInt()
        val b2 = data[2].toUByte().toInt()

        // First frame: AC 02|03 FF …
        if (b0 == 0xAC && (b1 == 0x02 || b1 == 0x03) && b2 == 0xFF) {
            parseFirstFrame(data)
            return
        }

        // Second frame: 01 00 …
        if (b0 == 0x01 && b1 == 0x00) {
            parseSecondFrameAndPublish(data)
        }
    }

    // -- Streaming (8-byte) variant, e.g. Dr Trust Smart 505 --

    private fun tryPublishStreaming(user: ScaleUser) {
        if (streamingPublished) return
        val weightRaw = streamingWeightRaw ?: return
        val impedanceOhm = streamingImpedanceOhm ?: return
        streamingPublished = true

        val weightKg = weightRaw / weightDivisor
        val m = ScaleMeasurement().apply {
            userId = user.id
            dateTime = Date()
            this[MeasurementType.WEIGHT] = Kg(weightKg)
        }

        // The scale reports only weight + raw impedance; derive body composition the same way
        // VitafitVT701Handler does for its weight+impedance scales.
        if (impedanceOhm in 1 until 1500) {
            m[MeasurementType.IMPEDANCE] = Ohm(impedanceOhm.toFloat())
            val lib = StandardImpedanceLib(
                gender = user.gender,
                age = user.age,
                weightKg = weightKg.toDouble(),
                heightM = user.bodyHeight / 100.0,
                impedance = impedanceOhm.toDouble(),
            )
            m[MeasurementType.BODY_FAT] = Percent(lib.totalFatPercentage.toFloat())
            m[MeasurementType.WATER] = Percent(lib.totalBodyWaterPercentage.toFloat())
            m[MeasurementType.MUSCLE] = Percent(lib.skeletalMusclePercentage.toFloat())
            m[MeasurementType.BONE] = Kg(lib.boneMassKg.toFloat())
            m[MeasurementType.BMR] = Kcal(lib.basalMetabolicRate.toFloat())
        }

        publish(m)
        logI("streaming publish weight=$weightKg kg impedance=$impedanceOhm Ω")
    }

    // -- Helpers: config writer, parsers, LE readers --

    /**
     * Writes an 8-byte config packet to 0xFFB1:
     * [AC, 02, b2, b3, b4, b5, CC, checksum]
     * checksum = (b2 + b3 + b4 + b5 + 0xCC) & 0xFF
     */
    private fun writeCfg(b2: Int, b3: Int, b4: Int, b5: Int) {
        val buf = ByteArray(8)
        buf[0] = 0xAC.toByte()
        buf[1] = 0x02.toByte()
        buf[2] = (b2 and 0xFF).toByte()
        buf[3] = (b3 and 0xFF).toByte()
        buf[4] = (b4 and 0xFF).toByte()
        buf[5] = (b5 and 0xFF).toByte()
        buf[6] = 0xCC.toByte()
        val sum = (buf[2].toUByte().toInt() +
                buf[3].toUByte().toInt() +
                buf[4].toUByte().toInt() +
                buf[5].toUByte().toInt() +
                buf[6].toUByte().toInt()) and 0xFF
        buf[7] = sum.toByte()
        writeTo(SERVICE, CHAR_CFG, buf, withResponse = true)
    }

    /**
     * First 20-byte frame:
     * AC 02|03 FF  00 02 21  YY MM DD HH mm ss  (we ignore these timestamps)
     *  .. then:
     *  weight(LE, *0.1), BMI(LE, *0.1), fat(LE, *0.1), 00, 00
     */
    private fun parseFirstFrame(d: ByteArray) {
        // Create fresh measurement; legacy code stores "now" as timestamp
        val m = ScaleMeasurement().apply { dateTime = Date() }

        // Byte index pointer after 3-byte header:
        var p = 3

        // Skip 3 unknown bytes: 00, 02, 21
        p += 3

        // Skip 6 bytes (YY MM DD HH mm ss) – scale timestamp, legacy ignored
        p += 6

        // weight (uint16 LE * 0.1)
        m[MeasurementType.WEIGHT] = Kg(readDeciBE(d, p)); p += 2

        // BMI (ignored)
        /* val bmi = readDeciLE(d, p); */ p += 2

        // fat %
        m[MeasurementType.BODY_FAT] = Percent(readDeciBE(d, p)); p += 2

        // two unknown bytes
        p += 2

        pending = m
        LogManager.d("MgbHandler", "first frame -> weight=${m[MeasurementType.WEIGHT]}, fat=${m[MeasurementType.BODY_FAT]}")
    }

    /**
     * Second 20-byte frame:
     * 01 00 … then: muscle(LE,*0.1), BMR(LE,*0.1, ignored),
     * bone(LE,*0.1), water(LE,*0.1), age(u8), protein(LE,*0.1, ignored), … padding
     */
    private fun parseSecondFrameAndPublish(d: ByteArray) {
        val m = pending ?: return

        var p = 2 // after 01 00 header

        m[MeasurementType.MUSCLE] = Percent(readDeciLE(d, p)); p += 2
        /* val bmr = readDeciLE(d, p); */ p += 2
        m[MeasurementType.BONE] = Kg(readDeciLE(d, p)); p += 2
        m[MeasurementType.WATER] = Percent(readDeciLE(d, p)); p += 2
        /* val age = d[p].toUByte().toInt(); */ p += 1
        /* val protein = readDeciLE(d, p); */ p += 2
        // Skip remaining bytes (unknown/padding)
        // p now ~ 11; frame is 20 bytes, the rest is vendor noise

        publish(m)
        pending = null
        LogManager.d("MgbHandler", "second frame -> muscle=${m[MeasurementType.MUSCLE]}, bone=${m[MeasurementType.BONE]}, water=${m[MeasurementType.WATER]} → published")
    }

    /** Read uint16 little-endian and scale by 0.1f. */
    private fun readDeciLE(d: ByteArray, off: Int): Float {
        val lo = d[off].toUByte().toInt()
        val hi = d[off + 1].toUByte().toInt()
        val v = (hi shl 8) or lo
        return v / 10.0f
    }

    private fun readDeciBE(d: ByteArray, off: Int): Float {
        val hi = d[off].toUByte().toInt()
        val lo = d[off + 1].toUByte().toInt()
        val v = (hi shl 8) or lo
        return v / 10.0f
    }

    companion object {
        private val MGB_CAPS = setOf(
            DeviceCapability.LIVE_WEIGHT_STREAM, // we get final (and sometimes intermediate) frames
            DeviceCapability.BODY_COMPOSITION,   // fat, water, muscle, bone
            DeviceCapability.TIME_SYNC,          // we set clock
            DeviceCapability.USER_SYNC,          // sex/age/height
            DeviceCapability.UNIT_CONFIG         // kg/lb/st
        )
        private val MGB = DeviceSupport(
            id = "swan.mgb",
            displayName = "SWAN / Icomon (MGB)",
            capabilities = MGB_CAPS,
            implemented = MGB_CAPS,
            linkMode = LinkMode.CONNECT_GATT
        )

        private val SWAN_DECI_KG = DeviceSupport(
            id = "swan.deci_kg",
            displayName = "SWAN",
            capabilities = MGB_CAPS,
            implemented = MGB_CAPS,
            linkMode = LinkMode.CONNECT_GATT
        )

        private const val FLAG_LIVE_WEIGHT = 0xCE
        private const val FLAG_FINAL_WEIGHT = 0xCA
        private const val FLAG_IMPEDANCE = 0xCB

        /** Manufacturer company id of the "SWAN" scales whose streaming weights are in 0.1 kg steps. */
        internal const val SWAN_DECI_KG_COMPANY_ID = 0x02AC

        /**
         * True if [frame] is a well-formed 8-byte streaming frame with a matching checksum.
         *
         * Layout: `AC 02 [b2] [b3] [b4] [b5] [b6] [chk]`, checksum = (b2+b3+b4+b5+b6) & 0xFF.
         */
        fun isValidStreamingFrame(frame: ByteArray): Boolean {
            if (frame.size != 8) return false
            if ((frame[0].toInt() and 0xFF) != 0xAC) return false
            if ((frame[1].toInt() and 0xFF) != 0x02) return false
            val sum = (2..6).sumOf { frame[it].toInt() and 0xFF } and 0xFF
            return sum == (frame[7].toInt() and 0xFF)
        }

        private fun weightRaw(frame: ByteArray, flag: Int): Int? {
            if (!isValidStreamingFrame(frame)) return null
            if ((frame[6].toInt() and 0xFF) != flag) return null
            if ((frame[4].toInt() and 0xFF) != 0 || (frame[5].toInt() and 0xFF) != 0) return null
            return ((frame[2].toInt() and 0xFF) shl 8) or (frame[3].toInt() and 0xFF)
        }

        /** Raw weight in 0.01 kg units from a *final* (0xCA) streaming frame, or `null`. */
        fun parseFinalWeightRaw(frame: ByteArray): Int? = weightRaw(frame, FLAG_FINAL_WEIGHT)

        /** Raw weight in 0.01 kg units from a *live/settling* (0xCE) streaming frame, or `null`. */
        fun parseLiveWeightRaw(frame: ByteArray): Int? = weightRaw(frame, FLAG_LIVE_WEIGHT)

        /**
         * Whole-body impedance in ohms from a `FD 01 [hi] [lo] CB [chk]` streaming frame, or
         * `null`. `FD 00 …` (block open) and `FD FF …` (impedance-unavailable) are not values;
         * config writes also use 0xFD in b2 (e.g. the date write), so the flag byte (0xCB, not
         * 0xCC) is what distinguishes an impedance frame from a config echo.
         */
        fun parseImpedanceOhm(frame: ByteArray): Int? {
            if (!isValidStreamingFrame(frame)) return null
            if ((frame[6].toInt() and 0xFF) != FLAG_IMPEDANCE) return null
            if ((frame[2].toInt() and 0xFF) != 0xFD) return null
            if ((frame[3].toInt() and 0xFF) != 0x01) return null
            return ((frame[4].toInt() and 0xFF) shl 8) or (frame[5].toInt() and 0xFF)
        }
    }
}
