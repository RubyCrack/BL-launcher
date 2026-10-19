package com.ruben.launcherruby.ui.home.telemetry

import android.os.SystemClock
import android.widget.ImageView
import androidx.lifecycle.lifecycleScope
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.safety.GpsSpeedSnapshot
import com.ruben.launcherruby.features.maps.MapSafetyState
import com.ruben.launcherruby.features.maps.data.RadarRepository
import com.ruben.launcherruby.features.maps.location.SpeedSample
import com.ruben.launcherruby.features.maps.location.SpeedSource
import com.ruben.launcherruby.features.maps.radar.*
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
import com.ruben.launcherruby.ui.activities.HomeActivity
import com.ruben.launcherruby.ui.home.map.HomeLocationStatusController
import com.ruben.launcherruby.ui.home.map.HomeMapFusionController
import com.ruben.launcherruby.ui.home.map.HomeRadarRecordDeliveryGate
import com.ruben.launcherruby.ui.home.map.RadarMotionSampleResolver
import com.ruben.launcherruby.utils.JancarMcuEventMonitor
import com.ruben.launcherruby.utils.McuState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collectLatest

/** Activity-scoped sensor subscriptions and policies; rendering stays with Home's presentation. */
internal class HomeTelemetryCoordinator {
    @Volatile
    private var activity: HomeActivity? = null
    private var detached = false
    private var telemetryObserver: Job? = null
    private var mcuObserver: Job? = null
    private var radarObserver: Job? = null
    private var radarRuntimeController: RadarRuntimeController? = null
    private val radarRecordDeliveryGate = HomeRadarRecordDeliveryGate()
    private var locationController: HomeLocationStatusController? = null
    private var fusionController: HomeMapFusionController? = null
    private var budgetController: HomeThermalBudgetController? = null
    private var safetyController: HomeHmiSafetyController? = null
    var reverseActive: Boolean? = null
        private set

    fun attach(activity: HomeActivity) {
        check(!detached && (this.activity == null || this.activity === activity))
        this.activity = activity
    }

    val thermalBudget: HomeThermalBudgetController
        get() = budgetController ?: checkNotNull(activity).dashboardCoordinator.createTelemetryThermalBudget().also { budgetController = it }

    private val hmiSafetyController: HomeHmiSafetyController
        get() = safetyController ?: HomeHmiSafetyController(
            checkNotNull(activity).applicationContext,
            updateThermalPerformance = { level, tempC ->
                if (activity != null) thermalBudget.onThermalUpdate(level, tempC)
            }
        ).also { safetyController = it }

    fun setWatchdogEnabled(enabled: Boolean) = hmiSafetyController.setWatchdogEnabled(enabled)
    suspend fun checkThermalHealth() = hmiSafetyController.checkThermalHealth()

    fun registerTelemetry() { activity?.viewModel?.registrarTelemetria() }
    fun unregisterTelemetry() { activity?.viewModel?.desregistrarTelemetria() }
    fun refreshTelemetrySource() { activity?.viewModel?.carManager?.refreshTelemetrySource() }

    fun updateReverseSnapshot(active: Boolean) { reverseActive = active }

    // The caller supplies the existing STARTED scope, preserving sibling collector order.
    fun observeTelemetry(scope: CoroutineScope) {
        if (telemetryObserver?.isActive == true) return
        val state = activity?.viewModel?.telemetryUiState ?: return
        telemetryObserver = scope.launch { state.collectLatest { activity?.dashboardCoordinator?.renderTelemetryState(it) } }
    }

    fun observeMcu(scope: CoroutineScope) {
        if (activity == null || mcuObserver?.isActive == true) return
        mcuObserver = scope.launch { JancarMcuEventMonitor.state.collectLatest { onMcuStateChanged(it) } }
    }

    fun bindIcons(gps: ImageView?, bluetooth: ImageView?) = locationStatusController.bindIcons(gps, bluetooth)
    val speedSnapshot: GpsSpeedSnapshot get() = locationStatusController.speedSnapshot
    fun startGps() = locationStatusController.startGps()
    fun stopGps() = locationStatusController.stopGpsForScreenStop()
    fun updateStatusIcons() = locationStatusController.updateStatusIcons()
    fun updateStatusIconsIfNeeded() = locationStatusController.updateStatusIconsIfNeeded()
    fun startFusion() = mapFusionController.start()
    fun stopFusion() = mapFusionController.stop()

    private val mapFusionController: HomeMapFusionController
        get() = fusionController ?: run {
            checkNotNull(activity)
            HomeMapFusionController(
                isFusionEnabled = { activity?.prefsCache?.mapFusionOn == true },
                vehicleSpeedSample = {
                    activity?.viewModel?.carManager?.resolvedSpeedSnapshot()?.let { snapshot ->
                        SpeedSample(
                            speedMps = snapshot.speedKmh / 3.6f,
                            source = SpeedSource.CAN,
                            sampledAtMs = snapshot.sampledAtMs
                        )
                    }
                },
                isReverse = { reverseActive == true },
                applyRealLocation = { loc ->
                    forwardRadarLocation(loc, isPrediction = false)
                    activity?.dashboardCoordinator?.nightModeController?.onLocation(loc)
                    activity?.dashboardCoordinator?.mapManager?.actualizarPosicion(loc)
                },
                applyPredictedLocation = { loc ->
                    forwardRadarLocation(loc, isPrediction = true)
                    activity?.dashboardCoordinator?.mapManager?.actualizarPosicion(loc)
                }
            )
        }.also { fusionController = it }

    private val locationStatusController: HomeLocationStatusController
        get() = locationController ?: run {
            val owner = checkNotNull(activity)
            HomeLocationStatusController(
                owner.applicationContext,
                owner.prefs,
                owner,
                isActivityDestroyed = { activity?.let { it.isDestroyed || it.isFinishing } ?: true },
                updateGpsSpeed = { activity?.dashboardCoordinator?.onGpsSpeedChanged(it) },
                updateMapPosition = { loc ->
                    mapFusionController.onGpsLocation(loc)
                    activity?.dashboardCoordinator?.onGpsLocationChanged(loc)
                },
                updateWeatherPosition = { activity?.viewModel?.weatherManager?.actualizarPosicionGps(it) },
                updateGnssQuality = mapFusionController::onGnssQualityChanged,
                onFixExpired = { MapSafetyState.setRadarPositionFresh(false) },
                updateGnssSignal = { activity?.dashboardCoordinator?.onGnssSignalChanged(it) },
                updateHomeGpsStatus = { activity?.dashboardCoordinator?.mapPresentationController?.updateGpsStatus(it) }
            )
        }.also { locationController = it }

    fun ensureRadarRuntime() {
        if (radarRuntimeController != null) return
        val owner = activity ?: return
        val runtime = RadarRuntimeController(
            cacheStore = RadarCacheStore(owner.filesDir),
            repository = RadarRepository(),
            canonicalizer = RadarCanonicalizer(),
            relevancePolicy = RadarRelevancePolicy(),
            postToMain = { action -> activity?.runOnUiThread { action() } },
            wallClockMs = System::currentTimeMillis,
            elapsedClockMs = SystemClock::elapsedRealtime,
            diagnosticGate = RadarRuntimeDiagnosticGate(
                isActive = { CanBusDiagnosticLogger.isAcceptingEvents },
                sessionToken = { CanBusDiagnosticLogger.activeSessionToken },
                emit = CanBusDiagnosticLogger::log,
            ),
        )
        radarRuntimeController = runtime
        radarObserver = owner.lifecycleScope.launch(DispatcherProvider.mainImmediate) {
            runtime.state.collectLatest(::onRadarRuntimeStateChanged)
        }
        applyRadarPreference()
    }

    fun applyRadarPreference() {
        val runtime = radarRuntimeController ?: return
        val enabled = checkNotNull(activity).profilePrefs.getBoolean(Prefs.Key.RADAR_ON, Prefs.Default.RADAR_ON)
        runtime.setEnabled(enabled)
        if (!enabled) return
        activity?.dashboardCoordinator?.mapManager?.updateRadarRecords(
            radarRecordDeliveryGate.replayCurrent(runtime.state.value)
        )
    }

    private fun forwardRadarLocation(location: android.location.Location, isPrediction: Boolean) {
        val vehicleSpeedKmh = activity?.viewModel?.carManager?.resolvedSpeedSnapshot()?.speedKmh?.toFloat()
        val sample = RadarMotionSampleResolver.resolve(location, vehicleSpeedKmh)
        val recoveredGps = !isPrediction && !MapSafetyState.state.value.radarPositionFresh
        if (!isPrediction) MapSafetyState.setRadarPositionFresh(true)
        val runtime = radarRuntimeController
        runtime?.onLocation(
            location,
            sample.bearingDegrees,
            sample.speedKmh,
        )
        if (recoveredGps && runtime != null) {
            val snapshot = runtime.state.value
            MapSafetyState.updateRadar(snapshot.selection, snapshot.status)
        }
        activity?.dashboardCoordinator?.mapManager?.animateNearbyRadar(location)
    }

    private fun onRadarRuntimeStateChanged(snapshot: RadarRuntimeSnapshot) {
        MapSafetyState.updateRadar(snapshot.selection, snapshot.status)
        radarRecordDeliveryGate.onSnapshot(snapshot)?.let { records ->
            activity?.dashboardCoordinator?.mapManager?.updateRadarRecords(records)
        }
    }

    private fun onMcuStateChanged(state: McuState) {
        if (activity == null) return
        // El flush del log en ACC OFF se dispara desde JancarMcuEventMonitor (monitor de proceso),
        // no aquí: este collector usa repeatOnLifecycle(STARTED) y no corre con Home en background.

        // FIX-MCU-TRANSITION: McuState también emite por freno, ACC y key events —
        // sin esta guardia, cada pisada de freno re-ejecutaba mapView.onResume(),
        // radioWaveController.gestionar() y la preferencia de movimiento en Main Thread.
        // Solo nos interesa la TRANSICIÓN de marcha atrás.
        if (state.reverseActive == reverseActive) return
        reverseActive = state.reverseActive
        activity?.dashboardCoordinator?.aplicarEstadoMarchaAtras(state.reverseActive)
    }

    fun onMapAttached(): List<RadarRecord> = radarRecordDeliveryGate.onMapAttached(
        radarRuntimeController?.state?.value ?: RadarRuntimeSnapshot()
    )

    fun releaseRadar() {
        val observer = radarObserver
        radarObserver = null
        val runtime = radarRuntimeController
        radarRuntimeController = null
        observer?.cancel()
        runtime?.let {
            runtime.release()
            onRadarRuntimeStateChanged(runtime.state.value)
        }
    }

    fun detach() {
        if (detached) return
        detached = true
        val telemetry = telemetryObserver
        val mcu = mcuObserver
        val fusion = fusionController
        val location = locationController
        // GPS teardown publishes final sensor states; no callback may reach the old host.
        activity = null
        telemetryObserver = null
        mcuObserver = null
        fusionController = null
        locationController = null
        budgetController = null
        safetyController = null
        reverseActive = null
        try {
            telemetry?.cancel()
            mcu?.cancel()
            releaseRadar()
        } finally {
            try {
                fusion?.stop()
            } finally {
                location?.detach()
            }
        }
    }
}
