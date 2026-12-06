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
import com.health.openscale.core.bluetooth.ScaleCatalog.device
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
 * Unit tests for [SalenteSlimFitHandler].
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SalenteSlimFitHandlerTest {

    companion object {
        private const val ADDRESS = "0C:11:22:33:44:55"
        private val MAC_BYTES = byteArrayOf(0x0C, 0x11, 0x22, 0x33, 0x44, 0x55)
    }

    private val testUser = ScaleUser(
        id = 1,
        birthday = Calendar.getInstance().apply { add(Calendar.YEAR, -30) }.time,
        bodyHeight = 175f,
        gender = GenderType.MALE,
    )

    @Test
    fun `supportFor matches F7A and ignores others`() {
        val handler = SalenteSlimFitHandler()

        for (name in listOf("F7A", " f7a ")) {
            val support = handler.supportFor(device(name))
            assertThat(support).isNotNull()
            assertThat(support!!.displayName).isEqualTo("Salente SlimFit")
            assertThat(support.linkMode).isEqualTo(LinkMode.BROADCAST_ONLY)
            assertThat(support.capabilities).containsExactly(
                DeviceCapability.LIVE_WEIGHT_STREAM,
                DeviceCapability.BODY_COMPOSITION
            )
            assertThat(support.implemented).containsExactly(
                DeviceCapability.LIVE_WEIGHT_STREAM,
                DeviceCapability.BODY_COMPOSITION
            )
        }

        for (name in listOf("F7B", "Salente SlimFit", "")) {
            assertThat(handler.supportFor(device(name))).isNull()
        }
    }

    @Test
    fun `ignores invalid packets`() {
        val (handler, published) = createHandler()
        val badChecksum = payload().copyOf().also { it[16] = (it[16] + 1).toByte() }

        val invalidResults = listOf(
            emptyScanResult(),
            scanResult(payload(), companyId = 0x0200),
            scanResult(ByteArray(16)),
            scanResult(payload(productId = 0x0318)),
            scanResult(badChecksum),
            scanResult(payload(), addr = "AA:BB:CC:DD:EE:FF"),
        )

        for (result in invalidResults) {
            assertThat(handler.onAdvertisement(result, testUser)).isEqualTo(BroadcastAction.IGNORED)
        }
        assertThat(published).isEmpty()
    }

    @Test
    fun `ignores unstable and implausible weights`() {
        val (handler, published) = createHandler()

        assertThat(handler.onAdvertisement(scanResult(payload(weightRaw = 6950, impedance = 0, stable = false)), testUser))
            .isEqualTo(BroadcastAction.CONSUMED_KEEP_SCANNING)

        for (rawWeight in listOf(0xFFFF, 0, 35000)) {
            assertThat(handler.onAdvertisement(scanResult(payload(weightRaw = rawWeight, impedance = 500)), testUser))
                .isEqualTo(BroadcastAction.CONSUMED_KEEP_SCANNING)
        }
        assertThat(published).isEmpty()
    }

    @Test
    fun `publishes full measurement and resets on disconnect`() {
        val (handler, published) = createHandler()

        assertThat(handler.onAdvertisement(scanResult(payload(weightRaw = 6980, impedance = 0, stable = false, seq = 1)), testUser))
            .isEqualTo(BroadcastAction.CONSUMED_KEEP_SCANNING)
        assertThat(handler.onAdvertisement(scanResult(payload(weightRaw = 7000, impedance = 0, stable = true, seq = 2)), testUser))
            .isEqualTo(BroadcastAction.CONSUMED_KEEP_SCANNING)

        val finalFrame = payload(weightRaw = 7000, impedance = 500, stable = true, seq = 3)
        assertThat(handler.onAdvertisement(scanResult(finalFrame), testUser))
            .isEqualTo(BroadcastAction.CONSUMED_STOP)

        val m = published.single()
        assertThat(m.userId).isEqualTo(testUser.id)
        assertThat(m[MeasurementType.WEIGHT]?.value).isWithin(0.001f).of(70.0f)
        assertThat(m[MeasurementType.IMPEDANCE]?.value).isWithin(0.001f).of(500.0f)
        assertThat(m[MeasurementType.BODY_FAT]?.value).isGreaterThan(0f)
        assertThat(m[MeasurementType.WATER]?.value).isGreaterThan(0f)
        assertThat(m[MeasurementType.MUSCLE]?.value).isGreaterThan(0f)
        assertThat(m[MeasurementType.BONE]?.value).isGreaterThan(0f)
        assertThat(m[MeasurementType.LBM]?.value).isGreaterThan(0f)
        assertThat(m[MeasurementType.BMR]).isNull()

        // Duplicate ignored until disconnect resets state
        assertThat(handler.onAdvertisement(scanResult(finalFrame), testUser))
            .isEqualTo(BroadcastAction.IGNORED)

        handler.handleDisconnected()

        assertThat(handler.onAdvertisement(scanResult(payload(weightRaw = 7050, impedance = 495, seq = 4)), testUser))
            .isEqualTo(BroadcastAction.CONSUMED_STOP)
        assertThat(published).hasSize(2)
        assertThat(published[1][MeasurementType.WEIGHT]?.value).isWithin(0.001f).of(70.5f)
    }

    @Test
    fun `skips body composition for incomplete user`() {
        val incompleteUser = ScaleUser(id = 2)
        val (handler, published) = createHandler(incompleteUser)

        assertThat(handler.onAdvertisement(scanResult(payload(weightRaw = 7000, impedance = 500)), incompleteUser))
            .isEqualTo(BroadcastAction.CONSUMED_STOP)

        val m = published.single()
        assertThat(m[MeasurementType.WEIGHT]?.value).isWithin(0.001f).of(70.0f)
        assertThat(m[MeasurementType.IMPEDANCE]?.value).isWithin(0.001f).of(500.0f)
        assertThat(m[MeasurementType.BODY_FAT]).isNull()
        assertThat(m[MeasurementType.WATER]).isNull()
        assertThat(m[MeasurementType.MUSCLE]).isNull()
        assertThat(m[MeasurementType.BONE]).isNull()
        assertThat(m[MeasurementType.LBM]).isNull()
    }

    @Test
    fun `publishes weight only after impedance timeout`() {
        val (handler, published) = createHandler()
        val weightOnly = payload(weightRaw = 7000, impedance = 0, stable = true, seq = 1)

        assertThat(handler.onAdvertisement(scanResult(weightOnly), testUser))
            .isEqualTo(BroadcastAction.CONSUMED_KEEP_SCANNING)
        ShadowSystemClock.advanceBy(Duration.ofMillis(4_000))
        assertThat(handler.onAdvertisement(scanResult(weightOnly), testUser))
            .isEqualTo(BroadcastAction.CONSUMED_KEEP_SCANNING)
        assertThat(published).isEmpty()

        ShadowSystemClock.advanceBy(Duration.ofMillis(4_001))
        assertThat(handler.onAdvertisement(scanResult(weightOnly), testUser))
            .isEqualTo(BroadcastAction.CONSUMED_STOP)

        val m = published.single()
        assertThat(m[MeasurementType.WEIGHT]?.value).isWithin(0.001f).of(70.0f)
        assertThat(m[MeasurementType.IMPEDANCE]).isNull()
        assertThat(m[MeasurementType.BODY_FAT]).isNull()
    }

    private fun payload(
        weightRaw: Int = 7000,
        impedance: Int = 500,
        stable: Boolean = true,
        seq: Int = 1,
        productId: Int = 0x0317,
    ): ByteArray {
        val b = ByteArray(17)
        b[0] = 0x02
        b[1] = (productId ushr 8).toByte()
        b[2] = (productId and 0xFF).toByte()
        MAC_BYTES.copyInto(b, destinationOffset = 3)
        b[9] = 0x01
        b[10] = (weightRaw ushr 8).toByte()
        b[11] = (weightRaw and 0xFF).toByte()
        b[12] = (impedance ushr 8).toByte()
        b[13] = (impedance and 0xFF).toByte()
        b[14] = (((if (stable) 0xA else 0x0) shl 4) or 0x1).toByte()
        b[15] = seq.toByte()
        b[16] = ((9..15).sumOf { b[it].toInt() and 0xFF } and 0xFF).toByte()
        return b
    }

    @Suppress("DEPRECATION")
    private fun scanResult(payload: ByteArray, companyId: Int = 0x0100, addr: String = ADDRESS): ScanResult {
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

    private fun createHandler(user: ScaleUser = testUser): Pair<SalenteSlimFitHandler, MutableList<ScaleMeasurement>> {
        val handler = SalenteSlimFitHandler()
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
