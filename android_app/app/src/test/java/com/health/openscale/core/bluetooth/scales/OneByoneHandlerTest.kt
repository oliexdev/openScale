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

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * Unit tests for [OneByoneHandler] frame framing decisions.
 *
 * Vectors are taken verbatim from openScale session logs of a 1byone "Health Scale". The scale
 * sends its final measurement twice: sometimes as two separate 11-byte notifications, and sometimes
 * coalesced into a single 20-byte one, because the ATT payload caps at 20 bytes. The coalesced form
 * used to be misread as a history frame and silently discarded.
 */
class OneByoneHandlerTest {

    private fun hex(s: String): ByteArray =
        s.filterNot { it.isWhitespace() }.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    /** Separate 11-byte frames — these were accepted even before the fix. */
    private val single1016 = hex("CF 50 0F B0 27 10 13 51 00 00 55")
    private val single1014 = hex("CF 60 0E 9C 27 04 02 F0 00 00 EC")

    /** Coalesced frame + truncated duplicate — each of these was silently dropped. */
    private val coalesced1016 = hex("CF 32 0F B0 27 FD F7 0D 00 00 62 CF 32 0F B0 27 FD F7 0D 00")
    private val coalesced1014a = hex("CF 6A 0E 9C 27 60 64 68 00 00 7C CF 6A 0E 9C 27 60 64 68 00")
    private val coalesced1014b = hex("CF 92 0E 9C 27 1D 13 5F 00 00 B9 CF 92 0E 9C 27 1D 13 5F 00")

    /** A coalesced frame captured after the fix, which parsed and published correctly. */
    private val coalesced1027 = hex("CF 76 0C 1E 28 DF D6 07 01 00 8C CF 76 0C 1E 28 DF D6 07 01")

    private val allCoalesced = listOf(coalesced1016, coalesced1014a, coalesced1014b, coalesced1027)

    private fun weightKg(b: ByteArray): Float =
        ((b[3].toInt() and 0xFF) or ((b[4].toInt() and 0xFF) shl 8)) / 100.0f

    private fun impedanceOhm(b: ByteArray): Float =
        (((b[2].toInt() and 0xFF) shl 8) + (b[1].toInt() and 0xFF)) * 0.1f

    @Test
    fun `all captured frames carry a valid XOR checksum`() {
        for (frame in listOf(single1016, single1014) + allCoalesced) {
            assertThat(OneByoneHandler.isLiveFrame(frame)).isTrue()
        }
    }

    @Test
    fun `coalesced duplicate frames are not mistaken for history`() {
        // Each is >= 18 bytes, so the old `size >= 18` rule read bytes 11..17 as a timestamp,
        // produced an impossible date, and the non-lenient Calendar threw the reading away.
        for (frame in allCoalesced) {
            assertThat(frame.size).isAtLeast(18)
            assertThat(OneByoneHandler.hasHistoryTimestamp(frame)).isFalse()
        }
    }

    @Test
    fun `coalesced frames decode to the same weight as the retry that succeeded`() {
        // The user reweighed after each drop; these are the weights openScale did record.
        assertThat(weightKg(coalesced1016)).isWithin(1e-3f).of(101.60f)
        assertThat(weightKg(coalesced1014a)).isWithin(1e-3f).of(101.40f)
        assertThat(weightKg(coalesced1014b)).isWithin(1e-3f).of(101.40f)

        assertThat(weightKg(coalesced1016)).isEqualTo(weightKg(single1016))
        assertThat(weightKg(coalesced1014a)).isEqualTo(weightKg(single1014))
    }

    @Test
    fun `a coalesced frame still yields its impedance`() {
        // Captured on hardware after the fix: this frame published full body composition.
        assertThat(weightKg(coalesced1027)).isWithin(1e-3f).of(102.70f)
        assertThat(impedanceOhm(coalesced1027)).isWithin(1e-3f).of(319.0f)
    }

    @Test
    fun `single frames are below the history length threshold`() {
        assertThat(OneByoneHandler.hasHistoryTimestamp(single1016)).isFalse()
        assertThat(OneByoneHandler.hasHistoryTimestamp(single1014)).isFalse()
    }

    @Test
    fun `a genuine history frame is still treated as history`() {
        // 18-byte historic entry: 11-byte body then year 2026 (07 EA), 08-12, 09:11:43.
        // Byte 10 is measurement data here, not a checksum over bytes 0..9.
        val historic = hex("CF 60 0E 9C 27 04 02 F0 00 00 11 07 EA 08 0C 09 0B 2B")
        assertThat(historic.size).isAtLeast(18)
        assertThat(OneByoneHandler.isLiveFrame(historic)).isFalse()
        assertThat(OneByoneHandler.hasHistoryTimestamp(historic)).isTrue()
    }

    @Test
    fun `history detection needs a frame marker at byte 11 not just a valid checksum`() {
        // Valid live checksum at byte 10, but byte 11 is a plausible year high byte rather than
        // another 0xCF - that is a history frame, so the timestamp must be read.
        val checksumCollision = hex("CF 60 0E 9C 27 04 02 F0 00 00 EC 07 EA 08 0C 09 0B 2B")
        assertThat(OneByoneHandler.isLiveFrame(checksumCollision)).isTrue()
        assertThat(OneByoneHandler.hasHistoryTimestamp(checksumCollision)).isTrue()
    }

    /**
     * Captured after the coalescing fix shipped: the scale settled (status 0x00) but reported
     * **zero impedance** — no bioimpedance run. The weight is valid and must survive; only the
     * body composition is skipped.
     */
    private val zeroImpedance = hex("CF 00 00 28 28 00 00 00 01 00 CE")

    @Test
    fun `a settled zero-impedance frame is a valid weight`() {
        assertThat(OneByoneHandler.isLiveFrame(zeroImpedance)).isTrue()
        assertThat(OneByoneHandler.isFinalReading(zeroImpedance)).isTrue()
        assertThat(weightKg(zeroImpedance)).isWithin(1e-3f).of(102.80f)
        assertThat(impedanceOhm(zeroImpedance)).isEqualTo(0f)
    }

    @Test
    fun `settled readings are distinguished from in-progress ones`() {
        // 0x00 and 0x36 are the 1byone vendor app's "locked" values, and this whitelist is applied
        // to that model only -- see OneByoneHandler.isOneByoneClassic.
        for (frame in listOf(single1016, single1014) + allCoalesced) {
            assertThat(OneByoneHandler.isFinalReading(frame)).isTrue()
        }
        assertThat(OneByoneHandler.isFinalReading(hex("CF 50 0F B0 27 10 13 51 00 36 63"))).isTrue()

        // Anything else is still settling and must not be recorded.
        assertThat(OneByoneHandler.isFinalReading(hex("CF 50 0F B0 27 10 13 51 00 01 54"))).isFalse()
        assertThat(OneByoneHandler.isFinalReading(hex("CF 50 0F B0 27 10 13 51 00 02 57"))).isFalse()
        assertThat(OneByoneHandler.isFinalReading(ByteArray(4))).isFalse()
    }

    /**
     * The back-to-back pair that validated the weight-only path on real hardware: the same
     * 103.00 kg weigh-in taken in socks (no bioimpedance) and barefoot (coalesced frame).
     */
    private val socks = hex("CF 00 00 3C 28 00 00 00 01 00 DA")
    private val barefootCoalesced = hex("CF B6 0D 3C 28 B4 B5 99 01 00 F9 CF B6 0D 3C 28 B4 B5 99 01")

    @Test
    fun `socks and barefoot frames agree on weight and differ only in impedance`() {
        for (frame in listOf(socks, barefootCoalesced)) {
            assertThat(OneByoneHandler.isLiveFrame(frame)).isTrue()
            assertThat(OneByoneHandler.isFinalReading(frame)).isTrue()
            assertThat(weightKg(frame)).isWithin(1e-3f).of(103.00f)
        }

        // Socks block the bioimpedance measurement; barefoot produces a usable reading.
        assertThat(impedanceOhm(socks)).isEqualTo(0f)
        assertThat(impedanceOhm(barefootCoalesced)).isWithin(1e-3f).of(351.0f)
    }

    /**
     * Vectors captured verbatim from an iHome Smart Scale (Wi-Fi + BLE model, advertised name
     * "DZC-D18E3") over a BlueZ GATT session speaking this handler's command sequence. The scale
     * uses the Eufy status semantics, not the 1byone whitelist: byte 9 is 0x01 while the weigh-in
     * is in progress and 0xA0 on the settled frame, which carries the impedance in bytes 1..2
     * (duplicated in bytes 5..6).
     */
    private val ihomeRamp    = hex("CF 00 00 73 0A 00 00 00 00 01 B7")
    private val ihomeHeld    = hex("CF 00 00 A0 19 00 00 00 00 01 77")
    private val ihomeSettled = hex("CF 87 13 A0 19 87 13 00 00 A0 D6")

    @Test
    fun `iHome DZC frames carry valid checksums and decode with the family layout`() {
        for (frame in listOf(ihomeRamp, ihomeHeld, ihomeSettled)) {
            assertThat(OneByoneHandler.isLiveFrame(frame)).isTrue()
            assertThat(OneByoneHandler.hasHistoryTimestamp(frame)).isFalse()
        }
        assertThat(weightKg(ihomeRamp)).isWithin(1e-3f).of(26.75f)
        assertThat(weightKg(ihomeHeld)).isWithin(1e-3f).of(65.60f)
        assertThat(weightKg(ihomeSettled)).isWithin(1e-3f).of(65.60f)

        assertThat(impedanceOhm(ihomeRamp)).isEqualTo(0f)
        assertThat(impedanceOhm(ihomeHeld)).isEqualTo(0f)
        assertThat(impedanceOhm(ihomeSettled)).isWithin(1e-3f).of(499.9f)
    }

    /**
     * The iHome settled status (0xA0) is outside the 1byone whitelist and would be discarded by
     * it, so the model carries its own settled rule. If the 1byone whitelist ever claimed these
     * frames, every iHome weigh-in would be recorded mid-ramp or dropped.
     */
    @Test
    fun `iHome DZC frames are settled by their own status rule not the 1byone whitelist`() {
        assertThat(OneByoneHandler.isFinalReading(ihomeSettled)).isFalse()

        assertThat(OneByoneHandler.isIHomeFinalReading(ihomeSettled)).isTrue()
        assertThat(OneByoneHandler.isIHomeFinalReading(ihomeRamp)).isFalse()
        assertThat(OneByoneHandler.isIHomeFinalReading(ihomeHeld)).isFalse()
        assertThat(OneByoneHandler.isIHomeFinalReading(ByteArray(4))).isFalse()
    }

    /**
     * An iHome history entry, captured via the F2 read: a socks weigh-in the scale recorded while
     * disconnected. It settled (status 0xA0) with **zero impedance**, which is why the iHome
     * model must keep weight-only frames: requiring impedance would silently drop every socks
     * weigh-in, live and historic. Byte 10 doubles as a valid live checksum here, so this vector
     * also exercises the checksum-collision path of history detection (byte 11 is the year's
     * high byte, not another 0xCF).
     */
    private val ihomeSocksHistory = hex("CF 00 00 F0 19 00 00 00 00 A0 86 07 EA 0C 13 0A 25 1D")

    @Test
    fun `iHome DZC socks history entries settle with zero impedance and a valid timestamp`() {
        assertThat(OneByoneHandler.hasHistoryTimestamp(ihomeSocksHistory)).isTrue()
        assertThat(OneByoneHandler.isIHomeFinalReading(ihomeSocksHistory)).isTrue()

        assertThat(weightKg(ihomeSocksHistory)).isWithin(1e-3f).of(66.40f)
        assertThat(impedanceOhm(ihomeSocksHistory)).isEqualTo(0f)

        // Timestamp bytes 11..17: uint16 BE year, then month/day/time -- 2026-12-19 10:37:29.
        val year = ((ihomeSocksHistory[11].toInt() and 0xFF) shl 8) or
            (ihomeSocksHistory[12].toInt() and 0xFF)
        assertThat(year).isEqualTo(2026)
        assertThat(ihomeSocksHistory[13].toInt()).isEqualTo(12)
        assertThat(ihomeSocksHistory[14].toInt()).isEqualTo(19)
    }

    @Test
    fun `only DZC-prefixed names are claimed as the iHome model`() {
        for (name in listOf("DZC-D18E3", "dzc-d18e3", "DZC-00000")) {
            assertThat(OneByoneHandler.isIHomeDzcName(name)).isTrue()
            assertThat(OneByoneHandler.isOneByoneClassicName(name)).isFalse()
        }
        for (name in listOf("Health Scale", "eufy T9146", "eufy T9147", "eufy T9120", "", "ADZC-1")) {
            assertThat(OneByoneHandler.isIHomeDzcName(name)).isFalse()
        }
    }

    @Test
    fun `rejects truncated and corrupted frames`() {
        assertThat(OneByoneHandler.isLiveFrame(hex("CF 50 0F B0 27"))).isFalse()
        assertThat(OneByoneHandler.isLiveFrame(ByteArray(0))).isFalse()
        // Same frame with a corrupted checksum byte.
        assertThat(OneByoneHandler.isLiveFrame(hex("CF 50 0F B0 27 10 13 51 00 00 FF"))).isFalse()
    }

    /**
     * The lock-status whitelist and weight-only publishing are both derived from the 1byone vendor
     * app and confirmed on 1byone hardware, so they must key off the model rather than being
     * applied to the whole family. A mismatch here would send the Eufy C1/P1/A1 down the 1byone
     * path, where an unexpected byte-9 value discards every live weigh-in without a trace.
     */
    @Test
    fun `only the 1byone Health Scale takes the 1byone acceptance rules`() {
        for (name in listOf("Health Scale", "health scale", "1byone Health Scale")) {
            assertThat(OneByoneHandler.isOneByoneClassicName(name)).isTrue()
        }

        // The three Eufy models this handler also claims, plus the empty name of a scan result
        // that never resolved one.
        for (name in listOf("eufy T9146", "eufy T9147", "eufy T9120", "")) {
            assertThat(OneByoneHandler.isOneByoneClassicName(name)).isFalse()
        }
    }
}
