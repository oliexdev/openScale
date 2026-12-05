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

import android.companion.AssociationInfo
import android.companion.CompanionDeviceService
import android.companion.DevicePresenceEvent
import android.os.Build
import com.health.openscale.core.utils.LogManager

/**
 * Bound by the system when the associated scale starts or stops advertising nearby.
 * On "appeared" it hands over to [AutoRecordService], which reads the measurement.
 */
class ScalePresenceService : CompanionDeviceService() {
    private val TAG = "ScalePresenceService"

    private fun onScaleAppeared(address: String?) {
        if (!AutoRecord.isEnabled(this)) return
        if (address != null && !AutoRecord.isWatched(this, address)) return
        LogManager.i(TAG, "Scale appeared ($address) -> starting auto-record")
        AutoRecordService.start(this)
    }

    // Android 16+ delivers both the new presence event and the legacy callback; use only one.
    override fun onDevicePresenceEvent(event: DevicePresenceEvent) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA && event.event == DevicePresenceEvent.EVENT_BLE_APPEARED) {
            onScaleAppeared(null)
        }
    }

    @Deprecated("Deprecated in API 36")
    override fun onDeviceAppeared(associationInfo: AssociationInfo) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) return
        onScaleAppeared(associationInfo.deviceMacAddress?.toString())
    }

    @Deprecated("Deprecated in API 33")
    override fun onDeviceAppeared(address: String) {
        onScaleAppeared(address)
    }
}
