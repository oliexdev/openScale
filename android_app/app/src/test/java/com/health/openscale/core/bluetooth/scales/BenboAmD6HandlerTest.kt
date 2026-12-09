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
import com.google.common.truth.Truth.assertThat
import com.health.openscale.core.bluetooth.ScaleCatalog.hex
import com.health.openscale.core.bluetooth.data.ScaleMeasurement
import com.health.openscale.core.bluetooth.data.ScaleUser
import com.health.openscale.core.bluetooth.libs.BenboAmD6Lib
import com.health.openscale.core.data.GenderType
import com.health.openscale.core.data.MeasurementType
import com.health.openscale.core.service.ScannedDeviceInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowBluetoothDevice
import java.util.Calendar
import java.util.UUID

/** Session tests for the BENBO AM-D6 broadcast driver. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BenboAmD6HandlerTest {

    private val address = "E9:CA:E7:DF:23:15"
    private val stable = hex("C0 0A 07C7 1388 0000 25 E9CAE7DF2315")
    private val unstable = hex("C0 0A 07C7 1388 0000 24 E9CAE7DF2315")

    private val user = ScaleUser(
        id = 3,
        birthday = Calendar.getInstance().apply { add(Calendar.YEAR, -30) }.time,
        bodyHeight = 170f,
        gender = GenderType.MALE,
    )

    @Test
    fun supportFor_claimsBenboNameWithAmD6ManufacturerFrame() {
        val support = BenboAmD6Handler().supportFor(scanned("Bb-AM-D6-4", stable))

        assertThat(support).isNotNull()
        assertThat(support!!.id).isEqualTo("benbo.am-d6")
        assertThat(support.linkMode).isEqualTo(LinkMode.BROADCAST_ONLY)
    }

    @Test
    fun supportFor_rejectsOtherNamesAndForeignFrames() {
        assertThat(BenboAmD6Handler().supportFor(scanned("Some-Other-Scale", stable))).isNull()
        assertThat(BenboAmD6Handler().supportFor(scanned("Bb-AM-D6-4", hex("C1 0A 07C7")))).isNull()
    }

    @Test
    fun onAdvertisement_publishesOnlyStableFrameWithComposition() {
        val setup = attached()

        assertThat(setup.handler.onAdvertisement(scanResult(unstable), user))
            .isEqualTo(BroadcastAction.IGNORED)
        assertThat(setup.callbacks.published).isEmpty()

        assertThat(setup.handler.onAdvertisement(scanResult(stable), user))
            .isEqualTo(BroadcastAction.CONSUMED_STOP)
        val measurement = setup.callbacks.published.single()
        assertThat(measurement[MeasurementType.WEIGHT]!!.value).isWithin(0.001f).of(19.91f)
        assertThat(measurement[MeasurementType.IMPEDANCE]!!.value).isWithin(0.001f).of(500f)
        assertThat(measurement[MeasurementType.BODY_FAT]!!.value).isGreaterThan(0f)
    }

    // --- Helpers --------------------------------------------------------------------------------

    private fun scanned(name: String, payload: ByteArray) = ScannedDeviceInfo(
        name = name,
        address = address,
        rssi = -60,
        serviceUuids = emptyList(),
        manufacturerData = SparseArray<ByteArray>().apply {
            put(BenboAmD6Lib.MANUFACTURER_ID, payload)
        },
    )

    @Suppress("DEPRECATION")
    private fun scanResult(payload: ByteArray): ScanResult {
        val block = byteArrayOf(0x10.toByte(), 0xFF.toByte()) + payload
        val bytes = byteArrayOf((block.size + 1).toByte(), 0xFF.toByte()) + block
        val parse = ScanRecord::class.java.getDeclaredMethod("parseFromBytes", ByteArray::class.java)
        parse.isAccessible = true
        val record = parse.invoke(null, bytes) as ScanRecord
        return ScanResult(ShadowBluetoothDevice.newInstance(address), record, -50, 0L)
    }

    private fun attached(): Setup {
        val handler = BenboAmD6Handler()
        val callbacks = CapturingCallbacks()
        handler.attach(
            NoTransport(), callbacks, InMemorySettings(),
            FixedDataProvider(user), CoroutineScope(Dispatchers.Unconfined),
        )
        return Setup(handler, callbacks)
    }

    private data class Setup(val handler: BenboAmD6Handler, val callbacks: CapturingCallbacks)

    private class CapturingCallbacks : ScaleDeviceHandler.Callbacks {
        val published = mutableListOf<ScaleMeasurement>()

        override fun onPublish(measurement: ScaleMeasurement) {
            published += measurement.snapshot()
        }

        override fun resolveString(resId: Int, vararg args: Any) = "res:$resId"
    }

    private class NoTransport : ScaleDeviceHandler.Transport {
        override fun setNotifyOn(service: UUID, characteristic: UUID) = Unit
        override fun write(service: UUID, characteristic: UUID, payload: ByteArray, withResponse: Boolean) = Unit
        override fun read(service: UUID, characteristic: UUID) = Unit
        override fun disconnect() = Unit
        override fun hasCharacteristic(service: UUID, characteristic: UUID) = false
    }

    private class InMemorySettings : ScaleDeviceHandler.DriverSettings {
        override fun getInt(key: String, default: Int) = default
        override fun putInt(key: String, value: Int) = Unit
        override fun getString(key: String, default: String?) = default
        override fun putString(key: String, value: String) = Unit
        override fun remove(key: String) = Unit
    }

    private class FixedDataProvider(private val user: ScaleUser) : ScaleDeviceHandler.DataProvider {
        override fun currentUser(): ScaleUser = user
        override fun usersForDevice(): List<ScaleUser> = listOf(user)
        override fun lastMeasurementFor(userId: Int): ScaleMeasurement? = null
    }
}
