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
import com.health.openscale.R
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
 * Final-frame parsing of [YunmaiHandler] for the Yunmai Mini.
 *
 * Frames are synthetic, built to the layout documented in the handler:
 * `0D [prot] [len] 02 00 [time(4)] [uid(4)] [weight(2)] [resistance(2)] ([fat(2)]) [xor]`.
 *
 * When the scale cannot read a resistance (socks, dry feet) it still sends a final frame with the
 * weight, resistance 0 and — on 0x1E+ firmware — the fat value of the previous weigh-in. The vendor
 * app keeps such a weigh-in as weight only; so must openScale.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class YunmaiHandlerTest {

    private val chrMeas: UUID = uuid16(0xFFE4)

    private val user = ScaleUser(
        id = 1,
        birthday = Calendar.getInstance().apply { add(Calendar.YEAR, -35) }.time,
        bodyHeight = 186f,
        gender = GenderType.MALE,
    )

    @Test
    fun `barefoot weigh-in on 0x1E firmware takes the embedded body fat`() {
        val setup = attached()

        setup.handler.handleNotification(chrMeas, finalFrame(prot = 0x1E, weightRaw = 9011, resistance = 512, fatRaw = 1550))

        val m = setup.callbacks.published.single()
        assertThat(m[MeasurementType.WEIGHT]!!.value).isWithin(0.001f).of(90.11f)
        assertThat(m[MeasurementType.BODY_FAT]!!.value).isWithin(0.001f).of(15.5f)
        assertThat(m[MeasurementType.WATER]).isNotNull()
        assertThat(m[MeasurementType.MUSCLE]).isNotNull()
        assertThat(setup.callbacks.infos).doesNotContain(R.string.bt_info_weight_only_measured)
    }

    @Test
    fun `weigh-in without resistance drops the stale embedded body fat and publishes weight only`() {
        val setup = attached()

        // Resistance 0, but the fat field still holds the previous weigh-in's 15.5 %.
        setup.handler.handleNotification(chrMeas, finalFrame(prot = 0x1E, weightRaw = 8931, resistance = 0, fatRaw = 1550))

        val m = setup.callbacks.published.single()
        assertThat(m[MeasurementType.WEIGHT]!!.value).isWithin(0.001f).of(89.31f)
        for (type in listOf(
            MeasurementType.BODY_FAT, MeasurementType.WATER, MeasurementType.MUSCLE,
            MeasurementType.BONE, MeasurementType.LBM,
        )) {
            assertThat(m[type]).isNull()
        }
        assertThat(m[MeasurementType.VISCERAL_FAT]).isNull()
        assertThat(setup.callbacks.infos).contains(R.string.bt_info_weight_only_measured)
    }

    @Test
    fun `weigh-in without resistance on old firmware does not calculate a body fat`() {
        val setup = attached()

        // Before 0x1E the fat is calculated from the resistance; 0 would yield a made-up value.
        setup.handler.handleNotification(chrMeas, finalFrame(prot = 0x13, weightRaw = 8931, resistance = 0, fatRaw = null))

        val m = setup.callbacks.published.single()
        assertThat(m[MeasurementType.WEIGHT]!!.value).isWithin(0.001f).of(89.31f)
        assertThat(m[MeasurementType.BODY_FAT]).isNull()
        assertThat(setup.callbacks.infos).contains(R.string.bt_info_weight_only_measured)
    }

    @Test
    fun `live frames are not published`() {
        val setup = attached()

        val live = finalFrame(prot = 0x1E, weightRaw = 8931, resistance = 0, fatRaw = 0).also { it[3] = 0x01 }
        setup.handler.handleNotification(chrMeas, live)

        assertThat(setup.callbacks.published).isEmpty()
    }

    // --- Helpers ----------------------------------------------------------------------------

    private fun finalFrame(prot: Int, weightRaw: Int, resistance: Int, fatRaw: Int?): ByteArray {
        val time = (System.currentTimeMillis() / 1000L).toInt()
        val body = mutableListOf<Byte>(
            0x0D, prot.toByte(), 0x00, 0x02, 0x00,
            (time ushr 24).toByte(), (time ushr 16).toByte(), (time ushr 8).toByte(), time.toByte(),
            0x00, 0x00, 0x00, user.id.toByte(),
            (weightRaw shr 8).toByte(), weightRaw.toByte(),
            (resistance shr 8).toByte(), resistance.toByte(),
        )
        if (fatRaw != null) {
            body += (fatRaw shr 8).toByte()
            body += fatRaw.toByte()
        }
        body += 0x00 // xor placeholder
        body[2] = body.size.toByte()
        var xor = 0
        for (i in 1 until body.lastIndex) xor = xor xor (body[i].toInt() and 0xFF)
        body[body.lastIndex] = xor.toByte()
        return body.toByteArray()
    }

    private class Setup(val handler: YunmaiHandler, val callbacks: CapturingCallbacks)

    private fun attached(): Setup {
        val handler = YunmaiHandler()
        handler.select(handler.models.single { it.id == "yunmai.mini" })
        val callbacks = CapturingCallbacks()
        handler.attach(NoTransport(), callbacks, FixedDataProvider(user), CoroutineScope(Dispatchers.Unconfined))
        return Setup(handler, callbacks)
    }

    private class CapturingCallbacks : ScaleDeviceHandler.Callbacks {
        val published = mutableListOf<ScaleMeasurement>()
        val infos = mutableListOf<Int>()

        override fun onPublish(measurement: ScaleMeasurement) {
            published += measurement.snapshot()
        }

        override fun onInfo(resId: Int, vararg args: Any) {
            infos += resId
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

    private class FixedDataProvider(private val user: ScaleUser) : ScaleDeviceHandler.DataProvider {
        override fun currentUser(): ScaleUser = user
        override fun usersForDevice(): List<ScaleUser> = listOf(user)
        override fun lastMeasurementFor(userId: Int): ScaleMeasurement? = null
    }
}
