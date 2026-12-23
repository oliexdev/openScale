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

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.core.content.getSystemService
import com.health.openscale.R
import com.health.openscale.core.bluetooth.BluetoothEvent
import com.health.openscale.core.bluetooth.data.ScaleUser
import com.health.openscale.core.facade.MeasurementFacade
import com.health.openscale.core.facade.SettingsFacade
import com.health.openscale.core.facade.UserFacade
import com.health.openscale.core.utils.LogManager
import com.welie.blessed.BluetoothPeripheral
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import kotlin.time.Duration.Companion.milliseconds

/**
 * Bluetooth Classic adapter for scales that connect to the phone, instead of the other way round.
 *
 * It offers the RFCOMM service named by [ScaleDeviceHandler.classicServiceUuid] and waits until the
 * paired scale connects, which it does by itself after a weigh-in. Bytes then flow to the handler
 * exactly as with [SppScaleAdapter]. One session per [connect]; waiting ends when the user
 * disconnects.
 */
class SppServerScaleAdapter(
    context: Context,
    settingsFacade: SettingsFacade,
    measurementFacade: MeasurementFacade,
    userFacade: UserFacade,
    handler: ScaleDeviceHandler,
) : ModernScaleAdapter(context, settingsFacade, measurementFacade, userFacade, handler) {

    private companion object {
        const val SERVICE_NAME = "openScale"
        const val IDLE_TIMEOUT_MS = 15_000L
        const val BOND_SETTLE_MS = 10_000L
        const val BOND_POLL_MS = 250L
        const val HEARTBEAT_MS = 30_000L

        fun hex(bytes: ByteArray, n: Int = bytes.size) = bytes.take(n).joinToString(" ") { "%02x".format(it) }
    }

    private val writeMutex = Mutex()
    private var sessionJob: Job? = null
    @Volatile private var server: BluetoothServerSocket? = null
    @Volatile private var socket: BluetoothSocket? = null
    @Volatile private var lastRxMs = 0L

    override fun doConnect(address: String, selectedUser: ScaleUser) {
        val uuid = handler.classicServiceUuid
        val adapter = context.getSystemService<BluetoothManager>()?.adapter
        if (uuid == null || adapter == null) {
            _isConnecting.value = false
            _events.tryEmit(BluetoothEvent.ConnectionFailed(address, context.getString(R.string.bt_error_no_bluetooth_adapter)))
            return
        }
        releaseSockets()
        sessionJob = scope.launch(Dispatchers.IO) {
            var reason = "session finished"
            val watcher = watchDevice(address)
            var heartbeat: Job? = null
            try {
                describe(adapter, address, "Starting")
                pairIfNeeded(adapter, address)
                if (!isActive) return@launch
                @SuppressLint("MissingPermission")
                val listening = adapter.listenUsingInsecureRfcommWithServiceRecord(SERVICE_NAME, uuid)
                server = listening
                if (!isActive) return@launch
                LogManager.i(TAG, "Waiting for the scale to connect")
                LogManager.d(TAG, "Offering service $uuid as \"$SERVICE_NAME\"")
                _isConnecting.value = false
                _events.tryEmit(BluetoothEvent.Listening(address))
                val since = SystemClock.elapsedRealtime()
                heartbeat = scope.launch {
                    while (isActive) {
                        delay(HEARTBEAT_MS.milliseconds)
                        describe(adapter, address, "Still waiting after ${(SystemClock.elapsedRealtime() - since) / 1000} s")
                    }
                }

                val link = acceptFrom(listening, address)
                heartbeat.cancel()
                socket = link
                // One scale, one session: stop offering the service while it is connected.
                runCatching { listening.close() }
                if (!isActive) return@launch
                runSession(link, address, selectedUser)
            } catch (t: Throwable) {
                // Closing a socket is how both sides end a session, so this is the normal exit too.
                reason = t.message ?: reason
                LogManager.d(TAG, "Session ended: $reason")
            } finally {
                heartbeat?.cancel()
                watcher?.let { runCatching { context.unregisterReceiver(it) } }
                releaseSockets()
                runCatching { handler.handleDisconnected() }
                runCatching { handler.detach() }
                cleanup()
                lastDisconnectAtMs = SystemClock.elapsedRealtime()
                _events.tryEmit(BluetoothEvent.Disconnected(address, reason))
            }
        }
    }

    /** One debug line with everything Android knows about the scale's pairing. */
    @SuppressLint("MissingPermission")
    private fun describe(adapter: BluetoothAdapter, address: String, what: String) = runCatching {
        val device = adapter.getRemoteDevice(address)
        LogManager.d(
            TAG,
            "$what: bluetooth=${adapter.isEnabled} state=${adapter.state} bond=${device.bondState} " +
                "type=${device.type} class=${device.bluetoothClass} name=${device.name} " +
                "uuids=${device.uuids?.joinToString()} bondedTotal=${adapter.bondedDevices.size}"
        )
    }.onFailure { LogManager.w(TAG, "$what: cannot read the device state: ${it.message}") }

    /** Logs what Android reports about the scale (pairing steps, link up and down) during a session. */
    private fun watchDevice(address: String): BroadcastReceiver? {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                val device = IntentCompat.getParcelableExtra(intent, BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                if (device != null && !device.address.equals(address, ignoreCase = true)) return
                val extras = intent.extras?.let { e ->
                    e.keySet().filter { it != BluetoothDevice.EXTRA_DEVICE }.joinToString { k ->
                        @Suppress("DEPRECATION") val v = e.get(k)
                        "${k.substringAfterLast('.')}=${if (v is Array<*>) v.joinToString() else v}"
                    }
                }
                LogManager.d(TAG, "Android: ${intent.action?.substringAfterLast('.')} $extras")
            }
        }
        val filter = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
            addAction(BluetoothDevice.ACTION_PAIRING_REQUEST)
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            addAction(BluetoothDevice.ACTION_UUID)
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
        }
        return runCatching {
            ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
            receiver
        }.onFailure { LogManager.w(TAG, "Cannot watch the scale's Bluetooth state: ${it.message}") }.getOrNull()
    }

    /**
     * Pairs the scale over Bluetooth Classic if it is not paired yet. A dual-mode scale may get paired
     * over LE from Android's settings, which fails or is useless here; a secure RFCOMM connection
     * always pairs over Classic. Failing is not fatal: waiting goes on, and the user is told.
     */
    @SuppressLint("MissingPermission")
    private suspend fun pairIfNeeded(adapter: BluetoothAdapter, address: String) {
        val uuid = handler.classicPairingUuid ?: return
        val device = adapter.getRemoteDevice(address)
        if (device.bondState == BluetoothDevice.BOND_BONDED) return
        LogManager.i(TAG, "Scale is not paired, pairing over Bluetooth Classic")
        runCatching { adapter.cancelDiscovery() }
        val link = device.createRfcommSocketToServiceRecord(uuid)
        socket = link
        val started = SystemClock.elapsedRealtime()
        runCatching { link.connect() }
            .onSuccess { LogManager.d(TAG, "Pairing connection opened after ${SystemClock.elapsedRealtime() - started} ms") }
            .onFailure { LogManager.w(TAG, "Pairing connection ended after ${SystemClock.elapsedRealtime() - started} ms: $it") }
        // The bond can complete slightly after the connection attempt returns.
        withTimeoutOrNull(BOND_SETTLE_MS.milliseconds) {
            while (device.bondState == BluetoothDevice.BOND_BONDING) delay(BOND_POLL_MS.milliseconds)
        }
        runCatching { link.close() }
        socket = null
        describe(adapter, address, "After pairing")
        if (device.bondState == BluetoothDevice.BOND_BONDED) {
            LogManager.i(TAG, "Scale paired")
        } else {
            LogManager.w(TAG, "Scale is still not paired (state ${device.bondState})")
            _events.tryEmit(BluetoothEvent.DeviceMessage(context.getString(R.string.bt_scale_not_paired), address))
        }
    }

    /** Blocks until the scale at [address] connects; anything else is turned away. */
    private fun acceptFrom(listening: BluetoothServerSocket, address: String): BluetoothSocket {
        while (true) {
            val candidate = listening.accept()
            LogManager.d(TAG, "Incoming connection from ${candidate.remoteDevice.address}")
            if (candidate.remoteDevice.address.equals(address, ignoreCase = true)) return candidate
            LogManager.w(TAG, "Rejected a connection from another device")
            runCatching { candidate.close() }
        }
    }

    private fun runSession(link: BluetoothSocket, address: String, user: ScaleUser) {
        @SuppressLint("MissingPermission")
        val name = runCatching { link.remoteDevice.name }.getOrNull() ?: "Unknown"
        LogManager.i(TAG, "$name connected")
        _isConnected.value = true
        _events.tryEmit(BluetoothEvent.Connected(name, address))

        lastRxMs = SystemClock.elapsedRealtime()
        // read() has no timeout; closing the socket is the only way to end a silent session.
        val watchdog = scope.launch {
            while (isActive) {
                delay(1_000.milliseconds)
                if (SystemClock.elapsedRealtime() - lastRxMs >= IDLE_TIMEOUT_MS) {
                    LogManager.w(TAG, "Scale went silent, closing the link")
                    runCatching { link.close() }
                    break
                }
            }
        }
        try {
            handler.attach(transport, appCallbacks, dataProvider, scope)
            handler.handleConnected(user)
            val buffer = ByteArray(1024)
            while (true) {
                val n = link.inputStream.read(buffer)
                if (n < 0) break
                LogManager.d(TAG, "RX $n bytes: ${hex(buffer, n)}")
                lastRxMs = SystemClock.elapsedRealtime()
                handler.handleNotification(ScaleDeviceHandler.CLASSIC_DATA_UUID, buffer.copyOf(n))
            }
        } finally {
            watchdog.cancel()
        }
    }

    override fun doDisconnect() {
        // The session coroutine wakes up from accept()/read() and does the rest of the teardown.
        releaseSockets()
    }

    override fun close() {
        releaseSockets()
        sessionJob?.cancel()
        super.close()
    }

    private fun releaseSockets() {
        runCatching { server?.close() }; server = null
        runCatching { socket?.close() }; socket = null
    }

    private val transport = object : ScaleDeviceHandler.Transport {
        override fun write(service: UUID, characteristic: UUID, payload: ByteArray, withResponse: Boolean) {
            val link = socket ?: return
            scope.launch(Dispatchers.IO) {
                writeMutex.withLock {
                    LogManager.d(TAG, "TX ${payload.size} bytes: ${hex(payload)}")
                    runCatching {
                        link.outputStream.write(payload)
                        link.outputStream.flush()
                    }.onFailure { t ->
                        LogManager.e(TAG, "Write failed: ${t.message}", t)
                        appCallbacks.onWarn(R.string.bt_warn_write_failed_status, "SPP", t.message ?: "write failed")
                    }
                }
            }
        }

        override fun disconnect() = doDisconnect()

        // GATT only; a byte stream has no characteristics.
        override fun setNotifyOn(service: UUID, characteristic: UUID) = Unit
        override fun read(service: UUID, characteristic: UUID) = Unit
        override fun getPeripheral(): BluetoothPeripheral? = null
        override fun hasCharacteristic(service: UUID, characteristic: UUID): Boolean = false
    }
}
