package com.ruben.launcherruby.ui.home.startup

import org.junit.Assert.*
import org.junit.Test

class AutoResumeOverlayReturnControllerTest {
    private class Fixture {
        val events = mutableListOf<(AutoResumeOverlayReturnController.Event) -> Unit>()
        var available = true
        var settings = false
        var starts = true
        var startError = false
        var returned = 0
        var fallback = 0
        var stopped = 0
        val manualReturns = mutableListOf<Boolean>()
        val controller = AutoResumeOverlayReturnController(
            showOverlay = { listener ->
                events += listener
                if (startError) throw IllegalStateException("background service denied")
                starts
            },
            stopOverlay = { stopped++ },
            canReturnHome = { available && !settings },
            returnHome = { manual -> returned++; manualReturns += manual },
            fallback = { fallback++ }
        )
        fun send(event: AutoResumeOverlayReturnController.Event) = events.last()(event)
    }

    @Test fun manualModeKeepsReadinessActiveUntilUserReturns() {
        val f = Fixture()
        f.controller.start()
        f.send(AutoResumeOverlayReturnController.Event.MANUAL)
        assertTrue(f.controller.isActive)
        assertEquals(0, f.returned)
        f.send(AutoResumeOverlayReturnController.Event.RETURN)
        assertFalse(f.controller.isActive)
        assertEquals(1, f.returned)
        assertEquals(listOf(true), f.manualReturns)
    }

    @Test fun newReadinessCannotRestartManualOverlay() {
        val f = Fixture()
        f.controller.start()
        f.send(AutoResumeOverlayReturnController.Event.MANUAL)
        f.controller.start()
        assertEquals(1, f.events.size)
        assertEquals(0, f.stopped)
        f.send(AutoResumeOverlayReturnController.Event.RETURN)
        assertEquals(1, f.returned)
    }

    @Test fun lostManualOverlaySuppressesReadinessUntilHomeCancels() {
        val f = Fixture()
        f.controller.start()
        f.send(AutoResumeOverlayReturnController.Event.MANUAL)
        f.send(AutoResumeOverlayReturnController.Event.UNAVAILABLE)
        f.controller.start()
        assertEquals(1, f.events.size)
        assertEquals(0, f.fallback)
        f.controller.cancel()
        f.controller.start()
        assertEquals(2, f.events.size)
    }

    @Test fun overlayCannotReturnWhileUserIsInSettings() {
        val f = Fixture()
        f.controller.start()
        f.settings = true
        f.send(AutoResumeOverlayReturnController.Event.RETURN)
        assertEquals(0, f.returned)
        assertFalse(f.controller.isActive)
        assertEquals(1, f.stopped)
    }

    @Test fun destroyedHomeCannotReturn() {
        val f = Fixture()
        f.controller.start()
        f.available = false
        f.send(AutoResumeOverlayReturnController.Event.RETURN)
        assertEquals(0, f.returned)
    }

    @Test fun homeResumeCancelsOverlayAndIgnoresItsLateTimer() {
        val f = Fixture()
        f.controller.start()
        f.controller.cancel()
        f.send(AutoResumeOverlayReturnController.Event.RETURN)
        assertFalse(f.controller.isActive)
        assertEquals(0, f.returned)
        assertEquals(1, f.stopped)
    }

    @Test fun deniedServiceUsesFallbackWithoutThrowing() {
        val f = Fixture()
        f.startError = true
        f.controller.start()
        assertEquals(1, f.fallback)
        assertFalse(f.controller.isActive)
    }

    @Test fun nullServiceStartUsesFallback() {
        val f = Fixture()
        f.starts = false
        f.controller.start()
        assertEquals(1, f.fallback)
    }

    @Test fun windowFailureUsesFallbackOnlyOnce() {
        val f = Fixture()
        f.controller.start()
        f.send(AutoResumeOverlayReturnController.Event.UNAVAILABLE)
        f.send(AutoResumeOverlayReturnController.Event.UNAVAILABLE)
        assertEquals(1, f.fallback)
        assertEquals(1, f.stopped)
    }

    @Test fun oldOverlayCannotFinishReplacementSession() {
        val f = Fixture()
        f.controller.start()
        val old = f.events.single()
        f.controller.start()
        old(AutoResumeOverlayReturnController.Event.RETURN)
        old(AutoResumeOverlayReturnController.Event.UNAVAILABLE)
        assertTrue(f.controller.isActive)
        assertEquals(0, f.returned)
        assertEquals(0, f.fallback)
        f.send(AutoResumeOverlayReturnController.Event.RETURN)
        assertEquals(1, f.returned)
    }

    @Test fun failureAfterManualSelectionDoesNotRestoreAutomaticReturn() {
        val f = Fixture()
        f.controller.start()
        f.send(AutoResumeOverlayReturnController.Event.MANUAL)
        f.send(AutoResumeOverlayReturnController.Event.UNAVAILABLE)
        assertEquals(0, f.fallback)
        assertEquals(0, f.returned)
    }
}
