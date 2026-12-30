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

import android.bluetooth.le.ScanRecord
import android.bluetooth.le.ScanResult
import android.util.SparseArray
import android.os.Looper
import org.robolectric.Shadows.shadowOf
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import com.google.common.collect.Range
import com.google.common.truth.Correspondence
import com.google.common.truth.Truth.assertThat
import com.health.openscale.core.bluetooth.data.ScaleMeasurement
import com.health.openscale.core.bluetooth.data.ScaleUser
import com.health.openscale.core.data.ActivityLevel
import com.health.openscale.core.data.GenderType
import com.health.openscale.core.data.Kg
import com.health.openscale.core.data.MeasurementType
import com.health.openscale.core.service.ScannedDeviceInfo
import kotlinx.coroutines.CoroutineScope
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowBluetoothDevice
import java.util.Date
import java.util.TimeZone
import java.util.UUID
import kotlin.coroutines.EmptyCoroutineContext
import com.health.openscale.core.bluetooth.ScaleCatalog.hex
import com.health.openscale.core.bluetooth.ScaleCatalog.uuid16

/**
 * QN protocol regressions using anonymized GE "Fit Plus" and RENPHO ES-CS20M frames.
 * VA/0xFF devices must finish BIA before publishing, receive the 0x1F completion ACK, and
 * enable BIA in the 0x13 configuration. Renpho VA resistance is whole ohms after decoding
 * the optional bit permutation advertised in manufacturer payload byte 15, bit 2.
 * Fit Plus retains the captured deci-ohm conversion, without assuming an encryption flag.
 * Classic QN configuration, frame selection and resistance calibration
 * retain their previous behavior. Missing resistance must never generate composition.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class QNHandlerProtocolTest {


    private val SVC_T2 = uuid16(0xFFF0)
    private val CHR_T2_NOTIFY = uuid16(0xFFF1)
    private val CHR_T2_WRITE = uuid16(0xFFF2)

    private fun checksum(buf: ByteArray, from: Int, toInclusive: Int): Byte {
        var s = 0
        for (i in from..toInclusive) s = (s + (buf[i].toInt() and 0xFF)) and 0xFF
        return s.toByte()
    }

    /** MM birthday chosen so `age` comes out to a known, mid-range value. */
    private fun testUser(): ScaleUser = ScaleUser(
        id = 1,
        birthday = Date(0), // 1970-01-01: comfortably inside the vendor's [6,80] clamp range
        bodyHeight = 181f,
        gender = GenderType.MALE,
    )

    private fun newHandler(
        user: ScaleUser,
        available: Set<Pair<UUID, UUID>> = setOf(SVC_T2 to CHR_T2_NOTIFY, SVC_T2 to CHR_T2_WRITE),
        device: ScannedDeviceInfo? = null,
        settings: InMemorySettings = InMemorySettings(),
    ): Triple<QNHandler, CapturingTransport, CapturingCallbacks> {
        val transport = CapturingTransport(available)
        val callbacks = CapturingCallbacks()
        val handler = QNHandler()
        val model = if (device != null) handler.supportFor(device) else handler.models.first()
        assertThat(model).isNotNull()
        handler.select(model!!)
        handler.target(device?.address ?: "00:11:22:33:44:55")
        device?.manufacturerData?.let { handler.advertised(scanResult(device.address, it.keyAt(0), it.valueAt(0))) }
        handler.attach(
            transport = transport,
            callbacks = callbacks,
            settings = settings,
            data = FixedDataProvider(user),
            scope = CoroutineScope(EmptyCoroutineContext),
        )
        handler.handleConnected(user)
        return Triple(handler, transport, callbacks)
    }

    /** Classic (short) 0x12 scale-info frame: [op, len, protocolType, ..., byte10=weightScaleFlag]. */
    private fun classicScaleInfoFrame(protocolType: Byte, weightScaleFlag: Byte): ByteArray {
        val f = ByteArray(15)
        f[0] = 0x12
        f[1] = 15
        f[2] = protocolType
        f[10] = weightScaleFlag
        return f
    }

    private fun advertisement(payload: ByteArray?, name: String = "Renpho-Scale"): ScannedDeviceInfo =
        ScannedDeviceInfo(
            name = name,
            address = "00:11:22:33:44:55",
            rssi = -50,
            serviceUuids = listOf(SVC_T2),
            manufacturerData = payload?.let { SparseArray<ByteArray>().apply { put(0xFFFF, it) } },
        )

    /** Wraps [payload] as the connect scan's ScanResult, parsed with Android's hidden parser. */
    @Suppress("DEPRECATION")
    private fun scanResult(address: String, companyId: Int, payload: ByteArray): ScanResult {
        val block = byteArrayOf(companyId.toByte(), (companyId shr 8).toByte()) + payload
        val bytes = byteArrayOf((block.size + 1).toByte(), 0xFF.toByte()) + block
        val parse = ScanRecord::class.java.getDeclaredMethod("parseFromBytes", ByteArray::class.java)
        parse.isAccessible = true
        val record = parse.invoke(null, bytes) as ScanRecord
        return ScanResult(ShadowBluetoothDevice.newInstance(address), record, -50, 0L)
    }

    private fun completedVaFrame(r1High: Byte, r1Low: Byte, protocolType: Byte = 0xFF.toByte()): ByteArray {
        // ES-CS20M layout with synthetic 70 kg weight and resistance, no personal data.
        val frame = byteArrayOf(0x10, 0x0E, protocolType, 0x01, 0x02, 0x1B, 0x58,
            r1High, r1Low, r1High, r1Low, 0x00, 0x00, 0x00)
        frame[frame.lastIndex] = checksum(frame, 0, frame.lastIndex - 1)
        return frame
    }

    private fun renphoHandler(user: ScaleUser = testUser()) =
        newHandler(user, device = advertisement(null, "Renpho-Scale"))

    private fun fatFrame(resistance: Int = 500, fatTenths: Int = 200): ByteArray =
        completedVaFrame((resistance shr 8).toByte(), resistance.toByte()).also {
            it[11] = (fatTenths shr 8).toByte()
            it[12] = fatTenths.toByte()
            it[it.lastIndex] = checksum(it, 0, it.lastIndex - 1)
        }

    @Test
    fun `Renpho VA profile uses real user data in guest mode without deleting a user`() {
        val user = testUser().copy(bodyHeight = 183.9f, gender = GenderType.FEMALE)
        val (handler, transport, _) = renphoHandler(user)
        handler.handleNotification(CHR_T2_NOTIFY, classicScaleInfoFrame(0xFF.toByte(), 0))
        handler.handleNotification(CHR_T2_NOTIFY, byteArrayOf(0x21, 0x05, 0xFF.toByte(), 0x00, 0x25))
        val profiles = transport.writes.map { it.payload }.filter { it[0] == 0xA0.toByte() }
        assertThat(profiles).hasSize(1)
        val profile = profiles.single()
        assertThat(profile.take(7)).containsExactlyElementsIn(
            listOf(0xA0, 0x0D, 0x02, 0xFE, 0xFF, 0xEE, 0x01).map { it.toByte() }).inOrder()
        assertThat(profile[7]).isEqualTo(user.age.toByte())
        assertThat(profile[8]).isEqualTo(0x07.toByte()) // 1830 mm, big-endian
        assertThat(profile[9]).isEqualTo(0x26.toByte())
        assertThat(profile[10]).isEqualTo(0x04.toByte())
        assertThat(profile.last()).isEqualTo(checksum(profile, 0, profile.lastIndex - 1))
    }

    @Test
    fun `Renpho extreme activity requests the firmware athlete algorithm`() {
        val (handler, transport, _) = renphoHandler(testUser().copy(activityLevel = ActivityLevel.EXTREME))
        handler.handleNotification(CHR_T2_NOTIFY, classicScaleInfoFrame(0xFF.toByte(), 0))
        handler.handleNotification(CHR_T2_NOTIFY, byteArrayOf(0x21, 0x05, 0xFF.toByte(), 0x00, 0x25))
        assertThat(transport.writes.single { it.payload[0] == 0xA0.toByte() }.payload[10]).isEqualTo(0x0E.toByte())
    }

    @Test
    fun `Renpho VA keeps firmware fat and derives the Renpho composition panel`() {
        val (handler, _, callbacks) = renphoHandler()
        handler.handleNotification(CHR_T2_NOTIFY, classicScaleInfoFrame(0xFF.toByte(), 0))
        handler.handleNotification(CHR_T2_NOTIFY, fatFrame())
        val m = callbacks.published.single()
        assertThat(m[MeasurementType.WEIGHT]?.value).isEqualTo(70f)
        assertThat(m[MeasurementType.IMPEDANCE]?.value).isEqualTo(500f)
        assertThat(m[MeasurementType.BODY_FAT]?.value).isEqualTo(20f)
        assertThat(m[MeasurementType.WATER]?.value).isWithin(0.01f).of(57.7574f)
        assertThat(m[MeasurementType.MUSCLE]?.value).isWithin(0.01f).of(51.6114f)
        assertThat(m[MeasurementType.BONE]?.value).isWithin(0.01f).of(2.8013f)
        assertThat(m[MeasurementType.BMR]?.value).isEqualTo(1580f)
        assertThat(m[MeasurementType.LBM]?.value).isEqualTo(56f)
        assertThat(m[MeasurementType.PROTEIN]?.value).isWithin(0.01f).of(18.24f)
        assertThat(m[QNHandler.TOTAL_MUSCLE]?.value).isWithin(0.01f).of(75.9982f)
    }

    @Test
    fun `Renpho missing or invalid firmware fat is not silently replaced with Trisa`() {
        for (fat in listOf(0, 1001, 65535)) {
            val (handler, _, callbacks) = renphoHandler()
            handler.handleNotification(CHR_T2_NOTIFY, classicScaleInfoFrame(0xFF.toByte(), 0))
            handler.handleNotification(CHR_T2_NOTIFY, fatFrame(fatTenths = fat))
            val m = callbacks.published.single()
            assertThat(m[MeasurementType.IMPEDANCE]?.value).isEqualTo(500f)
            assertThat(m[MeasurementType.BODY_FAT]).isNull()
            assertThat(m[MeasurementType.WATER]).isNull()
        }
    }

    @Test
    fun `Renpho short packet cannot treat a checksum byte as firmware fat`() {
        val (handler, _, callbacks) = renphoHandler()
        handler.handleNotification(CHR_T2_NOTIFY, classicScaleInfoFrame(0xFF.toByte(), 0))
        val short = fatFrame().copyOf(13)
        short[12] = checksum(short, 0, 11)
        handler.handleNotification(CHR_T2_NOTIFY, short)
        assertThat(callbacks.published.single()[MeasurementType.IMPEDANCE]?.value).isEqualTo(500f)
        assertThat(callbacks.published.single()[MeasurementType.BODY_FAT]).isNull()
    }

    @Test
    fun `Renpho zero resistance still produces weight only even if a fat field is present`() {
        val (handler, _, callbacks) = renphoHandler()
        handler.handleNotification(CHR_T2_NOTIFY, classicScaleInfoFrame(0xFF.toByte(), 0))
        handler.handleNotification(CHR_T2_NOTIFY, fatFrame(resistance = 0))
        assertThat(callbacks.published.single()[MeasurementType.BODY_FAT]).isNull()
        assertThat(callbacks.published.single()[MeasurementType.IMPEDANCE]).isNull()
    }

    @Test
    fun `firmware composition change is restricted to the Renpho name and VA protocol`() {
        for ((name, proto) in listOf("Fit Plus" to 0xFF.toByte(), "Renpho-Scale" to 0x07.toByte())) {
            val user = testUser()
            val (handler, _, callbacks) = newHandler(user, device = advertisement(null, name))
            handler.handleNotification(CHR_T2_NOTIFY, classicScaleInfoFrame(proto, 0))
            handler.handleNotification(CHR_T2_NOTIFY, fatFrame().also {
                it[2] = proto; it[it.lastIndex] = checksum(it, 0, it.lastIndex - 1)
            })
            assertThat(callbacks.published.single()[MeasurementType.BODY_FAT]?.value).isNotEqualTo(20f)
            assertThat(callbacks.published.single()[QNHandler.TOTAL_MUSCLE]).isNull()
        }
    }

    @Test
    fun `Renpho extended stored record uses big endian resistance and firmware fat`() {
        val (handler, _, callbacks) = renphoHandler()
        handler.handleNotification(CHR_T2_NOTIFY, classicScaleInfoFrame(0xFF.toByte(), 0))
        val frame = byteArrayOf(0x23, 0x13, 0xFF.toByte(), 1, 1, 0xFE.toByte(),
            0, 0, 0, 0, 0x1B, 0x58, 0x01, 0xF4.toByte(), 0x01, 0xF2.toByte(), 0, 0xC8.toByte(), 0)
        val timestamp = System.currentTimeMillis() / 1000L - 946_702_800L
        for (i in 0..3) frame[6 + i] = (timestamp shr (8 * i)).toByte()
        frame[frame.lastIndex] = checksum(frame, 0, frame.lastIndex - 1)
        handler.handleNotification(CHR_T2_NOTIFY, frame)
        val m = callbacks.published.single()
        assertThat(m[MeasurementType.WEIGHT]?.value).isEqualTo(70f)
        assertThat(m[MeasurementType.IMPEDANCE]?.value).isEqualTo(500f)
        assertThat(m[MeasurementType.BODY_FAT]?.value).isEqualTo(20f)
    }

    @Test
    fun `Renpho VA resistance is whole ohms with absent short or unencrypted advertisement metadata`() {
        for (payload in listOf(null, ByteArray(15), ByteArray(16))) {
            val (handler, _, callbacks) = newHandler(testUser(), device = advertisement(payload))
            handler.handleNotification(CHR_T2_NOTIFY, classicScaleInfoFrame(0xFF.toByte(), 0))
            handler.handleNotification(CHR_T2_NOTIFY, completedVaFrame(0x01, 0xF4.toByte()))
            assertThat(callbacks.published.single()[MeasurementType.IMPEDANCE]?.value).isEqualTo(500f)
        }
    }

    @Test
    fun `Renpho VA advertised resistance encryption swaps bits in each byte instead of dividing by ten`() {
        val (handler, _, callbacks) = newHandler(testUser(),
            device = advertisement(ByteArray(16).also { it[15] = 0x04 }))
        handler.handleNotification(CHR_T2_NOTIFY, classicScaleInfoFrame(0xFF.toByte(), 0))
        // 0x10FE on the wire decodes to 0x01EF = 495 ohms, rather than 435 ohms.
        handler.handleNotification(CHR_T2_NOTIFY, completedVaFrame(0x10, 0xFE.toByte()))
        assertThat(callbacks.published.single()[MeasurementType.IMPEDANCE]?.value).isEqualTo(495f)
    }

    @Test
    fun `Renpho VA reuses the cached encryption flag when the connect scan lacks manufacturer data`() {
        val settings = InMemorySettings()
        newHandler(testUser(), device = advertisement(ByteArray(16).also { it[15] = 0x04 }), settings = settings)
        val (handler, _, callbacks) = newHandler(testUser(), device = advertisement(null), settings = settings)
        handler.handleNotification(CHR_T2_NOTIFY, classicScaleInfoFrame(0xFF.toByte(), 0))
        handler.handleNotification(CHR_T2_NOTIFY, completedVaFrame(0x10, 0xFE.toByte()))
        assertThat(callbacks.published.single()[MeasurementType.IMPEDANCE]?.value).isEqualTo(495f)
    }

    @Test
    fun `Fit Plus resistance keeps its original conversion even with the Renpho encryption flag`() {
        for (payload in listOf(null, ByteArray(16).also { it[15] = 0x04 })) {
            val (handler, _, callbacks) = newHandler(testUser(), device = advertisement(payload, "Fit Plus"))
            handler.handleNotification(CHR_T2_NOTIFY, classicScaleInfoFrame(0xFF.toByte(), 0))
            handler.handleNotification(CHR_T2_NOTIFY, completedVaFrame(0x10, 0xFE.toByte()))
            assertThat(callbacks.published.single()[MeasurementType.IMPEDANCE]?.value).isEqualTo(435f)
        }
    }

    @Test
    fun `Renpho empty and incomplete stored slots keep querying until a valid record arrives`() {
        for ((size, status) in listOf(17 to 1, 18 to 1, 19 to 0)) {
            val (handler, transport, callbacks) = renphoHandler()
            handler.handleNotification(CHR_T2_NOTIFY, classicScaleInfoFrame(0xFF.toByte(), 0))
            handler.handleNotification(CHR_T2_NOTIFY, byteArrayOf(0x21, 0x03, 0xFF.toByte()))
            fun queries() = transport.writes.count { it.payload[0] == 0x22.toByte() }
            assertThat(queries()).isEqualTo(1)
            val empty = ByteArray(size).also {
                it[0] = 0x23
                it[1] = size.toByte()
                it[2] = 0xFF.toByte()
                it[3] = status.toByte()
            }
            handler.handleNotification(CHR_T2_NOTIFY, empty)
            assertThat(callbacks.published).isEmpty()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(5))
            assertThat(queries()).isEqualTo(2)

            // An empty response must not mark the session complete or block a later result.
            handler.handleNotification(CHR_T2_NOTIFY, fatFrame())
            assertThat(callbacks.published.single()[MeasurementType.BODY_FAT]?.value).isEqualTo(20f)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(5))
            assertThat(queries()).isEqualTo(2)
            handler.handleDisconnected()
        }
    }

    @Test
    fun `VA encryption flag does not change classic QN resistance`() {
        val (handler, _, callbacks) = newHandler(testUser(),
            device = advertisement(ByteArray(16).also { it[15] = 0x04 }))
        handler.handleNotification(CHR_T2_NOTIFY, classicScaleInfoFrame(0x07, 0))
        handler.handleNotification(CHR_T2_NOTIFY, completedVaFrame(0x01, 0xF4.toByte(), 0x07))
        assertThat(callbacks.published.single()[MeasurementType.IMPEDANCE]?.value).isEqualTo(500f)
    }

    @Test
    fun `VA 0x13 configuration must not encode the user profile as measurement switches`() {
        // In the ES-CS20M VA protocol, byte 5 is a flags field: bit 0 disables BIA and bit 1 persists
        // that setting. Byte 6 bit 0 selects baby weighing. These are NOT height/age.
        val user = testUser() // Odd height: copying it into byte 5 disables BIA.
        val (handler, transport, _) = newHandler(user)

        handler.handleNotification(CHR_T2_NOTIFY, classicScaleInfoFrame(protocolType = 0xFF.toByte(), weightScaleFlag = 1))

        val cfg = transport.writes.map { it.payload }.firstOrNull { it.size == 9 && it[0] == 0x13.toByte() }
        assertThat(cfg).isNotNull()
        cfg!!

        val expectedChecksum = checksum(cfg, 0, cfg.lastIndex - 1)
        assertThat(cfg[8]).isEqualTo(expectedChecksum)
        assertThat(cfg[2]).isEqualTo(0xFF.toByte()) // echoed protocol type
        assertThat(cfg[4]).isEqualTo(0x10.toByte()) // lightInterval default
        assertThat(cfg[5]).isEqualTo(0x00.toByte()) // BIA enabled; no persistent mode change
        assertThat(cfg[6]).isEqualTo(0x00.toByte()) // normal adult weighing
        assertThat(cfg[7]).isEqualTo(0x00.toByte()) // reserved
    }

    @Test
    fun `weight-only ES-CS20M result does not fabricate composition from zero resistance`() {
        val user = testUser()
        val (handler, transport, callbacks) = newHandler(user)
        // Captured weight-only ES-CS20M packet; weight and checksum anonymized (70 kg).
        val frame = byteArrayOf(
            0x10, 0x0E, 0xFF.toByte(), 0x01, 0x02, 0x1B, 0x58,
            0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x93.toByte(),
        )
        handler.handleNotification(CHR_T2_NOTIFY, classicScaleInfoFrame(0xFF.toByte(), 0))
        handler.handleNotification(CHR_T2_NOTIFY, frame)

        assertThat(callbacks.published).hasSize(1)
        val measurement = callbacks.published.single()
        assertThat(measurement[MeasurementType.WEIGHT]?.value).isWithin(0.001f).of(70f)
        assertThat(measurement[MeasurementType.IMPEDANCE]).isNull()
        assertThat(measurement[MeasurementType.BODY_FAT]).isNull()
        assertThat(measurement[MeasurementType.WATER]).isNull()
        assertThat(measurement[MeasurementType.MUSCLE]).isNull()
        assertThat(measurement[MeasurementType.BONE]).isNull()
        assertThat(transport.writes.map { it.payload.toList() })
            .contains(listOf(0x1F, 0x05, 0xFF, 0x10, 0x33).map { it.toByte() })
    }

    @Test
    fun `classic 0x13 configuration keeps its zeroed extension bytes`() {
        // Regression guard: classic devices keep their pre-existing configuration.
        val user = testUser()
        val (handler, transport, _) = newHandler(user)

        handler.handleNotification(CHR_T2_NOTIFY, classicScaleInfoFrame(protocolType = 0x07, weightScaleFlag = 1))

        val cfg = transport.writes.map { it.payload }.firstOrNull { it.size == 9 && it[0] == 0x13.toByte() }
        assertThat(cfg).isNotNull()
        cfg!!
        assertThat(cfg[5]).isEqualTo(0x00.toByte())
        assertThat(cfg[6]).isEqualTo(0x00.toByte())
        assertThat(cfg[7]).isEqualTo(0x00.toByte())
    }

    @Test
    fun `stable weight frame is acknowledged with 0x1F for the captured protocolType 0xFF family`() {
        val user = testUser()
        val (handler, transport, callbacks) = newHandler(user)

        // Original 0x10 format: [op, len, protoType, weightHi, weightLo, stable, r1Hi, r1Lo, r2Hi, r2Lo]
        // weightScaleFactor defaults to 100 -> raw 7000 == 70.00kg.
        val weightFrame = byteArrayOf(
            0x10, 0x0A, 0xFF.toByte(),
            ((7000 shr 8) and 0xFF).toByte(), (7000 and 0xFF).toByte(),
            0x01, // stable
            0x01, 0xF4.toByte(), // r1 = 500
            0x01, 0xF4.toByte(), // r2 = 500
        )
        handler.handleNotification(CHR_T2_NOTIFY, weightFrame)

        val expectedAck = byteArrayOf(0x1F, 0x05, 0xFF.toByte(), 0x10, 0x00)
        expectedAck[4] = checksum(expectedAck, 0, 3)
        // ByteArray has no structural equals, so compare via List<Byte> (or contentEquals)
        // rather than raw contains(), which would only match by reference identity.
        assertThat(transport.writes.map { it.payload.toList() }).contains(expectedAck.toList())

        assertThat(callbacks.published).hasSize(1)
        assertThat(callbacks.published.single()[MeasurementType.WEIGHT]?.value).isWithin(0.01f).of(70.0f)
    }

    @Test
    fun `stable weight frame is NOT acknowledged with 0x1F for a classic protocolType, but still publishes`() {
        // Regression guard: only the captured protocolType 0xFF family is verified to want this
        // ack. Every other QN device keeps the pre-existing (no-ack) behavior and must still
        // publish the weight regardless.
        val user = testUser()
        val (handler, transport, callbacks) = newHandler(user)

        val weightFrame = byteArrayOf(
            0x10, 0x0A, 0x07,
            ((7000 shr 8) and 0xFF).toByte(), (7000 and 0xFF).toByte(),
            0x01, // stable
            0x01, 0xF4.toByte(),
            0x01, 0xF4.toByte(),
        )
        handler.handleNotification(CHR_T2_NOTIFY, weightFrame)

        assertThat(transport.writes.map { it.payload[0] }).doesNotContain(0x1F.toByte())
        assertThat(callbacks.published).hasSize(1)
        assertThat(callbacks.published.single()[MeasurementType.WEIGHT]?.value).isWithin(0.01f).of(70.0f)
    }

    @Test
    fun `classic factor-100 frame with weight low byte 0x00 is not misclassified as ES-30M`() {
        // Direct regression test for the bug caught in PR review: a "long frame" heuristic based
        // on byte[1] == frame length is true for every well-formed frame in this protocol (that's
        // just how the length field works), so it can't distinguish anything. Using it as an
        // additional OR-condition alongside weightScaleFactor==10 effectively removed that guard,
        // which would misparse any classic-format weight whose low byte happens to be <= 2 (about
        // 1 in 85 real weigh-ins) as an ES-30M frame instead: e.g. 71.68kg (raw 7168 = 0x1C00) has
        // low byte 0x00, matching the ES-30M "state" field's valid range.
        val user = testUser()
        val (handler, _, callbacks) = newHandler(user)

        // Classic (non-Fit-Plus) device: protocolType 0x07, weightScaleFactor 100 (byte10 == 1).
        handler.handleNotification(CHR_T2_NOTIFY, classicScaleInfoFrame(protocolType = 0x07, weightScaleFlag = 1))

        // Original format frame for 71.68kg: weightHi=0x1C, weightLo=0x00 (the low byte that would
        // wrongly look like an ES-30M "measuring" state if the format detection were broken).
        val weightFrame = byteArrayOf(
            0x10, 0x0A, 0x07,
            0x1C, 0x00, // weight = 7168 raw -> 71.68 kg
            0x01, // stable
            0x01, 0xF4.toByte(), // r1 = 500
            0x01, 0xF4.toByte(), // r2 = 500
        )
        handler.handleNotification(CHR_T2_NOTIFY, weightFrame)

        assertThat(callbacks.published).hasSize(1)
        assertThat(callbacks.published.single()[MeasurementType.WEIGHT]?.value).isWithin(0.01f).of(71.68f)
    }

    @Test
    fun `classic ES-30M device (protocolType other than 0xFF) still treats state 1 as stable`() {
        // The state==2-only tightening is scoped to the captured protocolType 0xFF family;
        // every other ES-30M-layout device keeps the original (state 1 OR 2) behavior.
        val user = testUser()
        val (handler, _, callbacks) = newHandler(user)

        // weightScaleFactor 10 (byte10 != 1) selects the ES-30M layout for a classic protocolType.
        handler.handleNotification(CHR_T2_NOTIFY, classicScaleInfoFrame(protocolType = 0x07, weightScaleFlag = 0))

        val state1Frame = byteArrayOf(
            0x10, 0x0E, 0x07,
            0xFE.toByte(), 0x01, // [3]=filler, [4]=state 1
            0x21, 0x57, // weight
            0x00, 0x00, 0x00, 0x00, // r1 = r2 = 0
            0x00, 0x00, 0x00,
        )
        state1Frame[state1Frame.lastIndex] = checksum(state1Frame, 0, state1Frame.lastIndex - 1)
        handler.handleNotification(CHR_T2_NOTIFY, state1Frame)

        assertThat(callbacks.published).hasSize(1)
    }

    @Test
    fun `Fit Plus frame replay waits for state 2 and preserves captured deci-ohm resistance`() {
        // Byte-for-byte from a BTSnoop capture of the official app driving a real
        // GE CS 10 G "Fit Plus" (protocolType 0xFF, weightScaleFactor 100, long-frame 0x12),
        // except bytes[3..8] (the device's BD_ADDR, embedded in this frame per the vendor
        // protocol) are replaced with a placeholder and the checksum recomputed accordingly.
        val scaleInfoFrame = byteArrayOf(
            0x12, 0x12, 0xFF.toByte(), 0x11, 0x22, 0x33, 0x44, 0x55, 0x66,
            0x13, 0x07, 0x10, 0x00, 0x01, 0x05, 0x9F.toByte(), 0x32, 0x89.toByte(),
        )
        val state0 = byteArrayOf(
            0x10, 0x0F, 0xFF.toByte(), 0xFE.toByte(), 0x00, 0x21, 0x57,
            0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x94.toByte(),
        )
        val state1 = byteArrayOf(
            0x10, 0x0F, 0xFF.toByte(), 0xFE.toByte(), 0x01, 0x21, 0x57,
            0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x95.toByte(),
        )
        val state2 = byteArrayOf(
            0x10, 0x0F, 0xFF.toByte(), 0xFE.toByte(), 0x02, 0x21, 0x57,
            0x10, 0xFE.toByte(), 0x10, 0xFC.toByte(), 0x00, 0xAC.toByte(), 0x00, 0x5C,
        )

        val user = testUser()
        // The original capture has no manufacturer metadata proving an encryption flag.
        val (handler, transport, callbacks) = newHandler(user,
            device = advertisement(null, "Fit Plus"))
        handler.handleNotification(CHR_T2_NOTIFY, scaleInfoFrame)
        handler.handleNotification(CHR_T2_NOTIFY, state0)
        assertThat(callbacks.published).isEmpty()

        handler.handleNotification(CHR_T2_NOTIFY, state1)
        assertThat(callbacks.published).isEmpty() // state 1 has R1=R2=0 -> must not publish yet

        handler.handleNotification(CHR_T2_NOTIFY, state2)
        assertThat(callbacks.published).hasSize(1)
        val published = callbacks.published.single()
        assertThat(published[MeasurementType.WEIGHT]?.value).isWithin(0.01f).of(85.35f)
        // Captured 0x10FE = 4350 deci-ohms, preserving the original Fit Plus behavior.
        assertThat(published[MeasurementType.IMPEDANCE]?.value).isWithin(0.01f).of(435.0f)

        val expectedAck = byteArrayOf(0x1F, 0x05, 0xFF.toByte(), 0x10, 0x00)
        expectedAck[4] = checksum(expectedAck, 0, 3)
        assertThat(transport.writes.map { it.payload.toList() }).contains(expectedAck.toList())
    }

    // --- GE CS 10 G with handlebar (8 electrodes) ---
    // Frame layouts from a BTSnoop capture of the GE app. The person is made up, so weight,
    // resistances, profile and checksums are not the captured ones, nor is the BD_ADDR in bytes[3..8]
    // of the 0x12 frame. Trailing zeros of the 0xB1 frames are padded here.

    private val eightElectrodeInfo = hex("12 14 FF 11 22 33 44 55 66 14 0F 42 00 00 05 03 E0 6F 2B 71")
    private val eightElectrodeResult =
        hex("B1 77 01 01 FE 4C 1D F0 0C 94 0B AD 0C 55 0B D1 09 AC 08 FE 09 C9 08 12 01 EC 00") + ByteArray(90) + hex("01 AB")
    private val eightElectrodeResultWithoutBar =
        hex("B1 77 01 01 FE 4C 1D") + ByteArray(110) + hex("02 93")

    /** Handshake with the made-up person: male, 175 cm, 40 years, 75 kg. */
    private fun eightElectrodeSession(
        settings: InMemorySettings = InMemorySettings(), userId: Int = 1,
    ): Triple<QNHandler, CapturingTransport, CapturingCallbacks> {
        val birthday = LocalDate.now().minusYears(40).minusDays(40).atStartOfDay(ZoneId.systemDefault())
        val user = testUser().copy(id = userId, birthday = Date.from(birthday.toInstant()), bodyHeight = 175f)
        return newHandler(user, device = advertisement(null, "Fit Plus"), settings = settings).also { (handler, _, _) ->
            handler.handleNotification(CHR_T2_NOTIFY, eightElectrodeInfo)
            handler.handleNotification(CHR_T2_NOTIFY, hex("14 0C FF 01 00 01 00 00 07 01 FD 26"))
            handler.handleNotification(CHR_T2_NOTIFY, hex("21 07 FF 01 64 2F BB"))
            handler.handleNotification(CHR_T2_NOTIFY, hex("A1 06 02 FE 01 A8"))
        }
    }

    @Test
    fun `8-electrode replay publishes the composition and segments of the GE app`() {
        val (handler, transport, callbacks) = eightElectrodeSession()
        handler.handleNotification(CHR_T2_NOTIFY,
            hex("10 14 FE 01 11 1D 4C") + ByteArray(12) + hex("9D"))
        assertThat(callbacks.published).isEmpty()
        handler.handleNotification(CHR_T2_NOTIFY, eightElectrodeResult)

        val m = callbacks.published.single()
        // Expected composition: the GE app's calculation for a single weigh-in.
        assertThat(m[MeasurementType.WEIGHT]!!.value).isWithin(0.001f).of(75.00f)
        assertThat(m[MeasurementType.BODY_FAT]!!.value).isWithin(0.1f).of(18.5f)
        assertThat(m[MeasurementType.WATER]!!.value).isWithin(0.1f).of(58.8f)
        assertThat(m[MeasurementType.MUSCLE]!!.value).isWithin(0.1f).of(52.6f)
        assertThat(m[MeasurementType.BONE]!!.value).isWithin(0.05f).of(3.06f)
        assertThat(m[MeasurementType.VISCERAL_FAT]).isEqualTo(7f)
        fun segment(key: MeasurementType.Key<Kg>, geApp: Float) =
            assertThat(m[key]!!.value).isWithin(0.03f).of(geApp)
        segment(QNHandler.MUSCLE_MASS_LEFT_ARM, 3.37f)
        segment(QNHandler.MUSCLE_MASS_RIGHT_ARM, 3.30f)
        segment(QNHandler.MUSCLE_MASS_TORSO, 27.40f)
        segment(QNHandler.MUSCLE_MASS_LEFT_LEG, 10.12f)
        segment(QNHandler.MUSCLE_MASS_RIGHT_LEG, 10.09f)
        segment(QNHandler.FAT_MASS_LEFT_ARM, 0.81f)
        segment(QNHandler.FAT_MASS_RIGHT_ARM, 0.85f)
        segment(QNHandler.FAT_MASS_TORSO, 7.10f)
        segment(QNHandler.FAT_MASS_LEFT_LEG, 2.11f)
        segment(QNHandler.FAT_MASS_RIGHT_LEG, 2.11f)
        // The first arm in the frame is the right one, as in the GE app.
        assertThat(m[QNHandler.MUSCLE_MASS_LEFT_ARM]!!.value)
            .isGreaterThan(m[QNHandler.MUSCLE_MASS_RIGHT_ARM]!!.value)
        assertThat(m[QNHandler.FAT_MASS_LEFT_ARM]!!.value)
            .isLessThan(m[QNHandler.FAT_MASS_RIGHT_ARM]!!.value)
        assertThat(m[MeasurementType.IMPEDANCE_LOW]!!.value).isWithin(0.01f).of(608.8f)
        assertThat(transport.writes.takeLast(2).map { it.payload.toList() }).containsExactly(
            hex("1F 05 FF 10 33").toList(),
            hex("1C 13 FF 10 00 B9 00 F5 02 0E 02 4D 16 B1 01 32 07 28 74").toList()).inOrder()
    }

    @Test
    fun `8-electrode saves every weigh-in of a connection and a repeated result once`() {
        val (handler, transport, callbacks) = eightElectrodeSession()
        transport.writes.clear()
        handler.handleNotification(CHR_T2_NOTIFY, eightElectrodeResult)
        handler.handleNotification(CHR_T2_NOTIFY, eightElectrodeResult)
        handler.handleNotification(CHR_T2_NOTIFY, eightElectrodeResultWithoutBar)
        assertThat(callbacks.published.map { it[MeasurementType.BODY_FAT] != null })
            .containsExactly(true, false).inOrder()
        // Each frame is answered, also the repeated one.
        assertThat(transport.writes.map { it.payload[0].toInt() })
            .containsExactly(0x1F, 0x1C, 0x1F, 0x1C, 0x1F, 0x1C).inOrder()
    }

    @Test
    fun `8-electrode averages the weigh-ins of each user across connections as the GE app does`() {
        val settings = InMemorySettings()
        val secondResult = hex("B1 77 01 01 FE 88 1D 48 0D E0 0B 02 0D 9F 0B 54 0B 00 0A 90 0B 2D 0A 04 01 E0 00") + ByteArray(90) + hex("01 E7")
        fun muscleKg(userId: Int, result: ByteArray): List<Float> {
            val (handler, _, callbacks) = eightElectrodeSession(settings, userId)
            repeat(2) { handler.handleNotification(CHR_T2_NOTIFY, result) } // a repeated result counts once
            val m = callbacks.published.single()
            return listOf(QNHandler.MUSCLE_MASS_LEFT_ARM, QNHandler.MUSCLE_MASS_TORSO, QNHandler.MUSCLE_MASS_LEFT_LEG)
                .map { m[it]!!.value }
        }
        fun assertClose(actual: List<Float>, vararg geApp: Float) = assertThat(actual)
            .comparingElementsUsing(Correspondence.tolerance(0.03)).containsExactlyElementsIn(geApp.toList()).inOrder()
        assertClose(muscleKg(1, eightElectrodeResult), 3.37f, 27.40f, 10.12f)
        assertClose(muscleKg(1, secondResult), 3.47f, 28.09f, 9.93f)
        assertClose(muscleKg(2, secondResult), 3.52f, 28.48f, 9.68f)
    }

    @Test
    fun `8-electrode handshake matches the GE app and never deletes scale users`() {
        val defaultZone = TimeZone.getDefault()
        try {
            for ((zone, zoneByte) in listOf("GMT+01:00" to 0x04, "GMT-03:30" to 0x8E)) {
                TimeZone.setDefault(TimeZone.getTimeZone(zone))
                val writes = eightElectrodeSession().second.writes.map { it.payload }
                assertThat(writes).hasSize(4)
                assertThat(writes[0]).isEqualTo(hex("13 0A FF 01 10 00 00 00 FA 27"))
                assertThat(writes[2]).isEqualTo(hex("A0 0D 02 FE FF EE 00 28 06 D6 04 02 A4"))
                assertThat(writes[3]).isEqualTo(hex("22 06 FF 00 01 28"))

                val time = writes[1]
                assertThat(time.copyOf(3)).isEqualTo(hex("20 09 FF"))
                val seconds = (3..6).sumOf { (time[it].toLong() and 0xFF) shl (8 * (it - 3)) }
                val expected = System.currentTimeMillis() / 1000 - Instant.parse("2000-01-01T00:00:00Z").epochSecond
                assertThat(expected - seconds).isIn(Range.closed(0L, 5L))
                assertThat(time[7]).isEqualTo(zoneByte.toByte())
                assertThat(time[8]).isEqualTo(checksum(time, 0, 7))
            }
        } finally {
            TimeZone.setDefault(defaultZone)
        }
    }

    @Test
    fun `8-electrode scale ignores 0x23 because its stored layout differs`() {
        val (handler, _, callbacks) = eightElectrodeSession()
        // Synthetic: would pass for a fresh 70 kg record in the 4-electrode layout.
        val record = ByteArray(20).also { it[0] = 0x23; it[10] = 0x1B; it[11] = 0x58; it[9] = 0x7F }
        handler.handleNotification(CHR_T2_NOTIFY, record)
        assertThat(callbacks.published).isEmpty()
        handler.handleNotification(CHR_T2_NOTIFY, eightElectrodeResult)
        assertThat(callbacks.published).hasSize(1)
    }

    @Test
    fun `8-electrode weigh-in without the bar publishes the weight only`() {
        val (handler, transport, callbacks) = eightElectrodeSession()
        handler.handleNotification(CHR_T2_NOTIFY, eightElectrodeResultWithoutBar)
        // Only the BMI, as the GE app does.
        assertThat(transport.writes.last().payload)
            .isEqualTo(hex("1C 13 FF 10 00 00 00 F5 00 00 00 00 00 00 00 00 00 00 33"))
        val m = callbacks.published.single()
        assertThat(m[MeasurementType.WEIGHT]!!.value).isWithin(0.001f).of(75.00f)
        assertThat(m[MeasurementType.IMPEDANCE]).isNull()
        assertThat(m[MeasurementType.BODY_FAT]).isNull()
        assertThat(m[QNHandler.FAT_MASS_TORSO]).isNull()
    }

    @Test
    fun `8-electrode live weight with a high byte of 1 is not taken for a stable reading`() {
        val (handler, _, callbacks) = eightElectrodeSession()
        // Synthetic: 3.00 kg while stepping on.
        handler.handleNotification(CHR_T2_NOTIFY,
            hex("10 14 FE 00 11 01 2C") + ByteArray(12) + hex("60"))
        assertThat(callbacks.published).isEmpty()
    }

    @Test
    fun `8-electrode result is joined from split packets and rejected when corrupt`() {
        val (handler, _, callbacks) = eightElectrodeSession()
        val corrupt = eightElectrodeResult.copyOf().also { it[7] = 0 }
        handler.handleNotification(CHR_T2_NOTIFY, corrupt)
        assertThat(callbacks.published).isEmpty()

        // The payload above, split as for a small MTU.
        val parts = eightElectrodeResult.copyOfRange(4, 118).toList().chunked(15)
        parts.forEachIndexed { i, part ->
            val packet = byteArrayOf(0xB1.toByte(), (part.size + 5).toByte(), parts.size.toByte(), (i + 1).toByte()) +
                part.toByteArray() + 0
            packet[packet.lastIndex] = checksum(packet, 0, packet.lastIndex - 1)
            assertThat(callbacks.published).isEmpty()
            handler.handleNotification(CHR_T2_NOTIFY, packet)
        }
        assertThat(callbacks.published.single()[QNHandler.MUSCLE_MASS_TORSO]).isNotNull()
    }

    private class CapturingCallbacks : ScaleDeviceHandler.Callbacks {
        val published = mutableListOf<ScaleMeasurement>()
        override fun onPublish(measurement: ScaleMeasurement) {
            published += measurement
        }
        override fun resolveString(resId: Int, vararg args: Any): String = "res:$resId"
    }

    private data class WriteRecord(
        val service: UUID,
        val characteristic: UUID,
        val payload: ByteArray,
        val withResponse: Boolean
    )

    private class CapturingTransport(
        private val available: Set<Pair<UUID, UUID>>
    ) : ScaleDeviceHandler.Transport {
        val writes = mutableListOf<WriteRecord>()

        override fun setNotifyOn(service: UUID, characteristic: UUID) = Unit
        override fun write(service: UUID, characteristic: UUID, payload: ByteArray, withResponse: Boolean) {
            writes += WriteRecord(service, characteristic, payload, withResponse)
        }
        override fun read(service: UUID, characteristic: UUID) = Unit
        override fun disconnect() = Unit
        override fun hasCharacteristic(service: UUID, characteristic: UUID): Boolean =
            available.contains(service to characteristic)
    }

    private class InMemorySettings : ScaleDeviceHandler.DriverSettings {
        private val values = mutableMapOf<String, String>()
        override fun getInt(key: String, default: Int): Int = values[key]?.toIntOrNull() ?: default
        override fun putInt(key: String, value: Int) {
            values[key] = value.toString()
        }
        override fun getString(key: String, default: String?): String? = values[key] ?: default
        override fun putString(key: String, value: String) {
            values[key] = value
        }
        override fun remove(key: String) {
            values.remove(key)
        }
    }

    private class FixedDataProvider(
        private val user: ScaleUser,
        private val users: List<ScaleUser> = listOf(user)
    ) : ScaleDeviceHandler.DataProvider {
        override fun currentUser(): ScaleUser = user
        override fun usersForDevice(): List<ScaleUser> = users
        override fun lastMeasurementFor(userId: Int): ScaleMeasurement? = null
    }
}
