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
 * along with this program.  If not, see <http://www.gnu.org/licenses/>.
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

/**
 * Tests for [RunstarR5Handler]. The `AC 27` frames are real captures from the FG2431WB logs in
 * issue #1443; the locked frame and the stored record use the same 20-byte layout documented in
 * [TaylorBIAHandler]. Variant A is synthesised in the layout documented in PR #1337.
 */
class RunstarR5HandlerTest {

    private fun hex(s: String): ByteArray =
        s.filterNot { it.isWhitespace() }.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private val notify = uuid16(0xFFB2)

    // AC 27 00 69 2C 8C … D5 1B: 0x692C8C - 0x680000 = 76940 g = 76.94 kg, display not locked.
    private val unlocked = hex("AC 27 00 69 2C 8C 02 00 00 01 00 00 00 00 00 00 00 02 D5 1B")
    // Empty scale from the issue #1443 log: weight 0x680000 = 0 kg.
    private val empty = hex("AC 27 00 68 00 00 02 00 00 01 00 00 00 00 00 00 00 02 D5 02")
    // Byte 2 bit 7 set: the display has locked at 81.96 kg.
    private val locked = hex("AC 27 80 69 40 28 02 00 00 01 00 00 00 00 00 00 00 02 D5 0B")
    // Stored record (type 0xD8): shares the header, but bytes 3..5 hold a timestamp.
    private val storedRecord = hex("AC 27 00 6A B0 4E E1 80 68 18 F6 00 00 00 01 00 00 24 D8 1C")

    // Variant A: 0xA2 marker in byte 3, mode in byte 4, weight in bytes 6..8.
    private val variantA = hex("AC 27 00 A2 02 00 69 2C 8C 00 00 00 00 00 00 00 00 00 00 00")

    @Test
    fun `publishes the final weight from an FG2431WB frame after it repeats`() {
        val (handler, callbacks) = connected()

        repeat(4) { handler.handleNotification(notify, unlocked) }
        assertThat(callbacks.published).isEmpty() // still settling

        handler.handleNotification(notify, unlocked)

        val measurement = callbacks.published.single()
        assertThat(measurement[MeasurementType.WEIGHT]?.value).isWithin(1e-3f).of(76.94f)
        assertThat(measurement[MeasurementType.BODY_FAT]).isNull()
    }

    @Test
    fun `publishes a locked frame right away`() {
        val (handler, callbacks) = connected()

        handler.handleNotification(notify, locked)

        val measurement = callbacks.published.single()
        assertThat(measurement[MeasurementType.WEIGHT]?.value).isWithin(1e-3f).of(81.96f)
    }

    @Test
    fun `ignores empty-scale frames and intermediate weights`() {
        val (handler, callbacks) = connected()

        repeat(10) { handler.handleNotification(notify, empty) }
        repeat(2) { handler.handleNotification(notify, unlocked) }

        assertThat(callbacks.published).isEmpty()
    }

    @Test
    fun `ignores stored records even when repeated`() {
        val (handler, callbacks) = connected()

        repeat(10) { handler.handleNotification(notify, storedRecord) }

        assertThat(callbacks.published).isEmpty()
    }

    @Test
    fun `rejects a live-weight frame with a bad checksum`() {
        val (handler, callbacks) = connected()
        val corrupt = unlocked.copyOf().also { it[19] = (it[19] + 1).toByte() }

        repeat(10) { handler.handleNotification(notify, corrupt) }

        assertThat(callbacks.published).isEmpty()
    }

    @Test
    fun `still publishes variant A frames with the 0xA2 marker`() {
        val (handler, callbacks) = connected()

        handler.handleNotification(notify, variantA)

        val measurement = callbacks.published.single()
        assertThat(measurement[MeasurementType.WEIGHT]?.value).isWithin(1e-3f).of(76.94f)
    }

    @Test
    fun `ignores frames from other characteristics`() {
        val (handler, callbacks) = connected()
        val writeChar = uuid16(0xFFB1)

        repeat(6) { handler.handleNotification(writeChar, unlocked) }

        assertThat(callbacks.published).isEmpty()
    }

    // --- Harness ---------------------------------------------------------------

    private fun connected(): Pair<RunstarR5Handler, CapturingCallbacks> {
        val user = ScaleUser(
            id = 7,
            birthday = Calendar.getInstance().apply { add(Calendar.YEAR, -53) }.time,
            bodyHeight = 175f,
            gender = GenderType.MALE,
        )
        val handler = RunstarR5Handler().apply { select(models.first()) }
        val callbacks = CapturingCallbacks()
        handler.attach(
            transport = NullTransport(),
            callbacks = callbacks,
            settings = InMemorySettings(),
            data = FixedDataProvider(user),
            scope = CoroutineScope(EmptyCoroutineContext),
        )
        handler.handleConnected(user)
        return handler to callbacks
    }

    private class NullTransport : ScaleDeviceHandler.Transport {
        override fun setNotifyOn(service: UUID, characteristic: UUID) = Unit
        override fun write(service: UUID, characteristic: UUID, payload: ByteArray, withResponse: Boolean) = Unit
        override fun read(service: UUID, characteristic: UUID) = Unit
        override fun disconnect() = Unit
        override fun hasCharacteristic(service: UUID, characteristic: UUID) = true
    }

    private class CapturingCallbacks : ScaleDeviceHandler.Callbacks {
        val published = mutableListOf<ScaleMeasurement>()

        override fun onPublish(measurement: ScaleMeasurement) {
            published += measurement.snapshot()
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
