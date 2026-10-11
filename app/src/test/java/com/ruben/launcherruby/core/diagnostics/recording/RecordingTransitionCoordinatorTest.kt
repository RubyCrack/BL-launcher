package com.ruben.launcherruby.core.diagnostics.recording

import com.ruben.launcherruby.core.diagnostics.recording.RecordingTransitionCoordinator.*
import com.ruben.launcherruby.core.diagnostics.recording.RecordingTransitionCoordinator.Target
import org.junit.Assert.*
import org.junit.Test

class RecordingTransitionCoordinatorTest {
    private class FakePort : Port {
        var current = Snapshot(canAccepting = true, canToken = 41)
        val events = mutableListOf<String>()
        val callbacks = mutableListOf<(Boolean) -> Unit>()
        var startSucceeds = true
        override fun snapshot() = current
        override fun stopCan(target: Target, complete: (Boolean) -> Unit) {
            events += "stop:$target"
            current = current.copy(canAccepting = false, canClosing = true)
            callbacks += complete
        }
        override fun start(target: Target): Boolean {
            events += "start:$target"
            return startSucceeds
        }
        override fun stopCombined() { events += "stopCombined" }
        override fun stopAll() { events += "stopAll" }
        override fun permissionDenied(target: Target) { events += "denied:$target" }
        override fun completed(target: Target, saved: Boolean, started: Boolean) {
            events += "complete:$target:$saved:$started"
        }
        fun finish(saved: Boolean = true) {
            current = current.copy(canClosing = false)
            callbacks.last()(saved)
        }
    }

    @Test fun stopAllPermissionCannotCloseAReplacementRecorder() {
        for (before in listOf(
            Snapshot(canAccepting = true, canToken = 41),
            Snapshot(performanceActive = true, performanceId = "perf-1"),
            Snapshot(fpsActive = true, fpsId = "fps-1"),
            Snapshot(combinedId = "combined-1")
        )) {
            val port = FakePort().apply { current = before }
            val coordinator = RecordingTransitionCoordinator(port)
            assertEquals(Result.REQUEST_PERMISSION, coordinator.request(Target.STOP_ALL, true))
            port.current = before.copy(canToken = 42, performanceId = "perf-2", fpsId = "fps-2", combinedId = "combined-2")
            coordinator.permissionResult(true)
            assertTrue(port.events.isEmpty())
            assertFalse(coordinator.state.busy)
        }
    }

    @Test fun stopAllStopsExactlyOnceAndDeniedPermissionPreservesCapture() {
        val port = FakePort()
        val coordinator = RecordingTransitionCoordinator(port)
        coordinator.request(Target.STOP_ALL, true)
        coordinator.permissionResult(false)
        assertEquals(listOf("denied:STOP_ALL"), port.events)
        assertTrue(port.current.canAccepting)
        coordinator.request(Target.STOP_ALL, true)
        coordinator.permissionResult(true)
        coordinator.permissionResult(true)
        assertEquals(listOf("denied:STOP_ALL", "stopAll"), port.events)
    }

    @Test fun bothDestinationsStartOnlyAfterExportAndIgnoreRepeatedTaps() {
        for (target in listOf(Target.PERFORMANCE, Target.FPS)) {
            val port = FakePort()
            val coordinator = RecordingTransitionCoordinator(port)
            assertEquals(Result.STARTED, coordinator.request(target, false))
            assertEquals(listOf("stop:$target"), port.events)
            assertEquals(Result.IGNORED, coordinator.request(target, false))
            port.finish()
            assertEquals(listOf("stop:$target", "start:$target", "complete:$target:true:true"), port.events)
            assertFalse(coordinator.state.busy)
            port.callbacks.last()(true)
            assertEquals(3, port.events.size)
        }
    }

    @Test fun permissionWaitSurvivesReplacingScreenObserver() {
        val port = FakePort()
        // Neither the retained operation nor its completion needs an Activity or old observer.
        val coordinator = RecordingTransitionCoordinator(port)
        assertEquals(Result.REQUEST_PERMISSION, coordinator.request(Target.PERFORMANCE, true))
        assertTrue(port.events.isEmpty())
        val replacementScreenPermissionCallback = coordinator::permissionResult
        replacementScreenPermissionCallback(true)
        port.finish()
        assertTrue(port.events.contains("start:PERFORMANCE"))
        assertFalse(coordinator.state.busy)
    }

    @Test fun deniedPermissionLeavesCaptureActiveAndAllowsRetry() {
        val port = FakePort()
        val coordinator = RecordingTransitionCoordinator(port)
        coordinator.request(Target.PERFORMANCE, true)
        coordinator.permissionResult(false)
        assertTrue(port.current.canAccepting)
        assertEquals(listOf("denied:PERFORMANCE"), port.events)
        assertEquals(Result.REQUEST_PERMISSION, coordinator.request(Target.PERFORMANCE, true))
    }

    @Test fun grantingPermissionCannotStopReplacementCanSession() {
        val port = FakePort()
        val coordinator = RecordingTransitionCoordinator(port)
        coordinator.request(Target.PERFORMANCE, true)
        port.current = port.current.copy(canToken = 42)
        coordinator.permissionResult(true)
        assertTrue(port.events.isEmpty())
        assertFalse(coordinator.state.busy)
    }

    @Test fun combinedStopDelegatesOnceAndChecksSessionAfterPermission() {
        val port = FakePort().apply { current = Snapshot(combinedId = "combined-1") }
        val coordinator = RecordingTransitionCoordinator(port)
        assertEquals(Result.REQUEST_PERMISSION, coordinator.request(Target.STOP_COMBINED, true))
        assertEquals(Result.IGNORED, coordinator.request(Target.STOP_COMBINED, true))
        coordinator.permissionResult(true)
        assertEquals(listOf("stopCombined"), port.events)
        assertFalse(coordinator.state.busy)
        port.current = port.current.copy(combinedStopping = true)
        assertEquals(Result.IGNORED, coordinator.request(Target.STOP_COMBINED, false))
        port.current = Snapshot(combinedId = "combined-2")
        coordinator.request(Target.STOP_COMBINED, true)
        port.current = Snapshot(combinedId = "combined-3")
        coordinator.permissionResult(true)
        assertEquals(listOf("stopCombined"), port.events)
    }

    @Test fun failedExportStillStartsDestinationAsBefore() {
        val port = FakePort()
        val coordinator = RecordingTransitionCoordinator(port)
        coordinator.request(Target.FPS, false)
        port.finish(false)
        assertEquals("complete:FPS:false:true", port.events.last())
    }

    @Test fun failedStartDoesNotReportRecordingStartedOrKeepBusy() {
        val port = FakePort().apply { startSucceeds = false }
        val coordinator = RecordingTransitionCoordinator(port)
        coordinator.request(Target.PERFORMANCE, false)
        port.finish()
        assertEquals("complete:PERFORMANCE:true:false", port.events.last())
        assertFalse(coordinator.state.busy)
    }

    @Test fun externalStopCancelsLateCallbackEvenAfterAnotherTransition() {
        val port = FakePort()
        val coordinator = RecordingTransitionCoordinator(port)
        coordinator.request(Target.PERFORMANCE, false)
        val oldCallback = port.callbacks.single()
        coordinator.cancel()
        port.current = Snapshot(canAccepting = true, canToken = 42)
        coordinator.request(Target.FPS, false)
        oldCallback(true)
        assertEquals(Phase.EXPORTING, coordinator.state.phase)
        assertEquals(listOf("stop:PERFORMANCE", "stop:FPS"), port.events)
        port.finish()
        assertEquals("complete:FPS:true:true", port.events.last())
    }

    @Test fun cancelledPermissionResultDoesNothing() {
        val port = FakePort()
        val coordinator = RecordingTransitionCoordinator(port)
        coordinator.request(Target.PERFORMANCE, true)
        coordinator.cancel()
        coordinator.permissionResult(true)
        assertTrue(port.events.isEmpty())
    }

    @Test fun completedReplacementSessionAlsoInvalidatesOldCallback() {
        val port = FakePort()
        val coordinator = RecordingTransitionCoordinator(port)
        coordinator.request(Target.PERFORMANCE, false)
        port.current = Snapshot(canToken = 42)
        port.callbacks.single()(true)
        assertEquals(listOf("stop:PERFORMANCE", "complete:PERFORMANCE:true:false"), port.events)
        assertFalse(coordinator.state.busy)
    }

    @Test fun otherRecordersPreventAdmissionAndPreventStartAfterExport() {
        val blockers = listOf(
            Snapshot(canAccepting = true, canClosing = true),
            Snapshot(canAccepting = true, performanceActive = true),
            Snapshot(canAccepting = true, fpsActive = true),
            Snapshot(canAccepting = true, exporting = true),
            Snapshot(canAccepting = true, combinedId = "combined")
        )
        for (blocker in blockers) {
            val port = FakePort().apply { current = blocker }
            val coordinator = RecordingTransitionCoordinator(port)
            assertEquals(Result.IGNORED, coordinator.request(Target.PERFORMANCE, false))
            assertTrue(port.events.isEmpty())
        }
        for (blocker in blockers) {
            val port = FakePort()
            val coordinator = RecordingTransitionCoordinator(port)
            coordinator.request(Target.PERFORMANCE, false)
            port.current = blocker
            port.callbacks.single()(true)
            assertEquals(listOf("stop:PERFORMANCE", "complete:PERFORMANCE:true:false"), port.events)
            assertFalse(coordinator.state.busy)
        }
    }
}
