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

import com.health.openscale.core.bluetooth.ScaleRegistry
import com.health.openscale.core.bluetooth.scales.LinkMode
import com.health.openscale.core.data.ConnectionStatus
import com.health.openscale.core.facade.BluetoothFacade
import com.health.openscale.core.facade.SettingsFacade
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration.Companion.milliseconds

/**
 * Keeps openScale reachable for a saved scale that connects to the phone by itself
 * ([LinkMode.CLASSIC_SPP_SERVER]), by starting a new wait whenever the previous one ended.
 * [ScaleListenerService] runs it while the app is closed.
 */
@Singleton
class BackgroundScaleListener @Inject constructor(
    private val bluetooth: BluetoothFacade,
    private val settings: SettingsFacade,
    private val registry: ScaleRegistry,
) {
    private companion object {
        /** Lets a finished session settle, and gives way to a connect the user just started. */
        const val RESTART_DELAY_MS = 2_000L

        /** Covers Bluetooth being off and failures such as no selected user. */
        const val RETRY_DELAY_MS = 30_000L
    }

    /** Whether the user wants background listening and the saved scale supports it. */
    val wanted: Flow<Boolean> = combine(
        settings.backgroundListeningEnabled,
        settings.developerModeEnabled,
        settings.observeSavedDevice().map { device ->
            device?.scaleId?.let(registry::model)?.linkMode == LinkMode.CLASSIC_SPP_SERVER
        },
    ) { enabled, developerMode, supported -> enabled && supported && !developerMode }
        .distinctUntilChanged()

    /** Listens until [wanted] turns false. */
    suspend fun run() = coroutineScope {
        // The facade only knows the saved scale while somebody observes it.
        val observer = launch { bluetooth.savedDevice.collect { } }
        val listening = launch {
            bluetooth.savedDevice.first { it != null }
            // Left over from before listening was wanted, e.g. a developer-mode connection that would
            // keep retrying for minutes. A scale that listens is only briefly in this state.
            if (bluetooth.connectionStatus.value == ConnectionStatus.CONNECTING) bluetooth.disconnect()
            bluetooth.connectionStatus.collectLatest { status ->
                if (!status.isIdle()) return@collectLatest
                delay(RESTART_DELAY_MS.milliseconds)
                while (true) {
                    if (bluetooth.isBluetoothEnabled()) bluetooth.connectToSavedDevice()
                    delay(RETRY_DELAY_MS.milliseconds)
                }
            }
        }
        wanted.first { !it }
        listening.cancel()
        observer.cancel()
        if (bluetooth.connectionStatus.value == ConnectionStatus.BROADCAST_LISTENING) bluetooth.disconnect()
    }

    private fun ConnectionStatus.isIdle() =
        this == ConnectionStatus.NONE || this == ConnectionStatus.DISCONNECTED || this == ConnectionStatus.FAILED
}
