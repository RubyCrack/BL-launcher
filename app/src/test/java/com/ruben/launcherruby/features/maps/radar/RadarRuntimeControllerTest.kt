package com.ruben.launcherruby.features.maps.radar

import android.location.Location
import com.ruben.launcherruby.ui.home.map.HomeRadarRecordDeliveryGate
import java.util.ArrayDeque
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineDispatcher
import kotlin.coroutines.CoroutineContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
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
    fun gpsBetweenCacheReadAndMainDeliveryDoesNotLoseNetworkRequest() {
        val harness = Harness()
        try {
            harness.controller.setEnabled(true)
            harness.controller.onLocation(location(40.0, -3.0), null, 0f)
            harness.controller.onLocation(location(40.00001, -3.0), null, 0f)
            harness.drainMain()
            repeat(10) {
                harness.controller.onLocation(location(40.00001, -3.0), null, 0f)
                harness.drainMain()
            }
            assertEquals(1, harness.cache.lookups.size)
            assertEquals(1, harness.repository.queries.size)
            harness.repository.deliverResult(listOf(record))
            harness.drainMain()
            assertEquals(RadarRuntimeStatus.READY, harness.controller.state.value.status)
        } finally { harness.controller.release() }
    }

    @Test
    fun synchronousMainDeliveryDoesNotLeaveCompletedCacheJobBlockingRefresh() {
        val harness = Harness(immediateMain = true)
        try {
            harness.controller.setEnabled(true)
            harness.controller.onLocation(location(40.0, -3.0), null, 0f)
            harness.repository.deliverResult(listOf(record))
            harness.controller.onLocation(location(40.3, -3.0), null, 0f)
            assertEquals(2, harness.repository.queries.size)
        } finally { harness.controller.release() }
    }

    @Test
    fun slowCacheDeliverySelectsUsingLatestGpsInsteadOfLookupOrigin() {
        val io = ArrayDeque<Runnable>()
        val dispatcher = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) { io.addLast(block) }
        }
        val harness = Harness(ioDispatcher = dispatcher)
        harness.cache.nextHit = cacheHit(listOf(record))
        try {
            harness.controller.setEnabled(true)
            harness.controller.onLocation(location(record.latitude, record.longitude), null, 0f)
            harness.controller.onLocation(location(record.latitude + 0.1, record.longitude), null, 0f)
            io.removeFirst().run()
            harness.drainMain()
            assertEquals(listOf(record), harness.controller.state.value.records)
            assertNull(harness.controller.state.value.selection)
            assertEquals(1, harness.repository.queries.size)
        } finally { harness.controller.release() }
    }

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
    fun failedRefreshEightKilometresAfterNetworkSuccessKeepsUsableDataDuringBackoff() {
        val harness = Harness()
        val areaA = record.latitude
        val areaB = areaA + latitudeForDistance(8_000.0)
        val sharedRadar = record.copy(latitude = areaA + latitudeForDistance(4_000.0))

        harness.controller.setEnabled(true)
        harness.controller.onLocation(location(areaA, record.longitude), null, 0f)
        harness.drainMain()
        harness.repository.deliverResult(listOf(sharedRadar))
        harness.drainMain()
        assertEquals(RadarRuntimeStatus.READY, harness.controller.state.value.status)
        assertEquals(sharedRadar, harness.controller.state.value.selection?.record)

        harness.controller.onLocation(location(areaB, record.longitude), null, 0f)
        harness.drainMain()
        assertEquals(2, harness.repository.queries.size)
        assertEquals(1, harness.cache.lookups.size)
        assertEquals(sharedRadar, harness.controller.state.value.selection?.record)

        harness.repository.deliverError("offline")
        harness.drainMain()
        harness.repository.canQuery = false

        val failed = harness.controller.state.value
        assertEquals(RadarRuntimeStatus.STALE_CACHE, failed.status)
        assertEquals(RadarRuntimeSource.NETWORK, failed.source)
        assertEquals(listOf(sharedRadar), failed.records)
        assertEquals(sharedRadar, failed.selection?.record)
        assertEquals("offline", failed.lastErrorCode)

        repeat(20) {
            harness.controller.onLocation(location(areaB, record.longitude), null, 0f)
            harness.drainMain()
        }
        assertEquals(2, harness.repository.queries.size)
        assertEquals(1, harness.cache.lookups.size)
        assertEquals(RadarRuntimeStatus.STALE_CACHE, harness.controller.state.value.status)
        assertEquals(sharedRadar, harness.controller.state.value.selection?.record)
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
    fun networkRefreshUsesEightKilometresWhileCacheEligibilityRemainsTwelve() {
        assertEquals(RefreshCounts(queries = 1, cacheReads = 1), refreshCountsAfterMoving(7_900.0))
        assertEquals(RefreshCounts(queries = 2, cacheReads = 1), refreshCountsAfterMoving(8_000.0))
        assertEquals(RefreshCounts(queries = 2, cacheReads = 1), refreshCountsAfterMoving(11_000.0))
    }

    @Test
    fun cacheMissRetryDoesNotDiscardAnInflightNetworkResponse() {
        val harness = Harness()
        harness.controller.setEnabled(true)
        harness.controller.onLocation(location(40.0, -3.0), null, 0f)
        harness.drainMain()

        harness.controller.onLocation(location(40.012, -3.0), null, 0f)
        harness.drainMain()
        harness.repository.deliverResult(listOf(record))
        harness.drainMain()

        assertEquals(1, harness.repository.queries.size)
        assertEquals(RadarRuntimeStatus.READY, harness.controller.state.value.status)
        assertEquals(listOf(record), harness.controller.state.value.records)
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

    @Test
    fun repeatedTicksDuringBackoffDoNotReprobeOrRepublishCacheAndStayDegraded() {
        val harness = Harness()
        harness.cache.nextHit = cacheHit(
            records = listOf(record),
            ageStatus = RadarCacheAgeStatus.STALE,
        )
        harness.controller.setEnabled(true)
        harness.controller.onLocation(location(record.latitude, record.longitude), null, 0f)
        harness.drainMain()
        harness.repository.deliverError("offline")
        harness.drainMain()
        harness.repository.canQuery = false

        val degraded = harness.controller.state.value
        val publishedRecords = degraded.records
        val deliveryGate = HomeRadarRecordDeliveryGate()
        assertSame(publishedRecords, deliveryGate.onMapAttached(degraded))
        repeat(20) {
            harness.controller.onLocation(location(record.latitude, record.longitude), null, 0f)
            harness.drainMain()
            assertNull(deliveryGate.onSnapshot(harness.controller.state.value))
        }

        assertEquals(1, harness.cache.lookups.size)
        assertTrue(harness.repository.queries.size == 1)
        assertSame(publishedRecords, harness.controller.state.value.records)
        assertEquals(RadarRuntimeStatus.STALE_CACHE, harness.controller.state.value.status)
        assertEquals("offline", harness.controller.state.value.lastErrorCode)

        harness.repository.canQuery = true
        harness.controller.onLocation(location(record.latitude, record.longitude), null, 0f)
        harness.drainMain()
        assertEquals(2, harness.repository.queries.size)
        harness.repository.deliverResult(listOf(record.copy(id = 8L)))
        harness.drainMain()

        assertEquals(RadarRuntimeStatus.READY, harness.controller.state.value.status)
        assertEquals(RadarRuntimeSource.NETWORK, harness.controller.state.value.source)
        assertNull(harness.controller.state.value.lastErrorCode)
    }

    @Test
    fun disableResetsCacheProbeSoReenableCanReloadTheSameZone() {
        val harness = Harness()
        harness.cache.nextHit = cacheHit(records = listOf(record))
        harness.controller.setEnabled(true)
        harness.controller.onLocation(location(record.latitude, record.longitude), null, 0f)
        harness.drainMain()

        harness.controller.setEnabled(false)
        harness.controller.setEnabled(true)
        harness.controller.onLocation(location(record.latitude, record.longitude), null, 0f)
        harness.drainMain()

        assertEquals(2, harness.cache.lookups.size)
    }

    private fun cacheHit(
        records: List<RadarRecord>,
        ageStatus: RadarCacheAgeStatus = RadarCacheAgeStatus.FRESH,
    ) = RadarCacheHit(
        zone = RadarCacheZone(
            anchorLatitude = record.latitude,
            anchorLongitude = record.longitude,
            fetchedAtWallMs = 1_000L,
            records = records,
        ),
        distanceMeters = 0.0,
        age = RadarCacheAge(ageStatus, ageMs = 1_000L),
    )

    private fun latitudeForDistance(distanceMeters: Double): Double =
        Math.toDegrees(distanceMeters / 6_371_000.0)

    private fun refreshCountsAfterMoving(distanceMeters: Double): RefreshCounts {
        val harness = Harness()
        harness.cache.nextHit = cacheHit(records = listOf(record))
        harness.controller.setEnabled(true)
        harness.controller.onLocation(location(record.latitude, record.longitude), null, 0f)
        harness.drainMain()
        harness.repository.deliverResult(listOf(record))
        harness.drainMain()

        harness.controller.onLocation(
            location(record.latitude + latitudeForDistance(distanceMeters), record.longitude),
            null,
            0f,
        )
        harness.drainMain()

        return RefreshCounts(harness.repository.queries.size, harness.cache.lookups.size)
    }

    private data class RefreshCounts(val queries: Int, val cacheReads: Int)

    private fun location(latitude: Double, longitude: Double): Location =
        TestLocation(latitude, longitude)

    private class TestLocation(
        private val latitudeValue: Double,
        private val longitudeValue: Double,
    ) : Location("test") {
        override fun getLatitude(): Double = latitudeValue
        override fun getLongitude(): Double = longitudeValue
    }

    private class Harness(
        ioDispatcher: CoroutineDispatcher = Dispatchers.Unconfined,
        immediateMain: Boolean = false
    ) {
        val repository = FakeRepository()
        val cache = FakeCache()
        private val mainQueue = ArrayDeque<() -> Unit>()
        val controller = RadarRuntimeController(
            cacheStore = cache,
            repository = repository,
            canonicalizer = RadarCanonicalizer(),
            relevancePolicy = RadarRelevancePolicy(),
            ioDispatcher = ioDispatcher,
            postToMain = { if (immediateMain) it() else mainQueue.addLast(it) },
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
