package com.ruben.launcherruby.features.maps

import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.features.maps.radar.MapRadarOverlayCoordinator
import com.ruben.launcherruby.features.maps.radar.RadarRecord
import android.content.Context
import android.content.Intent
import android.location.Location
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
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
    private val onNavegacion: ((distancia: String, calle: String) -> Unit)? = null,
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

    private val liberado   = AtomicBoolean(false)

    private var marcadorDestino:  Marker? = null

    private val cameraController = MapCameraController(
        onProcessedFix = {},
        onAutoCenterPausedChanged = onAutoCenterPausedChanged,
        canFollowCamera = { marcadorDestino == null }
    )

    // Field name preserves the existing source-level cleanup-order contract;
    // its concrete owner is now the rendering-only overlay coordinator.
    private val radarCoordinator = MapRadarOverlayCoordinator(
        overlayManager = RadarOverlayManager(this.context)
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

    fun inicializar(savedInstanceState: Bundle?) {
        // FIX-INSTANCIA-RACE: AtomicReference.set() es thread-safe.
        instanciaActiva.set(WeakReference(this))
        surfaceController.initialize(savedInstanceState)
    }

    fun iniciar() = surfaceController.start()
    fun reanudar() = surfaceController.resume()
    fun pausar() = surfaceController.pause()
    fun detener() = surfaceController.stop()
    fun bajaMemoria() = surfaceController.onLowMemory()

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

    /**
     * Compatibility hook for Settings while runtime ownership moves to Home.
     * Disabling clears the optional rendering surface; enabling waits for the
     * next immutable runtime snapshot delivered through [updateRadarRecords].
     */
    @Deprecated("Radar enablement is owned by the headless runtime")
    fun setRadaresActivos(activos: Boolean) {
        if (!activos) radarCoordinator.updateRecords(emptyList())
    }

    fun setCamaraCalmada(calmada: Boolean) {
        cameraController.setCalmMode(calmada)
    }

    fun setAnimacionesDecorativas(activas: Boolean) {
        radarCoordinator.setDecorativeAnimations(activas)
    }

    fun updateRadarRecords(records: List<RadarRecord>) {
        radarCoordinator.updateRecords(records)
    }

    fun animateNearbyRadar(location: Location) {
        radarCoordinator.animateNearby(location)
    }

    fun liberar() {
        if (!liberado.compareAndSet(false, true)) return
        // FIX-INSTANCIA-RACE: CAS para no borrar una instancia nueva si se
        // creó otra antes de que esta completase liberar().
        instanciaActiva.compareAndSet(
            instanciaActiva.get()?.takeIf { it.get() === this },
            null
        )

        BestEffortCleanupRunner.run(
            { marcadorDestino?.remove() },
            { marcadorDestino = null },
            {
                MapReleaseCleanup.run(
                    detachSurface = { surfaceController.detachCurrentMap() },
                    releaseCamera = { cameraController.release() },
                    releaseOverlay = { radarCoordinator.release() },
                    releaseSurface = { surfaceController.release() }
                )?.let { throw it }
            }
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
        } catch (error: Exception) {
            radarCoordinator.detachMap()
            cameraController.detachMap(map)
            throw error
        }
    }

    private fun detachMap(map: GoogleMap) {
        MapConsumerDetachCleanup.run(
            detachCamera = { cameraController.detachMap(map) },
            detachOverlay = { radarCoordinator.detachMap() }
        )?.let { throw it }
    }

    fun actualizarPosicion(location: Location) {
        cameraController.updateLocation(location)
        radarCoordinator.updateLocation(location)
    }

    private fun fallbackPosition(): LatLng {
        val lat = prefsManager.getCoordinate(
            Prefs.Key.LAT_DEFAULT,
            Prefs.Key.LAT_DEFAULT_STR,
            Prefs.Default.LAT_DEFAULT
        )
        val lng = prefsManager.getCoordinate(
            Prefs.Key.LON_DEFAULT,
            Prefs.Key.LON_DEFAULT_STR,
            Prefs.Default.LON_DEFAULT
        )
        return LatLng(lat, lng)
    }

    fun centrarEnMiUbicacion() {
        cameraController.centerOnCurrentLocation()
    }

    fun zoomIn() = cameraController.zoomIn()

    fun zoomOut() = cameraController.zoomOut()

    fun buscar(consulta: String) {
        try {
            val uri    = Uri.parse("geo:0,0?q=${Uri.encode(consulta)}")
            val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                setPackage("com.google.android.apps.maps")
            }
            val target = if (intent.resolveActivity(context.packageManager) != null) intent
            else Intent(Intent.ACTION_VIEW, uri)
            context.startActivity(target.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            onNavegacion?.invoke("Calculando...", consulta)
        } catch (e: Exception) {
            Log.e(TAG, "Error abriendo Maps: $e")
        }
    }

    fun limpiarBusqueda() {
        marcadorDestino?.remove()
        marcadorDestino = null
        cameraController.centerOnCurrentLocation()
    }
}
