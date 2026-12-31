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

import com.google.common.truth.Truth.assertWithMessage
import com.health.openscale.core.bluetooth.ScaleCatalog.uuid16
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
import java.util.Calendar
import java.util.UUID

/**
 * Body composition published by [RealmeSmartScaleHandler].
 *
 * Frames are synthetic, built to the layout the handler decodes: `10 11` and 17 payload bytes XORed
 * with the device address, with the weight at offset 8 and the impedance at offset 14.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RealmeSmartScaleHandlerTest {

    private val address = "C0:FF:EE:12:34:56"

    private val user = ScaleUser(
        id = 1,
        birthday = Calendar.getInstance().apply { add(Calendar.YEAR, -30) }.time,
        bodyHeight = 180f,
        gender = GenderType.MALE,
    )

    @Test
    fun `muscle is a share of the body weight, below and above 100 kg`() {
        for ((weightKg, muscle) in listOf(65 to 56.09f, 55 to 59.19f, 130 to 35.93f)) {
            assertWithMessage("$weightKg kg").that(weighIn(weightKg)[MeasurementType.MUSCLE]?.value)
                .isWithin(0.01f).of(muscle)
        }
    }

    @Test
    fun `bone mass is calculated from that share`() {
        for ((weightKg, bone) in listOf(65 to 2.90f, 55 to 2.61f, 130 to 3.67f)) {
            assertWithMessage("$weightKg kg").that(weighIn(weightKg)[MeasurementType.BONE]?.value)
                .isWithin(0.01f).of(bone)
        }
    }

    // --- Helpers ----------------------------------------------------------------------------

    private fun weighIn(weightKg: Int, impedance: Int = 500): ScaleMeasurement {
        val payload = ByteArray(17)
        val weightRaw = weightKg * 100
        payload[8] = (weightRaw shr 8).toByte()
        payload[9] = weightRaw.toByte()
        payload[14] = (impedance shr 8).toByte()
        payload[15] = impedance.toByte()
        val key = address.split(":").map { it.toInt(16) }
        val encrypted = ByteArray(17) { (payload[it].toInt() xor key[it % 6]).toByte() }

        val handler = RealmeSmartScaleHandler()
        val callbacks = CapturingCallbacks()
        handler.target(address)
        handler.attach(NoTransport(), callbacks, FixedDataProvider(user), CoroutineScope(Dispatchers.Unconfined))
        handler.handleNotification(uuid16(0xA621), byteArrayOf(0x10, 0x11) + encrypted)
        return callbacks.published.single()
    }

    private class CapturingCallbacks : ScaleDeviceHandler.Callbacks {
        val published = mutableListOf<ScaleMeasurement>()

        override fun onPublish(measurement: ScaleMeasurement) {
            published += measurement.snapshot()
        }

        override fun onInfo(resId: Int, vararg args: Any) = Unit

        override fun resolveString(resId: Int, vararg args: Any) = "res:$resId"
    }

    private class NoTransport : ScaleDeviceHandler.Transport {
        override fun setNotifyOn(service: UUID, characteristic: UUID) = Unit
        override fun write(service: UUID, characteristic: UUID, payload: ByteArray, withResponse: Boolean) = Unit
        override fun read(service: UUID, characteristic: UUID) = Unit
        override fun disconnect() = Unit
        override fun hasCharacteristic(service: UUID, characteristic: UUID) = false
    }

    private class FixedDataProvider(private val user: ScaleUser) : ScaleDeviceHandler.DataProvider {
        override fun currentUser(): ScaleUser = user
        override fun usersForDevice(): List<ScaleUser> = listOf(user)
        override fun lastMeasurementFor(userId: Int): ScaleMeasurement? = null
    }
}
