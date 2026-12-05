package com.health.openscale.core.bluetooth.scales

import android.bluetooth.le.ScanResult
import android.os.SystemClock
import androidx.core.util.size
import com.health.openscale.core.bluetooth.data.ScaleMeasurement
import com.health.openscale.core.bluetooth.data.ScaleUser
import com.health.openscale.core.bluetooth.libs.StandardImpedanceLib
import com.health.openscale.core.data.Kcal
import com.health.openscale.core.data.MeasurementType
import com.health.openscale.core.data.Ohm
import com.health.openscale.core.data.Kg
import com.health.openscale.core.data.Percent
import com.health.openscale.core.service.ScannedDeviceInfo
import com.health.openscale.core.utils.ConverterUtils
import java.util.Date

class SalenteSlimFitHandler : ScaleDeviceHandler() {

    companion object {
        private const val IMPEDANCE_TIMEOUT_MS = 12000L
    }

    private var hasPublished = false
    private var stableSince: Long? = null

    override fun supportFor(device: ScannedDeviceInfo): DeviceSupport? {
        val name = device.name.uppercase()
        if (name == "F7A") {
            // This handler supports the device. Return a description.
            return DeviceSupport(
                displayName = "Salente SlimFit",
                capabilities = setOf(
                    DeviceCapability.LIVE_WEIGHT_STREAM,
                    DeviceCapability.BODY_COMPOSITION
                ),
                implemented = setOf( // Be honest about what you have implemented so far.
                    DeviceCapability.LIVE_WEIGHT_STREAM
                ),
                linkMode = LinkMode.BROADCAST_ONLY // Or BROADCAST_ONLY, CLASSIC_SPP
            )
        }

        // This handler does not support the device.
        return null

    }

    override fun onAdvertisement(result: ScanResult, user: ScaleUser): BroadcastAction {
        if(hasPublished)
            return BroadcastAction.IGNORED
        val manufacturerSpecifiData = result.scanRecord?.manufacturerSpecificData
        if (manufacturerSpecifiData == null)
            return BroadcastAction.IGNORED
        // Scale reports 0x0100 as company ID
        val payload = manufacturerSpecifiData.get(0x0100)
        if(payload == null)
            return BroadcastAction.IGNORED
        // All observable packets have 17 bytes
        if(payload.size != 17)
            return BroadcastAction.IGNORED
        if(payload[1] != 0x03.toByte() || payload[2] != 0x17.toByte())
            return BroadcastAction.IGNORED

        //Checksum validation
        var sum = 0
        for (i in 9..15) {
            sum = (sum + (payload[i].toInt() and 0xFF)) and 0xFF
        }
        if (sum != (payload[16].toInt() and 0xFF)) {
            return BroadcastAction.IGNORED
        }
        val packetAddress = (3..8).joinToString(":") { "%02X".format(payload[it].toInt() and 0xFF) }
        if (!result.device.address.equals(packetAddress, ignoreCase = true)) {
            logI("Device address does not match packets")
            logD("Device address: ${result.device.address}, packet device address: $packetAddress")
            return BroadcastAction.IGNORED
        }

        val stable = (payload[14].toInt() ushr 4)  and  0x0F
        if(stable != 0xA){
            logD("Weight not stable, continuing")
            stableSince = null
            return BroadcastAction.CONSUMED_KEEP_SCANNING
        }
        logD("Weight stable, waiting for impedance")

        val division = payload[9].toUByte().toInt()
        val weight = (ConverterUtils.fromUnsignedInt16Be(payload, 10)) / 100.0f

        val measurement = ScaleMeasurement().apply {
            userId = user.id
            dateTime = Date()
            this[MeasurementType.WEIGHT] = Kg(weight)
        }


        //TODO: Handle if user has socks
        val impedance = ConverterUtils.fromUnsignedInt16Be(payload,12)
        if (impedance <= 0){
            val now = SystemClock.elapsedRealtime()
            if(stableSince == null)
                stableSince = now
            logD("Impedance 0, first measurement: $stableSince, now: $now")
            if((now - stableSince!!) > IMPEDANCE_TIMEOUT_MS ) {
                logI("Weight only measurement done, publishing")
                publish(measurement)
                hasPublished = true
                return BroadcastAction.CONSUMED_STOP
            }
            return BroadcastAction.CONSUMED_KEEP_SCANNING
        }



        measurement[MeasurementType.IMPEDANCE] = Ohm(impedance.toFloat())
        val lib = StandardImpedanceLib(
            gender = user.gender,
            age = user.age,
            weightKg = weight.toDouble(),
            heightM = user.bodyHeight / 100.0,
            impedance = impedance.toDouble(),
        )

        measurement[MeasurementType.BODY_FAT] = Percent(lib.totalFatPercentage.toFloat())
        measurement[MeasurementType.WATER] = Percent(lib.totalBodyWaterPercentage.toFloat())
        measurement[MeasurementType.MUSCLE] = Percent(lib.skeletalMusclePercentage.toFloat())
        measurement[MeasurementType.BONE] = Kg(lib.boneMassKg.toFloat())
        measurement[MeasurementType.BMR] = Kcal(lib.basalMetabolicRate.toFloat())
        measurement[MeasurementType.LBM] = Kg(lib.fatFreeMassKg.toFloat())

        publish(measurement)
        hasPublished = true
        return BroadcastAction.CONSUMED_STOP
    }

    override fun onDisconnected() {
        hasPublished = false
        stableSince = null
    }
}