package com.ruben.launcherruby.features.maps.radar

import android.location.Location
import com.google.android.gms.maps.GoogleMap
import com.ruben.launcherruby.features.maps.render.RadarOverlayManager
import java.lang.ref.WeakReference
import kotlin.math.cos
import kotlin.math.floor

internal data class RadarMapLocationCell(val latitude: Int, val longitude: Int)

/** Keeps the optional map overlay small while leaving the headless radar dataset untouched. */
internal object NearbyRadarDisplayPolicy {
    const val MAX_VISIBLE_RADARS = 18
    private const val SEARCH_RADIUS_METERS = 5_000.0
    private const val LOCATION_CELL_DEGREES = 0.01
    private const val METERS_PER_DEGREE = 111_320.0

    fun cell(location: Location): RadarMapLocationCell = RadarMapLocationCell(
        latitude = floor(location.latitude / LOCATION_CELL_DEGREES).toInt(),
        longitude = floor(location.longitude / LOCATION_CELL_DEGREES).toInt()
    )

    fun select(records: List<RadarRecord>, latitude: Double, longitude: Double): List<RadarRecord> {
        if (!latitude.isFinite() || !longitude.isFinite() ||
            latitude !in -90.0..90.0 || longitude !in -180.0..180.0
        ) return emptyList()
        val longitudeScale = cos(Math.toRadians(latitude))
        val maxDistanceSquared = SEARCH_RADIUS_METERS * SEARCH_RADIUS_METERS
        return records.asSequence()
            .mapNotNull { record ->
                if (!record.latitude.isFinite() || !record.longitude.isFinite()) return@mapNotNull null
                val northMeters = (record.latitude - latitude) * METERS_PER_DEGREE
                val rawLongitudeDelta = record.longitude - longitude
                val wrappedLongitudeDelta = (rawLongitudeDelta + 540.0) % 360.0 - 180.0
                val eastMeters = wrappedLongitudeDelta * METERS_PER_DEGREE * longitudeScale
                val distanceSquared = northMeters * northMeters + eastMeters * eastMeters
                if (distanceSquared > maxDistanceSquared) null else record to distanceSquared
            }
            .sortedWith(compareBy<Pair<RadarRecord, Double>>({ it.second }, { it.first.id }))
            .take(MAX_VISIBLE_RADARS)
            .map { it.first }
            .toList()
    }
}

internal class MapRadarOverlayState {
    private var latestRecords: List<RadarRecord> = emptyList()
    private var attached = false
    private var released = false
    private var resumed = false
    private var decorativeAnimationsRequested = false

    val canAnimate: Boolean
        get() = attached && !released

    val acceptsUpdates: Boolean
        get() = !released

    val canRunDecorativeMotion: Boolean
        get() = canAnimate && resumed && decorativeAnimationsRequested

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
    private var latestLocation: Location? = null
    private var lastDisplayCell: RadarMapLocationCell? = null
    private var visibleRecords: List<RadarRecord> = emptyList()
    private var latestRecordsSnapshot: List<RadarRecord> = emptyList()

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
        if (!state.acceptsUpdates) return
        latestRecordsSnapshot = records.toList()
        val latestRecords = state.updateRecords(records) ?: return
        refreshVisibleRecords(latestRecords, force = false)
    }

    fun updateLocation(location: Location) {
        if (!state.acceptsUpdates) return
        if (!location.latitude.isFinite() || !location.longitude.isFinite() ||
            location.latitude !in -90.0..90.0 || location.longitude !in -180.0..180.0
        ) return
        val cell = NearbyRadarDisplayPolicy.cell(location)
        if (cell == lastDisplayCell) return
        lastDisplayCell = cell
        latestLocation = Location(location)
        refreshVisibleRecords(stateRecords(), force = false)
    }

    fun animateNearby(location: Location) {
        if (!state.canRunDecorativeMotion) return
        attachedMap?.get()?.let { map ->
            overlayManager.animarRadarCercano(map, location)
        }
    }

    fun setDecorativeAnimations(enabled: Boolean) {
        if (!state.acceptsUpdates) return
        state.setDecorativeAnimations(enabled)
        applyDecorativeMotion()
    }

    fun pause() {
        state.setResumed(false)
        applyDecorativeMotion()
    }

    fun resume() {
        state.setResumed(true)
        applyDecorativeMotion()
    }

    private fun applyDecorativeMotion() {
        overlayManager.setAnimacionesDecorativas(state.canRunDecorativeMotion)
    }

    fun release() {
        if (!state.release()) return
        attachedMap = null
        latestLocation = null
        lastDisplayCell = null
        visibleRecords = emptyList()
        overlayManager.liberar()
    }

    private fun stateRecords(): List<RadarRecord> = latestRecordsSnapshot

    private fun refreshVisibleRecords(records: List<RadarRecord>, force: Boolean) {
        latestRecordsSnapshot = records
        val location = latestLocation
        val selected = if (location == null) {
            emptyList()
        } else {
            NearbyRadarDisplayPolicy.select(records, location.latitude, location.longitude)
        }
        if (!force && selected == visibleRecords) return
        visibleRecords = selected
        attachedMap?.get()?.let { map -> overlayManager.actualizar(map, selected) }
    }
}
