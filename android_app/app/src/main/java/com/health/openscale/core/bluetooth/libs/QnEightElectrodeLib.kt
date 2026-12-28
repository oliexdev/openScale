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
package com.health.openscale.core.bluetooth.libs

import java.util.Locale
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Result record (opcode 0xB1) of 8-electrode QN "VA" scales such as the GE CS 10 G with handlebar,
 * and the GE app's calculation of the segment masses, which the scale itself never sends.
 */
object QnEightElectrodeLib {

    /** One value per body segment, sides as the person on the scale sees them. */
    data class Segments(
        val leftArm: Float,
        val rightArm: Float,
        val torso: Float,
        val leftLeg: Float,
        val rightLeg: Float,
    ) {
        /** Mean of the left and right hand-to-foot path. */
        val wholeBodyPath: Float get() = (leftArm + rightArm + leftLeg + rightLeg) / 2f + torso
    }

    /** Resistances in ohms; null when the handlebar was not held. */
    data class Record(val weightKg: Float, val ohm20kHz: Segments?, val ohm100kHz: Segments?)

    data class Composition(val fatKg: Segments, val muscleKg: Segments)

    /** Resistances averaged over the weigh-ins so far; [history] is the input for the next one. */
    data class Average(val ohm20kHz: Segments, val ohm100kHz: Segments, val history: String)

    /**
     * [payload] is the record without header and checksum, little-endian: user index, weight
     * (0.01 kg), then a 20 kHz / 100 kHz pair (0.1 ohm) for each arm, each leg and the trunk.
     */
    fun parse(payload: ByteArray): Record? {
        if (payload.size < 23) return null
        fun u16(offset: Int) =
            (payload[offset].toInt() and 0xFF) or ((payload[offset + 1].toInt() and 0xFF) shl 8)

        // First arm = right: only this order reproduces the arms on the GE app's screen.
        fun ohm(first: Int) = Segments(
            rightArm = u16(first) / 10f,
            leftArm = u16(first + 4) / 10f,
            leftLeg = u16(first + 8) / 10f,
            rightLeg = u16(first + 12) / 10f,
            torso = u16(first + 16) / 10f,
        ).takeIf { s -> listOf(s.leftArm, s.rightArm, s.torso, s.leftLeg, s.rightLeg).all { it > 0f } }

        val low = ohm(3)
        val high = ohm(5)
        val complete = low != null && high != null
        return Record(u16(1) / 100f, low.takeIf { complete }, high.takeIf { complete })
    }

    /**
     * The GE app calculates with averaged resistances, because a single reading varies a lot over the
     * day. A Kalman filter per resistance: the second weigh-in counts about half, the tenth 10 %, and
     * later ones down to 3 %. Steps and constants were worked out from the disassembly of
     * `FilterImpedanceWithModel` in the app's `libyolanda_calc.so` and checked against its results.
     *
     * [history] holds a value and its variance for each resistance, then the BMI; null at first.
     * shortcut: a weigh-in later deleted or given to another user stays in the average, store the
     * history per weigh-in to undo it.
     */
    fun average(
        history: String?, weightKg: Float, heightCm: Float, age: Int, isMale: Boolean,
        ohm20kHz: Segments, ohm100kHz: Segments,
    ): Average {
        val weight = weightKg.toDouble()
        val height = heightCm.toDouble()
        val bmi = weight / (height * height) * 10000
        val ohm = ohm20kHz.toArray() + ohm100kHz.toArray()
        val torsoTrust = correctTorso(ohm, weight, height, age, isMale)

        val old = history?.split(',')?.mapNotNull { it.toDoubleOrNull() }?.takeIf { it.size == 21 }
        val variances = ohm.indices.map { i ->
            if (old == null) return@map 1.0
            val expected = old[2 * i] + OHM_PER_BMI[i] * (bmi - old.last())
            val variance = old[2 * i + 1] + 0.001
            val gain = variance / (variance + 1 / (torsoTrust[i] ?: 0.9))
            ohm[i] = expected + gain * (ohm[i] - expected)
            variance * (1 - gain)
        }
        fun segments(first: Int) = List(5) { tenths(ohm[first + it]).toFloat() }
            .let { (leftArm, rightArm, torso, leftLeg, rightLeg) -> Segments(leftArm, rightArm, torso, leftLeg, rightLeg) }
        return Average(
            segments(0), segments(5),
            ohm.indices.joinToString("") { "%.2f,%.5f,".format(Locale.ROOT, ohm[it], variances[it]) } +
                "%.2f".format(Locale.ROOT, bmi)
        )
    }

    /**
     * Pulls implausible torso resistances in [ohm] (20 kHz, then 100 kHz) towards the ones expected
     * from the other segments. Returns by index how far the measured ones are trusted, from 0.05 to 1.
     */
    private fun correctTorso(ohm: DoubleArray, weight: Double, height: Double, age: Int, isMale: Boolean): Map<Int, Double> {
        val armsToLegs = (ohm[0] + ohm[1]) / (ohm[3] + ohm[4])
        val expectedLow =
            if (isMale) 11.9499635 + 0.0381961417 * (ohm[0] + armsToLegs) + 0.0392096129 * age
            else 29.045139 + 0.0298872628 * ohm[0] - 0.067983829 * height - 2.84880707 * armsToLegs
        val expectedHigh =
            if (isMale) 0.91968298 * expectedLow + 0.015478 * weight - 2.54458094
            else 0.987635016 * expectedLow + 0.023612 * weight - 3.67808294
        return mapOf(2 to expectedLow, 7 to expectedHigh).mapValues { (i, expected) ->
            val trust = exp(-((expected - ohm[i]) / 6).pow(2) / 2).coerceAtLeast(0.05)
            ohm[i] = trust * ohm[i] + (1 - trust) * expected
            trust
        }
    }

    /**
     * Segment masses for the whole-body [fatPercent] (above 0) and the resistances from [average], as
     * the GE app calculates them, including its rounding of intermediate values. The formulas and
     * coefficients were determined by tracing the app's `libyolanda_calc.so` in an emulator, a few
     * limits from its disassembly. Null, as in the app, when a resistance is above 700 ohms.
     */
    fun composition(
        weightKg: Float, heightCm: Float, age: Int, isMale: Boolean, fatPercent: Float,
        ohm20kHz: Segments, ohm100kHz: Segments,
    ): Composition? {
        val weight = weightKg.toDouble()
        val height = heightCm.toDouble()
        val bmi = weight / (height * height) * 10000
        val ohm = ohm20kHz.toArray() + ohm100kHz.toArray()
        if (ohm.any { it > 700 }) return null

        val inputs = doubleArrayOf(1.0, height, weight, bmi) + ohm + ohm.map { height * height / it }
        fun DoubleArray.applied() = indices.sumOf { this[it] * inputs[it] }
        fun range(bmi: Double) = if (bmi < 19) 0 else if (bmi < 24) 1 else if (bmi < 31) 2 else 3
        // Within 0.2 of a limit the mean of both formulas is used.
        fun Array<DoubleArray>.forBmi() =
            (this[range(bmi - 0.2)].applied() + this[range(bmi + 0.2)].applied()) / 2

        // A second whole-body estimate, only used to split the values shown to the user.
        val rawFat = FAT_PERCENT.forBmi()
        val segmentalFat = if (rawFat <= 0) 2.1 else rawFat.coerceAtMost(70.0)
        val fatKg = weight * segmentalFat / 100
        val leanKg = LEAN.forBmi()
        val boneKg = weight - fatKg - leanKg
        val muscleKg = tenths(weight - fatKg - when {
            boneKg > 0.051 * weight -> 0.05 * weight
            boneKg < 0.039 * weight -> 0.04 * weight
            else -> boneKg
        })

        fun segments(kg: DoubleArray, limit: Double, scale: Double): Segments {
            kg[2] = minOf(kg[2], limit - (kg[0] + kg[1] + kg[3] + kg[4]))
            fun result(i: Int) = (kg[i].coerceAtLeast(0.1) * scale).toFloat()
            return Segments(result(0), result(1), result(2), result(3), result(4))
        }

        val shownLeanKg = weight * (100 - fatPercent) / 100
        return Composition(
            fatKg = segments(
                DoubleArray(5) { fatKg * (FAT[it].applied() + FAT_SQUARED[it] * fatKg) },
                limit = 0.95 * fatKg,
                scale = fatPercent / tenths(segmentalFat).coerceAtLeast(2.1),
            ),
            muscleKg = segments(
                DoubleArray(5) { MUSCLE[it].applied() },
                limit = 0.98 * leanKg,
                scale = (if (isMale) 0.95 else 0.94) * shownLeanKg / muscleKg,
            ),
        )
    }

    private fun tenths(value: Double) = (value * 10).roundToInt() / 10.0

    private fun Segments.toArray() =
        doubleArrayOf(leftArm.toDouble(), rightArm.toDouble(), torso.toDouble(), leftLeg.toDouble(), rightLeg.toDouble())

    /** Visceral fat rating as in the GE app. */
    fun visceralFat(weightKg: Float, bmi: Float, fatPercent: Float, isMale: Boolean): Int {
        val fatKg = weightKg * fatPercent / 100f
        val rating =
            if (isMale) 0.8666f * bmi + 0.0082f * fatPercent + 0.026f * fatKg - 14.2692f
            else 0.8895f * bmi + 0.0943f * fatPercent - 0.0534f * fatKg - 16.215f
        return rating.toInt().coerceIn(1, 30)
    }

    /** Metabolic age. shortcut: linear in BMI, typically 2 years off the GE app's, at worst 10. */
    fun metabolicAge(bmi: Float, age: Int): Int = (age + 0.705f * bmi - 17.1f).roundToInt()

    /** Expected change of each resistance per BMI unit. */
    private val OHM_PER_BMI = doubleArrayOf(-7.35, -6.69, -0.41, -4.62, -4.66, -6.84, -6.17, -0.34, -4.41, -4.45)

    // Columns: constant, height (cm), weight (kg), BMI, then the resistances of left arm, right arm,
    // torso, left leg and right leg at 20 kHz and at 100 kHz, then height^2 / resistance likewise.
    // FAT_PERCENT and LEAN (kg) have a row per BMI range: below 19, 24, 31 and above. MUSCLE (kg) and
    // FAT (share of the fat mass) have one per segment, in the order of the resistances.
    private val FAT_PERCENT = arrayOf(
        doubleArrayOf(
            -62.0719292, 0.0368398343, 0.117346517, 3.4559519,
            -0.0616480615, 0.0597823384, -0.463379763, 0.154847544, -0.186575011,
            0.0722113347, -0.0170962517, 0.814030967, -0.178536259, 0.206149678,
            0.0, 0.791405621, -0.0121626217, 0.86543074, -0.0626974575,
            -0.135380461, -0.559457501, 0.00153436018, -0.833669635, 0.0,
        ),
        doubleArrayOf(
            -84.3328165, 0.138551403, -0.229638126, 3.53800798,
            -0.0456856095, 0.0316047765, -0.381011676, -0.0877589672, -0.167350903,
            0.0730061553, 0.00260679672, 0.876003772, 0.0735371841, 0.224774421,
            0.0, 0.541779103, -0.00479915641, 0.162537865, 0.0,
            -0.0260945734, -0.443024532, -0.00163585952, -0.237213665, 0.038991889,
        ),
        doubleArrayOf(
            -51.7933052, -0.0169194883, -0.101817515, 2.51905588,
            -0.0435357325, 0.14029055, -0.10488574, -0.348363449, 0.125732199,
            0.0528168585, -0.0900681925, 0.558860341, 0.38104613, -0.111714031,
            0.0, 0.736380305, 0.00256324936, -0.254561783, 0.512554241,
            -0.0892105114, -0.544909559, -0.00762367319, 0.181677571, -0.441481841,
        ),
        doubleArrayOf(
            -46.7525373, 0.445770046, -0.216923234, 1.87284419,
            0.298646058, -0.464444098, 0.000795515612, -0.532486269, 0.338137305,
            -0.0557549251, 0.345097223, -0.794653213, 0.483203987, -0.328523954,
            0.0, -0.482099549, 0.0105183085, 0.0963700966, 0.0967161464,
            0.49629828, 0.0, -0.0262851905, -0.260727801, 0.0,
        ),
    )
    private val LEAN = arrayOf(
        doubleArrayOf(
            -16.1303245, 0.215831193, 0.0773157614, -0.151451961,
            0.00778784609, 0.0708576483, 0.211615018, 0.00204306649, 0.0129550232,
            -0.025712771, -0.0562554969, -0.394561653, 0.00913627557, -0.0287596092,
            -0.143851227, 0.299588113, 0.00411836556, -0.081775376, -0.295727999,
            0.140618967, -0.114465506, -0.000117311585, 0.129762508, 0.25101306,
        ),
        doubleArrayOf(
            -23.3998158, 0.268328324, 0.0773157614, -0.151451961,
            0.0112626312, -0.0089832365, 0.448976087, -0.127425191, 0.0745404613,
            0.00394425099, -0.0173457947, -0.483769768, 0.159246429, -0.0990928424,
            -0.143851227, -0.247742227, 0.00753212868, -0.581496817, -0.0116648941,
            0.290901903, 0.160391284, 0.000786700644, 0.596664395, -0.0163514984,
        ),
        doubleArrayOf(
            -31.598403, 0.276706453, 0.0773157614, -0.151451961,
            0.0281735199, 0.0364671414, 0.579095421, -0.0139012851, 0.04544415,
            -0.0214809387, -0.0688678655, -0.500767224, 0.0701674296, -0.0934567173,
            -0.143851227, -0.113604499, 0.0138360349, -0.503457328, 0.171049605,
            0.226867543, 0.0835445467, -0.000878292099, 0.558934638, -0.196775925,
        ),
        doubleArrayOf(
            -36.197189, 0.201375802, 0.0773157614, -0.151451961,
            -0.12570502, 0.23812869, -1.18907934, -0.0731375751, 0.23508394,
            0.209639014, -0.282226923, -0.0156938484, 0.179117363, -0.266427031,
            -0.143851227, 0.0142891594, -0.0175658932, -0.0725013103, 0.047470871,
            0.391038216, 0.0, 0.00655607371, 0.237958116, 0.0,
        ),
    )
    private val MUSCLE = arrayOf(
        doubleArrayOf(
            -1.19036402, 0.0018781601, 0.0166938406, -0.0059657034,
            0.00108279916, 0.00623620236, 0.00767261828, 0.00741869757, -0.00102138089,
            -0.000989946219, -0.00638866486, -0.00752485488, -0.00790731135, 0.000484540528,
            -0.00252909146, 0.00170116802, 0.000333360732, -0.00683724858, -0.00521737646,
            0.0288855559, 0.0, 0.00015602198, 0.00354790513, 0.0,
        ),
        doubleArrayOf(
            -1.15087785, 0.00140227363, 0.016886127, -0.00652969952,
            -0.00154742638, 0.00933322018, 0.00721392366, 0.00749246426, -0.00108048088,
            0.00126107759, -0.00909869741, -0.007346482, -0.0078315873, 0.000422816213,
            -0.0321921329, 0.0338031591, 0.000323903204, -0.00705385635, -0.00539423804,
            0.0270176974, 0.0, 0.000157296518, 0.00390858969, 0.0,
        ),
        doubleArrayOf(
            -9.8642581, 0.0785639237, 0.106264092, -0.0137722556,
            -0.000980037979, 0.0497736217, 0.0486768905, 0.0518472117, -0.00595088699,
            0.000255345088, -0.0505763103, -0.0483154435, -0.0547567729, 0.00222271879,
            -0.134733902, 0.0888751906, 0.00152424838, -0.0567726537, -0.0312730352,
            0.184903742, 0.0, 0.000778082941, 0.0353619485, 0.0,
        ),
        doubleArrayOf(
            -10.553687, 0.0780522796, 0.0257201062, -0.0393479182,
            0.00373657598, 0.0218048634, 0.00796841566, 0.0257405778, -0.000423737845,
            -0.00473558829, -0.0220714469, -0.00930144163, -0.0264143792, -0.00182031172,
            -0.0649596045, 0.00648029282, -0.000121024983, 0.00358493878, -0.00537765902,
            0.0555860881, 0.0, 5.71289693e-5, 0.0319340352, 0.0,
        ),
        doubleArrayOf(
            -10.4952084, 0.0754913872, 0.0252576125, -0.0380100332,
            0.00377490221, 0.0216613766, 0.00894003268, 0.017356969, 0.00894142187,
            -0.0047702881, -0.0219406123, -0.00988835913, -0.017876302, -0.0109602628,
            -0.0652863754, 0.00639195814, -0.000111762515, -0.0324314432, 0.0333819762,
            0.0558433533, 0.0, 5.8537277e-5, 0.0317251281, 0.0,
        ),
    )
    private val FAT = arrayOf(
        doubleArrayOf(
            0.253212832, -0.00123542468, 0.00222238036, -0.0032569785,
            8.47804822e-5, 5.49652724e-5, 0.000611154125, -0.0010277077, -1.56272725e-5,
            -4.6029248e-5, -0.000195258147, -0.000876917175, 0.00123697079, 8.63474189e-5,
            0.00312116678, -0.000367732688, 7.18024782e-6, -0.00178094856, 0.000208549811,
            -0.00326869751, 0.0, -2.31228264e-5, 0.00167209037, 0.0,
        ),
        doubleArrayOf(
            0.21895346, -0.00109482108, 0.00202626756, -0.00255039911,
            0.000411046867, -0.00034713113, 0.000575863891, -0.000894644798, 1.67084311e-5,
            -0.00042577195, 0.000335495318, -0.00132256559, 0.00107632989, 3.29700661e-5,
            0.0038420938, -0.000995234819, -9.90212144e-6, -0.00129388174, 0.000206582963,
            -0.00314122205, 0.0, -2.09240006e-5, 0.00124696304, 0.0,
        ),
        doubleArrayOf(
            -0.103548895, -0.00108782098, 0.0325284344, 0.0543830092,
            0.00208410031, -0.00429285626, -0.025072062, 0.000426771547, -6.59556938e-5,
            -0.00190735658, 0.00488868497, 0.0256450979, -0.00112349047, 2.46800496e-5,
            0.0247319531, -0.00341851602, -0.000430295633, 0.0269745769, 0.0,
            -0.0230183362, 0.0, -0.000172594616, -0.026078006, -0.0029033455,
        ),
        doubleArrayOf(
            0.160154448, 0.000934301022, -0.00894478024, -0.010406568,
            -0.000505084678, 0.00127043547, 0.0070917132, 0.000286924375, 3.80772821e-5,
            0.000501646344, -0.00137094447, -0.00677360096, -0.000329779762, 3.05236129e-5,
            -0.00693758065, 0.000817234153, 0.000128436367, -0.00560741527, 0.0,
            0.00640956456, 0.0, 2.32244973e-5, 0.00544972439, 0.000899366384,
        ),
        doubleArrayOf(
            0.179460054, 0.000824406745, -0.00865478681, -0.0104532146,
            -0.000484087662, 0.0012474079, 0.00689449713, 0.000439100122, 6.43606695e-5,
            0.000521878613, -0.00137258006, -0.00666394035, -0.000424366806, -0.0001070061,
            -0.00686779291, 0.000796425669, 0.000126498851, -0.0049537118, 0.0,
            0.00639123107, 0.0, 2.15192192e-5, 0.00472376772, 0.000988462804,
        ),
    )
    private val FAT_SQUARED = doubleArrayOf(0.0, 0.0, -0.0557601824, 0.013002549, 0.0127009511)
}
