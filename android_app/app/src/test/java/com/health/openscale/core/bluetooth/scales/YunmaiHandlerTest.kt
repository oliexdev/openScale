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

import com.google.common.truth.Truth.assertThat
import com.health.openscale.core.bluetooth.ScaleCatalog.uuid16
import com.health.openscale.core.bluetooth.data.ScaleMeasurement
import com.health.openscale.core.bluetooth.data.ScaleUser
import com.health.openscale.core.data.GenderType
import com.health.openscale.core.data.MeasurementType
import kotlinx.coroutines.CoroutineScope
import org.junit.Test
import java.util.Calendar
import java.util.UUID
import kotlin.coroutines.EmptyCoroutineContext

class YunmaiHandlerTest {

    private val chrMeas: UUID = uuid16(0xFFE4)

    @Test
    fun `short frames under 4 bytes do not throw or publish`() {
        val (handler, callbacks) = attachedHandler()

        handler.handleNotification(chrMeas, byteArrayOf(0x0D, 0x13))

        assertThat(callbacks.published).isEmpty()
        assertThat(callbacks.errors).isEmpty()
    }

    @Test
    fun `18-byte measured frame with protocolVer ge 0x1e falls back without out-of-bounds`() {
        val (handler, callbacks) = attachedHandler()
        // 18-byte MEASURED frame with protocolVer = 0x1E (no embedded fat bytes at [17..18])
        val frame = measuredFrame(protocolVer = 0x1E, size = 18, weightRaw = 7000, resistance = 500)

        handler.handleNotification(chrMeas, frame)

        assertThat(callbacks.errors).isEmpty()
        assertThat(callbacks.published).hasSize(1)
        assertThat(callbacks.published.single()[MeasurementType.WEIGHT]?.value).isWithin(0.01f).of(70.0f)
    }

    @Test
    fun `20-byte measured frame with protocolVer ge 0x1e reads embedded fat percentage`() {
        val (handler, callbacks) = attachedHandler()
        val frame = measuredFrame(protocolVer = 0x1E, size = 20, weightRaw = 7000, resistance = 500, fatRaw = 1850)

        handler.handleNotification(chrMeas, frame)

        assertThat(callbacks.errors).isEmpty()
        assertThat(callbacks.published).hasSize(1)
        val measurement = callbacks.published.single()
        assertThat(measurement[MeasurementType.WEIGHT]?.value).isWithin(0.01f).of(70.0f)
        assertThat(measurement[MeasurementType.BODY_FAT]?.value).isWithin(0.01f).of(18.5f)
    }

    private fun measuredFrame(
        protocolVer: Int,
        size: Int,
        weightRaw: Int,
        resistance: Int,
        fatRaw: Int = 0,
    ): ByteArray {
        val frame = ByteArray(size)
        frame[0] = 0x0D
        frame[1] = protocolVer.toByte()
        frame[2] = size.toByte()
        frame[3] = 0x02 // MEASURED
        // [5..8] unix timestamp (BE) >= Jan 1 1980 (e.g. 1_700_000_000)
        val ts = 1_700_000_000L
        frame[5] = ((ts shr 24) and 0xFF).toByte()
        frame[6] = ((ts shr 16) and 0xFF).toByte()
        frame[7] = ((ts shr 8) and 0xFF).toByte()
        frame[8] = (ts and 0xFF).toByte()
        // [9..12] uid = 1 (matches ScaleUser(id = 1))
        frame[12] = 0x01
        // [13..14] weight * 100 (BE)
        frame[13] = ((weightRaw shr 8) and 0xFF).toByte()
        frame[14] = (weightRaw and 0xFF).toByte()
        // [15..16] resistance (BE)
        frame[15] = ((resistance shr 8) and 0xFF).toByte()
        frame[16] = (resistance and 0xFF).toByte()
        if (size >= 20) {
            frame[17] = ((fatRaw shr 8) and 0xFF).toByte()
            frame[18] = (fatRaw and 0xFF).toByte()
        }
        return frame
    }

    private fun attachedHandler(): Pair<YunmaiHandler, CapturingCallbacks> {
        val user = ScaleUser(
            id = 1,
            birthday = Calendar.getInstance().apply { add(Calendar.YEAR, -30) }.time,
            bodyHeight = 175f,
            gender = GenderType.MALE,
        )
        val handler = YunmaiHandler(isMini = true)
        val callbacks = CapturingCallbacks()
        handler.attach(
            transport = NoopTransport(),
            callbacks = callbacks,
            settings = InMemorySettings(),
            data = FixedDataProvider(user),
            scope = CoroutineScope(EmptyCoroutineContext),
        )
        return handler to callbacks
    }

    private class NoopTransport : ScaleDeviceHandler.Transport {
        override fun setNotifyOn(service: UUID, characteristic: UUID) = Unit
        override fun write(service: UUID, characteristic: UUID, payload: ByteArray, withResponse: Boolean) = Unit
        override fun read(service: UUID, characteristic: UUID) = Unit
        override fun disconnect() = Unit
        override fun hasCharacteristic(service: UUID, characteristic: UUID) = true
    }

    private class CapturingCallbacks : ScaleDeviceHandler.Callbacks {
        val published = mutableListOf<ScaleMeasurement>()
        val errors = mutableListOf<String>()

        override fun onPublish(measurement: ScaleMeasurement) {
            published += measurement
        }

        override fun onError(resId: Int, t: Throwable?, vararg args: Any) {
            errors += "err:$resId"
        }

        override fun resolveString(resId: Int, vararg args: Any): String = "res:$resId"
    }

    private class InMemorySettings : ScaleDeviceHandler.DriverSettings {
        override fun getInt(key: String, default: Int): Int = default
        override fun putInt(key: String, value: Int) = Unit
        override fun getString(key: String, default: String?): String? = default
        override fun putString(key: String, value: String) = Unit
        override fun remove(key: String) = Unit
    }

    private class FixedDataProvider(private val user: ScaleUser) : ScaleDeviceHandler.DataProvider {
        override fun currentUser(): ScaleUser = user
        override fun usersForDevice(): List<ScaleUser> = listOf(user)
        override fun lastMeasurementFor(userId: Int): ScaleMeasurement? = null
    }
}
