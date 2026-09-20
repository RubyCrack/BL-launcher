package com.ruben.launcherruby.features.maps.radar

import android.location.Location
import java.util.ArrayDeque
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RadarRuntimeControllerTest {

    private val record = RadarRecord(
        id = 7L,
        latitude = 40.4168,
        longitude = -3.7038,
        title = "Radar 50 km/h"
    )

    @Test
    fun firstLocationStartsQueryWithoutAttachedMap() {
        val harness = Harness()

        harness.controller.setEnabled(true)
        harness.controller.onLocation(location(40.4168, -3.7038), bearingDegrees = 0f, speedKmh = 50f)
        harness.drainMain()

        assertEquals(1, harness.repository.queries.size)
        assertEquals(40.4168, harness.repository.queries.single().latitude, 0.0)
        assertEquals(-3.7038, harness.repository.queries.single().longitude, 0.0)
        assertEquals(RadarRuntimeStatus.SEARCHING, harness.controller.state.value.status)
    }

    @Test
    fun cacheIsPublishedBeforeNetworkQueryStarts() {
        val harness = Harness()
        harness.cache.nextHit = RadarCacheHit(
            zone = RadarCacheZone(
                anchorLatitude = record.latitude,
                anchorLongitude = record.longitude,
                fetchedAtWallMs = 1_000L,
                records = listOf(record)
            ),
            distanceMeters = 0.0,
            age = RadarCacheAge(RadarCacheAgeStatus.FRESH, ageMs = 1_000L)
        )

        harness.controller.setEnabled(true)
        harness.controller.onLocation(location(record.latitude, record.longitude), null, 0f)

        assertTrue(harness.repository.queries.isEmpty())
        harness.drainMain()

        assertEquals(RadarRuntimeSource.CACHE, harness.controller.state.value.source)
        assertEquals(listOf(record), harness.controller.state.value.records)
        assertEquals(1, harness.repository.queries.size)
    }

    @Test
    fun responseAfterDisableIsRejected() {
        val harness = Harness()
        harness.controller.setEnabled(true)
        harness.controller.onLocation(location(record.latitude, record.longitude), null, 0f)
        harness.drainMain()

        harness.controller.setEnabled(false)
        harness.repository.deliverResult(listOf(record))
        harness.drainMain()

        assertEquals(RadarRuntimeStatus.DISABLED, harness.controller.state.value.status)
        assertTrue(harness.controller.state.value.records.isEmpty())
    }

    @Test
    fun responseFromOlderRequestIsRejectedAfterNewerRequestStarts() {
        val harness = Harness()
        harness.controller.setEnabled(true)
        harness.controller.onLocation(location(40.0, -3.0), null, 0f)
        harness.drainMain()
        harness.controller.onLocation(location(40.3, -3.0), null, 0f)
        harness.drainMain()

        assertEquals(2, harness.repository.queries.size)
        harness.repository.deliverResult(listOf(record.copy(id = 2L)), queryIndex = 1)
        harness.drainMain()
        harness.repository.deliverResult(listOf(record.copy(id = 1L)), queryIndex = 0)
        harness.drainMain()

        assertEquals(listOf(record.copy(id = 2L)), harness.controller.state.value.records)
    }

    @Test
    fun releaseCancelsRepositoryAndRejectsCallbacks() {
        val harness = Harness()
        harness.controller.setEnabled(true)
        harness.controller.onLocation(location(record.latitude, record.longitude), null, 0f)
        harness.drainMain()

        harness.controller.release()
        harness.repository.deliverResult(listOf(record))
        harness.drainMain()

        assertEquals(1, harness.repository.cancelCount)
        assertEquals(RadarRuntimeStatus.DISABLED, harness.controller.state.value.status)
        assertTrue(harness.controller.state.value.records.isEmpty())
    }

    @Test
    fun networkFailureKeepsStaleCache() {
        val harness = Harness()
        harness.cache.nextHit = RadarCacheHit(
            zone = RadarCacheZone(
                anchorLatitude = record.latitude,
                anchorLongitude = record.longitude,
                fetchedAtWallMs = null,
                records = listOf(record)
            ),
            distanceMeters = 0.0,
            age = RadarCacheAge(RadarCacheAgeStatus.STALE, ageMs = null)
        )

        harness.controller.setEnabled(true)
        harness.controller.onLocation(location(record.latitude, record.longitude), null, 0f)
        harness.drainMain()
        harness.repository.deliverError("offline")
        harness.drainMain()

        assertEquals(RadarRuntimeStatus.STALE_CACHE, harness.controller.state.value.status)
        assertEquals(RadarRuntimeSource.CACHE, harness.controller.state.value.source)
        assertEquals(listOf(record), harness.controller.state.value.records)
        assertEquals("offline", harness.controller.state.value.lastErrorCode)
    }

    @Test
    fun movingInsideQueryAnchorDoesNotRepeatRequest() {
        val harness = Harness()
        harness.controller.setEnabled(true)
        harness.controller.onLocation(location(40.0, -3.0), null, 0f)
        harness.drainMain()
        harness.repository.deliverResult(listOf(record))
        harness.drainMain()

        harness.controller.onLocation(location(40.01, -3.0), null, 0f)
        harness.drainMain()

        assertEquals(1, harness.repository.queries.size)
    }

    @Test
    fun watchdogReleaseInvalidatesAnchorAndStartsFreshRequestInsideIt() {
        val harness = Harness()
        harness.controller.setEnabled(true)
        harness.controller.onLocation(location(40.0, -3.0), null, 0f)
        harness.drainMain()

        harness.repository.releaseNextRequest = true
        harness.controller.onLocation(location(40.01, -3.0), null, 0f)
        harness.drainMain()

        assertEquals(2, harness.repository.queries.size)
        assertEquals(2, harness.repository.releaseCalls)

        harness.repository.deliverResult(listOf(record.copy(id = 2L)), queryIndex = 1)
        harness.drainMain()
        harness.repository.deliverResult(listOf(record.copy(id = 1L)), queryIndex = 0)
        harness.drainMain()

        assertEquals(listOf(record.copy(id = 2L)), harness.controller.state.value.records)
    }

    @Test
    fun validCacheIsPublishedWhileNetworkBackoffBlocksQuery() {
        val harness = Harness()
        harness.cache.nextHit = RadarCacheHit(
            zone = RadarCacheZone(
                anchorLatitude = record.latitude,
                anchorLongitude = record.longitude,
                fetchedAtWallMs = 1_000L,
                records = listOf(record)
            ),
            distanceMeters = 0.0,
            age = RadarCacheAge(RadarCacheAgeStatus.FRESH, ageMs = 1_000L)
        )
        harness.repository.canQuery = false

        harness.controller.setEnabled(true)
        harness.controller.onLocation(location(record.latitude, record.longitude), null, 0f)
        harness.drainMain()

        assertEquals(1, harness.cache.lookups.size)
        assertTrue(harness.repository.queries.isEmpty())
        assertEquals(RadarRuntimeSource.CACHE, harness.controller.state.value.source)
        assertEquals(listOf(record), harness.controller.state.value.records)
    }

    private fun location(latitude: Double, longitude: Double): Location =
        TestLocation(latitude, longitude)

    private class TestLocation(
        private val latitudeValue: Double,
        private val longitudeValue: Double,
    ) : Location("test") {
        override fun getLatitude(): Double = latitudeValue
        override fun getLongitude(): Double = longitudeValue
    }

    private class Harness {
        val repository = FakeRepository()
        val cache = FakeCache()
        private val mainQueue = ArrayDeque<() -> Unit>()
        val controller = RadarRuntimeController(
            cacheStore = cache,
            repository = repository,
            canonicalizer = RadarCanonicalizer(),
            relevancePolicy = RadarRelevancePolicy(),
            ioDispatcher = Dispatchers.Unconfined,
            postToMain = { mainQueue.addLast(it) },
            wallClockMs = { 2_000L },
            elapsedClockMs = { 3_000L }
        )

        fun drainMain() {
            while (mainQueue.isNotEmpty()) mainQueue.removeFirst().invoke()
        }
    }

    private class FakeCache : RadarZoneStore {
        var nextHit: RadarCacheHit? = null
        val lookups = mutableListOf<Triple<Double, Double, Long>>()
        val writes = mutableListOf<RadarCacheZone>()

        override fun findNearest(latitude: Double, longitude: Double, nowWallMs: Long): RadarCacheHit? {
            lookups += Triple(latitude, longitude, nowWallMs)
            return nextHit
        }

        override fun put(zone: RadarCacheZone): Boolean {
            writes += zone
            return true
        }
    }

    private class FakeRepository : RadarQuerySource {
        data class Query(
            val latitude: Double,
            val longitude: Double,
            val onResult: (List<RadarRecord>) -> Unit,
            val onError: (String) -> Unit
        )

        val queries = mutableListOf<Query>()
        var cancelCount = 0
        var releaseCalls = 0
        var releaseNextRequest = false
        var canQuery = true

        override fun liberarSiColgado(): Boolean {
            releaseCalls++
            val released = releaseNextRequest
            releaseNextRequest = false
            return released
        }

        override fun puedeConsultar(): Boolean = canQuery

        override fun consultar(
            latitude: Double,
            longitude: Double,
            onResult: (List<RadarRecord>) -> Unit,
            onError: (String) -> Unit
        ) {
            queries += Query(latitude, longitude, onResult, onError)
        }

        override fun cancelar() {
            cancelCount++
        }

        fun deliverResult(records: List<RadarRecord>, queryIndex: Int = queries.lastIndex) {
            queries[queryIndex].onResult(records)
        }

        fun deliverError(reason: String, queryIndex: Int = queries.lastIndex) {
            queries[queryIndex].onError(reason)
        }
    }
}
