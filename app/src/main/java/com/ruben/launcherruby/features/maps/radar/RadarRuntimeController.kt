package com.ruben.launcherruby.features.maps.radar

import android.location.Location
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.core.time.ClockSanity
import com.ruben.launcherruby.features.maps.GeoCoordinate
import com.ruben.launcherruby.features.maps.GeoMath
import com.ruben.launcherruby.features.maps.location.GPS_ACCURACY_CEILING_M
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal fun Location.isUsableForRadar(): Boolean =
    GeoMath.isValidCoordinate(latitude, longitude) &&
        (!hasAccuracy() || accuracy in 0f..GPS_ACCURACY_CEILING_M)

internal class RadarRuntimeController(
    private val cacheStore: RadarZoneStore,
    private val repository: RadarQuerySource,
    private val canonicalizer: RadarCanonicalizer,
    private val relevancePolicy: RadarRelevancePolicy,
    private val ioDispatcher: CoroutineDispatcher = DispatcherProvider.network,
    private val storageDispatcher: CoroutineDispatcher = DispatcherProvider.storage,
    private val postToMain: ((() -> Unit) -> Unit),
    private val wallClockMs: () -> Long,
    private val elapsedClockMs: () -> Long,
    private val diagnosticGate: RadarRuntimeDiagnosticGate = RadarRuntimeDiagnosticGate.disabled(),
) {

    private data class Anchor(val latitude: Double, val longitude: Double, val atMs: Long)

    private data class LocationSample(
        val latitude: Double,
        val longitude: Double,
        val bearingDegrees: Float?,
        val speedKmh: Float,
    )

    private data class PreparedCacheHit(
        val hit: RadarCacheHit,
        val records: List<RadarRecord>,
        val hasSurvivingStaleZone: Boolean,
    )

    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val _state = MutableStateFlow(RadarRuntimeSnapshot())
    private val cacheProbePolicy = RadarCacheProbePolicy()
    private var cacheLookupJob: Job? = null
    private var enabled = false
    @Volatile
    private var powerAwake = true
    @Volatile
    private var released = false
    private var latestRequestGeneration = 0L
    private var queryAnchor: Anchor? = null
    private var networkRetryPending = false
    private var networkRequestInFlight = false
    private var latestLocation: LocationSample? = null
    private var lastSelectionSample: LocationSample? = null
    private var lastSelectionAtMs = 0L

    val state: StateFlow<RadarRuntimeSnapshot> = _state.asStateFlow()

    fun setEnabled(enabled: Boolean) {
        if (released || this.enabled == enabled) return
        this.enabled = enabled
        lastSelectionSample = null
        if (!enabled) cancelPendingWork(resetProbe = true)
        publish(RadarRuntimeEvent.SetEnabled(enabled))
    }

    fun onPowerChanged(awake: Boolean) {
        if (released || powerAwake == awake) return
        powerAwake = awake
        if (!awake) cancelPendingWork(resetProbe = false, preserveBackoff = true)
    }

    fun pausePendingWork() {
        if (!released) cancelPendingWork(resetProbe = false, preserveBackoff = true)
    }

    fun invalidatePosition() {
        latestLocation = null
        lastSelectionSample = null
        if (_state.value.selection != null) {
            publish(RadarRuntimeEvent.SelectionChanged(null, elapsedClockMs()))
        }
    }

    fun onPositionQuality(usable: Boolean) {
        if (!enabled || released) return
        if (!usable) invalidatePosition()
        diagnosticGate.onPositionQuality(usable)
    }

    fun onLocation(location: Location, bearingDegrees: Float?, speedKmh: Float) {
        if (released || !enabled || !powerAwake) return
        if (!location.isUsableForRadar()) return invalidatePosition()
        val sample = LocationSample(
            latitude = location.latitude,
            longitude = location.longitude,
            bearingDegrees = bearingDegrees,
            speedKmh = speedKmh,
        )

        latestLocation = sample
        publishSelectionIfData(sample)

        if (repository.liberarSiColgado()) {
            latestRequestGeneration++
            publish(RadarRuntimeEvent.NetworkFailed("network_timeout", elapsedClockMs()))
            queryAnchor = null
            networkRetryPending = true
            networkRequestInFlight = false
            cacheLookupJob?.cancel()
            cacheLookupJob = null
        }

        val shouldProbeCache = !networkRequestInFlight &&
            cacheProbePolicy.shouldProbe(sample.latitude, sample.longitude)
        val shouldRefreshNetwork = shouldRefreshNetwork(sample)
        if (!shouldProbeCache && !shouldRefreshNetwork) return
        // A completed IO job still owns its queued Main delivery.
        if (cacheLookupJob != null) return

        val generation = ++latestRequestGeneration
        if (!shouldProbeCache) {
            startNetwork(sample, generation)
            return
        }
        cacheLookupJob = scope.launch(storageDispatcher, start = CoroutineStart.LAZY) {
            val preparedHit = try {
                val nowWall = wallClockMs()
                cacheStore.findNearest(
                    latitude = sample.latitude,
                    longitude = sample.longitude,
                    nowWallMs = nowWall
                )?.let { hit ->
                    val coverage = canonicalizer.coverageWithFreshness(hit, sample.latitude, sample.longitude) { zone ->
                        val ts = zone.fetchedAtWallMs
                        ts == null || ClockSanity.isImplausible(ts) || nowWall - ts >= RadarCacheStore.STALE_AFTER_MS
                    }
                    PreparedCacheHit(hit, coverage.records, coverage.hasSurvivingStaleZone)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                null
            }
            ensureActive()
            postToMain {
                if (!accepts(generation)) return@postToMain
                cacheLookupJob = null
                val currentLocation = latestLocation ?: return@postToMain
                if (preparedHit == null) {
                    cacheProbePolicy.recordMiss(sample.latitude, sample.longitude)
                } else {
                    cacheProbePolicy.recordHit(sample.latitude, sample.longitude)
                }
                deliverCacheIfPresent(preparedHit, currentLocation)
                if (shouldRefreshNetwork(currentLocation)) startNetwork(currentLocation, generation)
            }
        }
        cacheLookupJob?.start()
    }

    fun release() {
        if (released) return
        released = true
        enabled = false
        cancelPendingWork(resetProbe = true)
        scope.cancel()
        publish(RadarRuntimeEvent.SetEnabled(false))
        diagnosticGate.reset()
    }

    private fun cancelPendingWork(resetProbe: Boolean, preserveBackoff: Boolean = false) {
        latestRequestGeneration++
        if (resetProbe || networkRequestInFlight) queryAnchor = null
        networkRetryPending = false
        networkRequestInFlight = false
        cacheLookupJob?.cancel()
        cacheLookupJob = null
        if (resetProbe) cacheProbePolicy.reset()
        repository.cancelar(preserveBackoff)
    }

    private fun startNetwork(sample: LocationSample, generation: Long) {
        if (!accepts(generation)) return
        if (!repository.puedeConsultar()) {
            networkRetryPending = true
            return
        }
        networkRetryPending = false
        networkRequestInFlight = true
        queryAnchor = Anchor(sample.latitude, sample.longitude, elapsedClockMs())

        repository.consultar(
            latitude = sample.latitude,
            longitude = sample.longitude,
            onResult = { records ->
                scope.launch {
                    val canonical = canonicalizer.canonicalize(records)
                    ensureActive()
                    postToMain {
                        if (!accepts(generation)) return@postToMain
                        networkRequestInFlight = false
                        publish(
                            RadarRuntimeEvent.NetworkDelivered(
                                records = canonical,
                                nowElapsedMs = elapsedClockMs(),
                                selection = latestLocation?.let { select(it, canonical) }
                            )
                        )
                        networkRetryPending = false
                        cacheProbePolicy.recordHit(sample.latitude, sample.longitude)
                        if (powerAwake) {
                            scope.launch(storageDispatcher) {
                                if (released || !powerAwake) return@launch
                                cacheStore.put(
                                    RadarCacheZone(
                                        anchorLatitude = sample.latitude,
                                        anchorLongitude = sample.longitude,
                                        fetchedAtWallMs = wallClockMs().takeUnless(ClockSanity::isImplausible),
                                        records = canonical
                                    )
                                )
                            }
                        }
                    }
                }
            },
            onError = { reason ->
                postToMain {
                    if (!accepts(generation)) return@postToMain
                    networkRequestInFlight = false
                    // A failed request must not become a permanent distance
                    // anchor; the repository backoff controls the next retry.
                    queryAnchor = null
                    networkRetryPending = true
                    publish(
                        RadarRuntimeEvent.NetworkFailed(
                            reason = reason,
                            nowElapsedMs = elapsedClockMs()
                        )
                    )
                    latestLocation?.let { publishSelectionIfData(it, force = true) }
                }
            }
        )
    }

    private fun deliverCacheIfPresent(prepared: PreparedCacheHit?, sample: LocationSample) {
        if (prepared == null) return
        val hit = prepared.hit
        val canonical = prepared.records
        val current = _state.value
        val activeNetworkAnchor = queryAnchor
        val keepLiveNetworkReady = current.status == RadarRuntimeStatus.READY &&
            current.source == RadarRuntimeSource.NETWORK &&
            activeNetworkAnchor != null &&
            elapsedClockMs() - activeNetworkAnchor.atMs < RadarCacheStore.STALE_AFTER_MS &&
            hit.distanceMeters <= RADAR_QUERY_RADIUS_METERS &&
            (hit.age.status == RadarCacheAgeStatus.UNKNOWN || !prepared.hasSurvivingStaleZone)
        if (keepLiveNetworkReady) return
        val stale = hit.age.status != RadarCacheAgeStatus.FRESH ||
            prepared.hasSurvivingStaleZone ||
            hit.distanceMeters > RADAR_QUERY_RADIUS_METERS
        publish(
            RadarRuntimeEvent.CacheDelivered(
                records = canonical,
                stale = stale,
                nowElapsedMs = elapsedClockMs(),
                selection = select(sample, canonical)
            )
        )
    }

    private fun publishSelectionIfData(sample: LocationSample, force: Boolean = false) {
        val records = _state.value.records
        if (records.isEmpty()) return
        val previous = lastSelectionSample
        if (!force && previous != null) {
            if (sample == previous) return
            val elapsedMs = elapsedClockMs() - lastSelectionAtMs
            if (elapsedMs in 0 until SELECTION_INTERVAL_MS &&
                !selectionMotionChanged(previous, sample)
            ) return
        }
        val selection = select(sample, records)
        publish(RadarRuntimeEvent.SelectionChanged(selection, lastSelectionAtMs))
    }

    private fun selectionMotionChanged(previous: LocationSample, current: LocationSample): Boolean {
        if ((previous.speedKmh > 0f) != (current.speedKmh > 0f) ||
            (previous.speedKmh >= RadarRelevancePolicy.MIN_DIRECTIONAL_SPEED_KMH) != (current.speedKmh >= RadarRelevancePolicy.MIN_DIRECTIONAL_SPEED_KMH) ||
            (previous.speedKmh <= RadarRelevancePolicy.URBAN_SPEED_LIMIT_KMH) != (current.speedKmh <= RadarRelevancePolicy.URBAN_SPEED_LIMIT_KMH)
        ) return true
        val previousHeading = selectionHeading(previous)
        val currentHeading = selectionHeading(current)
        if (previousHeading == null || currentHeading == null) return previousHeading != currentHeading
        return kotlin.math.abs(GeoMath.shortestAngleDelta(previousHeading, currentHeading)) >= 5f
    }

    private fun selectionHeading(sample: LocationSample): Float? =
        sample.bearingDegrees?.takeIf {
            it.isFinite() && sample.speedKmh.isFinite() && sample.speedKmh >= RadarRelevancePolicy.MIN_DIRECTIONAL_SPEED_KMH
        }?.let(GeoMath::wrap360)

    private fun select(sample: LocationSample, records: List<RadarRecord>): RadarSelection? {
        val selection = relevancePolicy.select(
            origin = GeoCoordinate(sample.latitude, sample.longitude),
            bearingDegrees = sample.bearingDegrees,
            speedKmh = sample.speedKmh,
            records = records
        )
        lastSelectionSample = sample
        lastSelectionAtMs = elapsedClockMs()
        return selection
    }

    private fun publish(event: RadarRuntimeEvent) {
        val next = RadarRuntimeReducer.reduce(_state.value, event)
        _state.value = next
        diagnosticGate.onSnapshot(next)
    }

    private fun shouldRefreshNetwork(sample: LocationSample): Boolean {
        if (networkRetryPending) return repository.puedeConsultar()
        val anchor = queryAnchor ?: return true
        if (!networkRequestInFlight && elapsedClockMs() - anchor.atMs >= RadarCacheStore.STALE_AFTER_MS) return true
        val outsideCoverage = radarDistanceMeters(
            sample.latitude,
            sample.longitude,
            anchor.latitude,
            anchor.longitude,
        ) >= NETWORK_REFRESH_DISTANCE_M
        return outsideCoverage && (!networkRequestInFlight || repository.puedeConsultar())
    }

    private fun accepts(generation: Long): Boolean =
        !released && enabled && powerAwake && generation == latestRequestGeneration

    private companion object {
        const val NETWORK_REFRESH_DISTANCE_M = 8_000.0
        const val SELECTION_INTERVAL_MS = 200L
    }
}
