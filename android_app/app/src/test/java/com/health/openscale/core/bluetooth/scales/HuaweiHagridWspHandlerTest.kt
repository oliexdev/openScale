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

import android.util.SparseArray
import com.google.common.truth.Truth.assertThat
import com.health.openscale.core.data.MeasurementType
import com.health.openscale.R
import com.health.openscale.core.bluetooth.data.ScaleMeasurement
import com.health.openscale.core.bluetooth.data.ScaleUser
import com.health.openscale.core.bluetooth.libs.HuaweiHagridWspLib
import com.health.openscale.core.data.GenderType
import com.health.openscale.core.service.ScannedDeviceInfo
import kotlinx.coroutines.CoroutineScope
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.ArrayDeque
import java.util.Date
import java.util.UUID
import kotlin.coroutines.EmptyCoroutineContext
import com.health.openscale.core.bluetooth.ScaleCatalog.uuid16
import com.health.openscale.core.bluetooth.libs.HuaweiScale3BodyComposition

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HuaweiHagridWspHandlerTest {

    @Test
    fun `claims known Huawei Hagrid devices without claiming generic BIA`() {
        val scale2 = HuaweiHagridWspHandler().supportFor(device("HUAWEI Scale 2 Pro"))
        val scale3Pro = HuaweiHagridWspHandler().supportFor(device("Hagrid-B29"))
        val scale3 = HuaweiHagridWspHandler().supportFor(device("HUAWEI Scale 3"))
        val generic = HuaweiHagridWspHandler().supportFor(
            device("Generic BIA", services = intArrayOf(0x1805, 0x181B, 0x181C, 0x181D))
        )

        assertThat(scale2).isNotNull()
        assertThat(scale2!!.displayName).isEqualTo("HUAWEI Scale 2 Pro")
        assertThat(scale3Pro).isNotNull()
        assertThat(scale3Pro!!.displayName).isEqualTo("HUAWEI Scale 3 Pro")
        assertThat(scale3).isNotNull()
        assertThat(scale3!!.displayName).isEqualTo("HUAWEI Scale 3")
        assertThat(scale2.implemented).doesNotContain(DeviceCapability.USER_SYNC)
        assertThat(scale2.implemented).doesNotContain(DeviceCapability.UNIT_CONFIG)
        assertThat(generic).isNull()
    }

    @Test
    fun `claims product id from manufacturer or service data`() {
        val manufacturerData = SparseArray<ByteArray>().apply {
            put(0x027D, "model=007B".encodeToByteArray())
        }
        val manufacturerSupport = HuaweiHagridWspHandler().supportFor(
            device(name = "Unknown Scale", manufacturerData = manufacturerData)
        )
        val serviceSupport = HuaweiHagridWspHandler().supportFor(
            device(
                name = "Unknown Scale",
                serviceData = mapOf(uuid16(0xFD00) to "product=007B".encodeToByteArray())
            )
        )

        assertThat(manufacturerSupport).isNotNull()
        assertThat(serviceSupport).isNotNull()
        assertThat(manufacturerSupport!!.displayName).isEqualTo("HUAWEI Scale 2 Pro")
        assertThat(serviceSupport!!.displayName).isEqualTo("HUAWEI Scale 2 Pro")
    }

    @Test
    fun `raw standard weight notification publishes standard measurement`() {
        val handler = HuaweiHagridWspHandler()
        val callbacks = CapturingCallbacks()
        handler.connectToGeneric()
        handler.attach(
            transport = NoopTransport(),
            callbacks = callbacks,
            settings = InMemorySettings(),
            data = FixedDataProvider(ScaleUser(id = 7)),
            scope = CoroutineScope(EmptyCoroutineContext),
        )

        handler.handleNotification(
            characteristic = CHR_WEIGHT_MEASUREMENT,
            data = byteArrayOf(0x00, 0x8C.toByte(), 0x3C),
        )

        assertThat(callbacks.published).hasSize(1)
        assertThat(callbacks.published.single().userId).isEqualTo(7)
        assertThat(callbacks.published.single()[MeasurementType.WEIGHT]?.value).isWithin(0.0001f).of(77.5f)
    }

    @Test
    fun `does not send auth token when Hagrid secrets are not configured`() {
        val handler = HuaweiHagridWspHandler()
        val transport = CapturingTransport.allHagrid()
        handler.connectTo(device("HUAWEI Scale 2 Pro", address = HAGRID_ADDRESS))
        handler.attach(
            transport = transport,
            callbacks = CapturingCallbacks(),
            settings = InMemorySettings(),
            data = FixedDataProvider(ScaleUser(id = 7)),
            scope = CoroutineScope(EmptyCoroutineContext),
        )

        handler.handleConnected(ScaleUser(id = 7))
        sendWspNotification(handler, CHR_REQUEST_AUTH, ByteArray(16) { it.toByte() })

        assertThat(transport.writes.map { it.characteristic }).doesNotContain(CHR_AUTH_TOKEN)
        assertThat(transport.writes.map { it.characteristic }).contains(CHR_REALTIME_WEIGHT)
    }

    @Test
    fun `auth challenge with trailing status byte authenticates using first 16 bytes`() {
        // Some firmwares send randA || status (17 bytes), e.g. Scale 3 fw 2.0.0.70.
        val randA = ByteArray(16) { it.toByte() }
        val randB = ByteArray(16) { (it + 16).toByte() }
        val cak = ByteArray(16) { (it + 64).toByte() }
        val c1 = ByteArray(16) { (it + 80).toByte() }
        val c2 = ByteArray(16) { (it + 96).toByte() }
        val handler = HuaweiHagridWspHandler(randomBytes = { size ->
            assertThat(size).isEqualTo(16)
            randB
        })
        val settings = InMemorySettings().apply {
            putString(HuaweiHagridWspHandler.SETTINGS_KEY_CAK_HEX, cak.toHex())
            putString(HuaweiHagridWspHandler.SETTINGS_KEY_C1_HEX, c1.toHex())
            putString(HuaweiHagridWspHandler.SETTINGS_KEY_C2_HEX, c2.toHex())
        }
        val transport = CapturingTransport.allHagrid()
        handler.connectTo(device("HUAWEI Scale 3", address = HAGRID_ADDRESS))
        handler.attach(
            transport = transport,
            callbacks = CapturingCallbacks(),
            settings = settings,
            data = FixedDataProvider(ScaleUser(id = 7)),
            scope = CoroutineScope(EmptyCoroutineContext),
        )

        handler.handleConnected(ScaleUser(id = 7))
        sendWspNotification(handler, CHR_REQUEST_AUTH, randA + byteArrayOf(0x00))

        assertThat(transport.reassembleWritesTo(CHR_AUTH_TOKEN))
            .isEqualTo(HuaweiHagridWspLib.buildAuthTokenPayload(randA, randB, cak))
    }

    @Test
    fun `non Scale 3 Hagrid realtime notification is never published`() {
        // Generic model starts with the DOBBY profile → not SCALE_3 → always progress-only.
        val handler = HuaweiHagridWspHandler()
        val callbacks = CapturingCallbacks()
        handler.connectToGeneric()
        handler.attach(
            transport = NoopTransport(),
            callbacks = callbacks,
            settings = InMemorySettings(),
            data = FixedDataProvider(ScaleUser(id = 7)),
            scope = CoroutineScope(EmptyCoroutineContext),
        )

        sendWspNotification(handler, CHR_REALTIME_WEIGHT, realtimePayload())

        assertThat(callbacks.published).isEmpty()
        assertThat(callbacks.infos.map { it.resId })
            .contains(R.string.bluetooth_scale_info_measuring_weight)
        assertThat(callbacks.infos.single().args.single() as Float)
            .isWithin(0.0001f).of(77.32f)
    }

    @Test
    fun `non Scale 3 Hagrid realtime notification is not published even after status=0`() {
        // Explicitly verify that measurementStatusReady=true does not enable realtime
        // persistence on non-SCALE_3 families.
        val handler = HuaweiHagridWspHandler()
        val callbacks = CapturingCallbacks()
        handler.connectTo(device("HUAWEI Scale 2 Pro"))
        handler.attach(
            transport = NoopTransport(),
            callbacks = callbacks,
            settings = InMemorySettings(),
            data = FixedDataProvider(ScaleUser(id = 7)),
            scope = CoroutineScope(EmptyCoroutineContext),
        )

        sendWspNotification(handler, CHR_MEASUREMENT_STATUS_RESULT, byteArrayOf(0x00))
        sendWspNotification(handler, CHR_REALTIME_WEIGHT, realtimePayload())

        assertThat(callbacks.published).isEmpty()
    }

    @Test
    fun `Scale 3 realtime notification before status=0 is published immediately`() {
        val handler = HuaweiHagridWspHandler()
        val callbacks = CapturingCallbacks()
        handler.connectTo(device("HUAWEI Scale 3"))
        handler.attach(
            transport = NoopTransport(),
            callbacks = callbacks,
            settings = InMemorySettings(),
            data = FixedDataProvider(ScaleUser(id = 7)),
            scope = CoroutineScope(EmptyCoroutineContext),
        )

        sendWspNotification(handler, CHR_REALTIME_WEIGHT, realtimePayload())

        assertThat(callbacks.published).hasSize(1)
        assertThat(callbacks.published.single()[MeasurementType.WEIGHT]?.value).isWithin(0.0001f).of(77.32f)
        assertThat(callbacks.infos.map { it.resId })
            .contains(R.string.bluetooth_scale_info_measuring_weight)
    }

    @Test
    fun `Scale 3 profile survives product-info reporting a shared product id`() {
        // A Scale 3 on fw 2.0.0.70 reports smartProductId "M0CJ", which is also
        // used by the generic DOBBY family. The specific scan-derived profile
        // must not be downgraded — otherwise realtime stays progress-only and
        // no measurement is ever published.
        val user = ScaleUser(
            id = 7,
            birthday = Date(946684800000L),
            bodyHeight = 175f,
            gender = GenderType.MALE,
        )
        val handler = HuaweiHagridWspHandler()
        val callbacks = CapturingCallbacks()
        handler.connectTo(device("HUAWEI Scale 3"))
        handler.attach(
            transport = NoopTransport(),
            callbacks = callbacks,
            settings = InMemorySettings(),
            data = FixedDataProvider(user),
            scope = CoroutineScope(EmptyCoroutineContext),
        )

        sendWspNotification(handler, CHR_PRODUCT_INFO, "M0CJ7".encodeToByteArray())
        sendWspNotification(handler, CHR_REALTIME_WEIGHT, scale3CompositionRealtimePayload())

        assertThat(callbacks.published).hasSize(1)
        val measurement = callbacks.published.single()
        assertThat(measurement[MeasurementType.WEIGHT]?.value).isWithin(0.0001f).of(77.32f)
        assertThat(measurement[MeasurementType.BODY_FAT]?.value).isGreaterThan(0f)
    }

    @Test
    fun `Scale 3 realtime publishes computed fat and preserves parsed impedances`() {
        val user = ScaleUser(
            id = 7,
            birthday = Date(946684800000L),
            bodyHeight = 175f,
            gender = GenderType.MALE,
        )
        val handler = HuaweiHagridWspHandler()
        val callbacks = CapturingCallbacks()
        handler.connectTo(device("HUAWEI Scale 3"))
        handler.attach(
            transport = NoopTransport(),
            callbacks = callbacks,
            settings = InMemorySettings(),
            data = FixedDataProvider(user),
            scope = CoroutineScope(EmptyCoroutineContext),
        )

        sendWspNotification(handler, CHR_REALTIME_WEIGHT, scale3CompositionRealtimePayload())

        assertThat(callbacks.published).hasSize(1)
        val measurement = callbacks.published.single()
        val expectedComposition = HuaweiScale3BodyComposition.calculate(
            heightCm = user.bodyHeight,
            weightKg = 77.32f,
            ageYears = user.age,
            sex = HuaweiScale3BodyComposition.Sex.MALE,
            impedanceOhm = 350.0,
        )
        assertThat(expectedComposition).isNotNull()
        assertThat(measurement[MeasurementType.WEIGHT]?.value).isWithin(0.0001f).of(77.32f)
        assertThat(measurement[MeasurementType.BODY_FAT]?.value).isWithin(0.0001f).of(expectedComposition!!.bodyFatPercent)
        // The stored low-frequency impedance is the very value the composition model was fed,
        // so a measurement can still be interpreted from what is in the database.
        assertThat(measurement[MeasurementType.IMPEDANCE_LOW]?.value).isWithin(0.0001f).of(350f)
        assertThat(measurement[MeasurementType.IMPEDANCE]?.value).isWithin(0.0001f).of(600f)

        // Subsequent realtime notifications in the same cycle are ignored for persistence.
        sendWspNotification(handler, CHR_REALTIME_WEIGHT, scale3CompositionRealtimePayload())
        assertThat(callbacks.published).hasSize(1)
    }

    @Test
    fun `Scale 3 realtime before status=0 is published immediately and status=0 does not duplicate`() {
        // The Scale 3 sends the final stable realtime notification well before status=0.
        // Persist it immediately; status=0 only closes the hardware/display cycle.
        val handler = HuaweiHagridWspHandler()
        val callbacks = CapturingCallbacks()
        handler.connectTo(device("HUAWEI Scale 3"))
        handler.attach(
            transport = NoopTransport(),
            callbacks = callbacks,
            settings = InMemorySettings(),
            data = FixedDataProvider(ScaleUser(id = 7)),
            scope = CoroutineScope(EmptyCoroutineContext),
        )

        // Realtime arrives first and is published immediately.
        sendWspNotification(handler, CHR_REALTIME_WEIGHT, realtimePayload())
        assertThat(callbacks.published).hasSize(1)
        assertThat(callbacks.published.single()[MeasurementType.WEIGHT]?.value).isWithin(0.0001f).of(77.32f)
        assertThat(callbacks.infos.map { it.resId })
            .contains(R.string.bluetooth_scale_info_measuring_weight)

        // status=0 must not publish the same result again.
        sendWspNotification(handler, CHR_MEASUREMENT_STATUS_RESULT, byteArrayOf(0x00))
        assertThat(callbacks.published).hasSize(1)

        // Any further realtime notifications in the same completed cycle are ignored.
        sendWspNotification(handler, CHR_REALTIME_WEIGHT, realtimePayload())
        assertThat(callbacks.published).hasSize(1)
    }

    @Test
    fun `Hagrid history notification publishes non-terminal record and acknowledges next read`() {
        val handler = HuaweiHagridWspHandler()
        val callbacks = CapturingCallbacks()
        val transport = CapturingTransport(setOf(SVC_BODY_COMPOSITION to CHR_HISTORY_WEIGHT))
        handler.connectToGeneric()
        handler.attach(
            transport = transport,
            callbacks = callbacks,
            settings = InMemorySettings(),
            data = FixedDataProvider(ScaleUser(id = 7)),
            scope = CoroutineScope(EmptyCoroutineContext),
        )

        sendWspNotification(handler, CHR_HISTORY_WEIGHT, historyPayload(completeFlag = 0x01))

        assertThat(callbacks.published).hasSize(1)
        val measurement = callbacks.published.single()
        assertThat(measurement[MeasurementType.WEIGHT]?.value).isWithin(0.0001f).of(77.32f)
        assertThat(measurement[MeasurementType.BODY_FAT]?.value).isWithin(0.0001f).of(18.5f)
        assertThat(measurement[MeasurementType.HEART_RATE]?.value).isEqualTo(72)
        assertThat(measurement[MeasurementType.IMPEDANCE_LOW]?.value).isWithin(0.0001f).of(500f)
        assertThat(measurement[MeasurementType.IMPEDANCE]?.value).isWithin(0.0001f).of(600f)
        assertThat(measurement[MeasurementType.LBM]).isNull()
        assertThat(measurement[MeasurementType.BMR]).isNull()
        assertThat(transport.reassembleWriteMessagesTo(CHR_HISTORY_WEIGHT).last())
            .isEqualTo(byteArrayOf(0x00))
    }

    @Test
    fun `Hagrid history duplicate is acknowledged without duplicate publish`() {
        val handler = HuaweiHagridWspHandler()
        val callbacks = CapturingCallbacks()
        val transport = CapturingTransport(setOf(SVC_BODY_COMPOSITION to CHR_HISTORY_WEIGHT))
        handler.connectToGeneric()
        handler.attach(
            transport = transport,
            callbacks = callbacks,
            settings = InMemorySettings(),
            data = FixedDataProvider(ScaleUser(id = 7)),
            scope = CoroutineScope(EmptyCoroutineContext),
        )

        sendWspNotification(handler, CHR_HISTORY_WEIGHT, historyPayload(completeFlag = 0x01))
        sendWspNotification(handler, CHR_HISTORY_WEIGHT, historyPayload(completeFlag = 0x01))

        assertThat(callbacks.published).hasSize(1)
        assertThat(transport.reassembleWriteMessagesTo(CHR_HISTORY_WEIGHT)).hasSize(2)
    }

    @Test
    fun `Hagrid history terminal notification publishes without next-read ack`() {
        val handler = HuaweiHagridWspHandler()
        val callbacks = CapturingCallbacks()
        val transport = CapturingTransport(setOf(SVC_BODY_COMPOSITION to CHR_HISTORY_WEIGHT))
        handler.connectToGeneric()
        handler.attach(
            transport = transport,
            callbacks = callbacks,
            settings = InMemorySettings(),
            data = FixedDataProvider(ScaleUser(id = 7)),
            scope = CoroutineScope(EmptyCoroutineContext),
        )

        sendWspNotification(handler, CHR_HISTORY_WEIGHT, historyPayload(completeFlag = 0x00))

        assertThat(callbacks.published).hasSize(1)
        assertThat(transport.reassembleWriteMessagesTo(CHR_HISTORY_WEIGHT)).isEmpty()
    }

    @Test
    fun `configured fake Hagrid secrets authenticate and request realtime before status polling`() {
        val randA = ByteArray(16) { it.toByte() }
        val randB = ByteArray(16) { (it + 16).toByte() }
        val workKey = ByteArray(16) { (it + 32).toByte() }
        val workKeyIv = ByteArray(16) { (it + 48).toByte() }
        val cak = ByteArray(16) { (it + 64).toByte() }
        val c1 = ByteArray(16) { (it + 80).toByte() }
        val c2 = ByteArray(16) { (it + 96).toByte() }
        val userInfoIv = ByteArray(16) { (it + 112).toByte() }
        val user = ScaleUser(
            id = 7,
            birthday = Date(946684800000L),
            bodyHeight = 171f,
            gender = GenderType.FEMALE,
            initialWeight = 83.2f,
        )
        val randomValues = ArrayDeque(listOf(randB, workKey, workKeyIv, userInfoIv))
        val handler = HuaweiHagridWspHandler(randomBytes = { size ->
            assertThat(size).isEqualTo(16)
            randomValues.removeFirst()
        })
        val settings = InMemorySettings().apply {
            putString(HuaweiHagridWspHandler.SETTINGS_KEY_CAK_HEX, cak.toHex())
            putString(HuaweiHagridWspHandler.SETTINGS_KEY_C1_HEX, c1.toHex())
            putString(HuaweiHagridWspHandler.SETTINGS_KEY_C2_HEX, c2.toHex())
        }
        val transport = CapturingTransport.allHagrid()
        handler.connectTo(device("HUAWEI Scale 2 Pro", address = HAGRID_ADDRESS))
        handler.attach(
            transport = transport,
            callbacks = CapturingCallbacks(),
            settings = settings,
            data = FixedDataProvider(user),
            scope = CoroutineScope(EmptyCoroutineContext),
        )

        handler.handleConnected(user)
        sendWspNotification(handler, CHR_REQUEST_AUTH, randA)

        val authTokenPayload = transport.reassembleWritesTo(CHR_AUTH_TOKEN)
        assertThat(authTokenPayload)
            .isEqualTo(HuaweiHagridWspLib.buildAuthTokenPayload(randA, randB, cak))

        sendWspNotification(
            handler,
            CHR_AUTH_TOKEN,
            HuaweiHagridWspLib.expectedAuthResponsePayload(randA, randB, cak)
        )

        val rootKey = HuaweiHagridWspLib.deriveHagridRootKey(
            c1,
            c2,
            HuaweiHagridWspLib.hagridC3FromBluetoothAddress(HAGRID_ADDRESS)
        )
        val workKeyPayload = transport.reassembleWritesTo(CHR_SEND_WORK_KEY)
        assertThat(workKeyPayload).hasLength(32)
        assertThat(HuaweiHagridWspLib.decryptPayload(workKeyPayload, rootKey)).isEqualTo(workKey)

        sendWspNotification(handler, CHR_SEND_WORK_KEY, byteArrayOf(0x00))

        assertThat(transport.writes.map { it.characteristic }).contains(CHR_GET_MANAGER_INFO)
        assertThat(transport.writes.map { it.characteristic }).doesNotContain(CHR_SET_USER_INFO)

        sendWspNotification(handler, CHR_GET_MANAGER_INFO, managerInfoPayload())

        val userInfoPayload = transport.reassembleWritesTo(CHR_SET_USER_INFO)
        assertThat(userInfoPayload).hasLength(85)
        assertThat(HuaweiHagridWspLib.decryptPayload(userInfoPayload, workKey))
            .isEqualTo(
                HuaweiHagridWspLib.buildUserInfoPayload(
                    HuaweiHagridWspLib.HagridUserInfo(
                        huid = HAGRID_MANAGER_HUID,
                        uid = "u:00000007",
                        gender = 1, // Scale 2 Pro: else branch → male=0, female=1 → female=1
                        ageYears = user.age,
                        heightCm = 171,
                        weightKg = 83.2f,
                    )
                )
            )

        val userInfoAck = HuaweiHagridWspLib.encryptedPayloadWithIv(
            byteArrayOf(0x00),
            workKey,
            ByteArray(16) { (it + 128).toByte() }
        )
        sendWspNotification(handler, CHR_SET_USER_INFO, userInfoAck, encrypted = true)

        assertThat(transport.writes.map { it.characteristic })
            .containsAtLeast(
                CHR_CURRENT_TIME,
                CHR_SET_USER_INFO,
                CHR_PRODUCT_INFO,
                CHR_GET_MANAGER_INFO,
                CHR_SCALE_VERSION,
                CHR_GET_WEIGHT_UNIT,
                CHR_REALTIME_WEIGHT,
                CHR_MEASUREMENT_STATUS_POLL,
            )
        assertThat(transport.writes.map { it.characteristic }).doesNotContain(CHR_HISTORY_WEIGHT)

        val realtimeWritesBeforeStatus = transport.writes.count { it.characteristic == CHR_REALTIME_WEIGHT }
        val historyWritesBeforeStatus = transport.writes.count { it.characteristic == CHR_HISTORY_WEIGHT }
        val pollWritesBeforeStatus = transport.writes.count { it.characteristic == CHR_MEASUREMENT_STATUS_POLL }

        sendWspNotification(handler, CHR_MEASUREMENT_STATUS_RESULT, byteArrayOf(0x00))

        // Scale 2 Pro is not SCALE_3: sendPostMeasurementReads does NOT send a second
        // realtime request, so the write count stays the same.
        assertThat(transport.writes.count { it.characteristic == CHR_REALTIME_WEIGHT })
            .isEqualTo(realtimeWritesBeforeStatus)
        // sendPostMeasurementReads() kicks off one history read.
        assertThat(transport.writes.count { it.characteristic == CHR_HISTORY_WEIGHT })
            .isEqualTo(historyWritesBeforeStatus + 1)
        // Polling is stopped; no more poll writes.
        assertThat(transport.writes.count { it.characteristic == CHR_MEASUREMENT_STATUS_POLL })
            .isEqualTo(pollWritesBeforeStatus)
    }

    @Test
    fun `Scale 3 gender encoding is male=1 female=0 per BLE capture`() {
        val genderByte = runAuthFlowAndGetUserInfoByte62(
            deviceName = "HUAWEI Scale 3",
            gender = GenderType.MALE,
        )
        assertThat(genderByte).isEqualTo(1)
    }

    @Test
    fun `non-Scale-3 Hagrid families retain original male=0 female=1 gender encoding`() {
        val genderByteMale = runAuthFlowAndGetUserInfoByte62(
            deviceName = "HUAWEI Scale 2 Pro",
            gender = GenderType.MALE,
        )
        val genderByteFemale = runAuthFlowAndGetUserInfoByte62(
            deviceName = "HUAWEI Scale 2 Pro",
            gender = GenderType.FEMALE,
        )
        assertThat(genderByteMale).isEqualTo(0)
        assertThat(genderByteFemale).isEqualTo(1)
    }

    @Test
    fun `sendPostMeasurementReads sends second realtime request only for Scale 3`() {
        fun realtimeWritesAfterStatus(deviceName: String): Int {
            val randA = ByteArray(16) { it.toByte() }
            val randB = ByteArray(16) { (it + 16).toByte() }
            val workKey = ByteArray(16) { (it + 32).toByte() }
            val workKeyIv = ByteArray(16) { (it + 48).toByte() }
            val cak = ByteArray(16) { (it + 64).toByte() }
            val c1 = ByteArray(16) { (it + 80).toByte() }
            val c2 = ByteArray(16) { (it + 96).toByte() }
            val userInfoIv = ByteArray(16) { (it + 112).toByte() }
            val user = ScaleUser(
                id = 1,
                birthday = Date(946684800000L),
                bodyHeight = 175f,
                gender = GenderType.MALE,
                initialWeight = 80f,
            )
            val randomValues = ArrayDeque(listOf(randB, workKey, workKeyIv, userInfoIv))
            val handler = HuaweiHagridWspHandler(randomBytes = { randomValues.removeFirst() })
            val settings = InMemorySettings().apply {
                putString(HuaweiHagridWspHandler.SETTINGS_KEY_CAK_HEX, cak.toHex())
                putString(HuaweiHagridWspHandler.SETTINGS_KEY_C1_HEX, c1.toHex())
                putString(HuaweiHagridWspHandler.SETTINGS_KEY_C2_HEX, c2.toHex())
            }
            val transport = CapturingTransport.allHagrid()

            handler.connectTo(device(deviceName, address = HAGRID_ADDRESS))
            handler.attach(
                transport = transport,
                callbacks = CapturingCallbacks(),
                settings = settings,
                data = FixedDataProvider(user),
                scope = CoroutineScope(EmptyCoroutineContext),
            )

            // Measurement-status notifications are intentionally ignored until the
            // authenticated Hagrid session reaches READY.
            handler.handleConnected(user)
            sendWspNotification(handler, CHR_REQUEST_AUTH, randA)
            sendWspNotification(
                handler,
                CHR_AUTH_TOKEN,
                HuaweiHagridWspLib.expectedAuthResponsePayload(randA, randB, cak)
            )
            sendWspNotification(handler, CHR_SEND_WORK_KEY, byteArrayOf(0x00))
            sendWspNotification(handler, CHR_GET_MANAGER_INFO, managerInfoPayload())

            val userInfoAck = HuaweiHagridWspLib.encryptedPayloadWithIv(
                byteArrayOf(0x00),
                workKey,
                ByteArray(16) { (it + 128).toByte() }
            )
            sendWspNotification(handler, CHR_SET_USER_INFO, userInfoAck, encrypted = true)

            val before = transport.writes.count { it.characteristic == CHR_REALTIME_WEIGHT }
            sendWspNotification(handler, CHR_MEASUREMENT_STATUS_RESULT, byteArrayOf(0x00))
            return transport.writes.count { it.characteristic == CHR_REALTIME_WEIGHT } - before
        }

        assertThat(realtimeWritesAfterStatus("HUAWEI Scale 3")).isEqualTo(1)
        assertThat(realtimeWritesAfterStatus("HUAWEI Scale 2 Pro")).isEqualTo(0)
        assertThat(realtimeWritesAfterStatus("Hagrid-B29")).isEqualTo(0) // Scale 3 Pro
    }

    /** Runs the auth flow up to SetUserInfo and returns the gender byte (payload[62]). */
    private fun runAuthFlowAndGetUserInfoByte62(deviceName: String, gender: GenderType): Int {
        val randA = ByteArray(16) { it.toByte() }
        val randB = ByteArray(16) { (it + 16).toByte() }
        val workKey = ByteArray(16) { (it + 32).toByte() }
        val workKeyIv = ByteArray(16) { (it + 48).toByte() }
        val cak = ByteArray(16) { (it + 64).toByte() }
        val c1 = ByteArray(16) { (it + 80).toByte() }
        val c2 = ByteArray(16) { (it + 96).toByte() }
        val userInfoIv = ByteArray(16) { (it + 112).toByte() }
        val user = ScaleUser(id = 1, gender = gender, bodyHeight = 175f, initialWeight = 80f)
        val randomValues = ArrayDeque(listOf(randB, workKey, workKeyIv, userInfoIv))
        val handler = HuaweiHagridWspHandler(randomBytes = { randomValues.removeFirst() })
        val settings = InMemorySettings().apply {
            putString(HuaweiHagridWspHandler.SETTINGS_KEY_CAK_HEX, cak.toHex())
            putString(HuaweiHagridWspHandler.SETTINGS_KEY_C1_HEX, c1.toHex())
            putString(HuaweiHagridWspHandler.SETTINGS_KEY_C2_HEX, c2.toHex())
        }
        val transport = CapturingTransport.allHagrid()
        handler.connectTo(device(deviceName, address = HAGRID_ADDRESS))
        handler.attach(
            transport = transport,
            callbacks = CapturingCallbacks(),
            settings = settings,
            data = FixedDataProvider(user),
            scope = CoroutineScope(EmptyCoroutineContext),
        )
        handler.handleConnected(user)
        sendWspNotification(handler, CHR_REQUEST_AUTH, randA)
        sendWspNotification(
            handler, CHR_AUTH_TOKEN,
            HuaweiHagridWspLib.expectedAuthResponsePayload(randA, randB, cak)
        )
        sendWspNotification(handler, CHR_SEND_WORK_KEY, byteArrayOf(0x00))
        sendWspNotification(handler, CHR_GET_MANAGER_INFO, managerInfoPayload())

        val encryptedPayload = transport.reassembleWritesTo(CHR_SET_USER_INFO)
        val plain = HuaweiHagridWspLib.decryptPayload(encryptedPayload, workKey)
        return plain[62].toInt() and 0xFF
    }

    private fun HuaweiHagridWspHandler.connectTo(device: ScannedDeviceInfo) {
        select(supportFor(device)!!)
        target(device.address)
    }

    private fun HuaweiHagridWspHandler.connectToGeneric() {
        select(models.single { it.id == "huawei.wsp_scale" })
        target("00:11:22:33:44:55")
    }

    private fun device(
        name: String,
        address: String = "00:11:22:33:44:55",
        services: IntArray = intArrayOf(),
        manufacturerData: SparseArray<ByteArray>? = null,
        serviceData: Map<UUID, ByteArray> = emptyMap()
    ) = ScannedDeviceInfo(
        name = name,
        address = address,
        rssi = -50,
        serviceUuids = services.map { uuid16(it) },
        manufacturerData = manufacturerData,
        serviceData = serviceData,
    )


    private fun sendWspNotification(
        handler: HuaweiHagridWspHandler,
        characteristic: UUID,
        payload: ByteArray,
        encrypted: Boolean = false
    ) {
        HuaweiHagridWspLib.buildWriteFrames(payload, encrypted).forEach { writeFrame ->
            val notifyFrame = writeFrame.copyOf()
            notifyFrame[0] = (
                if (encrypted) {
                    HuaweiHagridWspLib.FRAME_NOTIFY_ENCRYPTED
                } else {
                    HuaweiHagridWspLib.FRAME_NOTIFY_PLAIN
                }
            ).toByte()
            val crc = HuaweiHagridWspLib.crc16Modbus(notifyFrame.copyOfRange(0, notifyFrame.size - 2))
            notifyFrame[notifyFrame.size - 2] = (crc and 0xFF).toByte()
            notifyFrame[notifyFrame.size - 1] = ((crc ushr 8) and 0xFF).toByte()
            handler.handleNotification(characteristic, notifyFrame)
        }
    }

    private fun ByteArray.toHex(): String =
        joinToString(separator = "") { "%02X".format(it.toInt() and 0xFF) }

    private fun managerInfoPayload(): ByteArray =
        HuaweiHagridWspLib.buildManagerInfoPayload(
            huid = HAGRID_MANAGER_HUID,
            deviceId = "c55f8f03-1111-4222-8333-aabbccddee49"
        )

    private class CapturingCallbacks : ScaleDeviceHandler.Callbacks {
        val published = mutableListOf<ScaleMeasurement>()
        val infos = mutableListOf<InfoRecord>()

        override fun onPublish(measurement: ScaleMeasurement) {
            published += measurement
        }

        override fun onInfo(resId: Int, vararg args: Any) {
            infos += InfoRecord(resId, args.toList())
        }

        override fun resolveString(resId: Int, vararg args: Any): String = "res:$resId"
    }

    private data class InfoRecord(
        val resId: Int,
        val args: List<Any>
    )

    private class NoopTransport : ScaleDeviceHandler.Transport {
        override fun setNotifyOn(service: UUID, characteristic: UUID) = Unit
        override fun write(service: UUID, characteristic: UUID, payload: ByteArray, withResponse: Boolean) = Unit
        override fun read(service: UUID, characteristic: UUID) = Unit
        override fun disconnect() = Unit
        override fun hasCharacteristic(service: UUID, characteristic: UUID): Boolean = false
    }

    private data class WriteRecord(
        val service: UUID,
        val characteristic: UUID,
        val payload: ByteArray,
        val withResponse: Boolean
    )

    private class CapturingTransport(
        private val available: Set<Pair<UUID, UUID>>
    ) : ScaleDeviceHandler.Transport {
        val writes = mutableListOf<WriteRecord>()
        val notifications = mutableListOf<Pair<UUID, UUID>>()

        override fun setNotifyOn(service: UUID, characteristic: UUID) {
            notifications += service to characteristic
        }

        override fun write(service: UUID, characteristic: UUID, payload: ByteArray, withResponse: Boolean) {
            writes += WriteRecord(service, characteristic, payload, withResponse)
        }

        override fun read(service: UUID, characteristic: UUID) = Unit
        override fun disconnect() = Unit
        override fun hasCharacteristic(service: UUID, characteristic: UUID): Boolean =
            available.contains(service to characteristic)

        fun reassembleWritesTo(characteristic: UUID): ByteArray {
            val chunks = writes
                .filter { it.characteristic == characteristic }
                .sortedBy { it.payload[2].toInt() and 0x0F }
                .flatMap { record ->
                    val len = (record.payload[1].toInt() and 0xFF) - 3
                    record.payload.copyOfRange(3, 3 + len).toList()
                }
            return chunks.toByteArray()
        }

        fun reassembleWriteMessagesTo(characteristic: UUID): List<ByteArray> {
            val messages = mutableListOf<ByteArray>()
            val current = mutableListOf<WriteRecord>()
            var expectedFrames = 0

            writes.filter { it.characteristic == characteristic }.forEach { record ->
                val frame = record.payload
                val totalFrames = ((frame[2].toInt() ushr 4) and 0x0F) + 1
                if (current.isEmpty()) {
                    expectedFrames = totalFrames
                }
                current += record
                if (current.size == expectedFrames) {
                    val chunks = current
                        .sortedBy { it.payload[2].toInt() and 0x0F }
                        .flatMap {
                            val len = (it.payload[1].toInt() and 0xFF) - 3
                            it.payload.copyOfRange(3, 3 + len).toList()
                        }
                    messages += chunks.toByteArray()
                    current.clear()
                    expectedFrames = 0
                }
            }
            return messages
        }

        companion object {
            fun allHagrid(): CapturingTransport =
                CapturingTransport(
                    setOf(
                        SVC_USER_DATA to CHR_REQUEST_AUTH,
                        SVC_USER_DATA to CHR_AUTH_TOKEN,
                        SVC_USER_DATA to CHR_SEND_WORK_KEY,
                        SVC_USER_DATA to CHR_BIND_REQUEST,
                        SVC_USER_DATA to CHR_SET_USER_INFO,
                        SVC_USER_DATA to CHR_GET_MANAGER_INFO,
                        SVC_CURRENT_TIME to CHR_CURRENT_TIME,
                        SVC_CURRENT_TIME to CHR_PRODUCT_INFO,
                        SVC_CURRENT_TIME to CHR_SCALE_VERSION,
                        SVC_CURRENT_TIME to CHR_GET_WEIGHT_UNIT,
                        SVC_CURRENT_TIME to CHR_MEASUREMENT_STATUS_POLL,
                        SVC_CURRENT_TIME to CHR_MEASUREMENT_STATUS_RESULT,
                        SVC_BODY_COMPOSITION to CHR_REALTIME_WEIGHT,
                        SVC_BODY_COMPOSITION to CHR_HISTORY_WEIGHT,
                        SVC_WEIGHT_SCALE to CHR_WEIGHT_MEASUREMENT,
                    )
                )
        }
    }

    private class InMemorySettings : ScaleDeviceHandler.DriverSettings {
        private val values = mutableMapOf<String, String>()

        override fun getInt(key: String, default: Int): Int = values[key]?.toIntOrNull() ?: default
        override fun putInt(key: String, value: Int) {
            values[key] = value.toString()
        }

        override fun getString(key: String, default: String?): String? = values[key] ?: default
        override fun putString(key: String, value: String) {
            values[key] = value
        }

        override fun remove(key: String) {
            values.remove(key)
        }
    }

    private class FixedDataProvider(
        private val user: ScaleUser,
        private val users: List<ScaleUser> = listOf(user)
    ) : ScaleDeviceHandler.DataProvider {
        override fun currentUser(): ScaleUser = user
        override fun usersForDevice(): List<ScaleUser> = users
        override fun lastMeasurementFor(userId: Int): ScaleMeasurement? = null
    }

    companion object {
        private const val HAGRID_ADDRESS = "0C:95:41:6E:9E:50"
        private const val HAGRID_MANAGER_HUID = "420086000106881907"
        private val SVC_USER_DATA = uuid16(0x181C)
        private val SVC_CURRENT_TIME = uuid16(0x1805)
        private val SVC_BODY_COMPOSITION = uuid16(0x181B)
        private val SVC_WEIGHT_SCALE = uuid16(0x181D)
        private val CHR_REQUEST_AUTH = UUID.fromString("02b2a08e-f8b0-4047-b1fd-f4e0efeee679")
        private val CHR_AUTH_TOKEN = UUID.fromString("32330a04-15d9-421a-91c5-2a2d5c7525c9")
        private val CHR_SEND_WORK_KEY = UUID.fromString("a3d330f8-b84f-4f48-a78c-f8d1e33b597a")
        private val CHR_BIND_REQUEST = UUID.fromString("42596cbe-d291-4da3-8ca6-d1ae5d1c9174")
        private val CHR_SET_USER_INFO = UUID.fromString("8cc61d7d-66c0-4802-89c3-38c5a163592e")
        private val CHR_GET_MANAGER_INFO = UUID.fromString("4338c65e-ed8e-4085-bbea-a25e33ca6b54")
        private val CHR_CURRENT_TIME = uuid16(0x2A2B)
        private val CHR_PRODUCT_INFO = UUID.fromString("75143e79-f878-4a00-a628-edc40509de7e")
        private val CHR_SCALE_VERSION = UUID.fromString("1f5d3d5c-496d-4290-af03-c7a8d5419741")
        private val CHR_GET_WEIGHT_UNIT = UUID.fromString("7e6dbc73-42e7-45b9-a6ec-6aa2d7834695")
        private val CHR_MEASUREMENT_STATUS_POLL = UUID.fromString("bfc36f6e-4150-4a4b-9052-3d359e52962e")
        private val CHR_MEASUREMENT_STATUS_RESULT = UUID.fromString("ba216311-1787-472b-bef6-3eb29e62293e")
        private val CHR_WEIGHT_MEASUREMENT = uuid16(0x2A9D)
        private val CHR_REALTIME_WEIGHT = UUID.fromString("46797c17-d639-488d-9476-4789e8472878")
        private val CHR_HISTORY_WEIGHT = UUID.fromString("0212f42a-5f19-4bc1-ba52-d7ec7ccb71a4")


        private fun realtimePayload(): ByteArray =
            byteArrayOf(
                0x34, 0x1E,
                0xB9.toByte(), 0x00,
                0xEA.toByte(), 0x07, 0x06, 0x16, 0x0F, 0x0E, 0x2A, 0x00,
                0xF4.toByte(), 0x01, 0xF5.toByte(), 0x01, 0xF6.toByte(), 0x01,
                0xF7.toByte(), 0x01, 0xF8.toByte(), 0x01, 0xF9.toByte(), 0x01,
                0x48, 0x00,
                0x58, 0x02, 0x59, 0x02, 0x5A, 0x02,
                0x5B, 0x02, 0x5C, 0x02, 0x5D, 0x02,
            )

        private fun scale3CompositionRealtimePayload(): ByteArray =
            byteArrayOf(
                0x34, 0x1E,
                0xB9.toByte(), 0x00,
                0xEA.toByte(), 0x07, 0x06, 0x16, 0x0F, 0x0E, 0x2A, 0x00,
                0xAC.toByte(), 0x0D, 0xAD.toByte(), 0x0D, 0xAE.toByte(), 0x0D,
                0xAF.toByte(), 0x0D, 0xB0.toByte(), 0x0D, 0xB1.toByte(), 0x0D,
                0x48, 0x00,
                0x58, 0x02, 0x59, 0x02, 0x5A, 0x02,
                0x5B, 0x02, 0x5C, 0x02, 0x5D, 0x02,
            )

        private fun historyPayload(completeFlag: Int): ByteArray =
            realtimePayload() + byteArrayOf(0x01, completeFlag.toByte())
    }
}
