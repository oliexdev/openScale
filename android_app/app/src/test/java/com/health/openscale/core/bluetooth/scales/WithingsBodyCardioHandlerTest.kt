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
import com.health.openscale.core.bluetooth.ScaleCatalog.device
import com.health.openscale.core.bluetooth.data.ScaleMeasurement
import com.health.openscale.core.bluetooth.data.ScaleUser
import com.health.openscale.core.data.MeasurementType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

/** Protocol tests for [WithingsBodyCardioHandler]. All readings are made up. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WithingsBodyCardioHandlerTest {

    private val hello = "010100150101010010012a000601010c139d84092800020025"
    private val listStored = "0101000b01010f0006011400020000"
    private val listReadings = "0101000b01010f0006011400020100"
    private val goodbye = "010100050101100000"

    private val settings = Settings()

    @Test
    fun `matches the name the paired scale has, and nothing similar`() {
        val handler = WithingsBodyCardioHandler()
        assertThat(handler.supportFor(device("Body Cardio F2"))?.linkMode).isEqualTo(LinkMode.CLASSIC_SPP)
        assertThat(handler.supportFor(device("Body+"))).isNull()
        assertThat(handler.supportFor(device(""))).isNull()
    }

    @Test
    fun `reads stored weights and never sends the erase step`() = runTest {
        val s = session(this)
        s.fullSession(reading(1_700_000_000, 75_000), reading(1_700_000_600, 75_250))
        advanceUntilIdle()

        assertThat(s.weights()).containsExactly(75.0f, 75.25f).inOrder()
        assertThat(s.published.map { it.dateTime!!.time }).containsExactly(1_700_000_000_000, 1_700_000_600_000).inOrder()
        assertThat(s.sent).containsExactly(hello, listStored, listReadings, goodbye).inOrder()
        assertThat(s.disconnects).isEqualTo(0)
        s.rx(frame(0x0110, ""))
        assertThat(s.disconnects).isEqualTo(1)
    }

    @Test
    fun `a reading the scale repeats is imported once`() = runTest {
        session(this).fullSession(reading(1_700_000_000, 75_000))
        advanceUntilIdle()
        val second = session(this)
        second.fullSession(reading(1_700_000_000, 75_000), reading(1_700_000_600, 75_250))
        advanceUntilIdle()

        assertThat(second.weights()).containsExactly(75.25f)
    }

    @Test
    fun `frames split across reads are reassembled`() = runTest {
        val s = session(this)
        val all = "0100" + frame(0x0101, "") + frame(0x010F, "011400020000") +
            frame(0x010F, "011400020100" + reading(1_700_000_000, 75_000)) + frame(0x010F, "01140002010001000000")
        all.chunked(2).forEach { s.rx(it) }
        advanceUntilIdle()

        assertThat(s.weights()).containsExactly(75.0f)
        assertThat(s.sent.last()).isEqualTo(goodbye)
    }

    @Test
    fun `body composition and the separate heart rate record join their weight`() = runTest {
        val s = session(this)
        // Layout of a captured barefoot weigh-in, including the unknown value type 16.
        s.fullSession(
            record(1_700_000_000) + "012b000103" + value(1, 80_000, -3) + value(16, 418, 0) + value(8, 2_000, -2) +
                value(77, 4_400, -2) + value(88, 300, -2) + value(76, 5_700, -2),
            record(1_700_000_000) + value(11, 60, 0),
        )
        advanceUntilIdle()

        val m = s.published.single()
        assertThat(m[MeasurementType.WEIGHT]!!.value).isEqualTo(80f)
        assertThat(m[MeasurementType.BODY_FAT]!!.value).isWithin(0.01f).of(25f)
        assertThat(m[MeasurementType.WATER]!!.value).isWithin(0.01f).of(55f)
        assertThat(m[WithingsBodyCardioHandler.TOTAL_MUSCLE]!!.value).isWithin(0.01f).of(71.25f)
        assertThat(m[MeasurementType.BONE]!!.value).isWithin(0.01f).of(3f)
        assertThat(m[MeasurementType.HEART_RATE]!!.value).isEqualTo(60)
        assertThat(m.values).hasSize(6)
    }

    @Test
    fun `values without a weight are ignored`() = runTest {
        val s = session(this)
        s.fullSession(record(1_700_000_000) + value(11, 90, 0))
        advanceUntilIdle()

        assertThat(s.published).isEmpty()
        assertThat(s.sent.last()).isEqualTo(goodbye)
    }

    @Test
    fun `an empty scale ends the session cleanly`() = runTest {
        val s = session(this)
        s.fullSession()
        advanceUntilIdle()

        assertThat(s.published).isEmpty()
        assertThat(s.sent.last()).isEqualTo(goodbye)
    }

    @Test
    fun `a long history arrives complete`() = runTest {
        val s = session(this)
        s.fullSession(*Array(40) { reading(1_700_000_000 + it, 75_000) })
        advanceUntilIdle()

        assertThat(s.published).hasSize(40)
    }

    @Test
    fun `garbage ends the session without a measurement`() = runTest {
        for (garbage in listOf("ffff", "0101000501010f0009", "0101000201010f")) {
            val s = session(this)
            s.rx(garbage)
            assertThat(s.disconnects).isEqualTo(1)
            assertThat(s.published).isEmpty()
        }
    }

    // --- helpers ----------------------------------------------------------------------------

    private fun reading(epochSeconds: Int, grams: Int) =
        record(epochSeconds) + "012b000100" + value(1, grams, -3)

    private fun record(epochSeconds: Int) = "01160017" + "00".repeat(19) + "%08x".format(epochSeconds)

    private fun value(type: Int, mantissa: Int, exponent: Int) =
        "01170008%08x%04x%04x".format(mantissa, type, exponent and 0xFFFF)

    private fun frame(command: Int, body: String) =
        "0101%04x01%04x%04x".format(5 + body.length / 2, command, body.length / 2) + body

    private fun session(scope: CoroutineScope) = Session(settings, scope)

    private inner class Session(settings: Settings, scope: CoroutineScope) :
        ScaleDeviceHandler.Transport, ScaleDeviceHandler.Callbacks, ScaleDeviceHandler.DataProvider {
        val sent = mutableListOf<String>()
        val published = mutableListOf<ScaleMeasurement>()
        var disconnects = 0
        private val user = ScaleUser()
        private val handler = WithingsBodyCardioHandler().also {
            it.target("00:00:00:00:00:01")
            it.attach(this, this, settings, this, scope)
            it.handleConnected(user)
        }

        fun rx(hex: String) = handler.handleNotification(
            ScaleDeviceHandler.CLASSIC_DATA_UUID, hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray())

        fun fullSession(vararg readings: String) {
            rx("0100")
            rx(frame(0x0101, "012c000100"))
            rx(frame(0x010F, "011400020000"))
            readings.forEach { rx(frame(0x010F, "011400020100$it")) }
            rx(frame(0x010F, "01140002010001000000"))
        }

        fun weights() = published.map { it[MeasurementType.WEIGHT]!!.value }

        override fun write(service: UUID, characteristic: UUID, payload: ByteArray, withResponse: Boolean) {
            sent += payload.joinToString("") { "%02x".format(it) }
        }
        override fun disconnect() { disconnects++ }
        override fun setNotifyOn(service: UUID, characteristic: UUID) = Unit
        override fun read(service: UUID, characteristic: UUID) = Unit
        override fun hasCharacteristic(service: UUID, characteristic: UUID) = false
        override fun onPublish(measurement: ScaleMeasurement) { published += measurement }
        override fun resolveString(resId: Int, vararg args: Any) = "res:$resId"
        override fun currentUser() = user
        override fun usersForDevice() = listOf(user)
        override fun lastMeasurementFor(userId: Int): ScaleMeasurement? = null
    }

    private class Settings : ScaleDeviceHandler.DriverSettings {
        private val map = mutableMapOf<String, String>()
        override fun getInt(key: String, default: Int) = map[key]?.toInt() ?: default
        override fun putInt(key: String, value: Int) { map[key] = value.toString() }
        override fun getString(key: String, default: String?) = map[key] ?: default
        override fun putString(key: String, value: String) { map[key] = value }
        override fun remove(key: String) { map.remove(key) }
    }
}
