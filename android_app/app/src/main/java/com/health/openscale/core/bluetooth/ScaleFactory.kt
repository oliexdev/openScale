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
package com.health.openscale.core.bluetooth

import android.content.Context
import androidx.annotation.VisibleForTesting
import com.health.openscale.core.bluetooth.scales.HealthKeep280Handler
import com.health.openscale.core.bluetooth.scales.BeurerBF450Handler
import com.health.openscale.core.bluetooth.scales.ScaleDeviceHandler
import com.health.openscale.core.bluetooth.scales.AAAxHandler
import com.health.openscale.core.bluetooth.scales.AfuA1Handler
import com.health.openscale.core.bluetooth.scales.AfuB1Handler
import com.health.openscale.core.bluetooth.scales.AiLinkBroadcastHandler
import com.health.openscale.core.bluetooth.scales.FitTrackDaraHandler
import com.health.openscale.core.bluetooth.scales.ScaleupHandler
import com.health.openscale.core.bluetooth.scales.ActiveEraBF06Handler
import com.health.openscale.core.bluetooth.scales.CultSmartScaleProHandler
import com.health.openscale.core.bluetooth.scales.BeurerSanitasHandler
import com.health.openscale.core.bluetooth.scales.BroadcastScaleAdapter
import com.health.openscale.core.bluetooth.scales.ChipseaBleHandler
import com.health.openscale.core.bluetooth.scales.CustomOpenScaleHandler
import com.health.openscale.core.bluetooth.scales.DebugGattHandler
import com.health.openscale.core.bluetooth.scales.DeviceSupport
import com.health.openscale.core.bluetooth.scales.DigooDGSO38HHandler
import com.health.openscale.core.bluetooth.scales.ESCS20MHandler
import com.health.openscale.core.bluetooth.scales.ExcelvanCF36xHandler
import com.health.openscale.core.bluetooth.scales.ExingtechY1Handler
import com.health.openscale.core.bluetooth.scales.EufyC20Handler
import com.health.openscale.core.bluetooth.scales.EufyP2Handler
import com.health.openscale.core.bluetooth.scales.EufyT9140Handler
import com.health.openscale.core.bluetooth.scales.FacadeDriverSettings
import com.health.openscale.core.bluetooth.scales.EbelterBodyFatB2Handler
import com.health.openscale.core.bluetooth.scales.EtekcityESF551Handler
import com.health.openscale.core.bluetooth.scales.EtekcityFit8SHandler
import com.health.openscale.core.bluetooth.scales.GattScaleAdapter
import com.health.openscale.core.bluetooth.scales.HesleyHandler
import com.health.openscale.core.bluetooth.scales.HoffenBbs8107Handler
import com.health.openscale.core.bluetooth.scales.HuaweiAhCh100Handler
import com.health.openscale.core.bluetooth.scales.HuaweiCH100SHandler
import com.health.openscale.core.bluetooth.scales.HuaweiHagridWspHandler
import com.health.openscale.core.bluetooth.scales.HumeDara2Handler
import com.health.openscale.core.bluetooth.scales.IHealthHS3Handler
import com.health.openscale.core.bluetooth.scales.IHealthHs2sHandler
import com.health.openscale.core.bluetooth.scales.InlifeHandler
import com.health.openscale.core.bluetooth.scales.KeepS3Handler
import com.health.openscale.core.bluetooth.scales.LinkMode
import com.health.openscale.core.bluetooth.scales.MGBHandler
import com.health.openscale.core.bluetooth.scales.MedisanaBs44xHandler
import com.health.openscale.core.bluetooth.scales.MiScaleHandler
import com.health.openscale.core.bluetooth.scales.MiScaleS400Handler
import com.health.openscale.core.bluetooth.scales.XiaomiS800Handler
import com.health.openscale.core.bluetooth.scales.BodyConnectHandler
import com.health.openscale.core.bluetooth.scales.BodyPod2Handler
import com.health.openscale.core.bluetooth.scales.OkOkHandler
import com.health.openscale.core.bluetooth.scales.RedmondSkybalanceHandler
import com.health.openscale.core.bluetooth.scales.OmronWlcHandler
import com.health.openscale.core.bluetooth.scales.PicoocHandler
import com.health.openscale.core.bluetooth.scales.PlainSigScaleHandler
import com.health.openscale.core.bluetooth.scales.PicoocBroadcastHandler
import com.health.openscale.core.bluetooth.scales.OneByoneHandler
import com.health.openscale.core.bluetooth.scales.OneByoneNewHandler
import com.health.openscale.core.bluetooth.scales.QNHandler
import com.health.openscale.core.bluetooth.scales.QNHandlerBroadcast
import com.health.openscale.core.bluetooth.scales.QardioBaseHandler
import com.health.openscale.core.bluetooth.scales.RealmeSmartScaleHandler
import com.health.openscale.core.bluetooth.scales.RenphoES26BBHandler
import com.health.openscale.core.bluetooth.scales.RenphoHandler
import com.health.openscale.core.bluetooth.scales.RelaxmedicHandler
import com.health.openscale.core.bluetooth.scales.RobiS9Handler
import com.health.openscale.core.bluetooth.scales.RunstarR5Handler
import com.health.openscale.core.bluetooth.scales.RunstarR6Handler
import com.health.openscale.core.bluetooth.scales.RyFitHandler
import com.health.openscale.core.bluetooth.scales.SanitasSbf72Handler
import com.health.openscale.core.bluetooth.scales.SenssunHandler
import com.health.openscale.core.bluetooth.scales.SilvergearTuyaHandler
import com.health.openscale.core.bluetooth.scales.SinocareHandler
import com.health.openscale.core.bluetooth.scales.SoehnleHandler
import com.health.openscale.core.bluetooth.scales.SppScaleAdapter
import com.health.openscale.core.bluetooth.scales.SppServerScaleAdapter
import com.health.openscale.core.bluetooth.scales.TaylorBIAHandler
import com.health.openscale.core.bluetooth.scales.DrTrustSSW532Handler
import com.health.openscale.core.bluetooth.scales.EEBBLHandler
import com.health.openscale.core.bluetooth.scales.SalenteSlimFitHandler
import com.health.openscale.core.bluetooth.scales.StandardBeurerSanitasHandler
import com.health.openscale.core.bluetooth.scales.TrisaBodyAnalyzeHandler
import com.health.openscale.core.bluetooth.scales.TuningProfile
import com.health.openscale.core.bluetooth.scales.VitafitVT701Handler
import com.health.openscale.core.bluetooth.scales.WeightGurusA3Handler
import com.health.openscale.core.bluetooth.scales.WithingsBodyCardioHandler
import com.health.openscale.core.bluetooth.scales.WyzeScaleXHandler
import com.health.openscale.core.bluetooth.scales.YunmaiHandler
import com.health.openscale.core.bluetooth.scales.YunmaiXHandler
import com.health.openscale.core.data.MeasurementType
import com.health.openscale.core.facade.MeasurementFacade
import com.health.openscale.core.facade.SettingsFacade
import com.health.openscale.core.facade.UserFacade
import com.health.openscale.core.utils.LogManager
import com.health.openscale.core.service.ScannedDeviceInfo
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration.Companion.milliseconds

/**
 * Factory class responsible for creating appropriate [ScaleCommunicator] instances
 * for different Bluetooth scale devices.
 */
@Singleton
class ScaleFactory @Inject constructor(
    @param:ApplicationContext private val applicationContext: Context,
    private val settingsFacade: SettingsFacade,
    private val measurementFacade: MeasurementFacade,
    private val userFacade: UserFacade,
    private val registry: ScaleRegistry,
) {
    private val TAG = "ScaleHandlerFactory"

    private val handlers: List<ScaleDeviceHandler> get() = registry.handlers

    /**
     * One instance per paired scale, kept across its connections like the shared instances used
     * to be: several handlers suppress repeated readings with in-memory state.
     */
    private val sessions = mutableMapOf<Pair<String, String>, Pair<ScaleDeviceHandler, DeviceSupport>>()

    private val settingsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    companion object {
        /**
         * The registered handlers. Each paired scale gets its own instance from the constructor.
         *
         * Order matters: [identify] returns the model of the FIRST handler whose [ScaleDeviceHandler.supportFor]
         * is non-null. TaylorBIAHandler, FitTrackDaraHandler, RelaxmedicHandler, RobiS9Handler and
         * DrTrustSSW532Handler must stay ahead of MGBHandler — all live on service 0xFFB0, which
         * MGBHandler matches on its own, so a later position would let MGB wrongly claim them.
         */
        internal val HANDLERS: List<() -> ScaleDeviceHandler> = listOf(
            ::SilvergearTuyaHandler,
            ::PlainSigScaleHandler,
            ::HealthKeep280Handler,
            ::PicoocHandler,
            // Exact PICOOC-L match must precede ScaleupHandler's generic 0xD0 manufacturer match.
            ::PicoocBroadcastHandler,
            ::ActiveEraBF06Handler,
            ::AfuB1Handler,
            ::AfuA1Handler,
            ::KeepS3Handler,
            ::OmronWlcHandler,
            ::BeurerBF450Handler,
            ::TaylorBIAHandler,
            ::RyFitHandler,
            ::CultSmartScaleProHandler,
            ::RealmeSmartScaleHandler,
            ::RedmondSkybalanceHandler,
            ::YunmaiHandler,
            ::YunmaiXHandler,
            ::TrisaBodyAnalyzeHandler,
            ::SanitasSbf72Handler,
            ::StandardBeurerSanitasHandler,
            ::SoehnleHandler,
            ::SinocareHandler,
            ::SenssunHandler,
            ::RenphoHandler,
            ::AiLinkBroadcastHandler,
            ::QNHandlerBroadcast,
            ::QNHandler,
            ::OneByoneHandler,
            ::OneByoneNewHandler,
            ::OkOkHandler,
            ::ChipseaBleHandler,
            ::MiScaleS400Handler,
            ::XiaomiS800Handler,
            ::MiScaleHandler,
            ::RunstarR6Handler,
            ::RunstarR5Handler,
            ::RelaxmedicHandler,
            ::RobiS9Handler,
            ::VitafitVT701Handler,
            ::EEBBLHandler,
            ::FitTrackDaraHandler,
            ::EufyT9140Handler,
            ::DrTrustSSW532Handler,
            ::AAAxHandler,
            ::MGBHandler,
            ::MedisanaBs44xHandler,
            ::InlifeHandler,
            ::IHealthHS3Handler,
            ::IHealthHs2sHandler,
            ::WyzeScaleXHandler,
            ::HuaweiAhCh100Handler,
            ::HuaweiCH100SHandler,
            { HuaweiHagridWspHandler() },
            ::HoffenBbs8107Handler,
            ::HesleyHandler,
            ::ExingtechY1Handler,
            ::EbelterBodyFatB2Handler,
            ::HumeDara2Handler,
            ::QardioBaseHandler,
            ::ExcelvanCF36xHandler,
            ::EtekcityESF551Handler,
            ::EtekcityFit8SHandler,
            ::EufyC20Handler,
            ::EufyP2Handler,
            ::ESCS20MHandler,
            ::RenphoES26BBHandler,
            ::DigooDGSO38HHandler,
            ::CustomOpenScaleHandler,
            ::BeurerSanitasHandler,
            ::ScaleupHandler,
            ::BodyConnectHandler,
            ::BodyPod2Handler,
            ::WeightGurusA3Handler,
            ::SalenteSlimFitHandler,
            ::WithingsBodyCardioHandler,
        )

        /** Exposed so the registry can be asserted in unit tests without the Hilt graph (`ScaleFactoryTest`). */
        @VisibleForTesting
        internal fun createHandlers(): List<ScaleDeviceHandler> = HANDLERS.map { it() }
    }

    /**
     * Reads the current value of a settings [Flow] from a non-suspending context.
     *
     * Communicator creation happens on the caller's thread, so the few settings needed here are
     * read with a short timeout rather than restructuring every call site; `null` means the value
     * was unavailable in time and the caller falls back to its default.
     */
    private fun <T> readSettingBlocking(flow: Flow<T>): T? = runCatching {
        runBlocking(Dispatchers.IO) {
            withTimeout(250.milliseconds) { flow.firstOrNull() }
        }
    }.getOrNull()

    /**
     * Creates a [ScaleCommunicator] based on a modern [ScaleDeviceHandler].
     * This method is conceptual for now, as the current DummyScaleHandlers are not full communicators.
     * In a full implementation, this might return the handler itself if it's a ScaleCommunicator,
     * or wrap it in a modern adapter.
     *
     * @param handler The [ScaleDeviceHandler] that can handle the device.
     * @return A [ScaleCommunicator] instance if one can be provided by or for the handler, otherwise null.
     */
    private fun createModernCommunicator(
        handler: ScaleDeviceHandler,
        support: DeviceSupport
    ): ScaleCommunicator? {
        // Resolve effective tuning: prefer user-saved value, fall back to handler default
        val effectiveTuning: TuningProfile = run {
            val saved: String? = readSettingBlocking(settingsFacade.savedBluetoothTuneProfile)

            saved?.let { runCatching { TuningProfile.valueOf(it) }.getOrNull() }
                ?: support.tuningProfile
        }

        return when (support.linkMode) {
            LinkMode.CONNECT_GATT ->
                GattScaleAdapter(
                    applicationContext,
                    settingsFacade,
                    measurementFacade,
                    userFacade,
                    handler,
                    effectiveTuning
                )

            LinkMode.BROADCAST_ONLY ->
                BroadcastScaleAdapter(
                    applicationContext,
                    settingsFacade,
                    measurementFacade,
                    userFacade,
                    handler,
                    effectiveTuning
                )

            LinkMode.CLASSIC_SPP ->
                SppScaleAdapter(
                    applicationContext,
                    settingsFacade,
                    measurementFacade,
                    userFacade,
                    handler,
                    effectiveTuning
                )

            LinkMode.CLASSIC_SPP_SERVER ->
                SppServerScaleAdapter(
                    applicationContext,
                    settingsFacade,
                    measurementFacade,
                    userFacade,
                    handler
                )
        }
    }

    /**
     * Creates the communicator for the scale [scaleId] at [address], with that scale's own handler
     * instance. In developer mode every scale goes to the diagnostic [DebugGattHandler].
     */
    fun createCommunicator(scaleId: String?, address: String): ScaleCommunicator? {
        if (readSettingBlocking(settingsFacade.developerModeEnabled) == true) {
            LogManager.i(TAG, "Developer mode active → routing '$scaleId' to DebugGattHandler. No measurement will be stored.")
            val debug = DebugGattHandler().apply {
                select(DebugGattHandler.SUPPORT)
                attachSettings(driverSettingsFor(this))
            }
            return createModernCommunicator(debug, DebugGattHandler.SUPPORT)
        }

        val (handler, model) = session(scaleId, address) ?: run {
            LogManager.w(TAG, "No handler for scale id '$scaleId'.")
            return null
        }
        LogManager.i(TAG, "Handler '${handler.javaClass.simpleName}' for '${model.id}' with linkMode=${model.linkMode}.")
        return createModernCommunicator(handler, model)
    }

    /**
     * The handler instance of the scale [scaleId] at [address], with its driver settings, for its
     * configuration UI. No connection is needed: those screens only read and write settings.
     */
    fun handlerFor(scaleId: String?, address: String): ScaleDeviceHandler? =
        session(scaleId, address)?.first

    private fun session(scaleId: String?, address: String): Pair<ScaleDeviceHandler, DeviceSupport>? {
        val index = handlers.indexOfFirst { handler -> handler.models.any { it.id == scaleId } }
        if (index < 0) return null
        val model = handlers[index].models.first { it.id == scaleId }
        return synchronized(sessions) {
            sessions.getOrPut(model.id to address) {
                HANDLERS[index]().apply {
                    select(model)
                    attachSettings(driverSettingsFor(this))
                } to model
            }
        }
    }

    private fun driverSettingsFor(handler: ScaleDeviceHandler) =
        FacadeDriverSettings(settingsFacade, settingsScope, handler.javaClass.simpleName)

    /**
     * Returns the model of the first handler that claims [device], or null if none does.
     *
     * Always pass the complete advertisement: handlers that identify a scale by its services,
     * manufacturer data or service data (Etekcity Fit 8S, Yunmai X, the standard weight profile,
     * ...) cannot recognise it from name and address alone and would report "no support".
     */
    fun identify(device: ScannedDeviceInfo): DeviceSupport? = registry.identify(device)

    fun model(scaleId: String): DeviceSupport? = registry.model(scaleId)
}

@Singleton
class ScaleRegistry @VisibleForTesting internal constructor(
    internal val handlers: List<ScaleDeviceHandler>,
) {
    @Inject constructor() : this(ScaleFactory.createHandlers())

    private val models: Map<String, DeviceSupport> =
        handlers.flatMap { it.models }.associateBy { it.id }

    private val typesByModel: Map<String, Map<String, MeasurementType.Key<*>>> =
        models.mapValues { (_, model) -> model.measurementTypes.associateBy { it.identity } }

    fun identify(device: ScannedDeviceInfo): DeviceSupport? =
        handlers.firstNotNullOfOrNull { it.supportFor(device) }

    /**
     * Returns the model with the given [scaleId], without any scan data. Null for an id no handler
     * declares (e.g. its handler was removed); callers treat that like an unknown source.
     */
    fun model(scaleId: String): DeviceSupport? = models[scaleId]

    fun typeFor(scaleId: String, identity: String): MeasurementType.Key<*>? =
        typesByModel[scaleId]?.get(identity)
}
