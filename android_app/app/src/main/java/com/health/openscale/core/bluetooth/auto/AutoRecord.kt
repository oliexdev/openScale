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

import android.annotation.SuppressLint
import android.bluetooth.le.ScanFilter
import android.companion.AssociationInfo
import android.companion.AssociationRequest
import android.companion.BluetoothLeDeviceFilter
import android.companion.CompanionDeviceManager
import android.companion.ObservingDevicePresenceRequest
import android.content.Context
import android.content.IntentSender
import android.os.Build
import androidx.core.content.edit
import com.health.openscale.core.utils.LogManager
import java.util.concurrent.Executor

/**
 * Background auto-record: the phone's companion-device service watches for the saved scale and
 * wakes openScale whenever the scale starts advertising (i.e. someone steps on it), so a
 * measurement is recorded without opening the app.
 *
 * State lives in its own SharedPreferences because [ScalePresenceService] reads it synchronously.
 */
object AutoRecord {
    private const val TAG = "AutoRecord"
    private const val PREFS = "auto_record"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_ADDRESS = "address"
    private const val KEY_ASSOCIATION_ID = "association_id"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun isEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_ENABLED, false)

    fun address(context: Context): String? = prefs(context).getString(KEY_ADDRESS, null)

    private fun cdm(context: Context): CompanionDeviceManager? =
        context.getSystemService(CompanionDeviceManager::class.java)

    /** Existing association for [address], if the user already approved it once. */
    fun findAssociation(context: Context, address: String): AssociationInfo? =
        cdm(context)?.myAssociations?.firstOrNull {
            it.deviceMacAddress?.toString().equals(address, ignoreCase = true)
        }

    /**
     * Asks the system to associate the scale with openScale. The system shows a one-time
     * confirmation dialog through [onPending]; the scale must be advertising (awake) meanwhile.
     */
    fun associate(
        context: Context,
        address: String,
        executor: Executor,
        onPending: (IntentSender) -> Unit,
        onCreated: (AssociationInfo) -> Unit,
        onFailure: (String) -> Unit,
    ) {
        val manager = cdm(context) ?: return onFailure("Companion device service unavailable")
        val filter = BluetoothLeDeviceFilter.Builder()
            .setScanFilter(ScanFilter.Builder().setDeviceAddress(address.uppercase()).build())
            .build()
        val request = AssociationRequest.Builder()
            .addDeviceFilter(filter)
            .setSingleDevice(true)
            .build()
        manager.associate(request, executor, object : CompanionDeviceManager.Callback() {
            override fun onAssociationPending(intentSender: IntentSender) = onPending(intentSender)
            override fun onAssociationCreated(associationInfo: AssociationInfo) = onCreated(associationInfo)
            override fun onFailure(error: CharSequence?) = onFailure(error?.toString() ?: "unknown error")
        })
    }

    /** Starts watching for the associated scale and remembers that auto-record is on. */
    @SuppressLint("MissingPermission")
    fun enable(context: Context, info: AssociationInfo) {
        val manager = cdm(context) ?: return
        val address = info.deviceMacAddress?.toString() ?: return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
                manager.startObservingDevicePresence(
                    ObservingDevicePresenceRequest.Builder().setAssociationId(info.id).build()
                )
            } else {
                @Suppress("DEPRECATION")
                manager.startObservingDevicePresence(address)
            }
        } catch (e: Exception) {
            LogManager.e(TAG, "startObservingDevicePresence failed", e)
            return
        }
        prefs(context).edit {
            putBoolean(KEY_ENABLED, true)
            putString(KEY_ADDRESS, address)
            putInt(KEY_ASSOCIATION_ID, info.id)
        }
        LogManager.i(TAG, "Auto-record enabled for $address (association ${info.id})")
    }

    /** Stops watching and drops the association so no stale wake-ups remain. */
    @SuppressLint("MissingPermission")
    fun disable(context: Context) {
        val manager = cdm(context)
        val address = address(context)
        val id = prefs(context).getInt(KEY_ASSOCIATION_ID, -1)
        if (manager != null) {
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA && id >= 0) {
                    manager.stopObservingDevicePresence(
                        ObservingDevicePresenceRequest.Builder().setAssociationId(id).build()
                    )
                } else if (address != null) {
                    @Suppress("DEPRECATION")
                    manager.stopObservingDevicePresence(address)
                }
            }
            if (id >= 0) runCatching { manager.disassociate(id) }
        }
        prefs(context).edit { clear() }
        LogManager.i(TAG, "Auto-record disabled")
    }

    /** True if [address] is the scale auto-record is watching. */
    fun isWatched(context: Context, address: String?): Boolean =
        isEnabled(context) && address != null && address.equals(address(context), ignoreCase = true)
}
