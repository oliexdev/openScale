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
 * The advertisements are verbatim from real Eufy C20 (T9130) scales, captured passively by a
 * second Bluetooth receiver, apart from [hrNotYet] and [offFinalLater], edited as described below.
 *
 * Heart-rate measurement off: stable 78.80 kg (flags 0x05), impedance measurement running (0x15),
 * and the final impedance frame (0x25, status byte 11 = 0x80) with 485.8 ohm.
 *
 * Heart-rate measurement on, same scale: impedance 480.4 ohm (0x25, status 0x00), heart-rate
 * measurement running (0x65), and the final frame with 93 bpm (0xA5, status 0x80).
 *
 * On a later weigh-in the scale first sent 0xA5 with status 0x00 and the heart rate still 0. The
 * receiver only logged the first 24 bytes of that frame, so [hrNotYet] is the final frame above
 * with status and heart rate set as logged.
 *
 * The receiver does not always catch the final frame, which follows the previous one within
 * ~200 ms. The weigh-in without it: live weight (0x01), stable 78.75 kg (0x05), measuring (0x15),
 * impedance 469.1 ohm (0x25, status 0x00), and the idle frame (0x0D, zero weight) the scale sends
 * on wake-up and after the user stepped off.
 *
 * With socks on, same scale: stable 78.95 kg (0x05), measuring (0x15), the failed measurement
 * (0x35), and the final 0x35 frame, which still carries 474.5 ohm.
 *
 * [offFinalLater] is [offFinal] with the scale clock (bytes 6-9) one minute later: the same values
 * from a second weigh-in.
 *
 * A second C20 (eufylife-ble-client issue #5): final 0x25 frame with 100.1 kg and 445.2 ohm.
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

    private val offStable = adv("02010615ff61bc0fb7030196008c1e156b0500c81e01000000")
    private val offMeasuring = adv("02010615ff61bc0fb7030196008e1e156b1500c81e01000000")
    private val offFinal = adv("0201061bff61bc0fb703019600901e156b2580c81e010000fa125f554b0000")

    private val offFinalLater = adv("0201061bff61bc0fb703019600cc1e156b2580c81e010000fa125f554b0000")

    private val socksStable = adv("02010615ff5cbc0fb703019600472d156b0500d71e0000d700")
    private val socksMeasuring = adv("02010615ff5cbc0fb703019600472d156b1500d71e00000000")
    private val socksFailed = adv("02010615ff5cbc0fb703019600482d156b3500d71e00000000")
    private val socksFinal = adv("0201061bff5cbc0fb7030196004c2d156b3580d71e00000089120000000000")

    private val hrMeasuring = adv("02010615ff5fbc0fb7030196008f20156b1500c81e00000000")
    private val hrImpedance = adv("0201061bff5fbc0fb7030196009120156b2500c81e000000c4126c65760000")
    private val hrRunning = adv("0201061bff5fbc0fb7030196009420156b6500c81e000000c4126c65760000")
    private val hrFinal = adv("0201061bff5fbc0fb7030196009a20156ba580c81e005d00c4126c65760000")
    private val hrNotYet = adv("0201061bff5fbc0fb7030196009a20156ba500c81e000000c4126c65760000")

    private val otherFinal = adv("0201061bff64bc0fb7009c9d00c9c9706725801a27000000641104038a0000")

    private val user = ScaleUser(
        id = 1,
        birthday = Calendar.getInstance().apply { add(Calendar.YEAR, -30) }.time,
        bodyHeight = 180f,
        gender = GenderType.MALE,
    )

    @Test
    fun `publishes one measurement with impedance and body composition on the final frame`() {
        val setup = attached()

        for (frame in listOf(offStable, offMeasuring)) {
            assertThat(setup.handler.onAdvertisement(frame, user)).isEqualTo(BroadcastAction.CONSUMED_KEEP_SCANNING)
        }
        assertThat(setup.callbacks.published).isEmpty()

        assertThat(setup.handler.onAdvertisement(offFinal, user)).isEqualTo(BroadcastAction.CONSUMED_STOP)

        val m = setup.callbacks.published.single()
        assertThat(m[MeasurementType.WEIGHT]!!.value).isWithin(0.001f).of(78.80f)
        assertThat(m[MeasurementType.IMPEDANCE]!!.value).isWithin(0.01f).of(485.8f)
        assertThat(m[MeasurementType.BODY_FAT]!!.value).isGreaterThan(0f)
        assertThat(m[MeasurementType.WATER]!!.value).isGreaterThan(0f)
        assertThat(m[MeasurementType.MUSCLE]!!.value).isGreaterThan(0f)
        assertThat(m[MeasurementType.HEART_RATE]).isNull()
        assertThat(m.dateTime).isNotNull()
    }

    @Test
    fun `publishes on idle when the final frame was not received`() {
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
    }

    @Test
    fun `ignores the impedance of a failed measurement with socks on`() {
        val setup = attached()

        for (frame in listOf(socksStable, socksMeasuring, socksFailed)) {
            assertThat(setup.handler.onAdvertisement(frame, user)).isEqualTo(BroadcastAction.CONSUMED_KEEP_SCANNING)
        }
        assertThat(setup.handler.onAdvertisement(socksFinal, user)).isEqualTo(BroadcastAction.CONSUMED_STOP)

        val m = setup.callbacks.published.single()
        assertThat(m[MeasurementType.WEIGHT]!!.value).isWithin(0.001f).of(78.95f)
        assertThat(m[MeasurementType.IMPEDANCE]).isNull()
        assertThat(m[MeasurementType.BODY_FAT]).isNull()
    }

    @Test
    fun `waits for the heart rate after the impedance when heart-rate measurement is on`() {
        val setup = attached()

        for (frame in listOf(hrMeasuring, hrImpedance, hrRunning, hrNotYet)) {
            assertThat(setup.handler.onAdvertisement(frame, user)).isEqualTo(BroadcastAction.CONSUMED_KEEP_SCANNING)
        }
        assertThat(setup.callbacks.published).isEmpty()

        assertThat(setup.handler.onAdvertisement(hrFinal, user)).isEqualTo(BroadcastAction.CONSUMED_STOP)

        val m = setup.callbacks.published.single()
        assertThat(m[MeasurementType.WEIGHT]!!.value).isWithin(0.001f).of(78.80f)
        assertThat(m[MeasurementType.IMPEDANCE]!!.value).isWithin(0.01f).of(480.4f)
        assertThat(m[MeasurementType.BODY_FAT]!!.value).isGreaterThan(0f)
        assertThat(m[MeasurementType.HEART_RATE]!!.value).isEqualTo(93)
    }

    @Test
    fun `keeps the impedance when the scan starts during the heart-rate measurement`() {
        val setup = attached()

        assertThat(setup.handler.onAdvertisement(hrFinal, user)).isEqualTo(BroadcastAction.CONSUMED_STOP)

        val m = setup.callbacks.published.single()
        assertThat(m[MeasurementType.IMPEDANCE]!!.value).isWithin(0.01f).of(480.4f)
        assertThat(m[MeasurementType.BODY_FAT]!!.value).isGreaterThan(0f)
        assertThat(m[MeasurementType.HEART_RATE]!!.value).isEqualTo(93)
    }

    @Test
    fun `skips the same weigh-in when a new scan sees its final frame again`() {
        val setup = attached()

        for (frame in listOf(offStable, offMeasuring, offFinal)) setup.handler.onAdvertisement(frame, user)
        assertThat(setup.callbacks.published).hasSize(1)

        // The scale still shows the result and keeps sending the final frame.
        assertThat(setup.handler.onAdvertisement(offFinal, user)).isEqualTo(BroadcastAction.IGNORED)
        assertThat(setup.callbacks.published).hasSize(1)

        // A later weigh-in with the same values is still published.
        assertThat(setup.handler.onAdvertisement(offFinalLater, user)).isEqualTo(BroadcastAction.CONSUMED_STOP)
        assertThat(setup.callbacks.published).hasSize(2)
    }

    @Test
    fun `reads the final frame of a second C20`() {
        val setup = attached()

        assertThat(setup.handler.onAdvertisement(otherFinal, user)).isEqualTo(BroadcastAction.CONSUMED_STOP)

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
