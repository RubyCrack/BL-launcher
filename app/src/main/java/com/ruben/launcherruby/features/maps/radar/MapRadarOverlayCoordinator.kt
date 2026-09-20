package com.ruben.launcherruby.features.maps.radar

import android.location.Location
import com.google.android.gms.maps.GoogleMap
import com.ruben.launcherruby.features.maps.render.RadarOverlayManager
import java.lang.ref.WeakReference

internal class MapRadarOverlayState {
    private var latestRecords: List<RadarRecord> = emptyList()
    private var attached = false
    private var released = false

    val canAnimate: Boolean
        get() = attached && !released

    val acceptsUpdates: Boolean
        get() = !released

    fun attach(): List<RadarRecord>? {
        if (released) return null
        attached = true
        return latestRecords
    }

    fun detach(): Boolean {
        if (released || !attached) return false
        attached = false
        return true
    }

    fun updateRecords(records: List<RadarRecord>): List<RadarRecord>? {
        if (released) return null
        latestRecords = records.toList()
        return latestRecords.takeIf { attached }
    }

    fun release(): Boolean {
        if (released) return false
        released = true
        attached = false
        return true
    }
}

/**
 * Optional map consumer for the headless radar runtime.
 *
 * The runtime owns fetching, caching, canonicalization and relevance. This
 * coordinator only keeps the latest immutable record snapshot and renders it
 * whenever a map surface is available.
 */
internal class MapRadarOverlayCoordinator(
    private val overlayManager: RadarOverlayManager,
) {
    private var attachedMap: WeakReference<GoogleMap>? = null
    private val state = MapRadarOverlayState()

    fun attachMap(map: GoogleMap) {
        if (attachedMap?.get() === map) return
        val latestRecords = state.attach() ?: return
        if (attachedMap?.get() != null) overlayManager.limpiar()
        attachedMap = WeakReference(map)
        overlayManager.inicializar()
        overlayManager.actualizar(map, latestRecords)
    }

    fun detachMap() {
        if (!state.detach()) return
        attachedMap = null
        overlayManager.limpiar()
    }

    fun updateRecords(records: List<RadarRecord>) {
        val latestRecords = state.updateRecords(records) ?: return
        attachedMap?.get()?.let { map ->
            overlayManager.actualizar(map, latestRecords)
        }
    }

    fun animateNearby(location: Location) {
        if (!state.canAnimate) return
        attachedMap?.get()?.let { map ->
            overlayManager.animarRadarCercano(map, location)
        }
    }

    fun setDecorativeAnimations(enabled: Boolean) {
        if (state.acceptsUpdates) overlayManager.setAnimacionesDecorativas(enabled)
    }

    fun release() {
        if (!state.release()) return
        attachedMap = null
        overlayManager.liberar()
    }
}
