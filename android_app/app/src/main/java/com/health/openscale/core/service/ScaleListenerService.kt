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

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.health.openscale.MainActivity
import com.health.openscale.R
import com.health.openscale.core.utils.LogManager
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Runs [BackgroundScaleListener] while the app is closed; stops itself when it is not wanted. */
@AndroidEntryPoint
class ScaleListenerService : Service() {

    @Inject lateinit var listener: BackgroundScaleListener

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            ServiceCompat.startForeground(
                this, NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            )
        } catch (e: Exception) {
            // Not allowed right now, e.g. Bluetooth permission revoked. Opening the app starts it again.
            LogManager.e(TAG, "Could not start listening in the background: ${e.message}", e)
            stopSelf()
            return START_NOT_STICKY
        }
        if (job?.isActive != true) {
            job = scope.launch {
                LogManager.i(TAG, "Listening in the background")
                listener.run()
                LogManager.i(TAG, "Background listening ended")
                stopSelf()
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun notification() = NotificationCompat.Builder(this, CHANNEL_ID)
        .also {
            NotificationManagerCompat.from(this).createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID, getString(R.string.background_listening_title), NotificationManager.IMPORTANCE_LOW
                )
            )
        }
        .setSmallIcon(R.drawable.ic_notification_foreground)
        .setContentText(getString(R.string.background_listening_notification))
        .setContentIntent(
            PendingIntent.getActivity(
                this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
            )
        )
        .setOngoing(true)
        .setSilent(true)
        .build()

    companion object {
        private const val TAG = "ScaleListenerService"
        private const val CHANNEL_ID = "scale_listener"
        private const val NOTIFICATION_ID = 1002

        /** Only allowed while the app is visible, or right after boot or an app update. */
        fun start(context: Context) {
            runCatching { ContextCompat.startForegroundService(context, Intent(context, ScaleListenerService::class.java)) }
                .onFailure { LogManager.w(TAG, "Background listening not started: ${it.message}", it) }
        }
    }
}
