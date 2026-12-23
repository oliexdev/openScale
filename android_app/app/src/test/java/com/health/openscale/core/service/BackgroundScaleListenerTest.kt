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
package com.health.openscale.core.service

import com.google.common.truth.Truth.assertThat
import com.health.openscale.core.bluetooth.ScaleFactory
import com.health.openscale.core.bluetooth.ScaleRegistry
import com.health.openscale.core.data.ConnectionStatus
import com.health.openscale.core.facade.BluetoothFacade
import com.health.openscale.core.facade.SettingsFacade
import com.health.openscale.testutil.FakeBluetoothFacade
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.lang.reflect.Proxy

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BackgroundScaleListenerTest {

    private val enabled = MutableStateFlow(true)
    private val developerMode = MutableStateFlow(false)
    private val saved = MutableStateFlow<ScannedDeviceInfo?>(scale("withings.body_cardio"))
    private val fake = FakeBluetoothFacade().also { it.savedDevice.value = saved.value }
    private var connects = 0
    private val bluetooth = object : BluetoothFacade by fake {
        override fun connectToSavedDevice() { connects++ }
    }

    // Only the three observed settings matter; anything else fails loudly.
    private val settings = Proxy.newProxyInstance(
        javaClass.classLoader, arrayOf(SettingsFacade::class.java)
    ) { _, method, _ ->
        when (method.name) {
            "getBackgroundListeningEnabled" -> enabled
            "getDeveloperModeEnabled" -> developerMode
            "observeSavedDevice" -> saved
            else -> error("unexpected ${method.name}")
        }
    } as SettingsFacade

    private val listener = BackgroundScaleListener(bluetooth, settings, ScaleRegistry(ScaleFactory.createHandlers()))

    private fun scale(id: String) = ScannedDeviceInfo("scale", "00:00:00:00:00:01", 0, emptyList(), null, scaleId = id)

    private fun TestScope.status(status: ConnectionStatus) { fake.connectionStatus.value = status; runCurrent() }

    @Test
    fun `wanted only for an enabled scale that connects by itself`() = runTest {
        assertThat(listener.wanted.first()).isTrue()
        enabled.value = false
        assertThat(listener.wanted.first()).isFalse()
        enabled.value = true
        developerMode.value = true
        assertThat(listener.wanted.first()).isFalse()
        developerMode.value = false
        saved.value = scale("yunmai.mini")
        assertThat(listener.wanted.first()).isFalse()
        saved.value = null
        assertThat(listener.wanted.first()).isFalse()
    }

    @Test
    fun `listens again after every session`() = runTest {
        val job = launch { listener.run() }
        advanceTimeBy(2_001)
        assertThat(connects).isEqualTo(1)

        status(ConnectionStatus.BROADCAST_LISTENING)
        advanceTimeBy(3_600_000)
        assertThat(connects).isEqualTo(1)

        status(ConnectionStatus.CONNECTED)
        status(ConnectionStatus.DISCONNECTED)
        advanceTimeBy(2_001)
        assertThat(connects).isEqualTo(2)
        job.cancel()
    }

    @Test
    fun `waits for Bluetooth to come back`() = runTest {
        fake.bluetoothEnabled = false
        val job = launch { listener.run() }
        advanceTimeBy(100_000)
        assertThat(connects).isEqualTo(0)
        fake.bluetoothEnabled = true
        advanceTimeBy(30_001)
        assertThat(connects).isEqualTo(1)
        job.cancel()
    }

    @Test
    fun `takes over from a connection attempt left from developer mode`() = runTest {
        fake.connectionStatus.value = ConnectionStatus.CONNECTING
        val job = launch { listener.run() }
        runCurrent()
        assertThat(fake.disconnectCalled).isTrue()

        status(ConnectionStatus.DISCONNECTED)
        advanceTimeBy(2_001)
        assertThat(connects).isEqualTo(1)
        job.cancel()
    }

    @Test
    fun `turning it off ends the wait`() = runTest {
        val job = launch { listener.run() }
        advanceTimeBy(2_001)
        status(ConnectionStatus.BROADCAST_LISTENING)
        enabled.value = false
        runCurrent()
        assertThat(job.isCompleted).isTrue()
        assertThat(fake.disconnectCalled).isTrue()
    }
}
