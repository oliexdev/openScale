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
/**
 * Decryption logic for Xiaomi Body Composition Scale S400.
 * Based on https://github.com/lswiderski/mi-scale-exporter and
 * https://github.com/lswiderski/MiScaleBodyComposition
 */
package com.health.openscale.core.bluetooth.libs

import org.bouncycastle.crypto.engines.AESEngine
import org.bouncycastle.crypto.modes.CCMBlockCipher
import org.bouncycastle.crypto.params.AEADParameters
import org.bouncycastle.crypto.params.KeyParameter
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Decoded payload from a single S400 advertisement.
 *
 * The S400 emits two packet types per weighing session:
 *  - Packet A: non-zero weight + heart rate + low-frequency impedance.
 *  - Packet B: zero weight + high-frequency impedance.
 *
 * Resistance falls monotonically with frequency across the beta dispersion, so
 * the band a packet carries can be read off its magnitude. In every captured
 * advertisement the packet carrying weight also carries the larger resistance,
 * which makes it the ~50 kHz band.
 *
 * Each call to [S400Decryptor.decrypt] returns one of these. The caller
 * is responsible for aggregating Packet A and Packet B into a finalized
 * measurement (see [com.health.openscale.core.bluetooth.scales.MiScaleS400Handler]).
 */
data class S400Measurement(
    val weightKg: Float,
    val impedanceHigh: Float?,
    val impedanceLow: Float?,
    val heartRate: Int?
)

/**
 * Decrypts and parses advertisement data from Xiaomi Body Composition Scale S400.
 *
 * The S400 sends AES-CCM encrypted BLE advertisement data that requires:
 * - The scale's MAC address (used in nonce construction)
 * - A 16-byte BLE bind key from Xiaomi Cloud
 */
object S400Decryptor {

    private const val EXPECTED_DATA_LENGTH = 24
    private const val EXPECTED_DATA_LENGTH_WITH_HEADER = 26
    private const val BIND_KEY_HEX_LENGTH = 32
    private const val MAC_TAG_BITS = 32
    private const val WEIGHT_MASK = 0x7FF

    /**
     * Decrypt S400 advertisement data and extract measurements.
     *
     * @param advertisementData Raw service data from BLE advertisement (24 or 26 bytes)
     * @param macAddress Scale's Bluetooth MAC address (format: "XX:XX:XX:XX:XX:XX")
     * @param bindKey 32-character hex string (16 bytes) from Xiaomi Cloud
     * @return Decrypted measurement or null if decryption fails or data is invalid
     */
    fun decrypt(
        advertisementData: ByteArray,
        macAddress: String,
        bindKey: String
    ): S400Measurement? {
        // Validate bind key
        if (bindKey.length != BIND_KEY_HEX_LENGTH) {
            return null
        }

        // Normalize data length (strip 2-byte service UUID header if present)
        val data = when (advertisementData.size) {
            EXPECTED_DATA_LENGTH_WITH_HEADER -> advertisementData.copyOfRange(2, EXPECTED_DATA_LENGTH_WITH_HEADER)
            EXPECTED_DATA_LENGTH -> advertisementData
            else -> return null
        }

        return try {
            val macBytes = hexStringToByteArray(macAddress.replace(":", ""))
            val keyBytes = hexStringToByteArray(bindKey)

            if (macBytes.size != 6 || keyBytes.size != 16) {
                return null
            }

            // Build nonce: MAC_reversed[6] + data[2:5] + data[17:20]
            val nonce = macBytes.reversedArray() +
                data.copyOfRange(2, 5) +
                data.copyOfRange(data.size - 7, data.size - 4)

            // Extract MIC (authentication tag) - last 4 bytes
            val mic = data.copyOfRange(data.size - 4, data.size)

            // Extract encrypted payload - bytes 5 to (length - 7)
            val encryptedPayload = data.copyOfRange(5, data.size - 7)

            // Combine encrypted payload and MIC for decryption
            val cipherText = encryptedPayload + mic

            // AES-CCM decryption
            val ccm = CCMBlockCipher.newInstance(AESEngine.newInstance())
            val associatedData = byteArrayOf(0x11)
            val params = AEADParameters(KeyParameter(keyBytes), MAC_TAG_BITS, nonce, associatedData)
            ccm.init(false, params)

            val decrypted = ByteArray(ccm.getOutputSize(cipherText.size))
            val len = ccm.processBytes(cipherText, 0, cipherText.size, decrypted, 0)
            ccm.doFinal(decrypted, len)

            parseDecryptedData(decrypted)
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Parse decrypted payload to extract weight, impedance, and heart rate.
     *
     * The S400 packs three values into one 32-bit word at offset 4 of the
     * measurement object:
     *  - bits  0..10 : weight raw (×10 g)
     *  - bits 11..17 : heart rate raw (+50 bpm offset)
     *  - bits 18..31 : impedance raw (×10 Ω)
     *
     * The same impedance bits carry either band, disambiguated by whether
     * weight is present in this packet: `weight != 0` → ~50 kHz (low-frequency)
     * band, `weight == 0` → ~250 kHz (high-frequency) band.
     *
     * The S400 Pro (product ID 0x4B05) marks "no weight" in its impedance-only
     * packet with all eleven weight bits set instead of zero.
     */
    private fun parseDecryptedData(decrypted: ByteArray): S400Measurement? {
        if (decrypted.size < 12) return null

        // Extract bytes 3-12 (9 bytes), then take 4 bytes at offset 1
        val obj = decrypted.copyOfRange(3, 12)
        val slice = obj.copyOfRange(1, 5)

        // Convert to little-endian Int32
        val value = ByteBuffer.wrap(slice).order(ByteOrder.LITTLE_ENDIAN).int

        // Extract measurements using bit masks
        val weightBits = value and WEIGHT_MASK    // bits 0-10
        val weightRaw = if (weightBits == WEIGHT_MASK) 0 else weightBits
        val heartRateRaw = (value shr 11) and 0x7F // bits 11-17
        val impedanceRaw = value shr 18            // bits 18+

        val weightKg = weightRaw / 10.0f

        // Heart rate: valid range is 1-126, then add 50
        val heartRate = if (heartRateRaw in 1..126) heartRateRaw + 50 else null

        // Disambiguate impedance frequency by weight presence in this packet.
        val impedanceLow = if (weightRaw != 0 && impedanceRaw != 0) {
            impedanceRaw / 10.0f
        } else null
        val impedanceHigh = if (weightRaw == 0 && impedanceRaw != 0) {
            impedanceRaw / 10.0f
        } else null

        // Accept the packet if it carries either weight or an impedance value.
        // Without one of those there is nothing useful to report.
        return if (weightRaw != 0 || impedanceHigh != null) {
            S400Measurement(weightKg, impedanceHigh, impedanceLow, heartRate)
        } else null
    }

    /**
     * Convert hex string to byte array.
     */
    private fun hexStringToByteArray(hex: String): ByteArray {
        val cleanHex = hex.replace(" ", "").replace(":", "")
        return cleanHex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    }

    /**
     * Validate that a bind key is properly formatted.
     */
    fun isValidBindKey(bindKey: String): Boolean {
        if (bindKey.length != BIND_KEY_HEX_LENGTH) return false
        return bindKey.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }
    }

    /**
     * Validate that a MAC address is properly formatted.
     */
    fun isValidMacAddress(mac: String): Boolean {
        val pattern = Regex("^([0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2}$")
        return pattern.matches(mac)
    }
}
