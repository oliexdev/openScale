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
import com.health.openscale.core.bluetooth.ScaleCatalog.hex
import com.health.openscale.core.bluetooth.data.ScaleMeasurement
import com.health.openscale.core.bluetooth.data.ScaleUser
import com.health.openscale.core.data.MeasurementType
import com.health.openscale.core.service.ScannedDeviceInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowBluetoothDevice
import java.util.UUID

/** MX80 discovery and plaintext weigh-in handling on the MiBeacon v5 handler. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class XiaomiS800HandlerTest {

    private val address = "C0:FF:EE:12:34:56"
    private val fe95 = UUID.fromString("0000fe95-0000-1000-8000-00805f9b34fb")
    private val frame = hex("0059D13901164E0901C11B000000000000")

    @Test
    fun supportFor_claimsMx80ByNameAndByProductId() {
        val byName = ScannedDeviceInfo(
            name = "yada.scales.mx80", address = address, rssi = -50,
            serviceUuids = emptyList(), manufacturerData = null,
        )
        assertThat(XiaomiS800Handler().supportFor(byName)!!.id).isEqualTo("yada.scales.mx80")

        val byPid = ScannedDeviceInfo(
            name = "", address = address, rssi = -50,
            serviceUuids = emptyList(), manufacturerData = null,
            serviceData = mapOf(fe95 to frame),
        )
        assertThat(XiaomiS800Handler().supportFor(byPid)!!.id).isEqualTo("yada.scales.mx80")
    }

    @Test
    fun onAdvertisement_publishesPlaintextMx80WeightWithoutBindKey() {
        val setup = attached()
        val action = setup.handler.onAdvertisement(scanResult(frame), ScaleUser(id = 4))

        assertThat(action).isEqualTo(BroadcastAction.CONSUMED_STOP)
        assertThat(setup.callbacks.published).hasSize(1)
        assertThat(setup.callbacks.published.single()[MeasurementType.WEIGHT]!!.value)
            .isWithin(0.001f).of(71.05f)
    }

    @Suppress("DEPRECATION")
    private fun scanResult(frame: ByteArray): ScanResult {
        val block = byteArrayOf(0x95.toByte(), 0xFE.toByte()) + frame
        val bytes = byteArrayOf(0x02, 0x01, 0x06, (block.size + 1).toByte(), 0x16) + block
        val parse = ScanRecord::class.java.getDeclaredMethod("parseFromBytes", ByteArray::class.java)
        parse.isAccessible = true
        val record = parse.invoke(null, bytes) as ScanRecord
        return ScanResult(ShadowBluetoothDevice.newInstance(address), record, -50, 0L)
    }

    private fun attached(): Setup {
        val handler = XiaomiS800Handler()
        val callbacks = CapturingCallbacks()
        handler.attach(
            NoTransport(), callbacks, InMemorySettings(),
            FixedDataProvider(ScaleUser(id = 4)), CoroutineScope(Dispatchers.Unconfined),
        )
        return Setup(handler, callbacks)
    }

    private data class Setup(val handler: XiaomiS800Handler, val callbacks: CapturingCallbacks)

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
