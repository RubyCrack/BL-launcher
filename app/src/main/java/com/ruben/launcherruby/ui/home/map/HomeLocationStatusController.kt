package com.ruben.launcherruby.ui.home.map

import com.ruben.launcherruby.core.prefs.getSafeFloat
import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.ruben.launcherruby.core.events.LauncherEventBus
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.core.diagnostics.recording.GpsRateSummaryWindow
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.features.maps.location.GnssFixQuality
import com.ruben.launcherruby.features.maps.location.GnssFixQualityResolver
import com.ruben.launcherruby.features.maps.location.GnssSignalSnapshot
import com.ruben.launcherruby.features.maps.location.GpsFixAdmissionGate
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
import com.ruben.launcherruby.utils.JancarMcuEventMonitor
import java.util.Locale
import com.ruben.launcherruby.core.safety.GpsSpeedSnapshot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

internal enum class HomeLocationProvider { GPS, NETWORK }

internal data class HomeLocationProviderTransition(
    val currentProvider: HomeLocationProvider?,
    val preferredProvider: HomeLocationProvider?
) {
    val shouldReselect: Boolean
        get() = currentProvider != preferredProvider
}

internal object HomeLocationProviderPolicy {
    fun resolve(
        currentProvider: HomeLocationProvider?,
        gpsProviderEnabled: Boolean,
        networkProviderEnabled: Boolean
    ): HomeLocationProviderTransition {
        val preferredProvider = when {
            gpsProviderEnabled -> HomeLocationProvider.GPS
            networkProviderEnabled -> HomeLocationProvider.NETWORK
            else -> null
        }
        return HomeLocationProviderTransition(currentProvider, preferredProvider)
    }
}

internal object HomeLocationProviderRegistrationPolicy {
    fun firstRegisteredProvider(
        preferredProvider: HomeLocationProvider?,
        networkProviderEnabled: Boolean,
        register: (HomeLocationProvider) -> Boolean
    ): HomeLocationProvider? {
        val candidates = when {
            preferredProvider == HomeLocationProvider.GPS && networkProviderEnabled ->
                listOf(HomeLocationProvider.GPS, HomeLocationProvider.NETWORK)
            preferredProvider != null -> listOf(preferredProvider)
            else -> emptyList()
        }
        return candidates.firstOrNull(register)
    }
}

class HomeLocationStatusController(
    private val context: Context,
    private val prefs: SharedPreferences,
    private val isActivityDestroyed: () -> Boolean,
    private val updateGpsSpeed: (Int?) -> Unit,
    private val updateMapPosition: (Location) -> Unit,
    private val updateWeatherPosition: (Location) -> Unit,
    private val updateGnssQuality: (GnssFixQuality?) -> Unit,
    private val onFixExpired: () -> Unit,
    private val updateGnssSignal: (GnssSignalSnapshot) -> Unit = {},
    private val updateHomeGpsStatus: (HomeGpsStatus) -> Unit = {},
    private val onGpsIndicatorInvalidated: () -> Unit = {},
    private val registerGnss: (LocationManager, GnssStatus.Callback, Handler) -> Boolean =
        { manager, callback, handler ->
            try {
                manager.registerGnssStatusCallback(callback, handler)
            } catch (_: SecurityException) {
                false
            }
        },
    private val sendAgpsCommand: (LocationManager, String) -> Unit = { manager, command ->
        manager.sendExtraCommand(LocationManager.GPS_PROVIDER, command, null)
    },
    private val releaseGpsResources: (LocationManager, LocationListener?, GnssStatus.Callback?) -> Unit = { manager, listener, callback ->
        listener?.let { runCatching { manager.removeUpdates(it) } }
        callback?.let { runCatching { manager.unregisterGnssStatusCallback(it) } }
    },
    private val centerMapOnApproximateLocation: (Location) -> Unit = {}
) {
    private var locationManager: LocationManager? = null
    private var locationListener: SafeLocationListener? = null
    private var networkFallbackListener: SafeLocationListener? = null
    private var selectedProvider: HomeLocationProvider? = null
    private var providersChangedReceiver: BroadcastReceiver? = null
    private var providerSessionGeneration = 0L
    private var gpsSessionActive = false
    var speedSnapshot = GpsSpeedSnapshot(0L, -1)
        private set
    private var gnssCallback: SafeGnssStatusCallback? = null
    private var agpsJob: Job? = null
    private var gnssRegistrationAttempts = 0
    private val statusHandler = Handler(Looper.getMainLooper())
    private var gpsFixExpiryRunnable: Runnable? = null
    private var lastGnssSignal = GnssSignalSnapshot()
    private var lastHomeGpsStatus = HomeGpsStatus.INACTIVE
    private var gpsPowerRevision = JancarMcuEventMonitor.state.value.powerRevision
    private var lastAgpsPowerRevision = gpsPowerRevision
    private var agpsNeedsRefresh = false

    internal val gnssQuality: GnssFixQuality? get() = lastGnssSignal.quality
    internal val isGpsActive: Boolean get() = gpsSessionActive

    fun isFixStillFresh(location: Location): Boolean {
        if (!prefs.getBoolean(Prefs.Key.GPS_ACTIVADO, true) ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED ||
            !GpsFixAdmissionGate.isFresh(location.elapsedRealtimeNanos / 1_000_000L, SystemClock.elapsedRealtime())
        ) return false
        val provider = location.provider ?: return false
        val manager = locationManager ?: runCatching {
            context.applicationContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        }.getOrNull() ?: return false
        return runCatching { manager.isLocationEnabled && manager.isProviderEnabled(provider) }.getOrDefault(false)
    }

    fun detach() {
        try {
            stopGpsForScreenStop()
        } finally {
            locationManager = null
        }
    }

    @SuppressLint("MissingPermission")
    fun startGps() {
        cleanupGpsResources(notifyFixExpired = gpsSessionActive)
        if (!prefs.getBoolean(Prefs.Key.GPS_ACTIVADO, true)) {
            expireRetainedFix()
            publishGpsSpeed(null)
            publishHomeGpsStatus(HomeGpsStatus.DISABLED)
            return
        }
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            expireRetainedFix()
            publishHomeGpsStatus(HomeGpsStatus.PERMISSION_REQUIRED)
            return
        }
        val manager = locationManager ?: runCatching {
            context.applicationContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        }.getOrNull()
        if (manager == null) {
            expireRetainedFix()
            publishHomeGpsStatus(HomeGpsStatus.UNAVAILABLE)
            return
        }
        locationManager = manager
        gpsPowerRevision = JancarMcuEventMonitor.state.value.powerRevision
        gpsSessionActive = true
        registerProviderChangeReceiver()
        refreshLocationProvider()
    }

    /**
     * A-GPS warm start: inyecta XTRA (efemérides predichas) + tiempo para acelerar el primer fix,
     * igual que el servicio de fábrica del OEM (com.jan.autotest GpsOperation). Solo en arranque
     * frío (sin fix aún esta sesión) para no repetir la inyección en cada onResume. Si el HAL no
     * soporta una clave, sendExtraCommand devuelve false sin efecto. Estas claves las usa el propio
     * OEM en este mismo GNSS HAL.
     */
    @SuppressLint("MissingPermission")
    private fun inyectarAyudaAGpsSiArranqueFrio(manager: LocationManager, provider: String) {
        if (provider != LocationManager.GPS_PROVIDER) return
        val powerWokeSinceLastCheck = gpsPowerRevision != lastAgpsPowerRevision
        if (LauncherEventBus.health.value.lastGpsFixAtMs != 0L &&
            !agpsNeedsRefresh &&
            !powerWokeSinceLastCheck
        ) return
        lastAgpsPowerRevision = gpsPowerRevision
        agpsNeedsRefresh = false
        agpsJob?.cancel()
        val sendCommand = sendAgpsCommand
        agpsJob = gpsIoScope.launch {
            runCatching {
                ensureActive()
                sendCommand(manager, "force_xtra_injection")
                ensureActive()
                sendCommand(manager, "force_time_injection")
            }.onFailure { if (it is CancellationException) throw it }
        }
    }

    @SuppressLint("MissingPermission")
    private fun refreshLocationProvider(): Boolean {
        if (!gpsSessionActive || isActivityDestroyed()) {
            expireRetainedFix()
            return false
        }
        val manager = locationManager ?: run {
            expireRetainedFix()
            return false
        }
        val gpsPrefEnabled = prefs.getBoolean(Prefs.Key.GPS_ACTIVADO, true)
        if (!gpsPrefEnabled ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED
        ) {
            val hadSelectedProvider = selectedProvider != null
            removeSelectedLocationProvider(manager)
            expireRetainedFix()
            publishGpsSpeed(null)
            publishHomeGpsStatus(if (!gpsPrefEnabled)
                HomeGpsStatus.DISABLED else HomeGpsStatus.PERMISSION_REQUIRED)
            return hadSelectedProvider
        }

        val gpsEnabled = runCatching {
            manager.isProviderEnabled(LocationManager.GPS_PROVIDER)
        }.getOrDefault(false)
        val networkEnabled = runCatching {
            manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
        }.getOrDefault(false)
        val transition = HomeLocationProviderPolicy.resolve(
            currentProvider = selectedProvider,
            gpsProviderEnabled = gpsEnabled,
            networkProviderEnabled = networkEnabled
        )
        if (!transition.shouldReselect) {
            if (selectedProvider == HomeLocationProvider.GPS) {
                if (!networkEnabled) stopNetworkFallback(manager)
                else if (gpsFixExpiryRunnable == null) startNetworkFallback(manager)
            }
            if (transition.preferredProvider == null) {
                expireRetainedFix()
                publishGpsSpeed(null)
                publishHomeGpsStatus(HomeGpsStatus.PROVIDERS_DISABLED)
            }
            return false
        }

        removeSelectedLocationProvider(manager)
        val nextProvider = transition.preferredProvider
        if (nextProvider == null) {
            expireRetainedFix()
            publishGpsSpeed(null)
            publishHomeGpsStatus(HomeGpsStatus.PROVIDERS_DISABLED)
            return true
        }

        publishHomeGpsStatus(HomeGpsStatus.WAITING)
        val registeredProvider = HomeLocationProviderRegistrationPolicy.firstRegisteredProvider(
            preferredProvider = nextProvider,
            networkProviderEnabled = networkEnabled,
            register = { provider -> registerLocationProvider(manager, provider) }
        )
        if (registeredProvider == null) {
            expireRetainedFix()
            publishGpsSpeed(null)
            publishHomeGpsStatus(HomeGpsStatus.UNAVAILABLE)
        }
        return true
    }

    @SuppressLint("MissingPermission")
    private fun registerLocationProvider(manager: LocationManager, provider: HomeLocationProvider): Boolean {
        val platformProvider = when (provider) {
            HomeLocationProvider.GPS -> LocationManager.GPS_PROVIDER
            HomeLocationProvider.NETWORK -> LocationManager.NETWORK_PROVIDER
        }
        val listener = SafeLocationListener(this)
        locationListener = listener
        selectedProvider = provider
        return try {
            val interval = prefs.getLong(Prefs.Key.GPS_INTERVALO_MS, Prefs.Default.GPS_INTERVALO)
                .coerceIn(GPS_INTERVAL_MIN_MS, GPS_INTERVAL_MAX_MS)
            val distance = prefs.getSafeFloat(Prefs.Key.GPS_DISTANCIA_M, Prefs.Default.GPS_DISTANCIA)
                .coerceIn(GPS_DISTANCE_MIN_M, GPS_DISTANCE_MAX_M)
            manager.requestLocationUpdates(platformProvider, interval, distance, listener)
            inyectarAyudaAGpsSiArranqueFrio(manager, platformProvider)
            if (provider == HomeLocationProvider.GPS) {
                if (gnssCallback == null) registrarEstadoGnss(manager)
                if (gpsFixExpiryRunnable == null) scheduleFixExpiry(GPS_FIX_RECENT_MS)
            }
            true
        } catch (_: Exception) {
            listener.active = false
            runCatching { manager.removeUpdates(listener) }
            if (locationListener === listener) locationListener = null
            if (selectedProvider == provider) selectedProvider = null
            false
        }
    }

    private fun removeSelectedLocationProvider(manager: LocationManager) {
        stopNetworkFallback(manager)
        val listener = locationListener?.also { it.active = false }
        locationListener = null
        selectedProvider = null
        val callback = gnssCallback?.also { it.active = false }
        if (callback != null) {
            gnssCallback = null
            gnssRegistrationAttempts = 0
        }
        if (listener != null || callback != null) {
            val release = releaseGpsResources
            gpsIoScope.launch { runCatching { release(manager, listener, callback) } }
            cancelGpsFixExpiry()
            publishGpsSpeed(null)
            clearGnssSignal()
            onFixExpired()
        }
    }

    @SuppressLint("MissingPermission")
    private fun startNetworkFallback(manager: LocationManager) {
        if (selectedProvider != HomeLocationProvider.GPS || networkFallbackListener != null ||
            !gpsSessionActive || isActivityDestroyed()
        ) return
        if (!runCatching { manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER) }.getOrDefault(false)) return
        val listener = SafeLocationListener(this)
        networkFallbackListener = listener
        runCatching {
            manager.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, GPS_FIX_RECENT_MS, 0f, listener)
        }.onFailure {
            if (networkFallbackListener === listener) networkFallbackListener = null
            listener.active = false
        }
    }

    private fun stopNetworkFallback(manager: LocationManager) {
        val listener = networkFallbackListener ?: return
        networkFallbackListener = null
        listener.active = false
        val release = releaseGpsResources
        gpsIoScope.launch { runCatching { release(manager, listener, null) } }
    }

    private fun registerProviderChangeReceiver() {
        if (!gpsSessionActive || providersChangedReceiver != null) return
        val generation = providerSessionGeneration
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(receiveContext: Context?, intent: Intent?) {
                if (generation != providerSessionGeneration ||
                    !gpsSessionActive ||
                    providersChangedReceiver !== this ||
                    intent?.action != LocationManager.PROVIDERS_CHANGED_ACTION
                ) return
                if (refreshLocationProvider()) onGpsIndicatorInvalidated()
            }
        }
        providersChangedReceiver = receiver
        try {
            ContextCompat.registerReceiver(
                context.applicationContext,
                receiver,
                IntentFilter(LocationManager.PROVIDERS_CHANGED_ACTION),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
        } catch (_: Exception) {
            if (providersChangedReceiver === receiver) providersChangedReceiver = null
        }
    }

    private fun unregisterProviderChangeReceiver() {
        val receiver = providersChangedReceiver ?: return
        providersChangedReceiver = null
        runCatching { context.applicationContext.unregisterReceiver(receiver) }
    }

    private fun onLocationProviderAvailabilityChanged(listener: SafeLocationListener) {
        if (!listener.active || locationListener !== listener || !gpsSessionActive) return
        if (refreshLocationProvider()) onGpsIndicatorInvalidated()
    }

    /**
     * WIN3: registra el callback de estado GNSS para obtener satélites usados-en-fix + Cn0
     * y derivar una calidad de fix honesta.
     * API 24+ (target 28). Entrega en el looper principal. Se desregistra en stopGps() dentro
     * del MISMO teardown que removeUpdates → sin fugas.
     */
    @SuppressLint("MissingPermission")
    private fun registrarEstadoGnss(manager: LocationManager) {
        if (gnssCallback != null || gnssRegistrationAttempts >= 4) return
        gnssRegistrationAttempts++
        val callback = SafeGnssStatusCallback(this)
        if (runCatching { registerGnss(manager, callback, statusHandler) }.getOrDefault(false)) {
            gnssCallback = callback
        } else {
            callback.active = false
            runCatching { manager.unregisterGnssStatusCallback(callback) }
        }
    }

    fun stopGps() {
        cleanupGpsResources()
        publishHomeGpsStatus(HomeGpsStatus.DISABLED)
    }

    /** A paused Home screen is not a GPS failure; resume will publish the live state again. */
    fun stopGpsForScreenStop(keepLastFix: Boolean = false) {
        cleanupGpsResources(notifyFixExpired = !keepLastFix)
        publishHomeGpsStatus(HomeGpsStatus.INACTIVE)
    }

    private fun cleanupGpsResources(notifyFixExpired: Boolean = true) {
        if (agpsJob?.isActive == true) agpsNeedsRefresh = true
        agpsJob?.cancel()
        agpsJob = null
        gpsSessionActive = false
        gnssRegistrationAttempts = 0
        providerSessionGeneration++
        unregisterProviderChangeReceiver()
        if (notifyFixExpired) cancelGpsFixExpiry()
        val manager = locationManager
        if (manager != null) stopNetworkFallback(manager)
        val listener = locationListener?.also { it.active = false }
        val callback = gnssCallback?.also { it.active = false }
        locationListener = null
        selectedProvider = null
        gnssCallback = null
        if (manager != null && (listener != null || callback != null)) {
            val release = releaseGpsResources
            // Cleanup outlives Home; these retired callbacks hold only weak references.
            gpsIoScope.launch { runCatching { release(manager, listener, callback) } }
        }
        publishGpsSpeed(null)
        clearGnssSignal()
        if (notifyFixExpired) onFixExpired()
    }

    private fun clearGnssSignal() {
        updateGnssQuality(null)
        lastGnssSignal = GnssSignalSnapshot()
        updateGnssSignal(lastGnssSignal)
    }

    private fun publishHomeGpsStatus(status: HomeGpsStatus) {
        if (lastHomeGpsStatus == status) return
        lastHomeGpsStatus = status
        updateHomeGpsStatus(status)
    }

    private fun publishGpsSpeed(speedKmh: Int?, sampledAtMs: Long = 0L) {
        speedSnapshot = GpsSpeedSnapshot(sampledAtMs, speedKmh ?: -1)
        updateGpsSpeed(speedKmh)
    }

    private fun onFreshLocationFix(sampledAtMs: Long) {
        locationManager?.let(::stopNetworkFallback)
        agpsNeedsRefresh = false
        lastAgpsPowerRevision = gpsPowerRevision
        publishHomeGpsStatus(HomeGpsStatus.FRESH)
        val remainingMs = (GPS_FIX_RECENT_MS - (SystemClock.elapsedRealtime() - sampledAtMs)).coerceAtLeast(0L)
        scheduleFixExpiry(remainingMs)
    }

    private fun scheduleFixExpiry(remainingMs: Long) {
        cancelGpsFixExpiry()
        gpsFixExpiryRunnable = reusableGpsFixExpiryRunnable
        statusHandler.postDelayed(reusableGpsFixExpiryRunnable, remainingMs + 1L)
    }

    // Hoisted to avoid per-fix Runnable allocation; kept adjacent to onFreshLocationFix for source-contract stability.
    private val reusableGpsFixExpiryRunnable: Runnable = Runnable {
        gpsFixExpiryRunnable = null
        agpsNeedsRefresh = true
        publishGpsSpeed(null)
        clearGnssSignal()
        onFixExpired()
        if (locationListener?.active == true && lastHomeGpsStatus == HomeGpsStatus.FRESH) {
            publishHomeGpsStatus(HomeGpsStatus.STALE)
        }
        locationManager?.let(::startNetworkFallback)
        if (gpsSessionActive) onGpsIndicatorInvalidated()
    }

    private fun expireRetainedFix() {
        cancelGpsFixExpiry()
        onFixExpired()
    }

    private fun cancelGpsFixExpiry() {
        gpsFixExpiryRunnable?.let(statusHandler::removeCallbacks)
        gpsFixExpiryRunnable = null
    }

    private class SafeLocationListener(
        controller: HomeLocationStatusController
    ) : LocationListener {
        private val controllerRef = java.lang.ref.WeakReference(controller)
        private val fixAdmission = GpsFixAdmissionGate()

        // AUDIT Codex mapas #4: flag de inercia. stopGps() lo pone a false antes
        // de removeUpdates(); aunque la ROM no desregistre, este listener no actúa.
        @Volatile var active = true

        // GPS smoother — Fase 0: medición de frecuencia GPS real (ver gps_smoother_proposal.md §10).
        // Estado por sesión: se reinicia solo porque startGps() crea un SafeLocationListener nuevo.
        private var lastCallbackElapsedMs = 0L
        private var lastFixNanos = 0L
        private var diagnosticSessionToken = -1L
        private val rateSummaryWindow = GpsRateSummaryWindow(GPS_RATE_SUMMARY_WINDOW_MS)

        override fun onLocationChanged(location: Location) {
            if (!active) return
            val controller = controllerRef.get() ?: return
            if (controller.isActivityDestroyed()) return
            // MCU power changes reach its StateFlow before Home can retire this listener.
            val power = JancarMcuEventMonitor.state.value
            if (!power.powerAwake || power.powerRevision != controller.gpsPowerRevision) return

            // Fase 0: este es el callback crudo de Android, ANTES del coalescing
            // (gpsUpdatePending) y del filtro de accuracy de MapManager → mide todas
            // las entregas. Gateado por la captura CAN: coste cero en operación normal.
            registrarFrecuenciaGps(location)

            val sampledAtMs = location.elapsedRealtimeNanos / 1_000_000L
            if (!fixAdmission.accepts(sampledAtMs, SystemClock.elapsedRealtime())) return
            if (location.provider == LocationManager.NETWORK_PROVIDER) {
                if (com.ruben.launcherruby.features.maps.GeoMath.isValidCoordinate(location.latitude, location.longitude)) {
                    controller.centerMapOnApproximateLocation(location)
                }
                return
            }
            if (controller.networkFallbackListener === this) return
            if (!LauncherEventBus.updateGps(location)) return
            controller.locationManager?.let(controller::registrarEstadoGnss)
            controller.onFreshLocationFix(sampledAtMs)

            val snapshot = GpsSpeedSnapshot.from(
                speedMps = location.speed.takeIf { location.hasSpeed() },
                sampledAtMs = sampledAtMs
            )
            controller.publishGpsSpeed(snapshot.speedKmh.takeIf { it >= 0 }, snapshot.lastFixAtMs)
            controller.updateMapPosition(location)
            controller.updateWeatherPosition(location)
        }

        /**
         * GPS smoother — Fase 0. Registra dos frecuencias distintas con reloj monotónico:
         *  - dtCallbackMs: cada cuánto nos llama Android (puede agrupar callbacks → batching).
         *  - dtFixMs: cada cuánto cambia el timestamp real del fix (location.elapsedRealtimeNanos,
         *    API 17+, siempre presente en Android 9) → la frecuencia REAL del chip, inmune a batching.
         * Agrega todos los callbacks en ventanas para conservar min/media/max sin una línea por fix.
         */
        private fun registrarFrecuenciaGps(location: Location) {
            if (!CanBusDiagnosticLogger.isAcceptingEvents) return
            val sessionToken = CanBusDiagnosticLogger.activeSessionToken
            if (diagnosticSessionToken != sessionToken) {
                diagnosticSessionToken = sessionToken
                lastCallbackElapsedMs = 0L
                lastFixNanos = 0L
                rateSummaryWindow.reset()
            }
            val nowElapsedMs = SystemClock.elapsedRealtime()
            val fixNanos = location.elapsedRealtimeNanos

            val dtCallbackMs = if (lastCallbackElapsedMs == 0L) -1L else nowElapsedMs - lastCallbackElapsedMs
            val dtFixMs = if (lastFixNanos == 0L) -1L else (fixNanos - lastFixNanos) / 1_000_000L
            lastCallbackElapsedMs = nowElapsedMs
            lastFixNanos = fixNanos
            val summary = rateSummaryWindow.add(nowElapsedMs, dtCallbackMs, dtFixMs) ?: return

            val speedMps = if (location.hasSpeed()) String.format(Locale.US, "%.1f", location.speed) else "--"
            val bearing = if (location.hasBearing()) String.format(Locale.US, "%.1f", location.bearing) else "--"
            val accuracyM = if (location.hasAccuracy()) String.format(Locale.US, "%.1f", location.accuracy) else "--"
            CanBusDiagnosticLogger.log(
                "GPS_RATE_SUMMARY provider=${location.provider ?: "--"} samples=${summary.samples} " +
                    "callbackMs=${summary.callbackMinMs}/${summary.callbackAverageMs}/${summary.callbackMaxMs} " +
                    "fixMs=${summary.fixMinMs}/${summary.fixAverageMs}/${summary.fixMaxMs} " +
                    "hzCallbackAvg=${hz(summary.callbackAverageMs)} hzFixAvg=${hz(summary.fixAverageMs)} " +
                    "accuracyM=$accuracyM speedMps=$speedMps bearing=$bearing"
            )
        }

        private fun hz(dtMs: Long): String =
            if (dtMs <= 0L) "--" else String.format(Locale.US, "%.2f", 1000.0 / dtMs)

        private companion object {
            const val GPS_RATE_SUMMARY_WINDOW_MS = 10_000L
        }

        @Suppress("OVERRIDE_DEPRECATION")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {
            // Requerido por API 28.
        }

        override fun onProviderEnabled(provider: String) = notifyAvailabilityChanged()

        override fun onProviderDisabled(provider: String) = notifyAvailabilityChanged()

        private fun notifyAvailabilityChanged() {
            if (!active) return
            controllerRef.get()?.onLocationProviderAvailabilityChanged(this)
        }
    }

    /**
     * WIN3: callback de estado GNSS. Calcula satélites usados-en-fix + Cn0 máximo y los pasa
     * al clasificador puro (GnssFixQualityResolver). WeakReference al controller + flag `active`
     * por el mismo motivo que SafeLocationListener: el callback vive en el LocationManager
     * singleton de proceso; sin esta defensa un teardown fallido fugaría el controller → Activity.
     */
    private class SafeGnssStatusCallback(
        controller: HomeLocationStatusController
    ) : GnssStatus.Callback() {
        private val controllerRef = java.lang.ref.WeakReference(controller)

        @Volatile var active = true

        override fun onSatelliteStatusChanged(status: GnssStatus) {
            if (!active) return
            val controller = controllerRef.get() ?: return
            if (controller.isActivityDestroyed()) return

            var usados = 0
            var cn0Max = 0f
            val total = status.satelliteCount
            for (i in 0 until total) {
                if (!status.usedInFix(i)) continue
                usados++
                val cn0 = status.getCn0DbHz(i)
                if (cn0 > cn0Max) cn0Max = cn0
            }
            val nuevaCalidad = GnssFixQualityResolver.resolve(usados, cn0Max)
            val snapshot = GnssSignalSnapshot(nuevaCalidad, usados, cn0Max)
            if (snapshot == controller.lastGnssSignal) return
            val qualityChanged = nuevaCalidad != controller.lastGnssSignal.quality
            controller.lastGnssSignal = snapshot
            if (qualityChanged) {
                controller.updateGnssQuality(nuevaCalidad)
                controller.onGpsIndicatorInvalidated()
            }
            controller.updateGnssSignal(snapshot)
        }
    }

    private companion object {
        private val gpsIoScope = CoroutineScope(SupervisorJob() + DispatcherProvider.telemetry)
        // Suelo bajado de 2000→1000 ms (1 Hz). Si se mantuviera en 2000, coerceIn volvería a
        // clampar el nuevo default de 1000 ms a 2000.
        private const val GPS_INTERVAL_MIN_MS = 1_000L
        private const val GPS_INTERVAL_MAX_MS = 10_000L
        private const val GPS_DISTANCE_MIN_M = 0f
        private const val GPS_DISTANCE_MAX_M = 50f
        private const val GPS_FIX_RECENT_MS = GpsFixAdmissionGate.MAX_FIX_AGE_MS
    }
}
