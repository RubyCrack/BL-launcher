package com.ruben.launcherruby.features.maps.radar

import com.ruben.launcherruby.features.maps.RadarPosition
import android.location.Location
import com.ruben.launcherruby.features.maps.MapSafetyState
import com.ruben.launcherruby.ui.home.map.HomeRadarRecordDeliveryGate
import java.util.ArrayDeque
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineDispatcher
import kotlin.coroutines.CoroutineContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    fun recoveredIdenticalGpsRestoresWarningFromCurrentSnapshotWithoutRepublishing() {
        val harness = Harness()
        try {
            harness.controller.setEnabled(true)
            harness.controller.onLocation(location(record.latitude, record.longitude), null, 0f)
            harness.drainMain()
            harness.repository.deliverResult(listOf(record))
            harness.drainMain()
            val selected = harness.controller.state.value
            MapSafetyState.setRadarPosition(RadarPosition.FRESH)
            MapSafetyState.updateRadar(selected.selection, selected.status)
            assertEquals(record.title, MapSafetyState.state.value.radar?.title)

            MapSafetyState.setRadarPosition(RadarPosition.MISSING)
            assertNull(MapSafetyState.state.value.radar)
            harness.elapsedMs += 16_000L
            MapSafetyState.setRadarPosition(RadarPosition.FRESH)
            harness.controller.onLocation(location(record.latitude, record.longitude), null, 0f)
            assertSame(selected, harness.controller.state.value)
            val recovered = harness.controller.state.value
            MapSafetyState.updateRadar(recovered.selection, recovered.status)
            assertEquals(record.title, MapSafetyState.state.value.radar?.title)
        } finally {
            MapSafetyState.setRadarPosition(RadarPosition.MISSING)
            MapSafetyState.updateRadar(null, RadarRuntimeStatus.DISABLED)
            harness.controller.release()
        }
    }

    @Test fun completedQueryAnchorSurvivesStrSleepWithoutRedundantNetworkFetch() {
        val harness = Harness()
        try {
            harness.controller.setEnabled(true)
            harness.controller.onLocation(location(record.latitude, record.longitude), null, 0f)
            harness.drainMain()
            assertEquals(1, harness.repository.queries.size)
            harness.repository.deliverResult(listOf(record))
            harness.drainMain()

            harness.controller.onPowerChanged(false)
            harness.controller.onPowerChanged(true)
            harness.controller.onLocation(location(record.latitude, record.longitude), null, 0f)
            harness.drainMain()

            assertEquals(1, harness.repository.queries.size)
        } finally {
            MapSafetyState.setRadarPosition(RadarPosition.MISSING)
            MapSafetyState.updateRadar(null, RadarRuntimeStatus.DISABLED)
            harness.controller.release()
        }
    }

    @Test fun fiveKmCacheProbeDoesNotDowngradeLiveNetworkReadyOnImplausibleClockOrSupersededNeighbor() {
        val harness = Harness()
        val now = com.ruben.launcherruby.core.time.ClockSanity.MIN_PLAUSIBLE_EPOCH_MS + 100_000L
        harness.wallMs = now
        try {
            harness.controller.setEnabled(true)
            harness.controller.onLocation(location(record.latitude, record.longitude), null, 0f)
            harness.drainMain()
            harness.repository.deliverResult(listOf(record))
            harness.drainMain()
            assertEquals(RadarRuntimeStatus.READY, harness.controller.state.value.status)

            val freshZone = RadarCacheZone(record.latitude, record.longitude, now, listOf(record))
            val oldSupersededNeighbor = RadarCacheZone(
                record.latitude + 0.001,
                record.longitude,
                now - RadarCacheStore.STALE_AFTER_MS - 1_000L,
                listOf(record.copy(id = 99L))
            )
            harness.cache.nextHit = RadarCacheHit(
                zone = freshZone,
                distanceMeters = 5_000.0,
                age = RadarCacheAge(RadarCacheAgeStatus.UNKNOWN, null),
                neighbors = listOf(oldSupersededNeighbor),
                staleNeighbors = true
            )
            val fiveKmNorth = location(record.latitude + 0.045, record.longitude)
            harness.elapsedMs += 1_000L
            harness.controller.onLocation(fiveKmNorth, null, 60f)
            harness.drainMain()

            assertEquals(RadarRuntimeStatus.READY, harness.controller.state.value.status)
            assertEquals(RadarRuntimeSource.NETWORK, harness.controller.state.value.source)
        } finally {
            MapSafetyState.setRadarPosition(RadarPosition.MISSING)
            MapSafetyState.updateRadar(null, RadarRuntimeStatus.DISABLED)
            harness.controller.release()
        }
    }

    @Test
    fun identicalSamplesDoNotRepublishSelectionButStillRunWatchdog() {
        val harness = Harness()
        try {
            harness.controller.setEnabled(true)
            harness.controller.onLocation(location(record.latitude, record.longitude), null, 0f)
            harness.drainMain()
            harness.repository.deliverResult(listOf(record))
            harness.drainMain()
            val selected = harness.controller.state.value
            repeat(10) {
                harness.elapsedMs += 100L
                harness.controller.onLocation(location(record.latitude, record.longitude), null, 0f)
                assertSame(selected, harness.controller.state.value)
            }
            assertEquals(11, harness.repository.releaseCalls)
        } finally { harness.controller.release() }
    }

    @Test
    fun positionSelectionUsesLatestSampleAtTwoHundredMilliseconds() {
        val harness = Harness()
        val originLatitude = record.latitude - 0.01
        try {
            harness.controller.setEnabled(true)
            harness.controller.onLocation(location(originLatitude, record.longitude), 0f, 40f)
            harness.drainMain()
            harness.repository.deliverResult(listOf(record))
            harness.drainMain()
            val first = harness.controller.state.value

            harness.elapsedMs += 100L
            harness.controller.onLocation(location(originLatitude + 0.000_01, record.longitude), 0f, 40f)
            assertSame(first, harness.controller.state.value)

            harness.elapsedMs += 100L
            harness.controller.onLocation(location(originLatitude + 0.000_02, record.longitude), 0f, 40f)
            val selected = requireNotNull(harness.controller.state.value.selection)
            assertEquals(
                radarDistanceMeters(originLatitude + 0.000_02, record.longitude, record.latitude, record.longitude).toFloat(),
                selected.distanceMeters,
                0.01f
            )
            assertEquals(harness.elapsedMs, harness.controller.state.value.updatedAtElapsedMs)
        } finally { harness.controller.release() }
    }

    @Test
    fun meaningfulHeadingChangesBypassIntervalWhileNorthWrapDoesNot() {
        val harness = Harness()
        val origin = location(record.latitude - 0.01, record.longitude)
        try {
            harness.controller.setEnabled(true)
            harness.controller.onLocation(origin, 359f, 40f)
            harness.drainMain()
            harness.repository.deliverResult(listOf(record))
            harness.drainMain()
            val selected = harness.controller.state.value

            harness.elapsedMs += 50L
            harness.controller.onLocation(origin, 1f, 40f)
            assertSame(selected, harness.controller.state.value)

            harness.elapsedMs += 10L
            harness.controller.onLocation(origin, 185f, 40f)
            assertNull(harness.controller.state.value.selection)
            assertEquals(harness.elapsedMs, harness.controller.state.value.updatedAtElapsedMs)
        } finally { harness.controller.release() }
    }

    @Test
    fun directionalSpeedThresholdBypassesInterval() {
        val harness = Harness()
        val origin = location(record.latitude - 0.01, record.longitude)
        try {
            harness.controller.setEnabled(true)
            harness.controller.onLocation(origin, 180f, 9f)
            harness.drainMain()
            harness.repository.deliverResult(listOf(record))
            harness.drainMain()
            assertEquals(record, harness.controller.state.value.selection?.record)

            harness.elapsedMs += 50L
            harness.controller.onLocation(origin, 180f, 10f)
            assertNull(harness.controller.state.value.selection)
        } finally { harness.controller.release() }
    }

    @Test
    fun stoppingAndStartingBypassInterval() {
        val harness = Harness()
        val origin = location(record.latitude - 0.01, record.longitude)
        try {
            harness.controller.setEnabled(true)
            harness.controller.onLocation(origin, 0f, 0f)
            harness.drainMain()
            harness.repository.deliverResult(listOf(record))
            harness.drainMain()
            assertEquals(false, harness.controller.state.value.selection?.ahead)

            harness.elapsedMs += 50L
            harness.controller.onLocation(origin, 0f, 40f)
            assertEquals(true, harness.controller.state.value.selection?.ahead)

            harness.elapsedMs += 50L
            harness.controller.onLocation(origin, 0f, 0f)
            assertEquals(false, harness.controller.state.value.selection?.ahead)
        } finally { harness.controller.release() }
    }

    @Test
    fun highwaySpeedThresholdImmediatelyNarrowsForwardCone() {
        val harness = Harness()
        val diagonalRadar = record.copy(latitude = 40.0036, longitude = -2.9953)
        val origin = location(40.0, -3.0)
        try {
            harness.controller.setEnabled(true)
            harness.controller.onLocation(origin, 0f, 50f)
            harness.drainMain()
            harness.repository.deliverResult(listOf(diagonalRadar))
            harness.drainMain()
            assertEquals(diagonalRadar, harness.controller.state.value.selection?.record)

            harness.elapsedMs += 50L
            harness.controller.onLocation(origin, 0f, 51f)
            assertNull(harness.controller.state.value.selection)
        } finally { harness.controller.release() }
    }

    @Test
    fun identicalSampleStillRestartsTimedOutRequest() {
        val harness = Harness()
        harness.cache.nextHit = cacheHit(listOf(record))
        try {
            harness.controller.setEnabled(true)
            val origin = location(record.latitude, record.longitude)
            harness.controller.onLocation(origin, null, 0f)
            harness.drainMain()
            val selected = harness.controller.state.value

            harness.repository.releaseNextRequest = true
            harness.controller.onLocation(origin, null, 0f)
            harness.drainMain()

            val timedOut = harness.controller.state.value
            assertEquals(RadarRuntimeStatus.STALE_CACHE, timedOut.status)
            assertEquals("network_timeout", timedOut.lastErrorCode)
            assertEquals(selected.selection, timedOut.selection)
            assertEquals(2, harness.repository.queries.size)
            assertEquals(2, harness.repository.releaseCalls)
        } finally { harness.controller.release() }
    }

    @Test
    fun networkDatasetAndFailureSelectImmediatelyUsingLatestSample() {
        val harness = Harness()
        val originLatitude = record.latitude - 0.01
        harness.cache.nextHit = cacheHit(listOf(record))
        try {
            harness.controller.setEnabled(true)
            harness.controller.onLocation(location(originLatitude, record.longitude), 0f, 40f)
            harness.drainMain()
            val cached = harness.controller.state.value
            harness.elapsedMs += 100L
            val latestLatitude = originLatitude + 0.000_01
            harness.controller.onLocation(location(latestLatitude, record.longitude), 0f, 40f)
            assertSame(cached, harness.controller.state.value)

            harness.repository.deliverError("offline")
            harness.drainMain()
            assertEquals(RadarRuntimeStatus.STALE_CACHE, harness.controller.state.value.status)
            assertEquals(
                radarDistanceMeters(latestLatitude, record.longitude, record.latitude, record.longitude).toFloat(),
                requireNotNull(harness.controller.state.value.selection).distanceMeters,
                0.01f
            )

            harness.elapsedMs += 10L
            harness.controller.onLocation(location(latestLatitude, record.longitude), 0f, 40f)
            harness.drainMain()
            val replacement = record.copy(id = 8L)
            harness.repository.deliverResult(listOf(replacement))
            harness.drainMain()
            assertEquals(replacement, harness.controller.state.value.selection?.record)
        } finally { harness.controller.release() }
    }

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
            assertEquals(record.latitude + 0.1, harness.repository.queries.single().latitude, 0.0)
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
        assertEquals(2, harness.cache.lookups.size)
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
        assertEquals(2, harness.cache.lookups.size)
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
    fun cacheChecksForAdjacentZonesBeforeTheEightKilometreNetworkRefresh() {
        assertEquals(RefreshCounts(queries = 1, cacheReads = 2), refreshCountsAfterMoving(7_900.0))
        assertEquals(RefreshCounts(queries = 2, cacheReads = 2), refreshCountsAfterMoving(8_000.0))
        assertEquals(RefreshCounts(queries = 2, cacheReads = 2), refreshCountsAfterMoving(11_000.0))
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

    @Test
    fun onPowerChangedFalseCancelsInflightLookupAndNetworkRequestAndClearsAnchor() {
        val storageQueue = ArrayDeque<Runnable>()
        val storageDispatcher = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) { storageQueue.addLast(block) }
        }
        val harness = Harness(storageDispatcher = storageDispatcher)
        try {
            harness.controller.setEnabled(true)
            val origin = location(record.latitude, record.longitude)

            // 1. Sleep cancels queued cache lookup before it runs.
            harness.controller.onLocation(origin, null, 0f)
            assertEquals(1, storageQueue.size)
            harness.controller.onPowerChanged(false)
            assertEquals(1, harness.repository.cancelCount)
            while (storageQueue.isNotEmpty()) storageQueue.removeFirst().run()
            harness.drainMain()
            assertTrue(harness.cache.lookups.isEmpty())
            assertTrue(harness.repository.queries.isEmpty())

            // 2. Wake, start network request, then sleep: cancels repository and clears queryAnchor.
            harness.controller.onPowerChanged(true)
            harness.controller.onLocation(origin, null, 0f)
            while (storageQueue.isNotEmpty()) storageQueue.removeFirst().run()
            harness.drainMain()
            assertEquals(1, harness.repository.queries.size)

            harness.controller.onPowerChanged(false)
            assertEquals(2, harness.repository.cancelCount)
            assertEquals(listOf(true, true), harness.repository.cancelPreservesBackoff)

            // Late delivery while asleep (and even after wake) must be rejected and not written to cache.
            harness.repository.deliverResult(listOf(record), queryIndex = 0)
            while (storageQueue.isNotEmpty()) storageQueue.removeFirst().run()
            harness.drainMain()
            assertTrue(harness.controller.state.value.records.isEmpty())
            assertTrue(harness.cache.writes.isEmpty())

            // 3. Wake at the exact same location: queryAnchor was cleared so a fresh request starts.
            harness.controller.onPowerChanged(true)
            harness.controller.onLocation(origin, null, 0f)
            while (storageQueue.isNotEmpty()) storageQueue.removeFirst().run()
            harness.drainMain()
            assertEquals(2, harness.repository.queries.size)
        } finally {
            harness.controller.release()
        }
    }

    @Test
    fun cacheReadsAndWritesDispatchOnStorageDispatcherInsteadOfNetworkDispatcher() {
        val networkQueue = ArrayDeque<Runnable>()
        val storageQueue = ArrayDeque<Runnable>()
        val networkDispatcher = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) { networkQueue.addLast(block) }
        }
        val storageDispatcher = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) { storageQueue.addLast(block) }
        }
        val harness = Harness(ioDispatcher = networkDispatcher, storageDispatcher = storageDispatcher)
        try {
            harness.controller.setEnabled(true)
            harness.controller.onLocation(location(record.latitude, record.longitude), null, 0f)

            assertEquals(1, storageQueue.size)
            assertTrue(networkQueue.isEmpty())
            assertTrue(harness.cache.lookups.isEmpty())

            storageQueue.removeFirst().run()
            harness.drainMain()
            assertEquals(1, harness.cache.lookups.size)
            assertEquals(1, harness.repository.queries.size)

            harness.repository.deliverResult(listOf(record))
            assertEquals(1, networkQueue.size)
            assertTrue(storageQueue.isEmpty())

            networkQueue.removeFirst().run()
            harness.drainMain()
            assertEquals(1, storageQueue.size)
            assertTrue(harness.cache.writes.isEmpty())

            storageQueue.removeFirst().run()
            assertEquals(1, harness.cache.writes.size)
        } finally {
            harness.controller.release()
        }
    }

    @Test
    fun pausePendingWorkCancelsInFlightQueryWithoutDisablingPowerAwake() {
        val harness = Harness()
        try {
            harness.controller.setEnabled(true)
            harness.controller.onLocation(location(record.latitude, record.longitude), null, 0f)
            harness.drainMain()
            assertEquals(1, harness.repository.queries.size)

            harness.controller.pausePendingWork()
            assertEquals(1, harness.repository.cancelCount)
            assertEquals(listOf(true), harness.repository.cancelPreservesBackoff)

            harness.elapsedMs += 31_000L
            harness.controller.onLocation(location(record.latitude + 0.01, record.longitude), null, 0f)
            harness.drainMain()
            assertEquals(2, harness.repository.queries.size)
        } finally {
            harness.controller.release()
        }
    }

    @Test
    fun successfulQuerySurvivesBriefStopsButExpiresWithItsCoverage() {
        val harness = Harness()
        val origin = location(record.latitude, record.longitude)
        harness.controller.setEnabled(true)
        harness.controller.onLocation(origin, null, 0f)
        harness.drainMain()
        harness.repository.deliverResult(listOf(record))
        harness.drainMain()
        repeat(3) {
            harness.controller.pausePendingWork()
            harness.elapsedMs += 5_000L
            harness.controller.onLocation(origin, null, 0f)
            harness.drainMain()
        }
        assertEquals(1, harness.repository.queries.size)
        assertEquals(1, harness.cache.writes.size)
        harness.elapsedMs += RadarCacheStore.STALE_AFTER_MS
        harness.controller.onLocation(origin, null, 0f)
        assertEquals(2, harness.repository.queries.size)
        harness.controller.release()
    }

    @Test
    fun offlineTripUsesOverlappingZonesBeforePassingTheCamera() {
        val dir = java.nio.file.Files.createTempDirectory("radar-route").toFile()
        val store = RadarCacheStore(dir)
        fun lat(meters: Int) = record.latitude + latitudeForDistance(meters.toDouble())
        val camera = record.copy(latitude = lat(11_000))
        val repository = FakeRepository().apply { canQuery = false }
        var time = 3_000L
        val runtime = RadarRuntimeController(
            store, repository, RadarCanonicalizer(), RadarRelevancePolicy(),
            Dispatchers.Unconfined, Dispatchers.Unconfined, { it() },
            System::currentTimeMillis, { time }
        )
        try {
            fun save(meters: Int, cameras: List<RadarRecord>) = assertTrue(store.put(
                RadarCacheZone(lat(meters), record.longitude, System.currentTimeMillis(), cameras)
            ))
            save(0, emptyList())
            save(8_000, listOf(camera))
            val file = java.io.File(dir, RadarCacheStore.CACHE_FILE_NAME)
            val original = file.readText()
            runtime.setEnabled(true)
            for (meters in 0..11_100 step 25) {
                time += 1_000L
                runtime.onLocation(location(lat(meters), record.longitude), 0f, 90f)
                val selected = runtime.state.value.selection
                if (meters in 6_025..10_975) {
                    assertEquals("At $meters m", camera, selected?.record)
                    assertTrue(requireNotNull(selected).ahead)
                    assertEquals((11_000 - meters).toFloat(), selected.distanceMeters, 0.1f)
                }
                if (meters > 11_000) assertNull(selected)
            }
            assertTrue(repository.queries.isEmpty())
            assertEquals(original, file.readText())
        } finally {
            runtime.release()
            dir.deleteRecursively()
        }
    }

    @Test
    fun lostPositionCannotBeRevivedByAnInFlightDownload() {
        val harness = Harness()
        harness.cache.nextHit = cacheHit(listOf(record))
        val runtime = harness.controller
        try {
            runtime.setEnabled(true)
            val origin = location(record.latitude - 0.001, record.longitude)
            runtime.onLocation(origin, 0f, 90f)
            harness.drainMain()
            assertEquals(record, runtime.state.value.selection?.record)
            runtime.onLocation(location(Double.NaN, record.longitude), 0f, 90f)
            assertNull(runtime.state.value.selection)
            harness.repository.deliverResult(listOf(record))
            harness.drainMain()
            assertNull(runtime.state.value.selection)
            runtime.onLocation(origin, 0f, 90f)
            assertEquals(record, runtime.state.value.selection?.record)
        } finally { runtime.release() }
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
        override fun hasAccuracy(): Boolean = false
        override fun getLatitude(): Double = latitudeValue
        override fun getLongitude(): Double = longitudeValue
    }

    private class Harness(
        ioDispatcher: CoroutineDispatcher = Dispatchers.Unconfined,
        storageDispatcher: CoroutineDispatcher = ioDispatcher,
        immediateMain: Boolean = false
    ) {
        val repository = FakeRepository()
        val cache = FakeCache()
        var wallMs = 2_000L
        var elapsedMs = 3_000L
        private val mainQueue = ArrayDeque<() -> Unit>()
        val controller = RadarRuntimeController(
            cacheStore = cache,
            repository = repository,
            canonicalizer = RadarCanonicalizer(),
            relevancePolicy = RadarRelevancePolicy(),
            ioDispatcher = ioDispatcher,
            storageDispatcher = storageDispatcher,
            postToMain = { if (immediateMain) it() else mainQueue.addLast(it) },
            wallClockMs = { wallMs },
            elapsedClockMs = { elapsedMs }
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
        val cancelPreservesBackoff = mutableListOf<Boolean>()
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

        override fun cancelar(preserveBackoff: Boolean) {
            cancelCount++
            cancelPreservesBackoff += preserveBackoff
        }

        fun deliverResult(records: List<RadarRecord>, queryIndex: Int = queries.lastIndex) {
            queries[queryIndex].onResult(records)
        }

        fun deliverError(reason: String, queryIndex: Int = queries.lastIndex) {
            queries[queryIndex].onError(reason)
        }
    }
}
