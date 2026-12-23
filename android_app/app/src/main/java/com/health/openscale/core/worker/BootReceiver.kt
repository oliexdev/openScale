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
package com.health.openscale.core.worker

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.health.openscale.core.service.BackgroundScaleListener
import com.health.openscale.core.service.ScaleListenerService
import com.health.openscale.core.usecase.AutoBackupUseCases
import com.health.openscale.core.usecase.ReminderUseCase
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * BootReceiver – ensures reminders are rescheduled after a device reboot, and that background
 * listening for the scale resumes after a reboot or an app update.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            val pending = goAsync()
            val listenerContext = context.applicationContext
            CoroutineScope(Dispatchers.Default).launch {
                try {
                    val listener = EntryPointAccessors
                        .fromApplication(listenerContext, BootReceiverEntryPoint::class.java)
                        .backgroundScaleListener()
                    if (listener.wanted.first()) ScaleListenerService.start(listenerContext)
                } finally {
                    pending.finish()
                }
            }
        }
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            val appContext = context.applicationContext
            val entryPoint = EntryPointAccessors.fromApplication(appContext, BootReceiverEntryPoint::class.java)
            val reminderUseCase = entryPoint.reminderUseCase()
            val autoBackupUseCases = entryPoint.autoBackupUseCases()

            CoroutineScope(Dispatchers.Default).launch {
                reminderUseCase.rescheduleNext()
                autoBackupUseCases.refreshSchedule()
            }
        }
    }
}

@EntryPoint
@InstallIn(SingletonComponent::class)
interface BootReceiverEntryPoint {
    fun reminderUseCase(): ReminderUseCase
    fun autoBackupUseCases(): AutoBackupUseCases
    fun backgroundScaleListener(): BackgroundScaleListener
}