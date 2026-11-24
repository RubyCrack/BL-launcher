package com.ruben.launcherruby.ui.home.startup

import com.ruben.launcherruby.core.diagnostics.performance.StartupMapPhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeStagedStartupControllerTest {
    private class FatalStartupError : Error("fatal")

    @Test fun `progress flags stay false until their stages complete`() {
        val scheduler = FakeHomeStartupScheduler()
        val events = mutableListOf<String>()
        val controller = controller(scheduler, events)

        controller.onStarted()
        controller.onMapSubmitted()
        controller.onMapSignal(HomeSecondaryReleaseReason.MAP_CONFIGURED)

        assertFalse(controller.hasCompletedEssentials)
        assertFalse(controller.hasCompletedSecondary)
        assertFalse(controller.isSettled)

        scheduler.runNext(0)

        assertTrue(controller.hasCompletedEssentials)
        assertFalse(controller.hasCompletedSecondary)
        assertFalse(controller.isSettled)
    }

    @Test fun `secondary completion is exposed before startup settles`() {
        val scheduler = FakeHomeStartupScheduler()
        val events = mutableListOf<String>()
        val controller = controller(scheduler, events)

        controller.onStarted()
        controller.onMapSubmitted()
        controller.onMapSignal(HomeSecondaryReleaseReason.MAP_CONFIGURED)
        scheduler.runNext(0)
        scheduler.runNext(0)

        assertTrue(controller.hasCompletedEssentials)
        assertTrue(controller.hasCompletedSecondary)
        assertFalse(controller.isSettled)
    }

    @Test fun `runs stages in order with chained delays`() {
        val scheduler = FakeHomeStartupScheduler()
        val events = mutableListOf<String>()
        val controller = controller(scheduler, events)

        controller.onStarted()
        controller.onMapSubmitted()
        controller.onMapSignal(HomeSecondaryReleaseReason.MAP_CONFIGURED)
        scheduler.runNext(0)
        scheduler.runNext(0)
        scheduler.runNext(300)
        scheduler.runNext(300)

        assertEquals(
            listOf("essentials", "secondary:map_configured", "permissions", "decorative", "complete"),
            events
        )
        assertTrue(controller.isSettled)
    }

    @Test fun `timeout releases secondary once and late map callback is ignored`() {
        val scheduler = FakeHomeStartupScheduler()
        val events = mutableListOf<String>()
        val controller = controller(scheduler, events)

        controller.onStarted()
        controller.onMapSubmitted()
        scheduler.runNext(0)
        scheduler.runNext(900)
        scheduler.runNext(0)
        controller.onMapSignal(HomeSecondaryReleaseReason.MAP_CONFIGURED)

        assertEquals(1, events.count { it.startsWith("secondary:") })
        assertTrue(events.contains("secondary:timeout"))
    }

    @Test fun `stop cancels callbacks and start rearms only pending stage`() {
        val scheduler = FakeHomeStartupScheduler()
        val events = mutableListOf<String>()
        val controller = controller(scheduler, events)

        controller.onStarted()
        controller.onMapSubmitted()
        controller.onStopped()
        assertTrue(scheduler.tasks.isEmpty())

        controller.onStarted()
        scheduler.runNext(0)
        assertEquals(listOf("essentials"), events)
    }

    @Test fun `pause and resume preserve remaining chained delay`() {
        val scheduler = FakeHomeStartupScheduler()
        val events = mutableListOf<String>()
        val controller = controller(scheduler, events)

        controller.onStarted()
        controller.onResumed()
        controller.onMapSubmitted()
        controller.onMapSignal(HomeSecondaryReleaseReason.MAP_CONFIGURED)
        scheduler.runNext(0)
        scheduler.runNext(0)
        scheduler.advanceBy(120)
        controller.onPaused()
        assertTrue(scheduler.tasks.isEmpty())

        controller.onResumed()
        assertEquals(listOf(180L), scheduler.remainingDelays())
        scheduler.runNext(180)
        assertTrue(events.contains("permissions"))
    }

    @Test fun `stop and restart preserve remaining map timeout`() {
        val scheduler = FakeHomeStartupScheduler()
        val events = mutableListOf<String>()
        val controller = controller(scheduler, events)

        controller.onStarted()
        controller.onMapSubmitted()
        scheduler.runNext(0)
        scheduler.advanceBy(400)
        controller.onStopped()
        assertTrue(scheduler.tasks.isEmpty())

        controller.onStarted()
        assertEquals(listOf(500L), scheduler.remainingDelays())
        scheduler.runNext(500)
        scheduler.runNext(0)

        assertEquals(listOf("essentials", "secondary:timeout"), events)
    }

    @Test fun `stopped host does not execute a pending stage`() {
        val scheduler = FakeHomeStartupScheduler()
        val events = mutableListOf<String>()
        val controller = controller(scheduler, events, canRun = { false })

        controller.onStarted()
        controller.onMapSubmitted()
        scheduler.runNext(0)

        assertTrue(events.isEmpty())
    }

    @Test fun `destroy prevents pending callbacks`() {
        val scheduler = FakeHomeStartupScheduler()
        val events = mutableListOf<String>()
        val controller = controller(scheduler, events)

        controller.onStarted()
        controller.onMapSubmitted()
        controller.onDestroyed()

        assertTrue(scheduler.tasks.isEmpty())
        assertTrue(events.isEmpty())
    }

    @Test fun `stage failure is reported and later stages continue`() {
        val scheduler = FakeHomeStartupScheduler()
        val events = mutableListOf<String>()
        val failures = mutableListOf<HomeStartupStage>()
        val controller = controller(
            scheduler = scheduler,
            events = events,
            runEssentials = { throw IllegalStateException("test") },
            onStageFailed = { stage, _ -> failures += stage }
        )

        controller.onStarted()
        controller.onMapSubmitted()
        controller.onMapSignal(HomeSecondaryReleaseReason.MAP_UNAVAILABLE)
        scheduler.runNext(0)
        scheduler.runNext(0)

        assertEquals(listOf(HomeStartupStage.ESSENTIALS), failures)
        assertTrue(events.contains("secondary:map_unavailable"))
    }

    @Test fun `fatal stage error propagates without advancing startup`() {
        val scheduler = FakeHomeStartupScheduler()
        val events = mutableListOf<String>()
        val controller = controller(
            scheduler = scheduler,
            events = events,
            runEssentials = {
                events += "essentials"
                throw FatalStartupError()
            },
            onStageFailed = { _, _ ->
                error("fatal errors must not be reported as recoverable")
            }
        )

        controller.onStarted()
        controller.onMapSubmitted()

        try {
            scheduler.runNext(0)
            throw AssertionError("Expected FatalStartupError")
        } catch (_: FatalStartupError) {
            // Expected fatal propagation.
        }

        assertEquals(listOf("essentials"), events)
        assertFalse(controller.hasCompletedEssentials)
        assertFalse(controller.isSettled)
    }

    @Test fun `stale timeout before deadline cannot release secondary`() {
        val scheduler = FakeHomeStartupScheduler()
        val events = mutableListOf<String>()
        val controller = controller(scheduler, events)

        controller.onStarted()
        controller.onMapSubmitted()
        scheduler.runNext(0)
        scheduler.advanceBy(400)
        controller.onPaused()
        controller.onResumed()

        scheduler.runStaleAt(900)

        assertEquals(listOf("essentials"), events)
        assertEquals(listOf(500L), scheduler.remainingDelays())
        scheduler.runNext(500)
        scheduler.runNext(0)
        assertEquals(listOf("essentials", "secondary:timeout"), events)
    }

    @Test fun `stale stage callback after pause and rearm is ignored`() {
        val scheduler = FakeHomeStartupScheduler()
        val events = mutableListOf<String>()
        val controller = controller(scheduler, events)

        controller.onStarted()
        controller.onMapSubmitted()
        controller.onMapSignal(HomeSecondaryReleaseReason.MAP_CONFIGURED)
        scheduler.runNext(0)
        scheduler.runNext(0)
        controller.onPaused()
        controller.onResumed()

        scheduler.runStaleAt(300)

        assertEquals(listOf("essentials", "secondary:map_configured"), events)
        scheduler.runNext(300)
        assertEquals(
            listOf("essentials", "secondary:map_configured", "permissions"),
            events
        )
    }

    @Test fun `canRun false stale callback preserves rearmed delay`() {
        val scheduler = FakeHomeStartupScheduler()
        val events = mutableListOf<String>()
        var canRun = true
        val controller = controller(scheduler, events, canRun = { canRun })

        controller.onStarted()
        controller.onMapSubmitted()
        controller.onMapSignal(HomeSecondaryReleaseReason.MAP_CONFIGURED)
        scheduler.runNext(0)
        scheduler.runNext(0)
        scheduler.advanceBy(120)
        controller.onPaused()
        canRun = false
        controller.onResumed()

        scheduler.runStaleAt(300)

        assertEquals(listOf(180L), scheduler.remainingDelays())
        canRun = true
        controller.onResumed()
        assertEquals(listOf(180L), scheduler.remainingDelays())
        scheduler.runNext(180)
        assertTrue(events.contains("permissions"))
    }

    @Test fun `current delayed callback with canRun false rearms at its deadline once`() {
        val scheduler = FakeHomeStartupScheduler()
        val events = mutableListOf<String>()
        var canRun = true
        val controller = controller(scheduler, events, canRun = { canRun })

        controller.onStarted()
        controller.onMapSubmitted()
        controller.onMapSignal(HomeSecondaryReleaseReason.MAP_CONFIGURED)
        scheduler.runNext(0)
        scheduler.runNext(0)
        canRun = false

        scheduler.runNext(300)

        assertEquals(listOf("essentials", "secondary:map_configured"), events)
        assertTrue(scheduler.tasks.isEmpty())
        canRun = true
        controller.onResumed()
        controller.onResumed()
        assertEquals(listOf(0L), scheduler.remainingDelays())
        scheduler.runNext(0)

        assertEquals(1, events.count { it == "permissions" })
    }

    @Test fun `map signal before submission releases after essentials`() {
        val scheduler = FakeHomeStartupScheduler()
        val events = mutableListOf<String>()
        val controller = controller(scheduler, events)

        controller.onStarted()
        controller.onMapSignal(HomeSecondaryReleaseReason.MAP_CONFIGURED)
        controller.onMapSubmitted()
        scheduler.runNext(0)
        scheduler.runNext(0)

        assertEquals(listOf("essentials", "secondary:map_configured"), events)
    }

    @Test fun `duplicate decorative callbacks complete exactly once`() {
        val scheduler = FakeHomeStartupScheduler()
        val events = mutableListOf<String>()
        val controller = controller(scheduler, events)

        controller.onStarted()
        controller.onMapSubmitted()
        controller.onMapSignal(HomeSecondaryReleaseReason.MAP_CONFIGURED)
        scheduler.runNext(0)
        scheduler.runNext(0)
        scheduler.runNext(300)
        controller.onPaused()
        controller.onResumed()

        scheduler.runStaleAt(600)
        scheduler.runNext(300)

        assertEquals(1, events.count { it == "decorative" })
        assertEquals(1, events.count { it == "complete" })
        assertTrue(controller.isSettled)
    }

    @Test fun `completed startup remains settled after repeated lifecycle re-entry`() {
        val events = mutableListOf<String>()
        val scheduler = FakeHomeStartupScheduler()
        val controller = controller(scheduler, events)

        controller.onStarted()
        controller.onMapSubmitted()
        controller.onMapSignal(HomeSecondaryReleaseReason.MAP_CONFIGURED)
        scheduler.runAll()
        val completedEvents = events.toList()

        controller.onPaused()
        controller.onResumed()
        controller.onPaused()
        controller.onResumed()
        scheduler.runAll()

        assertTrue(controller.isSettled)
        assertEquals(completedEvents, events)
    }

    @Test fun `destroyed instance callbacks stay silent while recreated instance completes once`() {
        val scheduler = FakeHomeStartupScheduler()
        val destroyedEvents = mutableListOf<String>()
        val recreatedEvents = mutableListOf<String>()
        val destroyed = controller(scheduler, destroyedEvents)

        destroyed.onStarted()
        destroyed.onMapSubmitted()
        destroyed.onDestroyed()
        assertFalse(destroyed.hasCompletedEssentials)
        assertFalse(destroyed.hasCompletedSecondary)
        assertFalse(destroyed.isSettled)

        val recreated = controller(scheduler, recreatedEvents)
        recreated.onStarted()
        recreated.onMapSubmitted()
        recreated.onMapSignal(HomeSecondaryReleaseReason.MAP_CONFIGURED)

        scheduler.runRemovedCallbacks()
        assertFalse(destroyed.hasCompletedEssentials)
        assertFalse(destroyed.hasCompletedSecondary)
        assertFalse(destroyed.isSettled)
        scheduler.runNext(0)
        scheduler.runNext(0)
        scheduler.runNext(300)
        scheduler.runNext(300)

        assertTrue(destroyedEvents.isEmpty())
        assertEquals(
            listOf("essentials", "secondary:map_configured", "permissions", "decorative", "complete"),
            recreatedEvents
        )
        assertEquals(1, recreatedEvents.count { it == "complete" })
        assertTrue(recreated.isSettled)
        assertTrue(scheduler.isEmpty)
    }

    @Test fun `destroy during decorative stage skips completion callback`() {
        val scheduler = FakeHomeStartupScheduler()
        val events = mutableListOf<String>()
        lateinit var controller: HomeStagedStartupController
        controller = HomeStagedStartupController(
            scheduler = scheduler,
            canRun = { true },
            runEssentials = { events += "essentials" },
            runSecondary = { events += "secondary:${it.reportName}" },
            runPermissions = { events += "permissions" },
            runDecorative = {
                events += "decorative"
                controller.onDestroyed()
            },
            onStageFailed = { _, _ -> },
            onCompleted = { events += "complete" }
        )

        controller.onStarted()
        controller.onMapSubmitted()
        controller.onMapSignal(HomeSecondaryReleaseReason.MAP_CONFIGURED)
        scheduler.runAll()

        assertEquals(
            listOf("essentials", "secondary:map_configured", "permissions", "decorative"),
            events
        )
        assertFalse(controller.isSettled)
    }

    @Test fun `only terminal map startup states release secondary work`() {
        assertEquals(
            HomeSecondaryReleaseReason.MAP_CONFIGURED,
            HomeSecondaryReleaseReason.fromMapPhase(StartupMapPhase.MAP_READY_CONFIGURED)
        )
        assertEquals(
            HomeSecondaryReleaseReason.MAP_UNAVAILABLE,
            HomeSecondaryReleaseReason.fromMapPhase(StartupMapPhase.UNAVAILABLE)
        )
        assertEquals(
            HomeSecondaryReleaseReason.MAP_FAILED,
            HomeSecondaryReleaseReason.fromMapPhase(StartupMapPhase.FAILED)
        )
        assertNull(HomeSecondaryReleaseReason.fromMapPhase(StartupMapPhase.INFLATE_START))
        assertNull(HomeSecondaryReleaseReason.fromMapPhase(StartupMapPhase.MAP_LOADED))
    }

    private fun controller(
        scheduler: FakeHomeStartupScheduler,
        events: MutableList<String>,
        canRun: () -> Boolean = { true },
        runEssentials: () -> Unit = { events += "essentials" },
        onStageFailed: (HomeStartupStage, Throwable) -> Unit = { _, _ -> }
    ) = HomeStagedStartupController(
        scheduler = scheduler,
        canRun = canRun,
        runEssentials = runEssentials,
        runSecondary = { events += "secondary:${it.reportName}" },
        runPermissions = { events += "permissions" },
        runDecorative = { events += "decorative" },
        onStageFailed = onStageFailed,
        onCompleted = { events += "complete" }
    )
}

private class FakeHomeStartupScheduler : HomeStartupScheduler {
    data class Scheduled(val runnable: Runnable, val dueAtMs: Long)

    val tasks = mutableListOf<Scheduled>()
    private val staleTasks = mutableListOf<Scheduled>()
    private var clockMs = 0L
    val isEmpty: Boolean
        get() = tasks.isEmpty() && staleTasks.isEmpty()

    override fun postOnAnimation(runnable: Runnable, delayMs: Long) {
        tasks += Scheduled(runnable, clockMs + delayMs)
    }

    override fun remove(runnable: Runnable) {
        tasks.filterTo(staleTasks) { it.runnable === runnable }
        tasks.removeAll { it.runnable === runnable }
    }

    override fun nowMs(): Long = clockMs

    fun advanceBy(delayMs: Long) {
        clockMs += delayMs
    }

    fun remainingDelays(): List<Long> = tasks.map { it.dueAtMs - clockMs }.sorted()

    fun runNext(delayMs: Long) {
        val dueAtMs = clockMs + delayMs
        val index = tasks.indexOfFirst { it.dueAtMs == dueAtMs }
        check(index >= 0) { "No task due at $dueAtMs; tasks=$tasks" }
        val task = tasks.removeAt(index)
        clockMs = task.dueAtMs
        task.runnable.run()
    }

    fun runAll() {
        while (tasks.isNotEmpty()) {
            runNext(tasks.minOf { it.dueAtMs } - clockMs)
        }
    }

    fun runStaleAt(dueAtMs: Long) {
        val index = staleTasks.indexOfFirst { it.dueAtMs == dueAtMs }
        check(index >= 0) { "No stale task due at $dueAtMs; staleTasks=$staleTasks" }
        staleTasks.removeAt(index).runnable.run()
    }

    fun runRemovedCallbacks() {
        val removed = staleTasks.toList()
        staleTasks.clear()
        removed.forEach { it.runnable.run() }
    }
}
