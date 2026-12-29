package com.ruben.launcherruby.features.maps.radar

import android.location.Location
import com.google.android.gms.maps.GoogleMap
import com.ruben.launcherruby.features.maps.GeoMath
import com.ruben.launcherruby.features.maps.render.RadarOverlayManager
import java.lang.ref.WeakReference
import kotlin.math.cos

/** Keeps the optional map overlay small while leaving the headless radar dataset untouched. */
internal object NearbyRadarDisplayPolicy {
    const val MAX_VISIBLE_RADARS = 18
    private const val SEARCH_RADIUS_METERS = RADAR_LOOKAHEAD_M
    private const val METERS_PER_DEGREE = 111_320.0

    fun select(records: List<RadarRecord>, latitude: Double, longitude: Double, active: RadarRecord? = null): List<RadarRecord> {
        if (!GeoMath.isValidCoordinate(latitude, longitude)) return emptyList()
        val longitudeScale = cos(Math.toRadians(latitude))
        val maxDistanceSquared = SEARCH_RADIUS_METERS * SEARCH_RADIUS_METERS
        val selectedRecords = arrayOfNulls<RadarRecord>(MAX_VISIBLE_RADARS)
        val selectedDistances = DoubleArray(MAX_VISIBLE_RADARS)
        var selectedCount = 0

        for (record in records) {
            if (!GeoMath.isValidCoordinate(record.latitude, record.longitude)) continue
            val northMeters = (record.latitude - latitude) * METERS_PER_DEGREE
            val rawLongitudeDelta = record.longitude - longitude
            val wrappedLongitudeDelta = (rawLongitudeDelta + 540.0) % 360.0 - 180.0
            val eastMeters = wrappedLongitudeDelta * METERS_PER_DEGREE * longitudeScale
            val distanceSquared = northMeters * northMeters + eastMeters * eastMeters
            if (distanceSquared > maxDistanceSquared) continue

            var insertionIndex = selectedCount
            while (insertionIndex > 0) {
                val previousIndex = insertionIndex - 1
                val distanceOrder = distanceSquared.compareTo(selectedDistances[previousIndex])
                val previous = selectedRecords[previousIndex]!!
                if (distanceOrder > 0 || (distanceOrder == 0 && record.id >= previous.id)) break
                insertionIndex = previousIndex
            }
            if (insertionIndex >= MAX_VISIBLE_RADARS) continue

            val newCount = (selectedCount + 1).coerceAtMost(MAX_VISIBLE_RADARS)
            for (index in newCount - 1 downTo insertionIndex + 1) {
                selectedRecords[index] = selectedRecords[index - 1]
                selectedDistances[index] = selectedDistances[index - 1]
            }
            selectedRecords[insertionIndex] = record
            selectedDistances[insertionIndex] = distanceSquared
            selectedCount = newCount
        }

        if (active != null && selectedRecords.none { it?.id == active.id } && records.contains(active)) {
            selectedCount = (selectedCount + 1).coerceAtMost(MAX_VISIBLE_RADARS)
            selectedRecords[selectedCount - 1] = active
        }
        return List(selectedCount) { selectedRecords[it]!! }
    }
}

internal class MapRadarOverlayState {
    var latestRecords: List<RadarRecord> = emptyList()
        private set
    private var attached = false
    private var released = false
    private var resumed = false
    private var decorativeAnimationsRequested = false

    val canPublish: Boolean
        get() = attached && resumed && !released

    val acceptsUpdates: Boolean
        get() = !released

    val canRunDecorativeMotion: Boolean
        get() = canPublish && decorativeAnimationsRequested

    fun setResumed(value: Boolean) {
        if (!released) resumed = value
    }

    fun setDecorativeAnimations(value: Boolean) {
        if (!released) decorativeAnimationsRequested = value
    }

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
        return latestRecords.takeIf { canPublish }
    }

    fun release(): Boolean {
        if (released) return false
        released = true
        attached = false
        latestRecords = emptyList()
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
    private var latestLatitude = Double.NaN
    private var latestLongitude = Double.NaN
    private var selectionLatitude = Double.NaN
    private var selectionLongitude = Double.NaN
    private var active: RadarRecord? = null
    private var visibleRecords: List<RadarRecord> = emptyList()

    fun attachMap(map: GoogleMap) {
        if (attachedMap?.get() === map) return
        val latestRecords = state.attach() ?: return
        if (attachedMap?.get() != null) overlayManager.limpiar()
        attachedMap = WeakReference(map)
        overlayManager.inicializar()
        applyDecorativeMotion()
        refreshVisibleRecords(latestRecords, force = true)
    }

    fun detachMap() {
        if (!state.detach()) return
        attachedMap = null
        overlayManager.limpiar()
    }

    fun updateRecords(records: List<RadarRecord>) {
        val latestRecords = state.updateRecords(records) ?: return
        refreshVisibleRecords(latestRecords, force = false)
    }

    fun updateLocation(location: Location) {
        if (!state.acceptsUpdates) return
        if (!location.isUsableForRadar()) return
        val lat = location.latitude
        val lng = location.longitude
        if (latestLatitude == lat && latestLongitude == lng) return
        latestLatitude = lat
        latestLongitude = lng
        // shortcut: refresh after 250 m; tune with real radar density and frame traces.
        if (selectionLatitude.isFinite() &&
            radarDistanceMeters(selectionLatitude, selectionLongitude, lat, lng) < 250.0) return
        refreshVisibleRecords(state.latestRecords, force = false)
    }

    fun expireLocation() {
        if (!state.acceptsUpdates) return
        latestLatitude = Double.NaN
        latestLongitude = Double.NaN
        selectionLatitude = Double.NaN
        selectionLongitude = Double.NaN
        active = null
        signalSelection()
        refreshVisibleRecords(state.latestRecords, force = true)
    }

    fun updateSelection(record: RadarRecord?) {
        if (!state.acceptsUpdates || active == record) return
        active = record
        refreshVisibleRecords(state.latestRecords, force = false)
        signalSelection()
    }

    private fun signalSelection() {
        if (state.canRunDecorativeMotion || active == null) {
            attachedMap?.get()?.let { overlayManager.animarRadarCercano(it, active) }
        }
    }

    fun setDecorativeAnimations(enabled: Boolean) {
        if (!state.acceptsUpdates) return
        state.setDecorativeAnimations(enabled)
        applyDecorativeMotion()
    }

    fun pause() {
        state.setResumed(false)
        overlayManager.pausePublications()
        applyDecorativeMotion()
    }

    fun resume() {
        if (state.canPublish) return
        state.setResumed(true)
        applyDecorativeMotion()
        refreshVisibleRecords(state.latestRecords, force = true)
    }

    fun onLowMemory() {
        if (!state.acceptsUpdates) return
        val clearMarkers = !state.canPublish
        overlayManager.onLowMemory(clearMarkers = clearMarkers)
        if (clearMarkers) visibleRecords = emptyList()
    }

    private fun applyDecorativeMotion() {
        overlayManager.setAnimacionesDecorativas(state.canRunDecorativeMotion)
        signalSelection()
    }

    fun release() {
        if (!state.release()) return
        attachedMap = null
        latestLatitude = Double.NaN
        latestLongitude = Double.NaN
        selectionLatitude = Double.NaN
        selectionLongitude = Double.NaN
        active = null
        visibleRecords = emptyList()
        overlayManager.liberar()
    }

    private fun refreshVisibleRecords(records: List<RadarRecord>, force: Boolean) {
        if (!state.canPublish) return
        selectionLatitude = latestLatitude
        selectionLongitude = latestLongitude
        val selected = if (!latestLatitude.isFinite()) {
            emptyList()
        } else {
            NearbyRadarDisplayPolicy.select(records, latestLatitude, latestLongitude, active)
        }
        if (!force && selected == visibleRecords) return
        visibleRecords = selected
        attachedMap?.get()?.let { map -> overlayManager.actualizar(map, selected) }
    }
}
