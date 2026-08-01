package com.ruben.launcherruby.ui.home.map

import com.ruben.launcherruby.core.prefs.getSafeFloat
import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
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
import androidx.lifecycle.LifecycleCoroutineScope
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.core.events.LauncherEventBus
import com.ruben.launcherruby.core.diagnostics.recording.GpsRateSummaryWindow
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.features.maps.location.GnssFixQuality
import com.ruben.launcherruby.features.maps.location.GnssFixQualityResolver
import com.ruben.launcherruby.features.maps.location.GnssSignalSnapshot
import com.ruben.launcherruby.features.maps.location.GpsIndicatorPolicy
import com.ruben.launcherruby.features.maps.location.GpsIndicatorState
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
import java.util.Locale
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class HomeLocationStatusController(
    private val context: Context,
    private val prefs: SharedPreferences,
    private val lifecycleScope: LifecycleCoroutineScope,
    private val isActivityDestroyed: () -> Boolean,
    private val updateSpeedText: (String) -> Unit,
    private val updateMapPosition: (Location) -> Unit,
    private val updateWeatherPosition: (Location) -> Unit,
    private val updateGnssQuality: (GnssFixQuality?) -> Unit,
    private val updateGnssSignal: (GnssSignalSnapshot) -> Unit = {}
) {
    private var locationManager: LocationManager? = null
    private var locationListener: SafeLocationListener? = null
    private var iconGps: ImageView? = null
    private var iconBluetooth: ImageView? = null
    private var lastStatusIconUpdate = 0L
    private var lastSpeedText: String? = null
    private var gnssCallback: SafeGnssStatusCallback? = null
    private val statusHandler = Handler(Looper.getMainLooper())
    private var gpsFixExpiryRunnable: Runnable? = null
    // Calidad de fix derivada del callback GNSS (WIN3). Escrita en el hilo del callback,
    // leída en resolveGpsColor() sobre DispatcherProvider.io → @Volatile.
    @Volatile private var lastFixQuality: GnssFixQuality? = null
    private var lastGnssSignal = GnssSignalSnapshot()

    fun bindIcons(iconGps: ImageView?, iconBluetooth: ImageView?) {
        this.iconGps = iconGps
        this.iconBluetooth = iconBluetooth
    }

    @SuppressLint("MissingPermission")
    fun startGps(speedInKm: Boolean, speedVisible: Boolean) {
        stopGps()
        if (!prefs.getBoolean(Prefs.Key.GPS_ACTIVADO, true)) {
            updateSpeedText("--")
            return
        }
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return
        val manager = locationManager
            ?: (context.applicationContext.getSystemService(Context.LOCATION_SERVICE) as LocationManager).also {
                locationManager = it
            }
        val provider = when {
            manager.isProviderEnabled(LocationManager.GPS_PROVIDER) -> LocationManager.GPS_PROVIDER
            manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER) -> LocationManager.NETWORK_PROVIDER
            else -> return
        }
        val listener = SafeLocationListener(this, speedInKm, speedVisible)
        locationListener = listener
        try {
            val interval = prefs.getLong(Prefs.Key.GPS_INTERVALO_MS, Prefs.Default.GPS_INTERVALO)
                .coerceIn(GPS_INTERVAL_MIN_MS, GPS_INTERVAL_MAX_MS)
            val distance = prefs.getSafeFloat(Prefs.Key.GPS_DISTANCIA_M, Prefs.Default.GPS_DISTANCIA)
                .coerceIn(GPS_DISTANCE_MIN_M, GPS_DISTANCE_MAX_M)
            manager.requestLocationUpdates(provider, interval, distance, listener)
            inyectarAyudaAGpsSiArranqueFrio(manager, provider)
            registrarEstadoGnss(manager)
            manager.getLastKnownLocation(provider)?.takeIf { isLastKnownLocationValid(it) }?.let { location ->
                listener.onLocationChanged(location)
            }
        } catch (_: Exception) {
            // Ignorado.
        }
    }

    /**
     * A-GPS warm start: inyecta XTRA (efemérides predichas) + tiempo para acelerar el primer fix,
     * igual que el servicio de fábrica del OEM (com.jan.autotest GpsOperation). Solo en arranque
     * frío (sin fix aún esta sesión) para no repetir la inyección en cada onResume. Si el HAL no
     * soporta una clave, sendExtraCommand devuelve false sin efecto. Estas claves las usa el propio
     * OEM en este mismo GNSS HAL. Ver docs/reverse_engineering/gps_findings.md (WIN 2).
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

    /**
     * WIN3: registra el callback de estado GNSS para obtener satélites usados-en-fix + Cn0
     * y derivar una calidad de fix honesta (ver docs/reverse_engineering/gps_findings.md).
     * API 24+ (target 28). Entrega en el looper principal. Se desregistra en stopGps() dentro
     * del MISMO teardown que removeUpdates → sin fugas.
     */
    @SuppressLint("MissingPermission")
    private fun registrarEstadoGnss(manager: LocationManager) {
        val callback = SafeGnssStatusCallback(this)
        gnssCallback = callback
        runCatching {
            manager.registerGnssStatusCallback(callback, statusHandler)
        }
    }

    fun stopGps() {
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
        updateGnssQuality(null)
        lastGnssSignal = GnssSignalSnapshot()
        updateGnssSignal(GnssSignalSnapshot())
    }

    @SuppressLint("MissingPermission")
    fun updateStatusIcons() {
        lifecycleScope.launch(DispatcherProvider.io) {
            val gpsColor = resolveGpsColor()
            val connected = isBluetoothConnected()
            val bluetoothColor = if (connected) BLUETOOTH_CONNECTED_COLOR else STATUS_DISABLED_COLOR
            withContext(DispatcherProvider.main) {
                if (!isActivityDestroyed()) {
                    iconGps?.imageTintList = ColorStateList.valueOf(gpsColor)
                    iconBluetooth?.imageTintList = ColorStateList.valueOf(bluetoothColor)
                }
            }
        }
    }

    fun updateStatusIconsIfNeeded() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastStatusIconUpdate < STATUS_ICONS_REFRESH_MS) return
        lastStatusIconUpdate = now
        updateStatusIcons()
    }

    private fun isLastKnownLocationValid(location: Location): Boolean {
        val ageMs = System.currentTimeMillis() - location.time
        val accuracyOk = !location.hasAccuracy() || location.accuracy <= LAST_KNOWN_LOCATION_ACCURACY_MAX_M
        return ageMs in 0..LAST_KNOWN_LOCATION_MAX_AGE_MS && accuracyOk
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

    private fun onFreshLocationFix() {
        updateStatusIconsIfNeeded()
        cancelGpsFixExpiry()

        val runnable = Runnable {
            gpsFixExpiryRunnable = null
            updateStatusIcons()
        }
        gpsFixExpiryRunnable = runnable
        statusHandler.postDelayed(runnable, GPS_FIX_RECENT_MS + 1L)
    }

    private fun cancelGpsFixExpiry() {
        gpsFixExpiryRunnable?.let(statusHandler::removeCallbacks)
        gpsFixExpiryRunnable = null
    }

    @SuppressLint("MissingPermission")
    private fun isBluetoothConnected(): Boolean =
        runCatching {
            val adapter = (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
            adapter?.isEnabled == true &&
                (adapter.getProfileConnectionState(BluetoothProfile.A2DP) == BluetoothAdapter.STATE_CONNECTED ||
                    adapter.getProfileConnectionState(BluetoothProfile.HEADSET) == BluetoothAdapter.STATE_CONNECTED)
        }.getOrDefault(false)

    private class SafeLocationListener(
        controller: HomeLocationStatusController,
        private val speedInKm: Boolean,
        private val speedVisible: Boolean
    ) : LocationListener {
        private val controllerRef = java.lang.ref.WeakReference(controller)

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

            LauncherEventBus.updateGps(location)
            controller.onFreshLocationFix()

            val speed = if (speedInKm) (location.speed * KMH_MULTIPLIER).toInt() else (location.speed * MPH_MULTIPLIER).toInt()
            val speedText = speed.toString()

            if (speedVisible && speedText != controller.lastSpeedText) {
                controller.updateSpeedText(speedText)
                controller.lastSpeedText = speedText
            }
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
            // Sin acción visual.
        }

        override fun onProviderDisabled(provider: String) {
            controllerRef.get()?.updateSpeedText("--")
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
        private const val KMH_MULTIPLIER = 3.6f
        private const val MPH_MULTIPLIER = 2.237f
        // Suelo bajado de 2000→1000 ms (1 Hz). Si se mantuviera en 2000, coerceIn volvería a
        // clampar el nuevo default de 1000 ms a 2000. Ver docs/reverse_engineering/gps_findings.md.
        private const val GPS_INTERVAL_MIN_MS = 1_000L
        private const val GPS_INTERVAL_MAX_MS = 10_000L
        private const val GPS_DISTANCE_MIN_M = 0f
        private const val GPS_DISTANCE_MAX_M = 50f
        private const val GPS_FIX_RECENT_MS = 15_000L
        private const val STATUS_ICONS_REFRESH_MS = 3_000L
        private const val LAST_KNOWN_LOCATION_MAX_AGE_MS = 15 * 60 * 1000L
        private const val LAST_KNOWN_LOCATION_ACCURACY_MAX_M = 80f
        private val STATUS_DISABLED_COLOR = "#555555".toColorInt()
        private val BLUETOOTH_CONNECTED_COLOR = "#2196F3".toColorInt()
        private val GPS_RECENT_FIX_COLOR = "#4CAF50".toColorInt()
        private val GPS_WEAK_COLOR = "#FF9800".toColorInt()
        private val GPS_WAITING_FIX_COLOR = "#FFC107".toColorInt()
    }
}
