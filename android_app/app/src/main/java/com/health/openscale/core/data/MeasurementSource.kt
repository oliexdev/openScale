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
package com.health.openscale.core.data

/** Where a [Measurement] came from, stored as its [encode]d string. */
sealed interface MeasurementSource {
    /** Stored before sources were recorded. */
    data object Unknown : MeasurementSource
    data object Manual : MeasurementSource
    data object Csv : MeasurementSource
    data object Demo : MeasurementSource

    /**
     * Measured by the scale model with the `DeviceSupport.id` [scaleId]; that id is stable across
     * installations, so the model can be looked up again without the scale. The lookup may find no
     * model (its handler was removed); treat that like [Unknown].
     */
    data class Ble(val scaleId: String) : MeasurementSource

    /** Inserted by the app [packageName] through the content provider, from its [service] if it names one. */
    data class Provider(val packageName: String, val service: String?) : MeasurementSource

    /** A value this version does not know (e.g. from a newer app's CSV), kept as it came. */
    data class Other(val raw: String) : MeasurementSource

    fun encode(): String = when (this) {
        Unknown -> UNKNOWN
        Manual -> MANUAL
        Csv -> CSV
        Demo -> DEMO
        is Ble -> BLE_PREFIX + scaleId
        is Provider -> PROVIDER_PREFIX + packageName + (service?.let { "/$it" } ?: "")
        is Other -> raw
    }

    companion object {
        private const val UNKNOWN = "unknown"
        private const val MANUAL = "manual"
        private const val CSV = "csv"
        private const val DEMO = "demo"
        private const val BLE_PREFIX = "ble:"
        private const val PROVIDER_PREFIX = "provider:"

        fun parse(raw: String): MeasurementSource = when {
            raw.isBlank() || raw == UNKNOWN -> Unknown
            raw == MANUAL -> Manual
            raw == CSV -> Csv
            raw == DEMO -> Demo
            raw.startsWith(BLE_PREFIX) && raw.length > BLE_PREFIX.length -> Ble(raw.removePrefix(BLE_PREFIX))
            raw.startsWith(PROVIDER_PREFIX) && raw.length > PROVIDER_PREFIX.length -> {
                val rest = raw.removePrefix(PROVIDER_PREFIX)
                Provider(rest.substringBefore('/'), rest.substringAfter('/', "").ifBlank { null })
            }
            else -> Other(raw)
        }
    }
}
