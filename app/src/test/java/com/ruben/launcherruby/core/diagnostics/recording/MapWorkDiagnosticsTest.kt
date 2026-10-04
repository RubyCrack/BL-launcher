package com.ruben.launcherruby.core.diagnostics.recording

import org.junit.Assert.*
import org.junit.Test

class MapWorkDiagnosticsTest {
    @Test fun separateReadersGetTheSameTotalsWithoutConsumingCounters() {
        val registry = MapWorkRegistry()
        val handle = registry.register()
        repeat(20) { handle.record(MapWorkEvent.CAMERA_FOLLOW) }
        repeat(60) { handle.record(MapWorkEvent.MARKER_POSITION) }
        val first = registry.snapshot(5_000)
        val second = registry.snapshot(5_100)
        assertEquals(first.counts, second.counts)
        handle.record(MapWorkEvent.CAMERA_FOLLOW)
        assertEquals(20L, first.counts[MapWorkEvent.CAMERA_FOLLOW.ordinal])
        assertEquals(21L, registry.snapshot(10_000).counts[MapWorkEvent.CAMERA_FOLLOW.ordinal])
        assertTrue(first.reportLine().contains("counterScope=map_instance_totals"))
        assertTrue(first.reportLine().contains("cameraFollow=20"))
        assertTrue(first.reportLine().contains("markerPositionWrites=60"))
    }

    @Test fun oldMapCallbacksAndReleaseCannotPolluteTheNewMap() {
        val registry = MapWorkRegistry()
        val old = registry.register()
        old.record(MapWorkEvent.CAMERA_FOLLOW)
        val current = registry.register()
        current.update(attached = true, resumed = true, calm = true)
        old.record(MapWorkEvent.CAMERA_FOLLOW)
        old.update(attached = false, resumed = false)
        old.release()
        val snapshot = registry.snapshot(100)
        assertEquals(2L, snapshot.token)
        assertTrue(snapshot.created && snapshot.attached && snapshot.resumed && snapshot.calm)
        assertTrue(snapshot.counts.all { it == 0L })
    }

    @Test fun releaseRetainsFinalCountersButRejectsLateWrites() {
        val registry = MapWorkRegistry()
        val handle = registry.register()
        handle.update(attached = true, resumed = true, rippleActive = true)
        handle.record(MapWorkEvent.RIPPLE_FRAME)
        handle.release()
        handle.update(resumed = true, rippleActive = true)
        handle.record(MapWorkEvent.RIPPLE_FRAME)
        val snapshot = registry.snapshot(200)
        assertFalse(snapshot.created || snapshot.attached || snapshot.resumed || snapshot.rippleActive)
        assertEquals(1L, snapshot.counts[MapWorkEvent.RIPPLE_FRAME.ordinal])
    }

    @Test fun absentMapIsExplicitAndConcurrentCountsAreNotLost() {
        val registry = MapWorkRegistry()
        assertFalse(registry.snapshot(0).created)
        val handle = registry.register()
        val threads = List(4) { Thread { repeat(1_000) { handle.record(MapWorkEvent.MARKER_ROTATION) } } }
        threads.forEach(Thread::start)
        threads.forEach(Thread::join)
        assertEquals(4_000L, registry.snapshot(1).counts[MapWorkEvent.MARKER_ROTATION.ordinal])
    }
}
