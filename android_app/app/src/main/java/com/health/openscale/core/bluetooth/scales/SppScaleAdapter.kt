/*
 * openScale
 * Copyright (C) 2025 olie.xdev <olie.xdeveloper@googlemail.com>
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

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.os.SystemClock
import androidx.core.content.getSystemService
import com.health.openscale.R
import com.health.openscale.core.bluetooth.BluetoothEvent
import com.health.openscale.core.bluetooth.data.ScaleUser
import com.health.openscale.core.facade.MeasurementFacade
import com.health.openscale.core.facade.SettingsFacade
import com.health.openscale.core.facade.UserFacade
import com.health.openscale.core.utils.LogManager
import com.welie.blessed.BluetoothPeripheral
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import kotlin.math.min
import kotlin.time.Duration.Companion.milliseconds

/** Implemented by the handler of a [LinkMode.CLASSIC_SPP] scale that connects to the phone, not the other way round. */
interface SppServerScale {
    /** Service the scale looks for on the phone. */
    val sppServerUuid: UUID

    /**
     * Service the scale offers while it can be paired. Connecting to it pairs the scale over
     * Bluetooth Classic; Android's settings may try LE for a dual-mode scale.
     */
    val sppPairingUuid: UUID
}

/**
 * SPP (Bluetooth Classic / RFCOMM) adapter that plugs a [ScaleDeviceHandler] into a raw byte stream.
 *
 * Tuning usage:
 * - Reconnect cooldown between attempts (common.reconnectCooldownMs)
 * - Bounded retry on initial connect (common.maxRetries + common.retryBackoffMs)
 * - Connect timeout (connectTimeoutMs)
 * - Chunked writes (writeChunkBytes + interChunkDelayMs)
 * - Small settle delay after connect (derived from interChunkDelayMs)
 *
 * If the handler is an [SppServerScale], the scale connects to the phone instead: the adapter
 * offers that service and waits for the scale until the user disconnects.
 */
class SppScaleAdapter(
    context: Context,
    settingsFacade: SettingsFacade,
    measurementFacade: MeasurementFacade,
    userFacade: UserFacade,
    handler: ScaleDeviceHandler,
    profile: TuningProfile = TuningProfile.Balanced
) : ModernScaleAdapter(context, settingsFacade, measurementFacade, userFacade, handler) {

    private companion object {
        const val SERVICE_NAME = "openScale"
        const val SERVER_READ_TIMEOUT_MS = 15_000L
        const val BOND_SETTLE_MS = 10_000L
        const val BOND_POLL_MS = 250L
    }

    private val tuning: BtSppTuning = profile.forSpp()
    private val serverScale = handler as? SppServerScale
    private val readTimeoutMs = if (serverScale != null) SERVER_READ_TIMEOUT_MS else tuning.readTimeoutMs

    private var sppSocket: BluetoothSocket? = null
    @Volatile private var sppServer: BluetoothServerSocket? = null
    private var sppConnectJob: Job? = null
    private var sppReaderJob: Job? = null
    private var sppIn: InputStream? = null
    private var sppOut: OutputStream? = null

    private val writeMutex = Mutex()

    @SuppressLint("MissingPermission")
    override fun doConnect(address: String, selectedUser: ScaleUser) {
        val btManager: BluetoothManager? = context.getSystemService()
        val adapter: BluetoothAdapter? = btManager?.adapter

        if (adapter == null) {
            _events.tryEmit(BluetoothEvent.ConnectionFailed(address, context.getString(R.string.bt_error_no_bluetooth_adapter)))
            return
        }

        val device: BluetoothDevice = try {
            adapter.getRemoteDevice(address)
        } catch (_: Throwable) {
            _events.tryEmit(BluetoothEvent.ConnectionFailed(address, context.getString(R.string.bt_error_no_device_found)))
            return
        }

        _isConnecting.value = true
        _isConnected.value = false

        sppConnectJob?.cancel()
        sppConnectJob = scope.launch(Dispatchers.IO) {
            // Cooldown between attempts
            val since = SystemClock.elapsedRealtime() - lastDisconnectAtMs
            if (since in 1 until tuning.common.reconnectCooldownMs) {
                delay((tuning.common.reconnectCooldownMs - since).milliseconds)
            }

            safeCancelDiscovery(adapter)

            var attempt = 0
            while (isActive) {
                try {
                    LogManager.i(TAG, "Attempting SPP connection (attempt ${attempt + 1})")
                    val socket = serverScale?.let { acceptFromScale(adapter, device, address, it) }
                        ?: device.createRfcommSocketToServiceRecord(ScaleDeviceHandler.CLASSIC_DATA_UUID)
                    sppSocket = socket

                    // --- Connect with manual timeout guard ---
                    var connected = false
                    // Start a guard that closes the socket if connect takes too long
                    val guardJob = launch(Dispatchers.IO) {
                        val to = tuning.connectTimeoutMs
                        if (to > 0) {
                            delay(to.milliseconds)
                            if (!connected) {
                                LogManager.w(TAG, "Connect timeout reached ($to ms), closing socket")
                                // Force the connect() to abort by closing the socket
                                runCatching { socket.close() }
                            }
                        }
                    }

                    try {
                        if (serverScale == null) socket.connect() // blocking call; an accepted socket is already connected
                        connected = true
                        LogManager.i(TAG, "SPP connect() succeeded")
                    } finally {
                        guardJob.cancel()
                    }

                    // If connect failed, connect() would have thrown and we’d be in catch{}
                    sppIn = socket.inputStream
                    sppOut = socket.outputStream

                    // Small settle delay before wiring the handler
                    val settleDelay = maxOf(50L, tuning.interChunkDelayMs * 3)
                    delay(settleDelay.milliseconds)

                    _isConnecting.value = false
                    _isConnected.value = true

                    val name = safeDeviceName(device)
                    val addr = safeDeviceAddress(device)
                    LogManager.i(TAG, "Connected to device $name [$addr]")
                    _events.tryEmit(BluetoothEvent.Connected(name, addr))

                    handler.attach(sppTransport, appCallbacks, dataProvider, scope)
                    handler.handleConnected(selectedUser)

                    // Reader loop (idle-timeout via available()+delay)
                    sppReaderJob = launch(Dispatchers.IO) {
                        val buf = ByteArray(1024)
                        var lastRx = SystemClock.elapsedRealtime()
                        try {
                            while (isActive) {
                                val ins = sppIn ?: break
                                val avail = runCatching { ins.available() }.getOrDefault(0)

                                if (avail > 0) {
                                    val n = ins.read(buf, 0, min(buf.size, avail))
                                    if (n <= 0) break
                                    lastRx = SystemClock.elapsedRealtime()
                                    val payload = buf.copyOf(n)
                                    LogManager.d(TAG, "Received $n bytes from SPP ${payload.toHexPreview(24)}")
                                    handler.handleNotification(ScaleDeviceHandler.CLASSIC_DATA_UUID, payload)
                                } else {
                                    delay(50.milliseconds)
                                    val idle = SystemClock.elapsedRealtime() - lastRx
                                    if (readTimeoutMs > 0 && idle >= readTimeoutMs) {
                                        LogManager.w(TAG, "Read idle timeout reached, disconnecting")
                                        sppTransport.disconnect()
                                        break
                                    }
                                }
                            }
                        } catch (t: Throwable) {
                            LogManager.w(TAG, "SPP read error: ${t.message}", t)
                        } finally {
                            withContext(NonCancellable + Dispatchers.Main) {
                                val da = safeDeviceAddress(device)
                                LogManager.i(TAG, "Reader loop finished, emitting disconnect")
                                _events.tryEmit(BluetoothEvent.Disconnected(da, "SPP stream closed"))
                                lastDisconnectAtMs = SystemClock.elapsedRealtime()
                                cleanup()
                                doDisconnect()
                            }
                        }
                    }

                    // success → exit retry loop
                    break
                } catch (t: Throwable) {
                    if (t is CancellationException) throw t
                    runCatching { sppSocket?.close() }; sppSocket = null
                    ensureActive() // closing the socket on disconnect ends up here as an IOException
                    attempt++
                    LogManager.e(TAG, "SPP connect failed (attempt $attempt/${tuning.common.maxRetries}): ${t.message}", t)

                    if (serverScale == null && attempt <= tuning.common.maxRetries) {
                        _events.tryEmit(
                            BluetoothEvent.DeviceMessage(
                                context.getString(R.string.bt_info_reconnecting_try, attempt, tuning.common.maxRetries),
                                address
                            )
                        )
                        delay(tuning.common.retryBackoffMs.milliseconds)
                        safeCancelDiscovery(adapter)
                        continue
                    } else {
                        _events.tryEmit(BluetoothEvent.ConnectionFailed(address, t.message ?: "SPP connect failed"))
                        lastDisconnectAtMs = SystemClock.elapsedRealtime()
                        cleanup()
                        doDisconnect()
                        break
                    }
                }
            }
        }
    }


    override fun doDisconnect() {
        releaseSocket()
        runCatching { handler.handleDisconnected() }
        runCatching { handler.detach() }
        _isConnected.value = false
        _isConnecting.value = false
        lastDisconnectAtMs = SystemClock.elapsedRealtime()
    }

    override fun close() {
        releaseSocket()
        super.close()
    }

    // Also stops a connect still retrying, which would otherwise reopen the socket.
    private fun releaseSocket() {
        sppConnectJob?.cancel(); sppConnectJob = null
        sppReaderJob?.cancel(); sppReaderJob = null
        runCatching { sppIn?.close() };   sppIn = null
        runCatching { sppOut?.close() };  sppOut = null
        runCatching { sppSocket?.close() }; sppSocket = null
        runCatching { sppServer?.close() }; sppServer = null
    }

    /** Offers the service of [scale] and blocks until the scale at [address] connects to it. */
    @SuppressLint("MissingPermission")
    private suspend fun CoroutineScope.acceptFromScale(
        adapter: BluetoothAdapter, device: BluetoothDevice, address: String, scale: SppServerScale
    ): BluetoothSocket {
        pairIfNeeded(device, address, scale.sppPairingUuid)
        val server = adapter.listenUsingInsecureRfcommWithServiceRecord(SERVICE_NAME, scale.sppServerUuid)
        sppServer = server
        try {
            ensureActive()
            LogManager.i(TAG, "Waiting for the scale to connect")
            _isConnecting.value = false
            _events.tryEmit(BluetoothEvent.Listening(address))
            while (true) {
                val candidate = server.accept()
                if (candidate.remoteDevice.address.equals(address, ignoreCase = true)) return candidate
                LogManager.w(TAG, "Rejected a connection from another device")
                runCatching { candidate.close() }
            }
        } finally {
            runCatching { server.close() }
            sppServer = null
        }
    }

    /** Pairs over Bluetooth Classic, see [SppServerScale.sppPairingUuid]. Failing only warns the user. */
    @SuppressLint("MissingPermission")
    private suspend fun CoroutineScope.pairIfNeeded(device: BluetoothDevice, address: String, uuid: UUID) {
        if (device.bondState == BluetoothDevice.BOND_BONDED) return

        LogManager.i(TAG, "Scale is not paired, pairing over Bluetooth Classic")
        val link = device.createRfcommSocketToServiceRecord(uuid)
        sppSocket = link
        try {
            ensureActive()
            runCatching { link.connect() }
                .onFailure { LogManager.w(TAG, "Pairing connection failed: ${it.message}") }
            // The bond can complete slightly after connect() returns.
            withTimeoutOrNull(BOND_SETTLE_MS.milliseconds) {
                while (device.bondState == BluetoothDevice.BOND_BONDING) delay(BOND_POLL_MS.milliseconds)
            }
        } finally {
            runCatching { link.close() }
            sppSocket = null
        }
        ensureActive()

        if (device.bondState != BluetoothDevice.BOND_BONDED) {
            LogManager.w(TAG, "Scale is still not paired")
            _events.tryEmit(BluetoothEvent.DeviceMessage(context.getString(R.string.bt_scale_not_paired), address))
        }
    }

    // --- Transport exposed to the handler --------------------------------------------------------

    private val sppTransport = object : ScaleDeviceHandler.Transport {
        override fun setNotifyOn(service: UUID, characteristic: UUID) {
            // Not applicable for SPP: stream is always "notifying"
        }

        override fun write(service: UUID, characteristic: UUID, payload: ByteArray, withResponse: Boolean) {
            // RFCOMM is a stream; we still pace writes and chunk large payloads
            scope.launch(Dispatchers.IO) {
                writeMutex.withLock {
                    try {
                        LogManager.d(TAG, "Starting write of ${payload.size} bytes to SPP: ${payload.toHexPreview(24)}")
                        val chunk = maxOf(1, tuning.writeChunkBytes)
                        var i = 0
                        while (i < payload.size) {
                            val end = min(i + chunk, payload.size)
                            sppOut?.write(payload, i, end - i)
                            sppOut?.flush()
                            val writtenChunk = payload.copyOfRange(i, end)
                            LogManager.d(TAG, "Wrote chunk ${i / chunk + 1}: ${writtenChunk.toHexPreview(16)}")
                            i = end
                            if (i < payload.size && tuning.interChunkDelayMs > 0) {
                                delay(tuning.interChunkDelayMs.milliseconds)
                            }
                        }
                        LogManager.i(TAG, "Finished writing ${payload.size} bytes to SPP")
                    } catch (t: Throwable) {
                        LogManager.e(TAG, "SPP write failed: ${t.message}", t)
                        appCallbacks.onWarn(R.string.bt_warn_write_failed_status,"SPP",t.message ?: "write failed")
                    }
                }
            }
        }

        override fun read(service: UUID, characteristic: UUID) {
            // Not applicable for SPP; reads are handled by the continuous reader loop
        }

        override fun disconnect() {
            doDisconnect()
        }

        override fun getPeripheral(): BluetoothPeripheral? = null

        override fun hasCharacteristic(
            service: UUID,
            characteristic: UUID
        ): Boolean {
            // Not applicable for SPP
            return false
        }
    }

    // --- Helpers with defensive permission handling ---------------------------------------------

    @SuppressLint("MissingPermission")
    private fun safeCancelDiscovery(adapter: BluetoothAdapter) {
        try {
            if (adapter.isDiscovering) adapter.cancelDiscovery()
        } catch (se: SecurityException) {
            LogManager.w(TAG, "cancelDiscovery blocked by missing permission", se)
        }
    }

    @SuppressLint("MissingPermission")
    private fun safeDeviceName(device: BluetoothDevice): String =
        try { device.name } catch (_: SecurityException) { null } ?: "Unknown"

    @SuppressLint("MissingPermission")
    private fun safeDeviceAddress(device: BluetoothDevice): String =
        try { device.address } catch (_: SecurityException) { "unknown" }
}
