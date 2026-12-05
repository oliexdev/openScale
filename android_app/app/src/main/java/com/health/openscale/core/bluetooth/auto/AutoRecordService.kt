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
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <https://www.gnu.org/licenses/>.
 */
package com.health.openscale.core.bluetooth.auto

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.health.openscale.MainActivity
import com.health.openscale.R
import com.health.openscale.core.data.ConnectionStatus
import com.health.openscale.core.facade.BluetoothFacade
import com.health.openscale.core.utils.LogManager
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import kotlin.time.Duration.Companion.seconds

/**
 * Short-lived foreground service: connects to the saved scale exactly like tapping the
 * Bluetooth button, waits for the measurement to be stored, posts a "saved" notification
 * and stops.
 */
@AndroidEntryPoint
class AutoRecordService : Service() {
    companion object {
        private const val TAG = "AutoRecordService"
        private const val CHANNEL_PROGRESS = "auto_record_progress"
        private const val CHANNEL_RESULT = "auto_record_result"
        private const val NOTIFICATION_PROGRESS = 2001
        private const val NOTIFICATION_RESULT = 2002

        fun start(context: Context) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, AutoRecordService::class.java))
            } catch (e: Exception) {
                LogManager.e(TAG, "Could not start auto-record service", e)
            }
        }
    }

    @Inject lateinit var bluetoothFacade: BluetoothFacade

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var sessionJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        createChannels()
        startForeground(
            NOTIFICATION_PROGRESS,
            NotificationCompat.Builder(this, CHANNEL_PROGRESS)
                .setSmallIcon(R.drawable.ic_notification_foreground)
                .setContentTitle(getString(R.string.auto_record_reading_scale))
                .setOngoing(true)
                .setSilent(true)
                .build(),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        )
        if (sessionJob?.isActive != true) sessionJob = scope.launch { runSession() }
        return START_NOT_STICKY
    }

    private suspend fun runSession() {
        val busy = setOf(
            ConnectionStatus.CONNECTING, ConnectionStatus.CONNECTED,
            ConnectionStatus.BROADCAST_LISTENING, ConnectionStatus.DISCONNECTING
        )
        try {
            if (!bluetoothFacade.isBluetoothEnabled()) {
                LogManager.w(TAG, "Bluetooth is off; nothing to do")
                return
            }
            if (bluetoothFacade.connectionStatus.value in busy) {
                LogManager.i(TAG, "A scale session is already running (app open?); not interfering")
                return
            }

            // Keep the saved-device flow hot: it is lazily shared and empty without a subscriber.
            val keepAlive = scope.launch { bluetoothFacade.savedDevice.collect { } }
            val resultWatcher = scope.launch {
                bluetoothFacade.snackbarEventsFromConnector.collect { ev ->
                    val isSaved = ev.messageResId == R.string.bluetooth_connector_measurement_saved ||
                            ev.messageResId == R.string.saved_measurements_message
                    if (isSaved) {
                        val text = ev.message ?: getString(ev.messageResId!!, *ev.messageFormatArgs.toTypedArray())
                        notifyResult(text)
                    }
                }
            }

            val device = withTimeoutOrNull(5.seconds) {
                bluetoothFacade.savedDevice.first { it != null }
            }
            if (device == null) {
                LogManager.w(TAG, "No saved scale; auto-record cannot run")
                keepAlive.cancel(); resultWatcher.cancel()
                return
            }

            bluetoothFacade.connectToSavedDevice()

            val finished = withTimeoutOrNull(120.seconds) {
                bluetoothFacade.connectionStatus.first { it in busy }
                bluetoothFacade.connectionStatus.first {
                    it == ConnectionStatus.DISCONNECTED || it == ConnectionStatus.FAILED
                }
            }
            if (finished == null) {
                LogManager.w(TAG, "Auto-record session timed out; disconnecting")
                bluetoothFacade.disconnect()
            }
            // The "saved" event is debounced by the connector; give it time to arrive.
            delay(2.seconds)
            keepAlive.cancel(); resultWatcher.cancel()
        } catch (e: Exception) {
            LogManager.e(TAG, "Auto-record session failed", e)
        } finally {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun notifyResult(text: String) {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED) return
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = NotificationCompat.Builder(this, CHANNEL_RESULT)
            .setSmallIcon(R.drawable.ic_notification_foreground)
            .setContentTitle(getString(R.string.auto_record_saved_title))
            .setContentText(text)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        NotificationManagerCompat.from(this).notify(NOTIFICATION_RESULT, n)
    }

    private fun createChannels() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_PROGRESS, getString(R.string.auto_record_channel_progress), NotificationManager.IMPORTANCE_LOW)
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_RESULT, getString(R.string.auto_record_channel_result), NotificationManager.IMPORTANCE_DEFAULT)
        )
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
