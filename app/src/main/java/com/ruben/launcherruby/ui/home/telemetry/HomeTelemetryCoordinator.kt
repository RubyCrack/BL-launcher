package com.ruben.launcherruby.ui.home.telemetry

import com.ruben.launcherruby.features.maps.RadarPosition
import android.location.Location
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.widget.ImageView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.safety.GpsSpeedSnapshot
import com.ruben.launcherruby.features.maps.BestEffortCleanupRunner
import com.ruben.launcherruby.features.maps.MapSafetyState
import com.ruben.launcherruby.features.maps.data.RadarRepository
import com.ruben.launcherruby.features.maps.location.GnssSignalSnapshot
import com.ruben.launcherruby.features.maps.location.GpsFixAdmissionGate
import com.ruben.launcherruby.features.maps.location.SpeedSample
import com.ruben.launcherruby.features.maps.location.SpeedSource
import com.ruben.launcherruby.features.maps.radar.*
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
import com.ruben.launcherruby.ui.activities.HomeActivity
import com.ruben.launcherruby.ui.home.TelemetryUiState
import com.ruben.launcherruby.ui.home.map.HomeGpsStatus
import com.ruben.launcherruby.ui.home.map.HomeLocationStatusController
import com.ruben.launcherruby.ui.home.map.HomeMapFusionController
import com.ruben.launcherruby.ui.home.map.HomeMapSurfacePolicy
import com.ruben.launcherruby.ui.home.map.HomeRadarRecordDeliveryGate
import com.ruben.launcherruby.ui.home.map.RadarMotionSampleResolver
import com.ruben.launcherruby.utils.JancarMcuEventMonitor
import com.ruben.launcherruby.utils.McuState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Activity-scoped sensor subscriptions and policies; rendering stays with Home's presentation. */
internal class HomeTelemetryCoordinator {
    class Output(
        val createThermalBudget: (() -> HomeThermalBudgetController)? = null,
        val onTelemetryStateChanged: (TelemetryUiState) -> Unit = {},
        val onRealLocation: (Location) -> Unit = {},
        val onPredictedLocation: (Location) -> Unit = {},
        val onMapPositionExpired: () -> Unit = {},
        val onGpsSpeedChanged: (Int?) -> Unit = {},
        val onGpsLocationChanged: (Location) -> Unit = {},
        val onGnssSignalChanged: (GnssSignalSnapshot) -> Unit = {},
        val onGpsStatusChanged: (HomeGpsStatus) -> Unit = {},
        val onRadarRecordsUpdated: (List<RadarRecord>) -> Unit = {},
        val onRadarSelection: (RadarRecord?) -> Unit = {},
        val onReverseChanged: (Boolean) -> Unit = {},
        val onPowerChanged: (Boolean) -> Unit = {}
    )

    private var output: Output? = null
    @Volatile
    private var activity: HomeActivity? = null
    private var detached = false
    private var powerAwake = JancarMcuEventMonitor.state.value.powerAwake
    private var observedPowerRevision = JancarMcuEventMonitor.state.value.powerRevision
    private var sensorsRequested = false
    private var fusionRequested = false
    private var telemetryRegistered = false
    private var telemetryObserver: Job? = null
    private var mcuObserver: Job? = null
    private var radarObserver: Job? = null
    private var radarRuntimeController: RadarRuntimeController? = null
    private val radarRecordDeliveryGate = HomeRadarRecordDeliveryGate()
    private var locationController: HomeLocationStatusController? = null
    private var statusIconsController: HomeStatusIconsController? = null
    private var fusionController: HomeMapFusionController? = null
    private var budgetController: HomeThermalBudgetController? = null
    private var safetyController: HomeHmiSafetyController? = null
    private var radarPositionExpiryHandler: Handler? = null
    private val radarPositionExpiryRunnable: Runnable = Runnable {
        radarPositionExpiryHandler?.removeCallbacks(radarPositionExpiryRunnable)
        radarRuntimeController?.invalidatePosition()
        if (MapSafetyState.state.value.radarPosition == RadarPosition.FRESH) {
            MapSafetyState.setRadarPosition(RadarPosition.MISSING)
        }
        output?.onRadarSelection?.invoke(null)
        output?.onMapPositionExpired?.invoke()
    }
    var reverseActive: Boolean? = null
        private set

    fun attach(activity: HomeActivity, output: Output = Output()) {
        check(!detached && (this.activity == null || this.activity === activity))
        this.activity = activity
        this.output = output
    }

    val thermalBudget: HomeThermalBudgetController
        get() = budgetController ?: checkNotNull(output?.createThermalBudget).invoke().also { budgetController = it }

    private val hmiSafetyController: HomeHmiSafetyController
        get() = safetyController ?: HomeHmiSafetyController(
            checkNotNull(activity).applicationContext,
            updateThermalPerformance = { level, tempC, isCpuOrSoc ->
                if (activity != null) thermalBudget.onThermalUpdate(level, tempC, isCpuOrSoc)
            }
        ).also { safetyController = it }

    fun setWatchdogEnabled(enabled: Boolean) = hmiSafetyController.setWatchdogEnabled(enabled)
    suspend fun checkThermalHealth(showTemperature: Boolean) = hmiSafetyController.checkThermalHealth(showTemperature)

    fun registerTelemetry() {
        val owner = activity ?: return
        if (telemetryRegistered) {
            owner.viewModel.synchronizeActiveProfile()
            return
        }
        owner.viewModel.registrarTelemetria()
        telemetryRegistered = true
    }

    fun unregisterTelemetry() {
        if (!telemetryRegistered) return
        telemetryRegistered = false
        activity?.viewModel?.desregistrarTelemetria()
    }
    fun refreshTelemetrySource() { activity?.viewModel?.carManager?.refreshTelemetrySource() }

    fun updateReverseSnapshot(active: Boolean) { reverseActive = active }

    // The caller supplies the existing STARTED scope, preserving sibling collector order.
    fun observeTelemetry(scope: CoroutineScope) {
        if (telemetryObserver?.isActive == true) return
        val state = activity?.viewModel?.telemetryUiState ?: return
        telemetryObserver = scope.launch { state.collect { output?.onTelemetryStateChanged?.invoke(it) } }
    }

    fun observeMcu(scope: CoroutineScope) {
        if (activity == null || mcuObserver?.isActive == true) return
        mcuObserver = scope.launch { JancarMcuEventMonitor.state.collect { onMcuStateChanged(it) } }
    }

    fun bindIcons(gps: ImageView?, bluetooth: ImageView?, renderStatus: ((HomeStatusIconsState) -> Unit)? = null) =
        statusIcons.bindIcons(gps, bluetooth, renderStatus)
    val speedSnapshot: GpsSpeedSnapshot get() = locationStatusController.speedSnapshot
    fun isGpsFixFresh(location: Location): Boolean = locationStatusController.isFixStillFresh(location)
    fun startSensors() {
        sensorsRequested = true
        if (!powerAwake || !JancarMcuEventMonitor.state.value.powerAwake) return
        statusIconsController?.invalidate()
        val gpsEnabled = activity?.profilePrefs?.getBoolean(Prefs.Key.GPS_ACTIVADO, true) == true
        if (locationController?.isGpsActive == true && gpsEnabled) return
        locationStatusController.startGps()
    }
    fun stopSensors() {
        sensorsRequested = false
        fusionRequested = false
        pauseSensors(keepLastFix = powerAwake && JancarMcuEventMonitor.state.value.powerAwake)
    }
    fun stopFusion() {
        fusionRequested = false
        fusionController?.stop()
    }
    private fun pauseSensors(keepLastFix: Boolean = false) {
        BestEffortCleanupRunner.run(
            {
                // Keep the map fix's existing deadline while Settings covers Home.
                if (keepLastFix) expireRadarPosition() else expireGpsPosition()
            },
            { statusIconsController?.invalidate() },
            { fusionController?.stop() },
            { radarRuntimeController?.pausePendingWork() },
            { locationController?.stopGpsForScreenStop(keepLastFix) }
        )?.let { throw it }
    }
    fun updateStatusIcons() = statusIcons.updateStatusIcons()
    fun updateStatusIconsIfNeeded() = statusIcons.updateStatusIconsIfNeeded()
    fun startFusion() {
        fusionRequested = true
        val host = activity ?: return
        if (!HomeMapSurfacePolicy.requiresMap(
                host.dashboardCoordinator.dashboardActual,
                host.dashboardCoordinator.cardMapEnabledActual
            )
        ) {
            fusionRequested = false
            return
        }
        if (powerAwake && JancarMcuEventMonitor.state.value.powerAwake) mapFusionController.start()
    }

    private val statusIcons: HomeStatusIconsController
        get() = statusIconsController ?: run {
            val owner = checkNotNull(activity)
            HomeStatusIconsController(
                owner.applicationContext, owner.prefs, owner,
                isActivityDestroyed = { activity?.let { it.isDestroyed || it.isFinishing } ?: true },
                gpsQuality = { locationController?.gnssQuality }
            )
        }.also { statusIconsController = it }

    private val mapFusionController: HomeMapFusionController
        get() = fusionController ?: run {
            checkNotNull(activity)
            HomeMapFusionController(
                isFusionEnabled = {
                    activity?.let { host ->
                        host.prefsCache.mapFusionOn &&
                            HomeMapSurfacePolicy.requiresMap(
                                host.dashboardCoordinator.dashboardActual,
                                host.dashboardCoordinator.cardMapEnabledActual
                            )
                    } == true
                },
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
                    output?.onRealLocation?.invoke(loc)
                },
                applyPredictedLocation = { loc ->
                    forwardRadarLocation(loc, isPrediction = true)
                    output?.onPredictedLocation?.invoke(loc)
                }
            )
        }.also { fusionController = it }

    private val locationStatusController: HomeLocationStatusController
        get() = locationController ?: run {
            val owner = checkNotNull(activity)
            HomeLocationStatusController(
                owner.applicationContext,
                owner.prefs,
                isActivityDestroyed = { activity?.let { it.isDestroyed || it.isFinishing } ?: true },
                updateGpsSpeed = { output?.onGpsSpeedChanged?.invoke(it) },
                updateMapPosition = { loc ->
                    statusIconsController?.updateStatusIconsIfNeeded()
                    if (!loc.isUsableForRadar()) rejectRadarFix()
                    mapFusionController.onGpsLocation(loc)
                    output?.onGpsLocationChanged?.invoke(loc)
                },
                updateWeatherPosition = { activity?.viewModel?.weatherManager?.actualizarPosicionGps(it) },
                updateGnssQuality = mapFusionController::onGnssQualityChanged,
                onFixExpired = ::expireGpsPosition,
                updateGnssSignal = { output?.onGnssSignalChanged?.invoke(it) },
                updateHomeGpsStatus = { output?.onGpsStatusChanged?.invoke(it) },
                onGpsIndicatorInvalidated = { statusIconsController?.updateStatusIcons() },
                centerMapOnApproximateLocation = { location ->
                    activity?.mapPresentationController?.manager?.centerOnApproximateLocation(location)
                }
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
            postToMain = { action -> activity?.runOnUiThread { if (!detached) action() } },
            wallClockMs = System::currentTimeMillis,
            elapsedClockMs = SystemClock::elapsedRealtime,
            diagnosticGate = RadarRuntimeDiagnosticGate(
                isActive = { CanBusDiagnosticLogger.isAcceptingEvents },
                sessionToken = { CanBusDiagnosticLogger.activeSessionToken },
                emit = CanBusDiagnosticLogger::log,
            ),
        )
        radarRuntimeController = runtime
        runtime.onPowerChanged(powerAwake && JancarMcuEventMonitor.state.value.powerAwake)
        radarObserver = owner.lifecycleScope.launch(DispatcherProvider.mainImmediate) {
            owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                runtime.state.collect(::onRadarRuntimeStateChanged)
            }
        }
        applyRadarPreference()
    }

    fun applyRadarPreference() {
        val runtime = radarRuntimeController ?: return
        val host = checkNotNull(activity)
        val radarNeeded = HomeMapSurfacePolicy.requiresMap(
            host.dashboardCoordinator.dashboardActual,
            host.dashboardCoordinator.cardMapEnabledActual
        ) || host.dashboardCoordinator.performanceSafetyController.isActive
        val enabled = radarNeeded && host.profilePrefs.getBoolean(Prefs.Key.RADAR_ON, Prefs.Default.RADAR_ON)
        runtime.setEnabled(enabled)
        if (!enabled) return
        output?.onRadarRecordsUpdated?.invoke(
            radarRecordDeliveryGate.replayCurrent(runtime.state.value)
        )
    }

    private fun rejectRadarFix() {
        if (MapSafetyState.state.value.radarPosition == RadarPosition.IMPRECISE) return
        MapSafetyState.setRadarPosition(RadarPosition.IMPRECISE)
        output?.onRadarSelection?.invoke(null)
        radarRuntimeController?.onPositionQuality(false)
    }

    private fun forwardRadarLocation(location: Location, isPrediction: Boolean) {
        if (!location.isUsableForRadar()) {
            if (!isPrediction) rejectRadarFix()
            return
        }
        if (isPrediction && !MapSafetyState.state.value.radarPositionFresh) return
        val vehicleSpeedKmh = activity?.viewModel?.carManager?.resolvedSpeedSnapshot()?.speedKmh?.toFloat()
        val sample = RadarMotionSampleResolver.resolve(location, vehicleSpeedKmh)
        val recoveredGps = !isPrediction && !MapSafetyState.state.value.radarPositionFresh
        if (!isPrediction) {
            if (MapSafetyState.state.value.radarPosition == RadarPosition.IMPRECISE) radarRuntimeController?.onPositionQuality(true)
            MapSafetyState.setRadarPosition(RadarPosition.FRESH)
            scheduleRadarPositionExpiry(location)
        }
        val runtime = radarRuntimeController
        runtime?.onLocation(
            location,
            sample.bearingDegrees,
            sample.speedKmh,
        )
        if (recoveredGps && runtime != null) {
            val snapshot = runtime.state.value
            MapSafetyState.updateRadar(snapshot.selection, snapshot.status)
            showRadarSelection(snapshot)
        }
    }

    private fun scheduleRadarPositionExpiry(location: Location) {
        val handler = radarPositionExpiryHandler ?: Handler(Looper.getMainLooper()).also {
            radarPositionExpiryHandler = it
        }
        handler.removeCallbacks(radarPositionExpiryRunnable)
        // Only an accepted real position renews this deadline, never raw rejected fixes or predictions.
        val ageMs = SystemClock.elapsedRealtime() - location.elapsedRealtimeNanos / 1_000_000L
        val remainingMs = (GpsFixAdmissionGate.MAX_FIX_AGE_MS - ageMs).coerceAtLeast(0L)
        handler.postDelayed(radarPositionExpiryRunnable, remainingMs + 1L)
    }

    private fun expireRadarPosition() {
        radarPositionExpiryHandler?.removeCallbacks(radarPositionExpiryRunnable)
        radarRuntimeController?.invalidatePosition()
        MapSafetyState.setRadarPosition(RadarPosition.MISSING)
        output?.onRadarSelection?.invoke(null)
    }

    private fun expireGpsPosition() {
        expireRadarPosition()
        output?.onMapPositionExpired?.invoke()
    }

    private fun showRadarSelection(snapshot: RadarRuntimeSnapshot) {
        val nearby = snapshot.selection?.takeIf {
            MapSafetyState.state.value.radarPositionFresh && it.proximity != RadarProximity.FAR
        }
        output?.onRadarSelection?.invoke(nearby?.record)
    }

    private fun onRadarRuntimeStateChanged(snapshot: RadarRuntimeSnapshot) {
        MapSafetyState.updateRadar(snapshot.selection, snapshot.status)
        radarRecordDeliveryGate.onSnapshot(snapshot)?.let { records ->
            output?.onRadarRecordsUpdated?.invoke(records)
        }
        showRadarSelection(snapshot)
    }

    private fun pausePowerResources(owner: HomeActivity) {
        BestEffortCleanupRunner.run(
            { output?.onPowerChanged?.invoke(false) },
            { radarRuntimeController?.onPowerChanged(false) },
            { owner.mapPresentationController.pauseTransientWork() },
            { owner.mapPresentationController.manager?.pausar() },
            { pauseSensors() }
        )?.let {
            android.util.Log.w("HomeTelemetry", "Could not pause all map resources", it)
        }
    }

    private fun onMcuStateChanged(state: McuState) {
        val owner = activity ?: return
        val revisionChanged = observedPowerRevision != state.powerRevision
        observedPowerRevision = state.powerRevision
        if (revisionChanged && powerAwake && state.powerAwake) {
            pausePowerResources(owner)
            powerAwake = false
        }
        if (powerAwake != state.powerAwake) {
            powerAwake = state.powerAwake
            if (!powerAwake) {
                pausePowerResources(owner)
            } else {
                BestEffortCleanupRunner.run(
                    { output?.onPowerChanged?.invoke(true) },
                    { radarRuntimeController?.onPowerChanged(state.powerAwake) },
                    { owner.mapPresentationController.initializeIfSafe() },
                    { owner.mapPresentationController.resumeIfVisible(owner, state.reverseActive) },
                    { if (sensorsRequested) startSensors() },
                    { if (fusionRequested) startFusion() }
                )?.let { android.util.Log.w("HomeTelemetry", "Could not resume all map resources", it) }
            }
        }
        // El flush del log en ACC OFF se dispara desde JancarMcuEventMonitor (monitor de proceso),
        // no aquí: este collector usa repeatOnLifecycle(STARTED) y no corre con Home en background.

        // FIX-MCU-TRANSITION: McuState también emite por freno, ACC y key events —
        // sin esta guardia, cada pisada de freno re-ejecutaba mapView.onResume(),
        // radioWaveController.gestionar() y la preferencia de movimiento en Main Thread.
        // Solo nos interesa la TRANSICIÓN de marcha atrás.
        if (state.reverseActive == reverseActive) return
        reverseActive = state.reverseActive
        output?.onReverseChanged?.invoke(state.reverseActive)
    }

    fun onMapAttached(): List<RadarRecord> {
        val snapshot = radarRuntimeController?.state?.value ?: RadarRuntimeSnapshot()
        showRadarSelection(snapshot)
        return radarRecordDeliveryGate.onMapAttached(snapshot)
    }

    fun releaseRadar() {
        val observer = radarObserver
        radarObserver = null
        val runtime = radarRuntimeController
        BestEffortCleanupRunner.run(
            ::expireRadarPosition,
            { radarRuntimeController = null },
            { observer?.cancel() },
            { runtime?.release() },
            {
                runtime?.let {
                    if (detached || activity?.isDestroyed == true) {
                        MapSafetyState.updateRadar(null, it.state.value.status)
                    } else {
                        onRadarRuntimeStateChanged(it.state.value)
                    }
                }
            }
        )?.let { android.util.Log.w("HomeTelemetry", "Could not release radar cleanly", it) }
    }

    fun detach() {
        if (detached) return
        detached = true
        val telemetry = telemetryObserver
        val mcu = mcuObserver
        val fusion = fusionController
        val location = locationController
        try {
            BestEffortCleanupRunner.run(
                { telemetry?.cancel() },
                { mcu?.cancel() },
                { releaseRadar() },
                { unregisterTelemetry() },
                { fusion?.stop() },
                { statusIconsController?.detach() },
                // Publish final GPS status while its existing Home surface is still reachable.
                { location?.detach() }
            )?.let { throw it }
        } finally {
            activity = null
            output = null
            telemetryObserver = null
            mcuObserver = null
            fusionController = null
            locationController = null
            statusIconsController = null
            budgetController = null
            safetyController = null
            radarPositionExpiryHandler = null
            reverseActive = null
        }
    }
}
