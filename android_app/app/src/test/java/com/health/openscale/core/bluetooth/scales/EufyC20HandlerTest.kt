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
import com.health.openscale.core.data.GenderType
import com.health.openscale.core.data.MeasurementType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowBluetoothDevice
import java.util.Calendar
import java.util.UUID

/**
 * Tests for [EufyC20Handler].
 *
 * The advertisements are verbatim from one weigh-in on a real Eufy C20 (T9130), captured
 * passively by a second Bluetooth receiver: live weight (flags 0x01), stable 78.75 kg (0x05),
 * impedance measurement running (0x15), result with 469.1 ohm (0x25, the longer frame), and the
 * idle frame (0x0D, zero weight) the scale sends on wake-up and after the user stepped off.
 *
 * With heart-rate measurement switched on, a C20 flags the impedance frame 0x65 and sends the
 * heart rate afterwards in a 0xA5 frame (byte 15). Those frames are from the log in PR #1355
 * (76.85 kg, 529.0 ohm, 76 bpm); the log only kept their first 17 payload bytes, so the impedance
 * is filled in from the decoded log line and the remaining bytes are zero.
 *
 * A second C20 with heart-rate measurement off (eufylife-ble-client issue #5): 0x25 frame with
 * 100.1 kg and 445.2 ohm, and its idle frame.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class EufyC20HandlerTest {

    private val address = "BC:0F:B7:03:01:96"

    private val idle = adv("02010615ff62bc0fb703019600707104620d40000000000000")
    private val live1 = adv("02010615ff62bc0fb703019600827204620100131f00000000")
    private val live2 = adv("02010615ff63bc0fb703019600827204620100c31e00000000")
    private val stable = adv("02010615ff63bc0fb703019600887204620500c31e00000000")
    private val measuring = adv("02010615ff63bc0fb7030196008a7204621500c31e00000000")
    private val impedance = adv("0201061bff63bc0fb7030196008c7204622500c31e00000053120000000000")
    private val idleAfter = adv("02010615ff63bc0fb7030196009a7204620d40000000000000")

    private val hrMeasuring = adv("02010615ff64bc0fb702319d0090b4e5691500051e00000000")
    private val hrImpedance = adv("0201061bff64bc0fb702319d009fb4e5696500051e000000aa140000000000")
    private val hrHeartRate = adv("0201061bff64bc0fb702319d00a4b4e569a580051e004c0000000000000000")

    private val otherImpedance = adv("0201061bff64bc0fb7009c9d00c9c9706725801a27000000641104038a0000")
    private val otherIdle = adv("02010615ff64bc0fb7009c9d00e2c970670d40000000000000")

    private val user = ScaleUser(
        id = 1,
        birthday = Calendar.getInstance().apply { add(Calendar.YEAR, -30) }.time,
        bodyHeight = 180f,
        gender = GenderType.MALE,
    )

    @Test
    fun `publishes one measurement with impedance and body composition per weigh-in`() {
        val setup = attached()

        for (frame in listOf(idle, live1, live2, stable, measuring)) {
            assertThat(setup.handler.onAdvertisement(frame, user)).isNotEqualTo(BroadcastAction.CONSUMED_STOP)
        }
        assertThat(setup.handler.onAdvertisement(impedance, user)).isEqualTo(BroadcastAction.CONSUMED_KEEP_SCANNING)
        assertThat(setup.callbacks.published).isEmpty()

        assertThat(setup.handler.onAdvertisement(idleAfter, user)).isEqualTo(BroadcastAction.CONSUMED_STOP)

        val m = setup.callbacks.published.single()
        assertThat(m[MeasurementType.WEIGHT]!!.value).isWithin(0.001f).of(78.75f)
        assertThat(m[MeasurementType.IMPEDANCE]!!.value).isWithin(0.01f).of(469.1f)
        assertThat(m[MeasurementType.BODY_FAT]!!.value).isGreaterThan(0f)
        assertThat(m[MeasurementType.WATER]!!.value).isGreaterThan(0f)
        assertThat(m[MeasurementType.MUSCLE]!!.value).isGreaterThan(0f)
        assertThat(m.dateTime).isNotNull()
    }

    @Test
    fun `waits for the heart rate after the impedance when heart-rate measurement is on`() {
        val setup = attached()

        for (frame in listOf(hrMeasuring, hrImpedance)) {
            assertThat(setup.handler.onAdvertisement(frame, user)).isEqualTo(BroadcastAction.CONSUMED_KEEP_SCANNING)
        }
        assertThat(setup.callbacks.published).isEmpty()

        assertThat(setup.handler.onAdvertisement(hrHeartRate, user)).isEqualTo(BroadcastAction.CONSUMED_STOP)

        val m = setup.callbacks.published.single()
        assertThat(m[MeasurementType.WEIGHT]!!.value).isWithin(0.001f).of(76.85f)
        assertThat(m[MeasurementType.IMPEDANCE]!!.value).isWithin(0.01f).of(529.0f)
        assertThat(m[MeasurementType.BODY_FAT]!!.value).isGreaterThan(0f)
        assertThat(m[MeasurementType.HEART_RATE]!!.value).isEqualTo(76)
    }

    @Test
    fun `reads the impedance of a second C20 with heart-rate measurement off`() {
        val setup = attached()

        assertThat(setup.handler.onAdvertisement(otherImpedance, user)).isEqualTo(BroadcastAction.CONSUMED_KEEP_SCANNING)
        assertThat(setup.handler.onAdvertisement(otherIdle, user)).isEqualTo(BroadcastAction.CONSUMED_STOP)

        val m = setup.callbacks.published.single()
        assertThat(m[MeasurementType.WEIGHT]!!.value).isWithin(0.001f).of(100.1f)
        assertThat(m[MeasurementType.IMPEDANCE]!!.value).isWithin(0.01f).of(445.2f)
        assertThat(m[MeasurementType.HEART_RATE]).isNull()
    }

    @Test
    fun `publishes the stable weight alone when the scale goes idle without impedance`() {
        val setup = attached()

        for (frame in listOf(idle, live1, live2, stable, measuring)) {
            setup.handler.onAdvertisement(frame, user)
        }
        assertThat(setup.handler.onAdvertisement(idleAfter, user)).isEqualTo(BroadcastAction.CONSUMED_STOP)

        val m = setup.callbacks.published.single()
        assertThat(m[MeasurementType.WEIGHT]!!.value).isWithin(0.001f).of(78.75f)
        assertThat(m[MeasurementType.IMPEDANCE]).isNull()
        assertThat(m[MeasurementType.BODY_FAT]).isNull()
        assertThat(m.dateTime).isNotNull()
    }

    @Test
    fun `publishes the stable weight when the scan ends before the impedance frame`() {
        val setup = attached()

        setup.handler.onAdvertisement(live2, user)
        setup.handler.onAdvertisement(stable, user)
        assertThat(setup.callbacks.published).isEmpty()

        setup.handler.handleDisconnected()

        assertThat(setup.callbacks.published.single()[MeasurementType.WEIGHT]!!.value)
            .isWithin(0.001f).of(78.75f)
    }

    // --- Helpers --------------------------------------------------------------------------------

    /** Parses a raw advertisement with Android's hidden parser. */
    @Suppress("DEPRECATION")
    private fun adv(raw: String): ScanResult {
        val parse = ScanRecord::class.java.getDeclaredMethod("parseFromBytes", ByteArray::class.java)
        parse.isAccessible = true
        val record = parse.invoke(null, hex(raw)) as ScanRecord
        return ScanResult(ShadowBluetoothDevice.newInstance(address), record, -70, 0L)
    }

    private class Setup(val handler: EufyC20Handler, val callbacks: CapturingCallbacks)

    private fun attached(): Setup {
        val handler = EufyC20Handler()
        val callbacks = CapturingCallbacks()
        handler.attach(NoTransport(), callbacks, InMemorySettings(), FixedDataProvider(user), CoroutineScope(Dispatchers.Unconfined))
        return Setup(handler, callbacks)
    }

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
        private val strings = mutableMapOf<String, String>()
        private val ints = mutableMapOf<String, Int>()

        override fun getInt(key: String, default: Int): Int = ints[key] ?: default
        override fun putInt(key: String, value: Int) {
            ints[key] = value
        }

        override fun getString(key: String, default: String?): String? = strings[key] ?: default
        override fun putString(key: String, value: String) {
            strings[key] = value
        }

        override fun remove(key: String) {
            strings.remove(key)
            ints.remove(key)
        }
    }

    private class FixedDataProvider(private val user: ScaleUser) : ScaleDeviceHandler.DataProvider {
        override fun currentUser(): ScaleUser = user
        override fun usersForDevice(): List<ScaleUser> = listOf(user)
        override fun lastMeasurementFor(userId: Int): ScaleMeasurement? = null
    }
}
