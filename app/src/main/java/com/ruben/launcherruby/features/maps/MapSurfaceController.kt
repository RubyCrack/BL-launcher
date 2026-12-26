package com.ruben.launcherruby.features.maps

import android.content.Context
import android.os.Bundle
import android.util.Log
import com.google.android.gms.maps.GoogleMap
import com.google.android.gms.maps.MapView
import com.google.android.gms.maps.OnMapReadyCallback
import com.google.android.gms.maps.model.BitmapDescriptor
import com.google.android.gms.maps.model.MapStyleOptions
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.diagnostics.performance.StartupMapPhase
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger

internal class MapSurfaceController(
    context: Context,
    mapView: MapView,
    private val onMapAttached: (GoogleMap) -> Unit,
    private val onMapDetached: (GoogleMap) -> Unit,
    private val onGesture: () -> Unit,
    private val onCarIconLoaded: (BitmapDescriptor) -> Unit,
    private val onMapLoaded: () -> Unit,
    onStartupPhase: (StartupMapPhase, String?) -> Unit,
    private val assetLoader: MapAssetLoader = MapAssetLoader()
) : OnMapReadyCallback {
    companion object {
        private const val TAG = "MapSurfaceController"

        internal fun carIconForStyle(styleResId: Int?): Int = when (styleResId) {
            R.raw.map_style_light -> R.drawable.ic_c4_white_solid
            R.raw.map_style_racing -> R.drawable.ic_c4_white_panoramic
            R.raw.map_style_arctic_drive -> R.drawable.ic_c4_arctic_drive
            R.raw.map_style_sky_glass -> R.drawable.ic_c4_sky_glass
            R.raw.map_style_midnight_drive -> R.drawable.ic_c4_midnight_drive
            R.raw.map_style_cyber_purple -> R.drawable.ic_c4_cyber_purple
            R.raw.map_style_emerald_night -> R.drawable.ic_c4_emerald_night
            R.raw.map_style_rose_dusk -> R.drawable.ic_c4_rose_dusk
            R.raw.map_style_sport_red -> R.drawable.ic_c4_sport_red
            else -> R.drawable.ic_c4
        }

        internal fun resolveDynamicTheme(uiTheme: String): Int = when (uiTheme) {
            "Sky Glass" -> R.raw.map_style_sky_glass
            "Rose Dusk" -> R.raw.map_style_rose_dusk
            "Emerald Night" -> R.raw.map_style_emerald_night
            "Arctic Drive" -> R.raw.map_style_arctic_drive
            "Midnight Drive" -> R.raw.map_style_midnight_drive
            "Sport Red" -> R.raw.map_style_sport_red
            "Cyber Purple" -> R.raw.map_style_cyber_purple
            "Dark" -> R.raw.map_style_dark
            "Light" -> R.raw.map_style_light
            else -> R.raw.map_style_theme
        }

        internal fun resolveStyleResId(
            stylePreference: String,
            nightModeEnabled: Boolean,
            uiTheme: String
        ): Int = when (stylePreference) {
            "theme" -> resolveDynamicTheme(uiTheme)
            "light" -> R.raw.map_style_light
            "dark" -> R.raw.map_style_dark
            "racing" -> R.raw.map_style_racing
            else -> when {
                !nightModeEnabled -> R.raw.map_style_light
                uiTheme == "Light" -> R.raw.map_style_dark
                else -> resolveDynamicTheme(uiTheme)
            }
        }
    }

    private val context = context.applicationContext
    private val prefsManager = ProfilePrefsManager(this.context)
    private val startupPhaseEmitter = MapStartupPhaseEmitter(onStartupPhase)

    private var mapView: MapView? = mapView
    private var attachedMap: GoogleMap? = null
    private var appliedStyleResId: Int? = null
    private var styleApplicationFailed = false
    private var publishedCarIconResId: Int? = null
    private var createFailed = false
    private var released = false
    private var started = false
    private var resumed = false
    private var nightModeEnabled = true
    private var stylePreference = "auto"

    fun initialize(savedInstanceState: Bundle?) {
        if (released) return
        runCatching {
            startupPhaseEmitter.emit(StartupMapPhase.MAP_VIEW_CREATE_START)
            try {
                mapView?.onCreate(savedInstanceState)
                createFailed = false
            } catch (error: Throwable) {
                createFailed = true
                throw error
            }
            startupPhaseEmitter.emit(StartupMapPhase.MAP_VIEW_CREATE_END)
            startupPhaseEmitter.emit(StartupMapPhase.GET_MAP_ASYNC_START)
            mapView?.getMapAsync(this)
            startupPhaseEmitter.emit(StartupMapPhase.GET_MAP_ASYNC_END)
        }.onFailure { error ->
            MapDiagnostics.markFatalError("MapView init: ${error.message ?: error.javaClass.simpleName}")
            startupPhaseEmitter.fail(error)
            Log.e(TAG, "No se pudo inicializar MapView: $error")
        }
    }

    fun start() {
        if (released || createFailed || started) return
        mapView?.onStart()
        started = true
    }

    fun resume() {
        if (released || createFailed || resumed) return
        mapView?.onResume()
        resumed = true
    }

    fun pause() {
        if (released || createFailed || !resumed) return
        mapView?.onPause()
        resumed = false
    }

    fun stop() {
        if (released || createFailed || !started) return
        if (resumed) pause()
        mapView?.onStop()
        started = false
    }

    fun onLowMemory() {
        if (released || createFailed) return
        mapView?.onLowMemory()
    }

    fun saveState(outState: Bundle) {
        if (!released && !createFailed) mapView?.onSaveInstanceState(outState)
    }

    fun setNightMode(enabled: Boolean) {
        if (nightModeEnabled == enabled) return
        nightModeEnabled = enabled
        applyMapStyle()
    }

    fun setStylePreference(mode: String) {
        if (stylePreference == mode) return
        stylePreference = mode
        applyMapStyle()
    }

    fun notifyLauncherThemeChanged() {
        applyMapStyle()
    }

    override fun onMapReady(map: GoogleMap) {
        if (released) return
        if (attachedMap === map) return
        var mapPublished = false
        try {
            detachCurrentMap()
            startupPhaseEmitter.emit(StartupMapPhase.MAP_READY_START)
            map.uiSettings.isCompassEnabled = false
            map.uiSettings.isMapToolbarEnabled = false
            map.uiSettings.isZoomControlsEnabled = false
            map.isTrafficEnabled = false
            map.isBuildingsEnabled = false
            map.isIndoorEnabled = false
            map.setOnCameraMoveStartedListener { reason ->
                if (!released && attachedMap === map &&
                    reason == GoogleMap.OnCameraMoveStartedListener.REASON_GESTURE
                ) {
                    onGesture()
                }
            }

            try {
                map.isMyLocationEnabled = false
            } catch (error: SecurityException) {
                MapDiagnostics.markError(
                    "Map location permission: ${error.message ?: "SecurityException"}"
                )
                Log.e(TAG, "Permiso ubicación no concedido")
            }

            attachedMap = map
            mapPublished = true
            onMapAttached(map)
            val initialStyleResId = resolveStyleResId()
            applyMapStyle()
            if (appliedStyleResId == null && !styleApplicationFailed) loadCarIcon(map, initialStyleResId)
            // Publish SDK configuration before registering the render callback: some SDK
            // implementations can deliver the callback as soon as it is registered.
            MapDiagnostics.markMapReady()
            map.setOnMapLoadedCallback {
                if (!released && attachedMap === map) {
                    MapDiagnostics.markMapLoaded()
                    startupPhaseEmitter.emit(StartupMapPhase.MAP_LOADED)
                    onMapLoaded()
                }
            }
            startupPhaseEmitter.emit(StartupMapPhase.MAP_READY_CONFIGURED)
        } catch (error: Throwable) {
            val ownsAttachment = attachedMap === map
            if (ownsAttachment) {
                attachedMap = null
                appliedStyleResId = null
                styleApplicationFailed = false
                publishedCarIconResId = null
            }
            BestEffortCleanupRunner.run(
                { clearMapListeners(map) },
                { if (mapPublished && ownsAttachment) onMapDetached(map) }
            )?.takeIf { it !== error }?.let(error::addSuppressed)
            MapDiagnostics.markFatalError("Map ready config: ${error.javaClass.simpleName}")
            startupPhaseEmitter.fail(error)
            Log.e(TAG, "No se pudo configurar GoogleMap", error)
        }
    }

    fun detachCurrentMap() {
        val map = attachedMap ?: return
        attachedMap = null
        appliedStyleResId = null
        styleApplicationFailed = false
        publishedCarIconResId = null
        BestEffortCleanupRunner.run(
            { clearMapListeners(map) },
            { onMapDetached(map) }
        )?.let { throw it }
    }

    fun release() {
        if (released) return
        released = true
        MapSurfaceReleaseCleanup.run(
            detachMap = { detachCurrentMap() },
            releaseStartup = { startupPhaseEmitter.release() },
            releaseAssets = { assetLoader.release() },
            destroyMapView = {
                if (resumed) {
                    runCatching { mapView?.onPause() }
                    resumed = false
                }
                if (started) {
                    runCatching { mapView?.onStop() }
                    started = false
                }
                if (!createFailed) {
                    if (CanBusDiagnosticLogger.isAcceptingEvents) {
                        CanBusDiagnosticLogger.log("MAP_RELEASE mapview_destroy_start")
                    }
                    mapView?.onDestroy()
                    if (CanBusDiagnosticLogger.isAcceptingEvents) {
                        CanBusDiagnosticLogger.log("MAP_RELEASE mapview_destroy_done")
                    }
                }
            },
            clearMapView = { mapView = null }
        )?.let { failure ->
            MapDiagnostics.markError("Map surface release: ${failure.javaClass.simpleName}")
            Log.e(TAG, "Fallo al liberar la superficie del mapa", failure)
        }
    }

    private fun applyMapStyle() {
        val map = attachedMap ?: return
        val resId = resolveStyleResId()
        if (appliedStyleResId == resId && !styleApplicationFailed) return
        assetLoader.loadStyle(resId, context) { options ->
            if (!released && attachedMap === map && resolveStyleResId() == resId) {
                applyStyleOptions(map, options, resId)
            }
        }
    }

    private fun loadCarIcon(map: GoogleMap, styleResId: Int?) {
        val iconResId = carIconForStyle(styleResId)
        assetLoader.loadCarIcon(context, iconResId) { _, descriptor ->
            val expectedStyleResId = appliedStyleResId ?: if (styleApplicationFailed) null else resolveStyleResId()
            if (!released && attachedMap === map &&
                carIconForStyle(expectedStyleResId) == iconResId &&
                publishedCarIconResId != iconResId) {
                onCarIconLoaded(descriptor)
                publishedCarIconResId = iconResId
            }
        }
    }

    private fun resolveStyleResId(): Int = resolveStyleResId(
        stylePreference = stylePreference,
        nightModeEnabled = nightModeEnabled,
        uiTheme = prefsManager.getString(Prefs.Key.UI_THEME, "Dark")
    )

    private fun applyStyleOptions(map: GoogleMap, options: MapStyleOptions, resId: Int) {
        styleApplicationFailed = true
        try {
            if (map.setMapStyle(options)) {
                appliedStyleResId = resId
                styleApplicationFailed = false
                loadCarIcon(map, resId)
            } else {
                loadCarIcon(map, appliedStyleResId)
            }
        } catch (error: Exception) {
            loadCarIcon(map, appliedStyleResId)
            MapDiagnostics.markError(
                "Map apply style: ${error.message ?: error.javaClass.simpleName}"
            )
            Log.e(TAG, "No se pudo aplicar el estilo JSON: $error")
        }
    }

    private fun clearMapListeners(map: GoogleMap) {
        BestEffortCleanupRunner.run(
            { map.setOnCameraMoveStartedListener(null) },
            { map.setOnMapLoadedCallback(null) }
        )?.let { throw it }
    }
}
