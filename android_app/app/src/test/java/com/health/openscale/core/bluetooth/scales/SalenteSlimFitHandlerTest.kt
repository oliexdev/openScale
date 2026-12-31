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
import com.google.common.truth.Truth.assertThat
import com.health.openscale.core.bluetooth.ScaleCatalog.advertisement
import com.health.openscale.core.bluetooth.ScaleCatalog.device
import com.health.openscale.core.bluetooth.ScaleCatalog.hex
import com.health.openscale.core.bluetooth.data.ScaleMeasurement
import com.health.openscale.core.bluetooth.data.ScaleUser
import com.health.openscale.core.data.GenderType
import com.health.openscale.core.data.MeasurementType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowBluetoothDevice
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration
import java.util.Calendar
import java.util.UUID

/**
 * Unit tests for [SalenteSlimFitHandler], driven by frames from the btsnoop capture in PR #1637.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SalenteSlimFitHandlerTest {

    companion object {
        private const val ADDRESS = "64:FB:01:4D:79:36"
        private const val COMPANY_ID = 0x0100

        // 63.60 kg, still settling
        private val LIVE = hex("02 03 17 64 fb 01 4d 79 36 01 18 d8 00 00 01 64 56")
        // 63.60 kg locked, BIA still running
        private val STABLE_NO_Z = hex("02 03 17 64 fb 01 4d 79 36 01 18 d8 00 00 a1 b9 4b")
        // 63.60 kg locked, 455 Ω
        private val STABLE_Z = hex("02 03 17 64 fb 01 4d 79 36 01 18 d8 01 c7 a1 78 d2")
        // Stepping off: 62.10 kg falling, then 0
        private val STEPPING_OFF = hex("02 03 17 64 fb 01 4d 79 36 01 18 42 00 00 01 18 74")
        private val OFF = hex("02 03 17 64 fb 01 4d 79 36 01 00 00 00 00 01 1b 1d")

        private const val SLIMFIT = "salente.slimfit"
        private const val GA2001 = "grifema.ga2001"
    }

    private val testUser = ScaleUser(
        id = 1,
        birthday = Calendar.getInstance().apply { add(Calendar.YEAR, -30) }.time,
        bodyHeight = 175f,
        gender = GenderType.MALE,
    )

    @Test
    fun `supportFor needs the name and the SlimFit manufacturer record`() {
        val handler = SalenteSlimFitHandler()

        val support = handler.supportFor(advertisement(name = "F7A", manufacturerData = listOf(COMPANY_ID to STABLE_Z)))
        assertThat(support?.id).isEqualTo("salente.slimfit")
        assertThat(support?.linkMode).isEqualTo(LinkMode.BROADCAST_ONLY)

        val otherProduct = STABLE_Z.copyOf().also { it[2] = 0x18 }
        assertThat(handler.supportFor(device("F7A"))).isNull()
        assertThat(handler.supportFor(advertisement(name = "F7A", manufacturerData = listOf(COMPANY_ID to otherProduct)))).isNull()
        assertThat(handler.supportFor(advertisement(name = "F7B", manufacturerData = listOf(COMPANY_ID to STABLE_Z)))).isNull()
    }

    @Test
    fun `supportFor tells the IF_B7 from the SlimFit by name and product`() {
        val handler = SalenteSlimFitHandler()
        fun support(name: String, payload: ByteArray) =
            handler.supportFor(advertisement(name = name, manufacturerData = listOf(COMPANY_ID to payload)))?.id

        assertThat(support("IF_B7", ga2001(STABLE_Z))).isEqualTo(GA2001)
        assertThat(support("IF_B7", ga2001(STABLE_Z, division = 0x02))).isEqualTo(GA2001)
        assertThat(support("IF_B7", STABLE_Z)).isNull()
        assertThat(support("F7A", ga2001(STABLE_Z))).isNull()
    }

    @Test
    fun `GA2001 publishes the weight without the impedance`() {
        for (division in listOf(0x01, 0x02)) {
            val (handler, published) = createHandler(modelId = GA2001)

            for (frame in listOf(LIVE, STABLE_NO_Z, STABLE_NO_Z)) {
                assertThat(handler.onAdvertisement(scanResult(ga2001(frame, division)), testUser))
                    .isEqualTo(BroadcastAction.CONSUMED_KEEP_SCANNING)
            }
            assertThat(handler.onAdvertisement(scanResult(ga2001(STABLE_Z, division)), testUser))
                .isEqualTo(BroadcastAction.CONSUMED_STOP)

            val m = published.single()
            assertThat(m[MeasurementType.WEIGHT]?.value).isWithin(0.001f).of(63.6f)
            assertThat(m[MeasurementType.IMPEDANCE]).isNull()
            assertThat(m[MeasurementType.BODY_FAT]).isNull()
            assertThat(m[MeasurementType.WATER]).isNull()
            assertThat(m[MeasurementType.MUSCLE]).isNull()
            assertThat(m[MeasurementType.BONE]).isNull()
            assertThat(m[MeasurementType.LBM]).isNull()
        }
    }

    @Test
    fun `ignores frames of the other model`() {
        val (handler, published) = createHandler(modelId = GA2001)

        assertThat(handler.onAdvertisement(scanResult(STABLE_Z), testUser)).isEqualTo(BroadcastAction.IGNORED)
        assertThat(published).isEmpty()
    }

    @Test
    fun `ignores invalid packets`() {
        val (handler, published) = createHandler()
        val badChecksum = STABLE_Z.copyOf().also { it[16] = (it[16] + 1).toByte() }

        val invalidResults = listOf(
            emptyScanResult(),
            scanResult(STABLE_Z, companyId = 0x0200),
            scanResult(STABLE_Z.copyOf(16)),
            scanResult(badChecksum),
            scanResult(STABLE_Z, addr = "AA:BB:CC:DD:EE:FF"),
        )

        for (result in invalidResults) {
            assertThat(handler.onAdvertisement(result, testUser)).isEqualTo(BroadcastAction.IGNORED)
        }
        assertThat(published).isEmpty()
    }

    @Test
    fun `ignores frames in another unit`() {
        val (handler, published) = createHandler()
        val lb = withChecksum(STABLE_Z.copyOf().also { it[14] = 0xA2.toByte() })

        assertThat(handler.onAdvertisement(scanResult(lb), testUser)).isEqualTo(BroadcastAction.IGNORED)
        assertThat(published).isEmpty()
    }

    @Test
    fun `ignores implausible stable weight`() {
        val (handler, published) = createHandler()
        val overload = withChecksum(STABLE_Z.copyOf().also { it[10] = 0xFF.toByte(); it[11] = 0xFF.toByte() })

        assertThat(handler.onAdvertisement(scanResult(overload), testUser))
            .isEqualTo(BroadcastAction.CONSUMED_KEEP_SCANNING)
        assertThat(published).isEmpty()
    }

    @Test
    fun `publishes full measurement and resets on disconnect`() {
        val (handler, published) = createHandler()

        assertThat(handler.onAdvertisement(scanResult(LIVE), testUser))
            .isEqualTo(BroadcastAction.CONSUMED_KEEP_SCANNING)
        assertThat(handler.onAdvertisement(scanResult(STABLE_NO_Z), testUser))
            .isEqualTo(BroadcastAction.CONSUMED_KEEP_SCANNING)
        assertThat(handler.onAdvertisement(scanResult(STABLE_Z), testUser))
            .isEqualTo(BroadcastAction.CONSUMED_STOP)

        val m = published.single()
        assertThat(m.userId).isEqualTo(testUser.id)
        assertThat(m[MeasurementType.WEIGHT]?.value).isWithin(0.001f).of(63.6f)
        assertThat(m[MeasurementType.IMPEDANCE]?.value).isWithin(0.001f).of(455f)
        assertThat(m[MeasurementType.BODY_FAT]?.value).isGreaterThan(0f)
        assertThat(m[MeasurementType.WATER]?.value).isGreaterThan(0f)
        assertThat(m[MeasurementType.MUSCLE]?.value).isGreaterThan(0f)
        assertThat(m[MeasurementType.BONE]?.value).isGreaterThan(0f)
        assertThat(m[MeasurementType.LBM]?.value).isGreaterThan(0f)

        assertThat(handler.onAdvertisement(scanResult(STABLE_Z), testUser))
            .isEqualTo(BroadcastAction.IGNORED)

        handler.handleDisconnected()

        assertThat(handler.onAdvertisement(scanResult(STABLE_Z), testUser))
            .isEqualTo(BroadcastAction.CONSUMED_STOP)
        assertThat(published).hasSize(2)
    }

    @Test
    fun `skips body composition for incomplete user`() {
        val incompleteUser = ScaleUser(id = 2)
        val (handler, published) = createHandler(incompleteUser)

        assertThat(handler.onAdvertisement(scanResult(STABLE_Z), incompleteUser))
            .isEqualTo(BroadcastAction.CONSUMED_STOP)

        val m = published.single()
        assertThat(m[MeasurementType.WEIGHT]?.value).isWithin(0.001f).of(63.6f)
        assertThat(m[MeasurementType.IMPEDANCE]?.value).isWithin(0.001f).of(455f)
        assertThat(m[MeasurementType.BODY_FAT]).isNull()
        assertThat(m[MeasurementType.LBM]).isNull()
    }

    @Test
    fun `publishes weight only after impedance timeout`() {
        val (handler, published) = createHandler()

        assertThat(handler.onAdvertisement(scanResult(STABLE_NO_Z), testUser))
            .isEqualTo(BroadcastAction.CONSUMED_KEEP_SCANNING)
        ShadowSystemClock.advanceBy(Duration.ofMillis(4_000))
        assertThat(handler.onAdvertisement(scanResult(STABLE_NO_Z), testUser))
            .isEqualTo(BroadcastAction.CONSUMED_KEEP_SCANNING)
        assertThat(published).isEmpty()

        ShadowSystemClock.advanceBy(Duration.ofMillis(4_001))
        assertThat(handler.onAdvertisement(scanResult(STABLE_NO_Z), testUser))
            .isEqualTo(BroadcastAction.CONSUMED_STOP)

        val m = published.single()
        assertThat(m[MeasurementType.WEIGHT]?.value).isWithin(0.001f).of(63.6f)
        assertThat(m[MeasurementType.IMPEDANCE]).isNull()
    }

    @Test
    fun `publishes locked weight when stepping off before impedance`() {
        val (handler, published) = createHandler()

        assertThat(handler.onAdvertisement(scanResult(STABLE_NO_Z), testUser))
            .isEqualTo(BroadcastAction.CONSUMED_KEEP_SCANNING)
        // Shifting feet is not stepping off
        assertThat(handler.onAdvertisement(scanResult(STEPPING_OFF), testUser))
            .isEqualTo(BroadcastAction.CONSUMED_KEEP_SCANNING)
        assertThat(published).isEmpty()

        assertThat(handler.onAdvertisement(scanResult(OFF), testUser))
            .isEqualTo(BroadcastAction.CONSUMED_STOP)

        val m = published.single()
        assertThat(m[MeasurementType.WEIGHT]?.value).isWithin(0.001f).of(63.6f)
        assertThat(m[MeasurementType.IMPEDANCE]).isNull()
    }

    @Test
    fun `zero weight without a lock publishes nothing`() {
        val (handler, published) = createHandler()

        assertThat(handler.onAdvertisement(scanResult(OFF), testUser))
            .isEqualTo(BroadcastAction.CONSUMED_KEEP_SCANNING)
        assertThat(published).isEmpty()
    }

    /** The same frame as sent by product `0311`. */
    private fun ga2001(payload: ByteArray, division: Int = 0x01): ByteArray =
        withChecksum(payload.copyOf().also { it[2] = 0x11; it[9] = division.toByte() })

    private fun withChecksum(payload: ByteArray): ByteArray = payload.also {
        it[16] = ((9..15).sumOf { i -> it[i].toInt() and 0xFF } and 0xFF).toByte()
    }

    @Suppress("DEPRECATION")
    private fun scanResult(payload: ByteArray, companyId: Int = COMPANY_ID, addr: String = ADDRESS): ScanResult {
        val block = byteArrayOf((companyId and 0xFF).toByte(), (companyId ushr 8).toByte()) + payload
        val record = parseScanRecord(byteArrayOf((block.size + 1).toByte(), 0xFF.toByte()) + block)
        return ScanResult(ShadowBluetoothDevice.newInstance(addr), record, -50, 0L)
    }

    @Suppress("DEPRECATION")
    private fun emptyScanResult(): ScanResult {
        val record = parseScanRecord(byteArrayOf(0x02, 0x01, 0x06))
        return ScanResult(ShadowBluetoothDevice.newInstance(ADDRESS), record, -50, 0L)
    }

    private fun parseScanRecord(bytes: ByteArray): ScanRecord {
        val parse = ScanRecord::class.java.getDeclaredMethod("parseFromBytes", ByteArray::class.java)
        parse.isAccessible = true
        return parse.invoke(null, bytes) as ScanRecord
    }

    private fun createHandler(
        user: ScaleUser = testUser,
        modelId: String = SLIMFIT,
    ): Pair<SalenteSlimFitHandler, MutableList<ScaleMeasurement>> {
        val handler = SalenteSlimFitHandler()
        handler.select(handler.models.single { it.id == modelId })
        val published = mutableListOf<ScaleMeasurement>()
        val callbacks = object : ScaleDeviceHandler.Callbacks {
            override fun onPublish(measurement: ScaleMeasurement) {
                published += measurement.snapshot()
            }
            override fun resolveString(resId: Int, vararg args: Any) = "res:$resId"
        }
        val dataProvider = object : ScaleDeviceHandler.DataProvider {
            override fun currentUser() = user
            override fun usersForDevice() = listOf(user)
            override fun lastMeasurementFor(userId: Int): ScaleMeasurement? = null
        }
        handler.attach(NoTransport(), callbacks, NoSettings(), dataProvider, CoroutineScope(Dispatchers.Unconfined))
        return handler to published
    }

    private class NoTransport : ScaleDeviceHandler.Transport {
        override fun setNotifyOn(service: UUID, characteristic: UUID) = Unit
        override fun write(service: UUID, characteristic: UUID, payload: ByteArray, withResponse: Boolean) = Unit
        override fun read(service: UUID, characteristic: UUID) = Unit
        override fun disconnect() = Unit
        override fun hasCharacteristic(service: UUID, characteristic: UUID) = false
    }

    private class NoSettings : ScaleDeviceHandler.DriverSettings {
        override fun getInt(key: String, default: Int) = default
        override fun putInt(key: String, value: Int) = Unit
        override fun getString(key: String, default: String?) = default
        override fun putString(key: String, value: String) = Unit
        override fun remove(key: String) = Unit
    }
}
