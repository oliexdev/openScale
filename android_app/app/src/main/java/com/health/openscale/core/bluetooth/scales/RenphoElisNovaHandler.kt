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

import com.health.openscale.R
import com.health.openscale.core.bluetooth.data.ScaleMeasurement
import com.health.openscale.core.bluetooth.data.ScaleUser
import com.health.openscale.core.bluetooth.libs.RenphoElisNovaLib
import com.health.openscale.core.data.ActivityLevel
import com.health.openscale.core.data.Kg
import com.health.openscale.core.data.MeasurementType
import com.health.openscale.core.data.Ohm
import com.health.openscale.core.data.Percent
import com.health.openscale.core.service.ScannedDeviceInfo
import java.time.ZoneId
import java.util.Date
import java.util.UUID

/**
 * Handler for the RENPHO Elis Nova (model and BLE name R-MSB04). Protocol: [RenphoElisNovaLib].
 *
 * On connect it subscribes to 0x2A10 (live weight) and 0x2A12 (results), sets the scale's
 * clock and sends the user's profile, which the scale uses to compute body fat and muscle.
 * Every 0x35 (live) or 0x36 (stored) result is published and then acked; the ack is sent
 * after publishing because it probably tells the scale to drop its stored copy.
 *
 * Must come before [ESCS20MHandler] in the handler list: that handler claims any device
 * advertising 0x1A10, which this scale does, but speaks a different command set.
 */
class RenphoElisNovaHandler : ScaleDeviceHandler() {

    companion object {
        private val CAPS = setOf(
            DeviceCapability.BODY_COMPOSITION,
            DeviceCapability.TIME_SYNC,
            DeviceCapability.USER_SYNC,
            DeviceCapability.LIVE_WEIGHT_STREAM,
        )
        private val SUPPORT = DeviceSupport(
            id = "renpho.r-msb04",
            displayName = "RENPHO Elis Nova (R-MSB04)",
            capabilities = CAPS,
            implemented = CAPS,
            linkMode = LinkMode.CONNECT_GATT,
        )

        /** Scale events the vendor app acks (0x30 status, 0x37 unknown). */
        private val ACKED_EVENTS = setOf(0x30, 0x37)

        // The vendor app's athlete mode; openScale has no separate flag, so the two top activity levels map to it.
        private val ATHLETE_LEVELS = setOf(ActivityLevel.HEAVY, ActivityLevel.EXTREME)
    }

    override val models = listOf(SUPPORT)

    private val service: UUID = uuid16(0x1A10)
    private val chrLiveWeight: UUID = uuid16(0x2A10)
    private val chrCommand: UUID = uuid16(0x2A11)
    private val chrEvents: UUID = uuid16(0x2A12)

    private var lib = RenphoElisNovaLib()
    private var txSeq = 0

    override fun supportFor(device: ScannedDeviceInfo): DeviceSupport? =
        if (device.name.trim().equals("R-MSB04", ignoreCase = true)) SUPPORT else null

    override fun onConnected(user: ScaleUser) {
        lib = RenphoElisNovaLib()
        txSeq = 0
        setNotifyOn(service, chrLiveWeight)
        setNotifyOn(service, chrEvents)
        send(RenphoElisNovaLib.buildTimeSync(nextSeq(), System.currentTimeMillis() / 1000))
        sendProfile(user, user.initialWeight)
        userInfo(R.string.bt_info_step_on_scale)
    }

    override fun onNotification(characteristic: UUID, data: ByteArray, user: ScaleUser) {
        when (val msg = lib.feed(data)) {
            is RenphoElisNovaLib.LiveWeight ->
                userInfo(R.string.bluetooth_scale_info_measuring_weight, msg.weightKg)

            is RenphoElisNovaLib.Result -> {
                publish(toMeasurement(msg, user))
                send(RenphoElisNovaLib.buildAck(msg.cmd, msg.seq))
                // The app re-sends the profile with the new weight after every result.
                sendProfile(user, msg.weightKg)
            }

            is RenphoElisNovaLib.Event -> if (msg.cmd in ACKED_EVENTS) {
                send(RenphoElisNovaLib.buildAck(msg.cmd, msg.seq))
            }

            null -> logD("ignored packet ${data.toHexPreview(20)}")
        }
    }

    /**
     * Turn a scale result into the measurement openScale stores.
     *
     * Decide which fields to keep and what a value of 0 means: the scale cannot measure
     * impedance through socks, and fat/muscle then come back as 0. Stored records (0x36)
     * happened [RenphoElisNovaLib.Result.secondsAgo] seconds before now.
     */
    private fun toMeasurement(r: RenphoElisNovaLib.Result, user: ScaleUser): ScaleMeasurement {
        return ScaleMeasurement(
            userId = user.id,
            dateTime = r.secondsAgo?.let { Date(System.currentTimeMillis() - it * 1000) }
        ).apply {
            this[MeasurementType.WEIGHT] = Kg(r.weightKg)
            this[MeasurementType.IMPEDANCE] = Ohm(r.impedanceOhm.toFloat())
            this[MeasurementType.BODY_FAT] = Percent(r.fatPercent)
            this[MeasurementType.MUSCLE] = Percent(r.musclePercent)
        }
    }

    private fun sendProfile(user: ScaleUser, refWeightKg: Float) {
        val birthday = user.birthday.toInstant().atZone(ZoneId.systemDefault()).toLocalDate()
        RenphoElisNovaLib.buildProfile(
            seq = nextSeq(),
            isMale = user.gender.isMale(),
            birthday = birthday,
            heightCm = user.bodyHeight,
            refWeightKg = refWeightKg,
            athlete = user.activityLevel in ATHLETE_LEVELS,
        ).forEach(::send)
    }

    private fun send(packet: ByteArray) = writeTo(service, chrCommand, packet)

    private fun nextSeq(): Int = txSeq++ and 0xFF
}
