package com.ruben.launcherruby.ui.home.startup

import com.ruben.launcherruby.ui.home.startup.AutoResumeOverlayReturnController.Event
import com.ruben.launcherruby.ui.home.startup.overlay.AutoResumeCountdownController
import com.ruben.launcherruby.ui.home.startup.overlay.AutoResumeCountdownController.Phase
import org.junit.Assert.*
import org.junit.Test

class AutoResumeCountdownControllerTest {
    private val renders = mutableListOf<AutoResumeCountdownController.State>()
    private val events = mutableListOf<Event>()
    private val controller = AutoResumeCountdownController(renders::add, events::add)

    @Test fun startupDurationsKeepTheirOwnSecondsAndProgress() {
        for (duration in listOf(30_000L, 60_000L)) {
            val session = controller.start(duration)
            assertEquals(duration / 1000L, controller.state.seconds)
            assertEquals(100, controller.state.progress)
            controller.tick(session, duration / 2)
            assertEquals(duration / 2000L, controller.state.seconds)
            assertEquals(50, controller.state.progress)
            assertTrue(events.isEmpty())
        }
    }

    @Test fun selectionAfterStartupReturnsToFiveSecondsAndRejectsTheOldTimer() {
        val old = controller.start(60_000L)
        val selection = controller.start()
        controller.tick(old, 30_000L)
        controller.finish(old)
        assertEquals(5L, controller.state.seconds)
        assertTrue(events.isEmpty())
        controller.tick(selection, 2_500L)
        assertEquals(3L, controller.state.seconds)
        assertEquals(60, controller.state.progress)
    }

    @Test fun invalidDurationsCannotReplaceAnActiveCountdown() {
        controller.start()
        for (duration in listOf(0L, -1L)) {
            assertThrows(IllegalArgumentException::class.java) { controller.start(duration) }
        }
        assertEquals(Phase.COUNTING, controller.state.phase)
        assertEquals(5L, controller.state.seconds)
    }

    @Test fun fiveSecondsFinishWithOneReturnEvenWhenDestroyed() {
        val session = controller.start()
        assertEquals(5L, controller.state.seconds)
        assertEquals(5_000L, AutoResumeCountdownController.DURATION_MS)
        for (remaining in listOf(4_000L, 3_000L, 2_000L, 1_000L)) controller.tick(session, remaining)
        assertEquals(1L, controller.state.seconds)
        assertEquals(20, controller.state.progress)
        assertTrue(events.isEmpty())
        controller.finish(session)
        controller.finish(session)
        controller.cancel()
        controller.destroy()
        assertEquals(listOf(Event.RETURN), events)
    }

    @Test fun returnNowLeavesImmediatelyAndIgnoresLateTimerCallbacks() {
        val session = controller.start(30_000L)
        controller.returnNow()
        controller.tick(session, 29_000L)
        controller.finish(session)
        controller.returnNow()
        controller.destroy()
        assertEquals(Phase.FINISHED, controller.state.phase)
        assertEquals(listOf(Event.MANUAL, Event.RETURN), events)
    }

    @Test fun returnNowWorksAfterChoosingToStay() {
        controller.start(60_000L)
        controller.click()
        controller.returnNow()
        assertEquals(listOf(Event.MANUAL, Event.RETURN), events)
    }

    @Test fun stayCancelsAutomaticReturnAndSecondTapReturnsManually() {
        val session = controller.start()
        controller.click()
        controller.tick(session, 1_000L)
        controller.finish(session)
        assertEquals(Phase.MANUAL, controller.state.phase)
        assertEquals(listOf(Event.MANUAL), events)
        controller.click()
        controller.click()
        controller.destroy()
        assertEquals(listOf(Event.MANUAL, Event.RETURN), events)
    }

    @Test fun restartingRejectsOldTimerCallbacks() {
        val old = controller.start()
        controller.click()
        val replacement = controller.start()
        controller.tick(old, 1_000L)
        controller.finish(old)
        assertEquals(5L, controller.state.seconds)
        assertEquals(Phase.COUNTING, controller.state.phase)
        controller.tick(replacement, 2_000L)
        assertEquals(2L, controller.state.seconds)
        controller.finish(replacement)
        assertEquals(listOf(Event.MANUAL, Event.RETURN), events)
    }

    @Test fun homeButtonSendsCancellationOnce() {
        val session = controller.start()
        controller.cancel()
        controller.finish(session)
        controller.destroy()
        assertEquals(listOf(Event.CANCELLED), events)
    }

    @Test fun losingWindowInManualModeKeepsManualEventBeforeUnavailable() {
        controller.start()
        controller.click()
        controller.destroy()
        controller.destroy()
        assertEquals(listOf(Event.MANUAL, Event.UNAVAILABLE), events)
    }

    @Test fun failingToShowBeforeTimerStartsReportsUnavailableOnce() {
        controller.unavailable()
        controller.destroy()
        assertEquals(listOf(Event.UNAVAILABLE), events)
    }

    @Test fun identicalTicksDoNotRenderAgainAndRemainingTimeIsBounded() {
        val session = controller.start()
        controller.tick(session, 5_000L)
        controller.tick(session, 6_000L)
        assertEquals(1, renders.size)
        controller.tick(session, 3_001L)
        assertEquals(4L, controller.state.seconds)
        controller.tick(session, -1L)
        assertEquals(0L, controller.state.seconds)
        assertEquals(0, controller.state.progress)
    }
}
