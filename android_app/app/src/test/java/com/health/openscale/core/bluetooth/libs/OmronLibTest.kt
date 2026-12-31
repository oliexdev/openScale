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
package com.health.openscale.core.bluetooth.libs

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.util.Calendar
import com.health.openscale.core.bluetooth.ScaleCatalog.hex

/**
 * Unit tests for the Omron WLC record decoder.
 *
 * The vectors are records assembled field by field from Omron's own bit-level record description,
 * independently of the decoder under test: weight 72.40 kg, body fat 23.5 %, skeletal muscle
 * 31.2 %, BMI 23.7, BMR 1520 kcal, body age 34, measured 2024-03-17 07:45:12. They exercise the
 * fields that share a byte with a neighbour, which is where an off-by-one in the bit positions
 * would show up: body fat with visceral fat, BMR with its classification, and the day/hour pair
 * that straddles bytes 12 and 13.
 */
class OmronBodyCompositionLibTest {

    // --- HN-300T2: plain record layout and session token -----------------------------------

    @Test
    fun `decodes an HN-300T2 record`() {
        // 0x03E0 from a weigh-in capture: weight 06 40 (1600 x 50 g), 2026-11-04 03:17:34.
        val record = OmronBodyCompositionLib.decodeRecord(
            hex("06 40 1a 0b 04 03 11 22 00 00 00 00 00 00 00 00"),
            OmronBodyCompositionLib.PROFILE_HN_300T2
        )!!
        assertThat(record.weightKg).isWithin(1e-4f).of(80.0f)
        val calendar = Calendar.getInstance().apply { time = record.timestamp }
        assertThat(calendar.get(Calendar.YEAR)).isEqualTo(2026)
        assertThat(calendar.get(Calendar.MONTH)).isEqualTo(Calendar.NOVEMBER)
        assertThat(calendar.get(Calendar.DAY_OF_MONTH)).isEqualTo(4)
        assertThat(calendar.get(Calendar.HOUR_OF_DAY)).isEqualTo(3)
        assertThat(calendar.get(Calendar.MINUTE)).isEqualTo(17)
        assertThat(calendar.get(Calendar.SECOND)).isEqualTo(34)
        assertThat(record.bodyFatPercent).isNull()
    }

    @Test
    fun `rejects erased and impossible HN-300T2 records`() {
        val profile = OmronBodyCompositionLib.PROFILE_HN_300T2
        assertThat(OmronBodyCompositionLib.decodeRecord(ByteArray(16) { 0xFF.toByte() }, profile)).isNull()
        assertThat(OmronBodyCompositionLib.decodeRecord(hex("06 40 1a 0d 04 03 11 22 00 00 00 00 00 00 00 00"), profile)).isNull()
        assertThat(OmronBodyCompositionLib.decodeRecord(hex("00 00 1a 0b 04 03 11 22 00 00 00 00 00 00 00 00"), profile)).isNull()
    }

    @Test
    fun `HN-300T2 session token frame and echo`() {
        val token = hex("da c7 4a 42")
        val frame = OmronWlpFrame.sessionToken(token)
        assertThat(frame.size).isEqualTo(20)
        assertThat(frame.copyOfRange(0, 5)).isEqualTo(hex("11 da c7 4a 42"))
        assertThat(OmronWlpFrame.sessionEchoMatches(hex("91 00 da c7 4a 42 00 00"), token)).isTrue()
        assertThat(OmronWlpFrame.sessionEchoMatches(hex("91 00 5d 22 47 21 00 00"), token)).isFalse()
        assertThat(OmronWlpFrame.sessionEchoMatches(hex("91 00"), token)).isFalse()
    }


    // --- VIVA 360+: little-endian segmental layout ----------------------------------------

    /** 64-byte VIVA 360+ record of 2026-03-17 07:45:12; the classification bits are set too. */
    private val recordViva360 = hex(
        "80 5a d1 3a 02 5f 38 01 6d 3b 23 80 cc 89 32 1a " +
            "1c 0c 50 14 00 00 00 00 00 00 80 5a 00 00 09 00 " +
            "69 09 f8 0c e7 05 a2 08 fb 00 8f 00 e5 00 aa 00 " +
            "12 06 e2 00 2c 0a 1d 01 00 00 00 00 00 00 00 00"
    )

    @Test
    fun `decodes every field of a VIVA 360+ record`() {
        val decoded = OmronBodyCompositionLib.decodeRecord(
            recordViva360, OmronBodyCompositionLib.PROFILE_VIVA_360
        )!!

        with(decoded) {
            assertThat(weightKg).isWithin(1e-4f).of(72.40f)
            assertThat(bodyFatPercent!!).isWithin(1e-4f).of(23.5f)
            assertThat(visceralFatLevel!!).isWithin(1e-4f).of(8.5f)
            assertThat(bmrKcal).isEqualTo(1520)
            assertThat(skeletalMusclePercent!!).isWithin(1e-4f).of(31.2f)
            assertThat(bmi!!).isWithin(1e-4f).of(23.7f)
            assertThat(bodyAgeYears).isNull()
            assertThat(waterPercent!!).isWithin(1e-4f).of(55.6f)
            assertThat(boneKg!!).isWithin(1e-4f).of(2.9f)
            assertThat(leanMassKg!!).isWithin(1e-4f).of(155.4f)
            assertThat(subcutaneousFatPercent!!).isWithin(1e-4f).of(16.2f)
            assertThat(segmentalMusclePercent)
                .isEqualTo(OmronBodyCompositionLib.Segments(arms = 36.1f, torso = 24.8f, legs = 48.7f))
            assertThat(segmentalSubcutaneousFatPercent)
                .isEqualTo(OmronBodyCompositionLib.Segments(arms = 25.1f, torso = 14.3f, legs = 22.9f))
        }
        with(calendarOf(decoded)) {
            assertThat(get(Calendar.YEAR)).isEqualTo(2026)
            assertThat(get(Calendar.MONTH)).isEqualTo(Calendar.MARCH)
            assertThat(get(Calendar.DAY_OF_MONTH)).isEqualTo(17)
            assertThat(get(Calendar.HOUR_OF_DAY)).isEqualTo(7)
            assertThat(get(Calendar.MINUTE)).isEqualTo(45)
            assertThat(get(Calendar.SECOND)).isEqualTo(12)
        }
    }

    @Test
    fun `a VIVA 360+ weigh-in without composition keeps only the weight`() {
        val weightOnly = recordViva360.copyOf().also {
            it.fill(0, 2, 8)
            it.fill(0, 32, 56)
        }
        val decoded = OmronBodyCompositionLib.decodeRecord(weightOnly, OmronBodyCompositionLib.PROFILE_VIVA_360)!!

        assertThat(decoded.weightKg).isWithin(1e-4f).of(72.40f)
        assertThat(decoded.bodyFatPercent).isNull()
        assertThat(decoded.waterPercent).isNull()
        assertThat(decoded.boneKg).isNull()
        assertThat(decoded.segmentalMusclePercent).isEqualTo(OmronBodyCompositionLib.Segments(null, null, null))
    }

    @Test
    fun `an erased or undated VIVA 360+ record is rejected`() {
        val profile = OmronBodyCompositionLib.PROFILE_VIVA_360
        assertThat(OmronBodyCompositionLib.decodeRecord(ByteArray(64) { 0xFF.toByte() }, profile)).isNull()
        assertThat(OmronBodyCompositionLib.decodeRecord(ByteArray(64), profile)).isNull()
        assertThat(OmronBodyCompositionLib.decodeRecord(recordViva360.copyOf().also { it[10] = 0x0D }, profile)).isNull()
    }

    /** 48-byte HBF-702T record; visceral fat is stored in half levels (raw 16 → level 8.0). */
    private val record702t = hex(
        "00 00 3a d0 5f 02 4e 18 3b 6d 22 33 89 cc 00 00" +
            "00 00 00 00 00 00 00 00 00 00 5a 80 00 00 00 00" +
            "00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00"
    )

    /** 32-byte HBF-227T record; visceral fat is stored in whole levels (raw 8 → level 8). */
    private val record32 = hex(
        "00 00 3a c8 5f 02 4e 18 3b 6d 22 33 89 cc 00 00" +
            "00 00 00 00 00 00 00 00 00 00 5a 80 00 00 00 00"
    )

    private fun calendarOf(record: OmronBodyCompositionLib.Record) =
        Calendar.getInstance().apply { time = record.timestamp }

    @Test
    fun `decodes every field of an HBF-702T record`() {
        val decoded = OmronBodyCompositionLib.decodeRecord(
            record702t, OmronBodyCompositionLib.PROFILE_HBF_702T
        )

        assertThat(decoded).isNotNull()
        with(decoded!!) {
            assertThat(weightKg).isWithin(1e-4f).of(72.40f)
            assertThat(bodyFatPercent!!).isWithin(1e-4f).of(23.5f)
            assertThat(skeletalMusclePercent!!).isWithin(1e-4f).of(31.2f)
            assertThat(bmi!!).isWithin(1e-4f).of(23.7f)
            assertThat(bmrKcal).isEqualTo(1520)
            assertThat(visceralFatLevel!!).isWithin(1e-4f).of(8.0f)
            assertThat(bodyAgeYears).isEqualTo(34)
        }
    }

    @Test
    fun `reassembles the timestamp scattered across bytes 7 9 and 11 to 13`() {
        val decoded = OmronBodyCompositionLib.decodeRecord(
            record702t, OmronBodyCompositionLib.PROFILE_HBF_702T
        )!!

        with(calendarOf(decoded)) {
            assertThat(get(Calendar.YEAR)).isEqualTo(2024)
            assertThat(get(Calendar.MONTH)).isEqualTo(Calendar.MARCH)
            assertThat(get(Calendar.DAY_OF_MONTH)).isEqualTo(17)
            assertThat(get(Calendar.HOUR_OF_DAY)).isEqualTo(7)
            assertThat(get(Calendar.MINUTE)).isEqualTo(45)
            assertThat(get(Calendar.SECOND)).isEqualTo(12)
        }
    }

    @Test
    fun `the 32 byte models report visceral fat in whole levels`() {
        val decoded = OmronBodyCompositionLib.decodeRecord(
            record32, OmronBodyCompositionLib.PROFILE_HBF_32
        )

        assertThat(decoded).isNotNull()
        assertThat(decoded!!.visceralFatLevel!!).isWithin(1e-4f).of(8.0f)
        // The remaining fields sit at the same offsets as on the 48-byte record.
        assertThat(decoded.weightKg).isWithin(1e-4f).of(72.40f)
        assertThat(decoded.bodyFatPercent!!).isWithin(1e-4f).of(23.5f)
    }

    @Test
    fun `body age is suppressed on the variants that do not measure it`() {
        val withAge = OmronBodyCompositionLib.decodeRecord(
            record32, OmronBodyCompositionLib.PROFILE_HBF_32
        )!!
        val withoutAge = OmronBodyCompositionLib.decodeRecord(
            record32, OmronBodyCompositionLib.PROFILE_HBF_32_NO_BODY_AGE
        )!!

        assertThat(withAge.bodyAgeYears).isEqualTo(34)
        assertThat(withoutAge.bodyAgeYears).isNull()
    }

    @Test
    fun `an unwritten ring buffer slot decodes to nothing`() {
        val erased = ByteArray(48) { 0xFF.toByte() }
        val zeroed = ByteArray(48)

        assertThat(OmronBodyCompositionLib.decodeRecord(erased, OmronBodyCompositionLib.PROFILE_HBF_702T)).isNull()
        assertThat(OmronBodyCompositionLib.decodeRecord(zeroed, OmronBodyCompositionLib.PROFILE_HBF_702T)).isNull()
    }

    @Test
    fun `a record with no weight is not a measurement`() {
        val noWeight = record702t.copyOf().also { it[26] = 0; it[27] = 0 }

        assertThat(OmronBodyCompositionLib.decodeRecord(noWeight, OmronBodyCompositionLib.PROFILE_HBF_702T))
            .isNull()
    }

    @Test
    fun `a record carrying an impossible date is rejected`() {
        // Month 15 cannot occur; byte 11 holds the month in its low nibble.
        val badMonth = record702t.copyOf().also { it[11] = 0x3F }

        assertThat(OmronBodyCompositionLib.decodeRecord(badMonth, OmronBodyCompositionLib.PROFILE_HBF_702T))
            .isNull()
    }

    @Test
    fun `a record shorter than the profile is rejected`() {
        assertThat(OmronBodyCompositionLib.decodeRecord(record32, OmronBodyCompositionLib.PROFILE_HBF_702T))
            .isNull()
    }

    @Test
    fun `unmeasured optional values come back as null rather than zero`() {
        // Clear body fat and visceral fat (byte pair 2-3) and the BMR/classification pair (4-5).
        val sparse = record702t.copyOf().also {
            it[2] = 0; it[3] = 0; it[4] = 0; it[5] = 0
        }

        val decoded = OmronBodyCompositionLib.decodeRecord(
            sparse, OmronBodyCompositionLib.PROFILE_HBF_702T
        )!!

        assertThat(decoded.bodyFatPercent).isNull()
        assertThat(decoded.visceralFatLevel).isNull()
        assertThat(decoded.bmrKcal).isNull()
        assertThat(decoded.weightKg).isWithin(1e-4f).of(72.40f)
    }

    @Test
    fun `slot addresses follow the per-model record stride`() {
        with(OmronBodyCompositionLib.PROFILE_HBF_702T) {
            assertThat(recordAddress(0, 0)).isEqualTo(0x02C0)
            assertThat(recordAddress(0, 29)).isEqualTo(0x02C0 + 29 * 48)
            assertThat(recordAddress(3, 0)).isEqualTo(0x1430)
            assertThat(userSlotCount).isEqualTo(4)
        }
        with(OmronBodyCompositionLib.PROFILE_HBF_32) {
            assertThat(recordAddress(1, 0)).isEqualTo(0x06A0)
            // Each slot is allocated one record more than the ring buffer uses.
            assertThat(recordAddress(1, 0) - recordAddress(0, 0)).isEqualTo(31 * 32)
        }
    }
}

/**
 * Unit tests for the Omron WLP transfer framing.
 *
 * The session-control frames are asserted against the literal byte sequences observed on Omron
 * devices, so a change to the checksum or the frame layout fails here rather than on hardware.
 */
class OmronWlpFrameTest {


    private fun String.asBytes() = hex(this)

    @Test
    fun `start and end frames match the sequences Omron devices expect`() {
        assertThat(OmronWlpFrame.startTransmission()).isEqualTo("0800000000100018".asBytes())
        assertThat(OmronWlpFrame.endTransmission()).isEqualTo("080f000000000007".asBytes())
    }

    @Test
    fun `an intact frame checksums to zero`() {
        assertThat(OmronWlpFrame.bcc(OmronWlpFrame.startTransmission()).toInt()).isEqualTo(0)
        assertThat(OmronWlpFrame.bcc(OmronWlpFrame.endTransmission()).toInt()).isEqualTo(0)
    }

    @Test
    fun `builds an eeprom read for the first record of user slot 1`() {
        assertThat(OmronWlpFrame.readEeprom(0x02C0, 0x20)).isEqualTo("080100 02c0 20 00 eb".asBytes())
    }

    @Test
    fun `rejects reads that exceed one block or address the flag bits`() {
        runCatching { OmronWlpFrame.readEeprom(0x02C0, 0x21) }.let { assertThat(it.isFailure).isTrue() }
        runCatching { OmronWlpFrame.readEeprom(0x4000, 0x20) }.let { assertThat(it.isFailure).isTrue() }
    }

    @Test
    fun `unlock channel commands carry the documented opcodes`() {
        val key = ByteArray(16) { (it + 1).toByte() }

        assertThat(OmronWlpFrame.unlock(key)[0].toInt()).isEqualTo(0x01)
        assertThat(OmronWlpFrame.unlock(key).copyOfRange(1, 17)).isEqualTo(key)

        assertThat(OmronWlpFrame.writeKey(key)[0].toInt()).isEqualTo(0x00)
        assertThat(OmronWlpFrame.writeKey(key).copyOfRange(1, 17)).isEqualTo(key)

        val enter = OmronWlpFrame.enterKeyProgramming()
        assertThat(enter.size).isEqualTo(17)
        assertThat(enter[0].toInt()).isEqualTo(0x02)
        assertThat(enter.drop(1).all { it.toInt() == 0 }).isTrue()
    }

    @Test
    fun `a short key is refused rather than padded`() {
        assertThat(runCatching { OmronWlpFrame.unlock(ByteArray(8)) }.isFailure).isTrue()
    }

    @Test
    fun `a 40 byte response spans three notify channels`() {
        assertThat(OmronWlpFrame.channelsForFrame(40)).isEqualTo(3)
        assertThat(OmronWlpFrame.channelsForFrame(8)).isEqualTo(1)
        assertThat(OmronWlpFrame.channelsForFrame(32)).isEqualTo(2)

        val chunks = OmronWlpFrame.toChannelChunks(ByteArray(40) { it.toByte() })
        assertThat(chunks.map { it.size }).containsExactly(16, 16, 8).inOrder()
    }

    /** Builds a well-formed read response carrying [payload] from EEPROM [address]. */
    private fun readResponse(address: Int, payload: ByteArray): ByteArray {
        val frame = ByteArray(payload.size + 8)
        frame[0] = frame.size.toByte()
        frame[1] = 0x81.toByte()
        frame[2] = 0x00
        frame[3] = ((address shr 8) and 0xFF).toByte()
        frame[4] = (address and 0xFF).toByte()
        frame[5] = payload.size.toByte()
        payload.copyInto(frame, 6)
        frame[frame.size - 1] = OmronWlpFrame.bcc(frame, frame.size - 1)
        return frame
    }

    @Test
    fun `parses a read response`() {
        val payload = ByteArray(32) { (0xA0 + it).toByte() }
        val parsed = OmronWlpFrame.parseResponse(readResponse(0x02C0, payload))

        assertThat(parsed).isNotNull()
        assertThat(parsed!!.type).isEqualTo(OmronWlpFrame.TYPE_READ)
        assertThat(parsed.address).isEqualTo(0x02C0)
        assertThat(parsed.data).isEqualTo(payload)
        assertThat(parsed.result).isEqualTo(0)
    }

    @Test
    fun `parses the session end result code`() {
        val parsed = OmronWlpFrame.parseResponse("088f000000000087".asBytes())

        assertThat(parsed).isNotNull()
        assertThat(parsed!!.type).isEqualTo(OmronWlpFrame.TYPE_END)
        assertThat(parsed.result).isEqualTo(0)
    }

    @Test
    fun `rejects a frame whose checksum does not match`() {
        val frame = readResponse(0x02C0, ByteArray(32) { it.toByte() })
        frame[10] = (frame[10] + 1).toByte()

        assertThat(OmronWlpFrame.parseResponse(frame)).isNull()
    }

    @Test
    fun `rejects truncated frames`() {
        val frame = readResponse(0x02C0, ByteArray(32) { it.toByte() })

        assertThat(OmronWlpFrame.parseResponse(frame.copyOf(20))).isNull()
        assertThat(OmronWlpFrame.parseResponse(ByteArray(4))).isNull()
    }

    @Test
    fun `ignores padding after the declared frame length`() {
        // Channels are 16 bytes wide, so a 40-byte frame arrives inside 48 bytes of notifications.
        val payload = ByteArray(32) { (it * 3).toByte() }
        val padded = readResponse(0x0890, payload) + ByteArray(8) { 0x55 }

        val parsed = OmronWlpFrame.parseResponse(padded)

        assertThat(parsed).isNotNull()
        assertThat(parsed!!.data).isEqualTo(payload)
    }

    @Test
    fun `treats an under-filled read as erased memory rather than dropping the frame`() {
        // The device declares 32 payload bytes but the frame only has room for 8.
        val frame = byteArrayOf(0x10, 0x81.toByte(), 0x00, 0x02, 0xC0.toByte(), 0x20) +
            ByteArray(8) + byteArrayOf(0x00, 0x00)
        frame[frame.size - 1] = OmronWlpFrame.bcc(frame, frame.size - 1)

        val parsed = OmronWlpFrame.parseResponse(frame)

        assertThat(parsed).isNotNull()
        assertThat(parsed!!.data.size).isEqualTo(32)
        assertThat(parsed.data.all { it == 0xFF.toByte() }).isTrue()
        assertThat(parsed.short).isTrue()
    }

    @Test
    fun `VIVA 360+ pairing changes only the clock and the flag of its user`() {
        val settings = ByteArray(OmronViva360Settings.SIZE) { if (it < 24 || it >= 48) it.toByte() else 0 }
        hex("01 00 00 00 00 00 01 ff").copyInto(settings, 40)
        val now = java.util.GregorianCalendar(2026, java.util.Calendar.DECEMBER, 31, 9, 5, 7)

        val writes = OmronViva360Settings.completePairing(settings, 2, now)!!

        assertThat(writes.map { it.address }).containsExactly(0x01B0 + 80, 0x01B0, 0x01B0 + 24).inOrder()
        assertThat(writes[0].data).isEqualTo(settings.copyOfRange(80, 96))
        assertThat(writes[1].data).isEqualTo(settings.copyOf(24))
        assertThat(writes[2].data)
            .isEqualTo(hex("1a 0c 1f 09 05 07 5a 00 00 00 00 00 00 00 00 00 05 00 00 00 00 00 05 ff"))
        assertThat(OmronWlpFrame.writeEeprom(0x01B0, hex("01 02"))).isEqualTo(hex("0a 01 c0 01 b0 02 01 02 00 7b"))
    }
}
