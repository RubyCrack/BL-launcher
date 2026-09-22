package com.ruben.launcherruby.features.maps.radar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class RadarRuntimeReducerTest {

    private val record = RadarRecord(
        id = 7L,
        latitude = 40.4,
        longitude = -3.7,
        title = "Radar 50 km/h"
    )
    private val selection = RadarSelection(
        record = record,
        distanceMeters = 120.0f,
        ahead = true
    )

    @Test
    fun enablingStartsSearchingWithNoData() {
        val enabled = reduce(RadarRuntimeSnapshot(), RadarRuntimeEvent.SetEnabled(true))

        assertEquals(RadarRuntimeStatus.SEARCHING, enabled.status)
        assertEquals(RadarRuntimeSource.NONE, enabled.source)
        assertTrue(enabled.records.isEmpty())
        assertNull(enabled.selection)
        assertNull(enabled.lastErrorCode)
        assertEquals(0L, enabled.updatedAtElapsedMs)
    }

    @Test
    fun freshCacheBecomesReadyAndPublishesItsRecords() {
        val result = reduce(
            enabledState(),
            RadarRuntimeEvent.CacheDelivered(
                records = listOf(record),
                stale = false,
                nowElapsedMs = 100L
            )
        )

        assertEquals(RadarRuntimeStatus.READY, result.status)
        assertEquals(RadarRuntimeSource.CACHE, result.source)
        assertEquals(listOf(record), result.records)
        assertNull(result.selection)
        assertNull(result.lastErrorCode)
        assertEquals(100L, result.updatedAtElapsedMs)
    }

    @Test
    fun staleCachePublishesRecordsAsStale() {
        val result = reduce(
            enabledState(),
            RadarRuntimeEvent.CacheDelivered(
                records = listOf(record),
                stale = true,
                nowElapsedMs = 200L
            )
        )

        assertEquals(RadarRuntimeStatus.STALE_CACHE, result.status)
        assertEquals(RadarRuntimeSource.CACHE, result.source)
        assertEquals(listOf(record), result.records)
        assertEquals(200L, result.updatedAtElapsedMs)
    }

    @Test
    fun successfulEmptyNetworkResultIsReady() {
        val result = reduce(
            enabledState(),
            RadarRuntimeEvent.NetworkDelivered(
                records = emptyList(),
                nowElapsedMs = 300L
            )
        )

        assertEquals(RadarRuntimeStatus.READY, result.status)
        assertEquals(RadarRuntimeSource.NETWORK, result.source)
        assertTrue(result.records.isEmpty())
        assertNull(result.lastErrorCode)
        assertEquals(300L, result.updatedAtElapsedMs)
    }

    @Test
    fun networkFailureKeepsUsableRecordsAsStaleCache() {
        val cached = reduce(
            enabledState(),
            RadarRuntimeEvent.CacheDelivered(
                records = listOf(record),
                stale = false,
                nowElapsedMs = 400L
            )
        )

        val failed = reduce(
            cached,
            RadarRuntimeEvent.NetworkFailed(reason = "timeout", nowElapsedMs = 500L)
        )

        assertEquals(RadarRuntimeStatus.STALE_CACHE, failed.status)
        assertEquals(RadarRuntimeSource.CACHE, failed.source)
        assertEquals(listOf(record), failed.records)
        assertEquals("timeout", failed.lastErrorCode)
        assertEquals(500L, failed.updatedAtElapsedMs)
    }

    @Test
    fun networkFailureAfterNetworkSuccessKeepsRecordsSelectionAndTheirSource() {
        val ready = reduce(
            enabledState(),
            RadarRuntimeEvent.NetworkDelivered(listOf(record), nowElapsedMs = 400L)
        )
        val selected = reduce(
            ready,
            RadarRuntimeEvent.SelectionChanged(selection, nowElapsedMs = 450L)
        )

        val failed = reduce(
            selected,
            RadarRuntimeEvent.NetworkFailed(reason = "offline", nowElapsedMs = 500L)
        )

        assertEquals(RadarRuntimeStatus.STALE_CACHE, failed.status)
        assertEquals(RadarRuntimeSource.NETWORK, failed.source)
        assertSame(selected.records, failed.records)
        assertEquals(selection, failed.selection)
        assertEquals("offline", failed.lastErrorCode)
        assertEquals(500L, failed.updatedAtElapsedMs)
    }

    @Test
    fun networkFailureWithoutUsableRecordsBecomesUnavailable() {
        val failed = reduce(
            enabledState(),
            RadarRuntimeEvent.NetworkFailed(reason = "offline", nowElapsedMs = 600L)
        )

        assertEquals(RadarRuntimeStatus.UNAVAILABLE, failed.status)
        assertEquals(RadarRuntimeSource.NONE, failed.source)
        assertTrue(failed.records.isEmpty())
        assertNull(failed.selection)
        assertEquals("offline", failed.lastErrorCode)
        assertEquals(600L, failed.updatedAtElapsedMs)
    }

    @Test
    fun freshCacheCannotClearDegradedStateBeforeNetworkRecovery() {
        val cachedRecords = listOf(record)
        val failed = reduce(
            reduce(
                enabledState(),
                RadarRuntimeEvent.CacheDelivered(cachedRecords, stale = true, nowElapsedMs = 10L)
            ),
            RadarRuntimeEvent.NetworkFailed(reason = "offline", nowElapsedMs = 20L)
        )

        val reprobed = reduce(
            failed,
            RadarRuntimeEvent.CacheDelivered(cachedRecords, stale = false, nowElapsedMs = 30L)
        )

        assertEquals(RadarRuntimeStatus.STALE_CACHE, reprobed.status)
        assertEquals(RadarRuntimeSource.CACHE, reprobed.source)
        assertEquals("offline", reprobed.lastErrorCode)
    }

    @Test
    fun selectionChangePublishesSelectionAndTimestamp() {
        val ready = reduce(
            enabledState(),
            RadarRuntimeEvent.NetworkDelivered(
                records = listOf(record),
                nowElapsedMs = 700L
            )
        )

        val selected = reduce(
            ready,
            RadarRuntimeEvent.SelectionChanged(selection = selection, nowElapsedMs = 800L)
        )

        assertEquals(RadarRuntimeStatus.READY, selected.status)
        assertEquals(RadarRuntimeSource.NETWORK, selected.source)
        assertEquals(selection, selected.selection)
        assertEquals(listOf(record), selected.records)
        assertEquals(800L, selected.updatedAtElapsedMs)
    }

    @Test
    fun disablingClearsDataSelectionAndError() {
        val cachedRecords = listOf(record)
        val state = reduce(
            reduce(
                reduce(
                    enabledState(),
                    RadarRuntimeEvent.CacheDelivered(cachedRecords, stale = true, nowElapsedMs = 900L)
                ),
                RadarRuntimeEvent.SelectionChanged(selection, nowElapsedMs = 901L)
            ),
            RadarRuntimeEvent.NetworkFailed(reason = "late failure", nowElapsedMs = 902L)
        )

        val disabled = reduce(state, RadarRuntimeEvent.SetEnabled(false))

        assertEquals(RadarRuntimeStatus.DISABLED, disabled.status)
        assertEquals(RadarRuntimeSource.NONE, disabled.source)
        assertTrue(disabled.records.isEmpty())
        assertNull(disabled.selection)
        assertNull(disabled.lastErrorCode)
        assertEquals(0L, disabled.updatedAtElapsedMs)
        assertSame(emptyList<RadarRecord>(), disabled.records)
    }

    @Test
    fun duplicateEnableAndSelectionEventsDoNotChangeState() {
        val enabled = reduce(RadarRuntimeSnapshot(), RadarRuntimeEvent.SetEnabled(true))
        assertEquals(enabled, reduce(enabled, RadarRuntimeEvent.SetEnabled(true)))

        val ready = reduce(
            enabled,
            RadarRuntimeEvent.NetworkDelivered(listOf(record), nowElapsedMs = 1_000L)
        )
        val selected = reduce(
            ready,
            RadarRuntimeEvent.SelectionChanged(selection, nowElapsedMs = 1_001L)
        )

        assertEquals(
            selected,
            reduce(selected, RadarRuntimeEvent.SelectionChanged(selection, nowElapsedMs = 1_001L))
        )
    }

    private fun enabledState(): RadarRuntimeSnapshot = reduce(
        RadarRuntimeSnapshot(),
        RadarRuntimeEvent.SetEnabled(true)
    )

    private fun reduce(
        state: RadarRuntimeSnapshot,
        event: RadarRuntimeEvent
    ): RadarRuntimeSnapshot = RadarRuntimeReducer.reduce(state, event)
}
