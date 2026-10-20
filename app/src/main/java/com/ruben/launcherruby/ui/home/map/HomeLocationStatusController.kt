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
import android.content.res.ColorStateList
import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.widget.ImageView
import androidx.core.content.ContextCompat
import androidx.core.graphics.toColorInt
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.core.events.LauncherEventBus
import com.ruben.launcherruby.core.diagnostics.recording.GpsRateSummaryWindow
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.features.maps.location.GnssFixQuality
import com.ruben.launcherruby.features.maps.location.GnssFixQualityResolver
import com.ruben.launcherruby.features.maps.location.GnssSignalSnapshot
import com.ruben.launcherruby.features.maps.location.GpsFixAdmissionGate
import com.ruben.launcherruby.features.maps.location.GpsIndicatorPolicy
import com.ruben.launcherruby.features.maps.location.GpsIndicatorState
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
import com.ruben.launcherruby.hardware.jancar.bluetooth.BluetoothConnectionResolver
import com.ruben.launcherruby.hardware.jancar.bluetooth.BluetoothConnectionState
import java.util.Locale
import com.ruben.launcherruby.core.safety.GpsSpeedSnapshot
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext

internal enum class HomeLocationProvider { GPS, NETWORK }

internal data class HomeStatusIconsState(
    val gpsColor: Int?,
    val bluetooth: BluetoothConnectionState,
    val wifiConnected: Boolean = false,
    val gpsEnabled: Boolean = false
)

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
    lifecycleOwner: LifecycleOwner,
    private val isActivityDestroyed: () -> Boolean,
    private val updateGpsSpeed: (Int?) -> Unit,
    private val updateMapPosition: (Location) -> Unit,
    private val updateWeatherPosition: (Location) -> Unit,
    private val updateGnssQuality: (GnssFixQuality?) -> Unit,
    private val onFixExpired: () -> Unit,
    private val updateGnssSignal: (GnssSignalSnapshot) -> Unit = {},
    private val updateHomeGpsStatus: (HomeGpsStatus) -> Unit = {},
    private val registerGnss: (LocationManager, GnssStatus.Callback, Handler) -> Boolean =
        { manager, callback, handler ->
            try {
                manager.registerGnssStatusCallback(callback, handler)
            } catch (_: SecurityException) {
                false
            }
        }
) {
    private var lifecycleOwner: LifecycleOwner? = lifecycleOwner
    private val lifecycleScope = lifecycleOwner.lifecycleScope
    private var locationManager: LocationManager? = null
    private var locationListener: SafeLocationListener? = null
    private var selectedProvider: HomeLocationProvider? = null
    private var providersChangedReceiver: BroadcastReceiver? = null
    private var providerSessionGeneration = 0L
    private var gpsSessionActive = false
    private var iconGps: ImageView? = null
    private var iconBluetooth: ImageView? = null
    internal var onStatusIconsSampled: ((HomeStatusIconsState) -> Unit)? = null
    private var lastStatusIconUpdate = 0L
    private var statusIconGeneration = 0L
    private var statusIconJob: Job? = null
    private var statusIconRefreshPending = false
    var speedSnapshot = GpsSpeedSnapshot(0L, -1)
        private set
    private var gnssCallback: SafeGnssStatusCallback? = null
    private var gnssRegistrationAttempts = 0
    private val statusHandler = Handler(Looper.getMainLooper())
    private var gpsFixExpiryRunnable: Runnable? = null
    // Calidad de fix derivada del callback GNSS (WIN3). Escrita en el hilo del callback,
    // leída en resolveGpsColor() sobre DispatcherProvider.io → @Volatile.
    @Volatile private var lastFixQuality: GnssFixQuality? = null
    private var lastGnssSignal = GnssSignalSnapshot()
    private var lastHomeGpsStatus = HomeGpsStatus.INACTIVE

    private val lifecycleObserver = object : DefaultLifecycleObserver {
        override fun onStop(owner: LifecycleOwner) = invalidateStatusIcons()
    }

    init {
        lifecycleOwner.lifecycle.addObserver(lifecycleObserver)
    }

    fun detach() {
        try {
            stopGpsForScreenStop()
        } finally {
            lifecycleOwner?.lifecycle?.removeObserver(lifecycleObserver)
            lifecycleOwner = null
            iconGps = null
            iconBluetooth = null
            onStatusIconsSampled = null
            locationManager = null
            statusIconJob?.cancel()
            statusIconJob = null
        }
    }

    fun bindIcons(iconGps: ImageView?, iconBluetooth: ImageView?) {
        invalidateStatusIcons()
        this.iconGps = iconGps
        this.iconBluetooth = iconBluetooth
        updateStatusIcons()
    }

    @SuppressLint("MissingPermission")
    fun startGps() {
        cleanupGpsResources()
        if (!prefs.getBoolean(Prefs.Key.GPS_ACTIVADO, true)) {
            publishGpsSpeed(null)
            publishHomeGpsStatus(HomeGpsStatus.DISABLED)
            return
        }
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            publishHomeGpsStatus(HomeGpsStatus.DISABLED)
            return
        }
        val manager = locationManager ?: runCatching {
            context.applicationContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        }.getOrNull()
        if (manager == null) {
            publishHomeGpsStatus(HomeGpsStatus.DISABLED)
            return
        }
        locationManager = manager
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
        if (LauncherEventBus.health.value.lastGpsFixAtMs != 0L) return
        runCatching {
            manager.sendExtraCommand(LocationManager.GPS_PROVIDER, "force_xtra_injection", null)
            manager.sendExtraCommand(LocationManager.GPS_PROVIDER, "force_time_injection", null)
        }
    }

    @SuppressLint("MissingPermission")
    private fun refreshLocationProvider(): Boolean {
        if (!gpsSessionActive || isActivityDestroyed()) return false
        val manager = locationManager ?: return false
        if (!prefs.getBoolean(Prefs.Key.GPS_ACTIVADO, true) ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED
        ) {
            val hadSelectedProvider = selectedProvider != null
            removeSelectedLocationProvider(manager)
            publishGpsSpeed(null)
            publishHomeGpsStatus(HomeGpsStatus.DISABLED)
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
            if (transition.preferredProvider == null) {
                publishGpsSpeed(null)
                publishHomeGpsStatus(HomeGpsStatus.DISABLED)
            }
            return false
        }

        removeSelectedLocationProvider(manager)
        val nextProvider = transition.preferredProvider
        if (nextProvider == null) {
            publishGpsSpeed(null)
            publishHomeGpsStatus(HomeGpsStatus.DISABLED)
            return true
        }

        publishHomeGpsStatus(HomeGpsStatus.WAITING)
        val registeredProvider = HomeLocationProviderRegistrationPolicy.firstRegisteredProvider(
            preferredProvider = nextProvider,
            networkProviderEnabled = networkEnabled,
            register = { provider -> registerLocationProvider(manager, provider) }
        )
        if (registeredProvider == null) {
            publishGpsSpeed(null)
            publishHomeGpsStatus(HomeGpsStatus.DISABLED)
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
            if (gnssCallback == null) registrarEstadoGnss(manager)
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
        val listener = locationListener
        listener?.active = false
        try {
            listener?.let(manager::removeUpdates)
        } catch (_: Exception) {
            // Ignorado — algunas ROM no desregistran el proveedor activo.
        }
        locationListener = null
        selectedProvider = null
        if (listener != null) {
            cancelGpsFixExpiry()
            publishGpsSpeed(null)
            onFixExpired()
        }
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
                if (refreshLocationProvider()) updateStatusIcons()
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
        if (refreshLocationProvider()) updateStatusIcons()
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
    fun stopGpsForScreenStop() {
        cleanupGpsResources()
        publishHomeGpsStatus(HomeGpsStatus.INACTIVE)
    }

    private fun cleanupGpsResources() {
        invalidateStatusIcons()
        gpsSessionActive = false
        gnssRegistrationAttempts = 0
        providerSessionGeneration++
        unregisterProviderChangeReceiver()
        cancelGpsFixExpiry()
        // AUDIT Codex mapas #4: marcar el listener inerte ANTES de removeUpdates().
        // Si la ROM lanza y no desregistra de verdad, el listener viejo podría seguir
        // recibiendo fixes (duplicando callbacks hasta que muera la WeakReference).
        // Con active=false, onLocationChanged() retorna de inmediato aunque siga vivo.
        locationListener?.active = false
        try {
            locationListener?.let { locationManager?.removeUpdates(it) }
        } catch (_: Exception) {
            // Ignorado — ROM china puede lanzar aquí.
        }
        // FIX-A1: Siempre limpiar la referencia al listener, incluso si removeUpdates
        // falla. Sin esto, startGps() → stopGps() → startGps() puede acumular dos
        // listeners activos si removeUpdates lanzó excepción silenciosa.
        locationListener = null
        selectedProvider = null

        // WIN3: desregistrar el callback GNSS en el MISMO teardown que removeUpdates. Se
        // registró sobre el LocationManager del applicationContext (singleton de proceso);
        // no desregistrarlo fugaría el controller → Activity. Mismo patrón inerte+try que el
        // listener: active=false primero por si la ROM china no desregistra de verdad.
        gnssCallback?.active = false
        try {
            gnssCallback?.let { locationManager?.unregisterGnssStatusCallback(it) }
        } catch (_: Exception) {
            // Ignorado — ROM china puede lanzar aquí.
        }
        gnssCallback = null
        lastFixQuality = null
        publishGpsSpeed(null)
        updateGnssQuality(null)
        lastGnssSignal = GnssSignalSnapshot()
        updateGnssSignal(GnssSignalSnapshot())
        onFixExpired()
    }

    private fun publishHomeGpsStatus(status: HomeGpsStatus) {
        if (lastHomeGpsStatus == status) return
        lastHomeGpsStatus = status
        updateHomeGpsStatus(status)
    }

    fun updateStatusIcons() {
        if (!canUpdateStatusIcons()) return
        statusIconGeneration++
        statusIconRefreshPending = true
        if (statusIconJob?.isActive == true) return
        statusIconJob = lifecycleScope.launch {
            try {
                while (statusIconRefreshPending && canUpdateStatusIcons()) {
                    statusIconRefreshPending = false
                    val generation = statusIconGeneration
                    val needsGps = iconGps != null
                    val needsCruise = onStatusIconsSampled != null
                    val needsBluetooth = iconBluetooth != null || needsCruise
                    val state = withContext(DispatcherProvider.io) {
                        val gpsColor = if (needsGps) resolveGpsColor() else null
                        val bluetooth = if (needsBluetooth) BluetoothConnectionResolver.sample(context)
                            else BluetoothConnectionState.UNKNOWN
                        val wifi = needsCruise && runCatching {
                            val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
                            @Suppress("DEPRECATION")
                            manager?.activeNetworkInfo?.let { it.isConnected && it.type == android.net.ConnectivityManager.TYPE_WIFI } == true
                        }.getOrDefault(false)
                        val gps = needsCruise && runCatching {
                            (context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager)
                                ?.isProviderEnabled(LocationManager.GPS_PROVIDER) == true
                        }.getOrDefault(false)
                        HomeStatusIconsState(gpsColor, bluetooth, wifi, gps)
                    }
                    if (generation == statusIconGeneration && canUpdateStatusIcons()) {
                        state.gpsColor?.let { iconGps?.imageTintList = ColorStateList.valueOf(it) }
                        iconBluetooth?.imageTintList = ColorStateList.valueOf(
                            if (state.bluetooth == BluetoothConnectionState.CONNECTED) BLUETOOTH_CONNECTED_COLOR else STATUS_DISABLED_COLOR)
                        onStatusIconsSampled?.invoke(state)
                    }
                }
            } finally {
                statusIconJob = null
            }
        }
    }

    private fun canUpdateStatusIcons(): Boolean = !isActivityDestroyed() &&
        lifecycleOwner?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.STARTED) == true &&
        (iconGps != null || iconBluetooth != null || onStatusIconsSampled != null)

    private fun invalidateStatusIcons() {
        statusIconGeneration++
        statusIconRefreshPending = false
        lastStatusIconUpdate = 0L
        // Let blocking Binder calls finish before admitting another sample.
    }

    fun updateStatusIconsIfNeeded() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastStatusIconUpdate < STATUS_ICONS_REFRESH_MS) return
        lastStatusIconUpdate = now
        updateStatusIcons()
    }

    private fun resolveGpsColor(): Int {
        val gpsEnabledByUser = prefs.getBoolean(Prefs.Key.GPS_ACTIVADO, true)
        val providerEnabled = runCatching {
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED &&
                (context.getSystemService(Context.LOCATION_SERVICE) as LocationManager).isProviderEnabled(LocationManager.GPS_PROVIDER)
        }.getOrDefault(false)

        val lastFixAtMs = LauncherEventBus.health.value.lastGpsFixAtMs
        return when (GpsIndicatorPolicy.resolve(
            enabledByUser = gpsEnabledByUser,
            providerEnabled = providerEnabled,
            lastFixAtMs = lastFixAtMs,
            nowMs = SystemClock.elapsedRealtime(),
            recentWindowMs = GPS_FIX_RECENT_MS,
            quality = lastFixQuality
        )) {
            GpsIndicatorState.DISABLED -> STATUS_DISABLED_COLOR
            GpsIndicatorState.WAITING -> GPS_WAITING_FIX_COLOR
            GpsIndicatorState.WEAK -> GPS_WEAK_COLOR
            GpsIndicatorState.LOCKED -> GPS_RECENT_FIX_COLOR
        }
    }

    private fun publishGpsSpeed(speedKmh: Int?, sampledAtMs: Long = 0L) {
        speedSnapshot = GpsSpeedSnapshot(sampledAtMs, speedKmh ?: -1)
        updateGpsSpeed(speedKmh)
    }

    private fun onFreshLocationFix(sampledAtMs: Long) {
        publishHomeGpsStatus(HomeGpsStatus.FRESH)
        updateStatusIconsIfNeeded()
        cancelGpsFixExpiry()

        val runnable = Runnable {
            gpsFixExpiryRunnable = null
            publishGpsSpeed(null)
            onFixExpired()
            if (locationListener?.active == true && lastHomeGpsStatus == HomeGpsStatus.FRESH) {
                publishHomeGpsStatus(HomeGpsStatus.STALE)
            }
            updateStatusIcons()
        }
        gpsFixExpiryRunnable = runnable
        val remainingMs = (GPS_FIX_RECENT_MS - (SystemClock.elapsedRealtime() - sampledAtMs)).coerceAtLeast(0L)
        statusHandler.postDelayed(runnable, remainingMs + 1L)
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

            // Fase 0: este es el callback crudo de Android, ANTES del coalescing
            // (gpsUpdatePending) y del filtro de accuracy de MapManager → mide todas
            // las entregas. Gateado por la captura CAN: coste cero en operación normal.
            registrarFrecuenciaGps(location)

            val sampledAtMs = location.elapsedRealtimeNanos / 1_000_000L
            if (!fixAdmission.accepts(sampledAtMs, SystemClock.elapsedRealtime())) return
            controller.locationManager?.let(controller::registrarEstadoGnss)
            LauncherEventBus.updateGps(location)
            controller.onFreshLocationFix(sampledAtMs)

            val snapshot = GpsSpeedSnapshot.from(
                speedMps = location.speed.takeIf { location.hasSpeed() },
                sampledAtMs = location.elapsedRealtimeNanos / 1_000_000L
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

        override fun onProviderEnabled(provider: String) {
            if (!active) return
            controllerRef.get()?.onLocationProviderAvailabilityChanged(this)
        }

        override fun onProviderDisabled(provider: String) {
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
            // Fix P1b: repintar el icono cuando la calidad CAMBIA. Antes solo se asignaba el
            // campo y el repintado dependía de eventos de telemetría externos (icono desfasado).
            // Gateado por cambio → no genera trabajo en cada tick (~1 Hz) con la señal estable.
            // El callback corre en el looper principal (registrado con Handler de Main), así que
            // updateStatusIcons() es seguro de invocar aquí.
            val nuevaCalidad = GnssFixQualityResolver.resolve(usados, cn0Max)
            val snapshot = GnssSignalSnapshot(nuevaCalidad, usados, cn0Max)
            if (nuevaCalidad != controller.lastFixQuality) {
                controller.lastFixQuality = nuevaCalidad
                controller.updateGnssQuality(nuevaCalidad)
                controller.updateStatusIcons()
            }
            if (snapshot != controller.lastGnssSignal) {
                controller.lastGnssSignal = snapshot
                controller.updateGnssSignal(snapshot)
            }
        }
    }

    private companion object {
        // Suelo bajado de 2000→1000 ms (1 Hz). Si se mantuviera en 2000, coerceIn volvería a
        // clampar el nuevo default de 1000 ms a 2000.
        private const val GPS_INTERVAL_MIN_MS = 1_000L
        private const val GPS_INTERVAL_MAX_MS = 10_000L
        private const val GPS_DISTANCE_MIN_M = 0f
        private const val GPS_DISTANCE_MAX_M = 50f
        private const val GPS_FIX_RECENT_MS = GpsFixAdmissionGate.MAX_FIX_AGE_MS
        private const val STATUS_ICONS_REFRESH_MS = 3_000L
        private val STATUS_DISABLED_COLOR = "#555555".toColorInt()
        private val BLUETOOTH_CONNECTED_COLOR = "#2196F3".toColorInt()
        private val GPS_RECENT_FIX_COLOR = "#4CAF50".toColorInt()
        private val GPS_WEAK_COLOR = "#FF9800".toColorInt()
        private val GPS_WAITING_FIX_COLOR = "#FFC107".toColorInt()
    }
}
