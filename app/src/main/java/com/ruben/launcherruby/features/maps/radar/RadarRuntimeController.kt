package com.ruben.launcherruby.features.maps.radar

import android.location.Location
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.features.maps.GeoCoordinate
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal class RadarRuntimeController(
    private val cacheStore: RadarZoneStore,
    private val repository: RadarQuerySource,
    private val canonicalizer: RadarCanonicalizer,
    private val relevancePolicy: RadarRelevancePolicy,
    private val ioDispatcher: CoroutineDispatcher = DispatcherProvider.io,
    private val postToMain: ((() -> Unit) -> Unit),
    private val wallClockMs: () -> Long,
    private val elapsedClockMs: () -> Long,
) {

    private data class Anchor(val latitude: Double, val longitude: Double)

    private data class LocationSample(
        val latitude: Double,
        val longitude: Double,
        val bearingDegrees: Float?,
        val speedKmh: Float,
    )

    private data class PreparedCacheHit(
        val hit: RadarCacheHit,
        val records: List<RadarRecord>,
    )

    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val _state = MutableStateFlow(RadarRuntimeSnapshot())
    private var cacheLookupJob: Job? = null
    private var enabled = false
    private var released = false
    private var requestGeneration = 0L
    private var latestRequestGeneration = 0L
    private var queryAnchor: Anchor? = null
    private var latestLocation: LocationSample? = null

    val state: StateFlow<RadarRuntimeSnapshot> = _state.asStateFlow()

    fun setEnabled(enabled: Boolean) {
        if (released || this.enabled == enabled) return
        this.enabled = enabled
        if (!enabled) {
            requestGeneration++
            latestRequestGeneration = requestGeneration
            queryAnchor = null
            cacheLookupJob?.cancel()
            cacheLookupJob = null
            repository.cancelar()
        }
        _state.value = RadarRuntimeReducer.reduce(
            _state.value,
            RadarRuntimeEvent.SetEnabled(enabled)
        )
    }

    fun onLocation(location: Location, bearingDegrees: Float?, speedKmh: Float) {
        if (released || !enabled) return
        val sample = LocationSample(
            latitude = location.latitude,
            longitude = location.longitude,
            bearingDegrees = bearingDegrees,
            speedKmh = speedKmh,
        )
        if (!hasValidCoordinates(sample.latitude, sample.longitude)) return

        latestLocation = sample
        publishSelectionIfData(sample)

        if (repository.liberarSiColgado()) {
            requestGeneration++
            latestRequestGeneration = requestGeneration
            queryAnchor = null
            cacheLookupJob?.cancel()
            cacheLookupJob = null
        }

        val anchor = queryAnchor
        if (
            anchor != null &&
            radarDistanceMeters(
                sample.latitude,
                sample.longitude,
                anchor.latitude,
                anchor.longitude
            ) <= RadarCacheStore.ELIGIBILITY_DISTANCE_M
        ) {
            return
        }
        if (cacheLookupJob?.isActive == true) return

        val generation = ++requestGeneration
        latestRequestGeneration = generation
        queryAnchor = Anchor(sample.latitude, sample.longitude)
        cacheLookupJob = scope.launch {
            val preparedHit = runCatching {
                cacheStore.findNearest(
                    latitude = sample.latitude,
                    longitude = sample.longitude,
                    nowWallMs = wallClockMs()
                )?.let { hit ->
                    val canonical = canonicalizer.canonicalize(hit.zone.records)
                    if (canonical != hit.zone.records) {
                        cacheStore.put(hit.zone.copy(records = canonical))
                    }
                    PreparedCacheHit(hit, canonical)
                }
            }.getOrNull()
            postToMain {
                if (!accepts(generation)) return@postToMain
                cacheLookupJob = null
                deliverCacheIfPresent(preparedHit, sample)
                startNetwork(sample, generation)
            }
        }
    }

    fun release() {
        if (released) return
        released = true
        enabled = false
        requestGeneration++
        latestRequestGeneration = requestGeneration
        queryAnchor = null
        cacheLookupJob?.cancel()
        cacheLookupJob = null
        repository.cancelar()
        scope.cancel()
        _state.value = RadarRuntimeReducer.reduce(
            _state.value,
            RadarRuntimeEvent.SetEnabled(false)
        )
    }

    private fun startNetwork(sample: LocationSample, generation: Long) {
        if (!accepts(generation)) return
        if (!repository.puedeConsultar()) {
            queryAnchor = null
            return
        }

        repository.consultar(
            latitude = sample.latitude,
            longitude = sample.longitude,
            onResult = { records ->
                scope.launch {
                    val canonical = canonicalizer.canonicalize(records)
                    postToMain {
                        if (!accepts(generation)) return@postToMain
                        val effectiveLocation = latestLocation ?: sample
                        publish(
                            RadarRuntimeEvent.NetworkDelivered(
                                records = canonical,
                                nowElapsedMs = elapsedClockMs()
                            )
                        )
                        publishSelection(effectiveLocation, canonical)
                        scope.launch {
                            cacheStore.put(
                                RadarCacheZone(
                                    anchorLatitude = sample.latitude,
                                    anchorLongitude = sample.longitude,
                                    fetchedAtWallMs = wallClockMs(),
                                    records = canonical
                                )
                            )
                        }
                    }
                }
            },
            onError = { reason ->
                postToMain {
                    if (!accepts(generation)) return@postToMain
                    // A failed request must not become a permanent distance
                    // anchor; the repository backoff controls the next retry.
                    queryAnchor = null
                    publish(
                        RadarRuntimeEvent.NetworkFailed(
                            reason = reason,
                            nowElapsedMs = elapsedClockMs()
                        )
                    )
                }
            }
        )
    }

    private fun deliverCacheIfPresent(prepared: PreparedCacheHit?, sample: LocationSample) {
        if (prepared == null) return
        val hit = prepared.hit
        val canonical = prepared.records
        publish(
            RadarRuntimeEvent.CacheDelivered(
                records = canonical,
                stale = hit.age.status != RadarCacheAgeStatus.FRESH,
                nowElapsedMs = elapsedClockMs()
            )
        )
        publishSelection(sample, canonical)
    }

    private fun publishSelectionIfData(sample: LocationSample) {
        val records = _state.value.records
        if (records.isNotEmpty()) publishSelection(sample, records)
    }

    private fun publishSelection(sample: LocationSample, records: List<RadarRecord>) {
        val selection = relevancePolicy.select(
            origin = GeoCoordinate(sample.latitude, sample.longitude),
            bearingDegrees = sample.bearingDegrees,
            speedKmh = sample.speedKmh,
            records = records
        )
        publish(
            RadarRuntimeEvent.SelectionChanged(
                selection = selection,
                nowElapsedMs = elapsedClockMs()
            )
        )
    }

    private fun publish(event: RadarRuntimeEvent) {
        _state.value = RadarRuntimeReducer.reduce(_state.value, event)
    }

    private fun accepts(generation: Long): Boolean =
        !released && enabled && generation == latestRequestGeneration

    private fun hasValidCoordinates(latitude: Double, longitude: Double): Boolean =
        latitude.isFinite() &&
            longitude.isFinite() &&
            latitude in -90.0..90.0 &&
            longitude in -180.0..180.0
}
