package com.ruben.launcherruby.features.maps

import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.features.maps.radar.MapRadarOverlayCoordinator
import com.ruben.launcherruby.features.maps.radar.RadarRecord
import android.content.Context
import com.ruben.launcherruby.core.diagnostics.recording.MapWorkDiagnostics
import android.location.Location
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import androidx.annotation.MainThread
import com.google.android.gms.maps.GoogleMap
import com.google.android.gms.maps.MapView
import com.google.android.gms.maps.model.*
import com.ruben.launcherruby.core.diagnostics.performance.StartupMapPhase
import com.ruben.launcherruby.features.maps.render.RadarOverlayManager
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * MapManager v6.3 — Prefs-Cleanup Edition
 *
 * FIXES v6.3:
 *
 *  FIX-PREFS-GETPREFS  onMapReady() usaba getPrefs() para leer RADAR_ON,
 *         abriendo un SharedPreferences adicional en el hilo principal.
 *         Reemplazado por prefsManager.getBoolean() que usa el campo de
 *         instancia ya inicializado. Consistente con FIX-PREFS-ALLOC de v6.2.
 *
 *
 *  FIX-PREFS-ALLOC  resolverTemaDinamico() y onMapReady() instanciaban un
 *         ProfilePrefsManager nuevo en cada llamada mediante constructor directo.
 *         prefsManager ya es un campo de instancia inicializado en la declaración
 *         de clase. Ambos sitios ahora usan ese campo compartido: cero instancias
 *         redundantes en cada cambio de tema o tick de modo noche.
 *
 *  FIX-SYNC-INNECESARIO  ensureIoHandler() estaba anotado @Synchronized, que en
 *         Kotlin adquiere el monitor sobre `this` (el MapManager entero). Todos sus
 *         callers van por postIo(), que solo se invoca desde Main thread (onMapReady
 *         → aplicarEstiloMapa y crearIconoCocheAsync). Sin concurrencia real, el
 *         monitor lock era ruido puro en el hilo más saturado del head unit.
 *         Reemplazado por @MainThread para documentar la invariante sin coste.
 *
 * FIXES heredados de v6.1:
 *
 *  FIX-GPS-SNAPSHOT  Los 6 campos @Volatile del buffer GPS (bufferLat,
 *         bufferLng, bufferTieneBearing, bufferBearingGps, bufferAhoraMs,
 *         bufferLocation) se escribían individualmente desde el hilo GPS
 *         y se leían desde Main. @Volatile garantiza visibilidad individual
 *         pero NO consistencia de conjunto: un tick GPS en vuelo podía
 *         dejar el consumidor leyendo lat nuevo con bearing viejo.
 *         Solución: MapGpsUpdateCoordinator conserva un GpsSnapshot inmutable
 *         en una referencia atómica y entrega solo el último fix pendiente.
 *
 *  FIX-INSTANCIA-RACE  instanciaActiva era un WeakReference estático var
 *         modificado desde inicializar() y liberar() sin sincronización.
 *         Reemplazado por AtomicReference<WeakReference<MapManager>?>,
 *         eliminando el data race sin bloquear.
 *
 *  La consulta, el watchdog y la relevancia viven en el runtime headless.
 *  Este manager solo conecta la superficie, la cámara y el consumidor de
 *  overlay opcional.
 *
 * FIXES heredados de v6.0:
 *
 *  FIX-BEARING-RACE   Estado de bearing e interpolación se escribe dentro de uiHandler.post.
 *  FIX-BITMAP-RACE    bitmapCoche asignado solo en Main (uiHandler.post).
 *  La creación e interpolación del marcador se delegan en MapMarkerMotionController.
 *  FIX-LATLNG-ALLOC   Comparación Manhattan en lugar de LatLng alloc por frame.
 *  FIX-SETFLOATVALUES setFloatValues eliminado del tick GPS.
 *  FIX-DISTBUFFER     FloatArray(1) pre-allocado para distanceBetween.
 *  FIX-CAMERA-INIT    onMapReady centra cámara si GPS ya emitió.
 *  FIX-SAVESTATE      guardarEstado(Bundle) para onSaveInstanceState.
 *  FIX-STYLE-IO       loadRawResourceStyle en ioHandler.
 *  FIX-ICON-IO        BitmapFactory en ioHandler.
 *  FIX-ANIMATOR-LEAK  removeAllListeners antes de cancel() en liberar().
 */
class MapManager(
    context: Context,
    mapView: MapView,
    private val onMapLoaded: (() -> Unit)? = null,
    private val onAutoCenterPausedChanged: (Boolean) -> Unit = {},
    onStartupPhase: (StartupMapPhase, String?) -> Unit = { _, _ -> }
) {

    companion object {
        private const val TAG                        = "MapManager"

        // FIX-INSTANCIA-RACE: AtomicReference elimina el data race en
        // inicializar()/liberar() sin bloquear. WeakReference sigue siendo
        // necesaria para no retener el MapManager desde el companion estático.
        private val instanciaActiva =
            AtomicReference<WeakReference<MapManager>?>(null)

        fun getInstancia(): MapManager? = instanciaActiva.get()?.get()
    }

    private val context: Context = context.applicationContext
    private val prefsManager = ProfilePrefsManager(this.context)

    private val liberado = AtomicBoolean(false)
    private var initialized = false

    private val workDiagnostics = MapWorkDiagnostics.register()
    private val cameraController = MapCameraController(
        onAutoCenterPausedChanged = onAutoCenterPausedChanged,
        work = workDiagnostics
    ).also {
        it.setDynamicZoomEnabled(
            prefsManager.getBoolean(Prefs.Key.MAP_DYNAMIC_ZOOM, Prefs.Default.MAP_DYNAMIC_ZOOM)
        )
    }

    // Field name preserves the existing source-level cleanup-order contract;
    // its concrete owner is now the rendering-only overlay coordinator.
    private val radarCoordinator = MapRadarOverlayCoordinator(
        overlayManager = RadarOverlayManager(this.context).also { it.setWorkDiagnostics(workDiagnostics) }
    )
    private val surfaceController = MapSurfaceController(
        context = context,
        mapView = mapView,
        onMapAttached = ::attachMap,
        onMapDetached = ::detachMap,
        onGesture = { cameraController.pauseAutoCenter(SystemClock.elapsedRealtime()) },
        onCarIconLoaded = cameraController::setCarIcon,
        onMapLoaded = { onMapLoaded?.invoke() },
        onStartupPhase = onStartupPhase
    )

    @MainThread
    fun inicializar(savedInstanceState: Bundle?) {
        if (initialized || liberado.get()) return
        initialized = true
        instanciaActiva.set(WeakReference(this))
        surfaceController.initialize(savedInstanceState)
    }

    fun iniciar() = surfaceController.start()
    fun reanudar() {
        if (!com.ruben.launcherruby.utils.JancarMcuEventMonitor.state.value.powerAwake) return
        setZoomDinamico(prefsManager.getBoolean(Prefs.Key.MAP_DYNAMIC_ZOOM, Prefs.Default.MAP_DYNAMIC_ZOOM))
        surfaceController.resume()
        cameraController.resume()
        radarCoordinator.resume()
        workDiagnostics.update(resumed = true)
    }

    fun pausar() {
        cameraController.pause()
        radarCoordinator.pause()
        workDiagnostics.update(resumed = false)
        surfaceController.pause()
    }

    fun detener() {
        cameraController.pause()
        radarCoordinator.pause()
        workDiagnostics.update(resumed = false)
        surfaceController.stop()
    }
    fun bajaMemoria() {
        surfaceController.onLowMemory()
        radarCoordinator.onLowMemory()
    }

    /**
     * FIX-SAVESTATE: MapView requiere onSaveInstanceState para persistir su
     * estado interno ante kills del LMK. La Activity debe llamar a este método
     * desde su propio onSaveInstanceState.
     */
    fun guardarEstado(outState: Bundle) {
        surfaceController.saveState(outState)
    }

    fun setModoNoche(activo: Boolean) {
        surfaceController.setNightMode(activo)
    }

    fun setPreferenciaEstilo(modo: String) {
        surfaceController.setStylePreference(modo)
    }

    fun setZoomDinamico(enabled: Boolean) = cameraController.setDynamicZoomEnabled(enabled)

    fun setCamaraCalmada(calmada: Boolean) {
        cameraController.setCalmMode(calmada)
    }

    fun setAnimacionesDecorativas(activas: Boolean) {
        radarCoordinator.setDecorativeAnimations(activas)
    }

    fun updateRadarRecords(records: List<RadarRecord>) {
        radarCoordinator.updateRecords(records)
    }

    fun updateRadarSelection(record: RadarRecord?) {
        radarCoordinator.updateSelection(record)
    }

    @MainThread
    fun liberar() {
        if (!liberado.compareAndSet(false, true)) return
        workDiagnostics.release()
        // FIX-INSTANCIA-RACE: CAS para no borrar una instancia nueva si se
        // creó otra antes de que esta completase liberar().
        instanciaActiva.compareAndSet(
            instanciaActiva.get()?.takeIf { it.get() === this },
            null
        )

        MapReleaseCleanup.run(
            detachSurface = { surfaceController.detachCurrentMap() },
            releaseCamera = { cameraController.release() },
            releaseOverlay = { radarCoordinator.release() },
            releaseSurface = { surfaceController.release() }
        )?.let { failure ->
            MapDiagnostics.markError("MapManager release: ${failure.javaClass.simpleName}")
            Log.e(TAG, "Fallo al liberar MapManager", failure)
        }
    }

    fun notificarCambioTemaLauncher() {
        surfaceController.notifyLauncherThemeChanged()
    }

    private fun attachMap(map: GoogleMap) {
        cameraController.setCarIcon(null)
        cameraController.attachMap(map, fallbackPosition())
        try {
            radarCoordinator.attachMap(map)
            workDiagnostics.update(attached = true)
        } catch (error: Exception) {
            radarCoordinator.detachMap()
            cameraController.detachMap(map)
            throw error
        }
    }

    private fun detachMap(map: GoogleMap) {
        workDiagnostics.update(attached = false)
        MapConsumerDetachCleanup.run(
            detachCamera = { cameraController.detachMap(map) },
            detachOverlay = { radarCoordinator.detachMap() }
        )?.let { throw it }
    }

    fun actualizarPosicion(location: Location, isReal: Boolean = true) {
        cameraController.updateLocation(location, isReal)
        radarCoordinator.updateLocation(location)
    }

    fun expireLocation() {
        cameraController.expireLocation()
        radarCoordinator.expireLocation()
    }

    fun centerOnApproximateLocation(location: Location) = cameraController.centerOnApproximateLocation(location)

    private fun fallbackPosition(): LatLng {
        val (lat, lng) = prefsManager.getCoordinates()
        return LatLng(lat, lng)
    }

    fun centrarEnMiUbicacion() {
        cameraController.centerOnCurrentLocation()
    }

    fun zoomIn() = cameraController.zoomIn()

    fun zoomOut() = cameraController.zoomOut()
}
