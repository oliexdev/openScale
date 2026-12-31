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
 */
package com.health.openscale.core.bluetooth.scales

import android.bluetooth.BluetoothGattCharacteristic
import com.health.openscale.core.bluetooth.data.ScaleUser
import com.health.openscale.core.service.ScannedDeviceInfo
import java.util.Locale
import java.util.UUID

/**
 * ## DebugGattHandler
 *
 * A pure **inspection** handler that:
 *
 * - Only activates while developer mode is enabled in the Bluetooth settings; it is not part of
 *   the handler registry and never claims a device on its own.
 * - On connect, **dumps the full GATT table** (all services and characteristics) by
 *   asking the adapter/transport for the current `BluetoothPeripheral`.
 * - Optionally performs a few safe reads/subscriptions on common services to trigger
 *   some traffic (helpful to verify notifications).
 * - Logs **every incoming notification** with a compact hex & ASCII preview.
 *
 * This handler **never publishes measurements** and is intended solely for diagnostics.
 *
 * ### Adapter requirement
 * The adapter/transport must expose `debugGetPeripheral(): BluetoothPeripheral?`.
 * In `GattScaleAdapter`, implement it by returning the current `BluetoothPeripheral`.
 *
 * ### Why this lives here
 * We keep all formatting, pretty-printing, and logging **inside this handler**, while
 * the adapter stays minimal and unopinionated.
 */
class DebugGattHandler : ScaleDeviceHandler() {

    companion object {
        /**
         * The support descriptor this handler runs with. Exposed because the handler is no longer
         * part of the registry: [com.health.openscale.core.bluetooth.ScaleFactory] instantiates it
         * directly when developer mode is on and needs the descriptor to pick the adapter.
         */
        val SUPPORT = DeviceSupport(
            id = "debug.gatt",
            displayName = "Debug",
            capabilities = emptySet(),   // no functional features
            implemented = emptySet(),
            tuningProfile = TuningProfile.Balanced,
            linkMode = LinkMode.CONNECT_GATT
        )
    }

    override val models = listOf(SUPPORT)

    /**
     * Never claims a device by itself. Developer mode is a separate setting
     * ([com.health.openscale.core.facade.SettingsFacade.developerModeEnabled]); routing it through
     * the device name used to overwrite the saved scale's identity, which silently broke the
     * pairing (issue #1478).
     */
    override fun supportFor(device: ScannedDeviceInfo): DeviceSupport? = null

    /**
     * On connect:
     * 1) Dump the **entire** GATT service/characteristic tree.
     * 2) Optionally poke a few common characteristics (best-effort).
     * 3) Subscribe to every characteristic that can notify or indicate (best-effort; errors are logged).
     */
    override fun onConnected(user: ScaleUser) {
        logD("Connected in Debug mode. Dumping full GATT services/characteristics…")
        dumpAllGatt()

        // --- Optional sanity probes (best-effort; they can fail silently) -----
        // Generic Access: Device Name
        readSafe(uuid16(0x1800), uuid16(0x2A00))
        // Device Information: Manufacturer / Model / FW / SW
        readSafe(uuid16(0x180A), uuid16(0x2A29))
        readSafe(uuid16(0x180A), uuid16(0x2A24))
        readSafe(uuid16(0x180A), uuid16(0x2A26))
        readSafe(uuid16(0x180A), uuid16(0x2A28))
        // Battery Level
        readSafe(uuid16(0x180F), uuid16(0x2A19))

        // Unknown scales mostly send on their own characteristics, so listen to all that can send.
        val sends = BluetoothGattCharacteristic.PROPERTY_NOTIFY or BluetoothGattCharacteristic.PROPERTY_INDICATE
        getPeripheral()?.services.orEmpty()
            .filter { it.uuid != uuid16(0x1801) } // Generic Attribute: belongs to the Bluetooth stack
            .flatMap { it.characteristics.orEmpty() }
            .filter { it.properties and sends != 0 }
            .forEach { setNotifySafe(it.service.uuid, it.uuid) }

        logD("Debug handler armed. Incoming NOTIFY frames will be logged; no data is stored.")
    }

    /**
     * Every incoming notification is logged in a concise form:
     * - Pretty UUID (16-bit when possible)
     * - Hex preview (up to 64 bytes)
     * - ASCII preview (non-printables as '?')
     */
    override fun onNotification(characteristic: UUID, data: ByteArray, user: ScaleUser) {
        val hex = data.toHexPreview(64)
        val ascii = data.toAsciiPreview(64)
        logD("NOTIFY chr=${prettyUuid(characteristic)}  $hex  ascii=$ascii")
    }

    // ---------------------------------------------------------------------------------------------
    // Dump utilities
    // ---------------------------------------------------------------------------------------------

    /**
     * Dump all discovered GATT services and their characteristics (with property flags).
     * Uses the transport's `debugGetPeripheral()` hook to access the raw peripheral.
     */
    private fun dumpAllGatt() {
        val peripheral = getPeripheral()
        if (peripheral == null) {
            logD("No peripheral available yet (transport.debugGetPeripheral() returned null).")
            return
        }

        val services = peripheral.services
        logD("=== GATT Service Dump BEGIN ===")
        if (services.isEmpty()) {
            logD( "(no services)")
            logD( "=== GATT Service Dump END ===")
            return
        }

        for (svc in services) {
            logD( "Service ${prettyUuid(svc.uuid)}")
            val chars = svc.characteristics ?: emptyList()
            for (ch in chars) {
                logD("  └─ Char ${prettyUuid(ch.uuid)} props=${propsToString(ch.properties)}"
                )
            }
        }
        logD("=== GATT Service Dump END ===")
    }

    // ---------------------------------------------------------------------------------------------
    // Safe wrappers (never throw; best-effort operations)
    // ---------------------------------------------------------------------------------------------

    private fun setNotifySafe(service: UUID, characteristic: UUID) {
        logD("→ setNotifyOn svc=${prettyUuid(service)} chr=${prettyUuid(characteristic)}")
        runCatching { setNotifyOn(service, characteristic) }
            .onFailure { logD("setNotifyOn failed: ${it.message ?: it::class.simpleName}") }
    }

    private fun readSafe(service: UUID, characteristic: UUID) {
        logD("→ read svc=${prettyUuid(service)} chr=${prettyUuid(characteristic)} (best effort)")
        runCatching { readFrom(service, characteristic) }
            .onFailure { logD("read failed: ${it.message ?: it::class.simpleName}") }
    }

    // ---------------------------------------------------------------------------------------------
    // Pretty-print helpers
    // ---------------------------------------------------------------------------------------------

    /**
     * Convert a standard 128-bit UUID with the Bluetooth base into a compact **0xNNNN** form.
     * Leaves full UUIDs intact for vendor/custom values.
     */
    private fun prettyUuid(u: UUID): String {
        val s = u.toString().lowercase(Locale.ROOT)
        return if (s.startsWith("0000") && s.endsWith("-0000-1000-8000-00805f9b34fb"))
            "0x" + s.substring(4, 8)
        else
            s
    }

    /**
     * Turn Android GATT property flags into a readable pipe-separated string.
     * Example: `READ|WRITE_NR|NOTIFY|INDICATE`
     */
    private fun propsToString(p: Int): String {
        val flags = mutableListOf<String>()
        if ((p and BluetoothGattCharacteristic.PROPERTY_READ) != 0) flags += "READ"
        if ((p and BluetoothGattCharacteristic.PROPERTY_WRITE) != 0) flags += "WRITE"
        if ((p and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0) flags += "WRITE_NR"
        if ((p and BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0) flags += "NOTIFY"
        if ((p and BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0) flags += "INDICATE"
        if ((p and BluetoothGattCharacteristic.PROPERTY_SIGNED_WRITE) != 0) flags += "SIGNED"
        if ((p and BluetoothGattCharacteristic.PROPERTY_BROADCAST) != 0) flags += "BROADCAST"
        if ((p and BluetoothGattCharacteristic.PROPERTY_EXTENDED_PROPS) != 0) flags += "EXT"
        return if (flags.isEmpty()) "0" else flags.joinToString("|")
    }
}
