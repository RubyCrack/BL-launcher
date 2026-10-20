package com.ruben.launcherruby.ui.home.music

import com.ruben.launcherruby.core.thermal.ThermalLevel
import com.ruben.launcherruby.features.music.MusicManager
import com.ruben.launcherruby.features.music.MusicArtworkPublication
import com.ruben.launcherruby.features.music.queue.NextTrack
import com.ruben.launcherruby.ui.activities.HomeActivity
import com.ruben.launcherruby.ui.home.HomeViewModel
import com.ruben.launcherruby.ui.home.HomeViews
import com.ruben.launcherruby.ui.home.startup.HomeAutoLaunchController
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.StateFlow
import org.junit.Assert.*
import org.junit.Test
import sun.misc.Unsafe

class HomeMediaCoordinatorTest {
    @Test fun attachIsLazyAndCannotReplaceOrReuseTheHost() {
        val fixture = fixture()
        val coordinator = HomeMediaCoordinator()
        coordinator.attach(fixture.home)
        coordinator.attach(fixture.home)
        assertSame(fixture.home, field(coordinator, "activity"))
        assertSame(fixture.views, field(coordinator, "viewRefs"))
        controllerFields(coordinator).forEach { assertNull(it, field(coordinator, it)) }
        assertThrows(IllegalStateException::class.java) { coordinator.attach(fixture().home) }
        coordinator.detach()
        assertDetached(coordinator)
        assertThrows(IllegalStateException::class.java) { coordinator.attach(fixture.home) }
    }

    @Test fun attachKeepsTheOutputAndDetachClearsItOnce() {
        val fixture = fixture()
        var cleared = 0
        val output = HomeMediaCoordinator.Output(clearCruiseListener = { cleared++ })
        val coordinator = HomeMediaCoordinator().apply { attach(fixture.home, output) }
        assertSame(output, field(coordinator, "output"))
        coordinator.detach()
        coordinator.detach()
        assertEquals(1, cleared)
        assertDetached(coordinator)
        assertTrue(fixture.managerScope.isActive)
        fixture.managerScope.cancel()
    }

    @Test fun failingCruiseCleanupStillDropsOutputViewsAndHost() {
        val fixture = fixture()
        val failure = IllegalStateException("cruise")
        val coordinator = HomeMediaCoordinator().apply {
            attach(fixture.home, HomeMediaCoordinator.Output(clearCruiseListener = { throw failure }))
        }
        assertSame(failure, assertThrows(IllegalStateException::class.java) { coordinator.detach() })
        assertDetached(coordinator)
        assertTrue(fixture.managerScope.isActive)
        fixture.managerScope.cancel()
    }

    @Test fun defaultOutputDoesNotEnableMotionOrAssumeAnotherPresentation() {
        val output = HomeMediaCoordinator.Output()
        assertNull(output.dashboardType())
        assertFalse(output.startupMotionAllowed())
        assertFalse(output.transitionMotionAllowed())
        assertFalse(output.classicPresentation())
        assertNull(output.artworkAccent())
        assertEquals(ThermalLevel.NORMAL, output.thermalLevel())
        assertFalse(output.motionSuppressedBySpeed())
    }

    @Test fun detachCancelsRealObserversWithoutCancellingTheParentOrManager() {
        val fixture = fixture()
        val parentJob = Job()
        val scope = CoroutineScope(parentJob + Dispatchers.Unconfined)
        val music = TrackedState(MusicManager.MusicState())
        val next = TrackedState<NextTrack?>(null)
        val artwork = TrackedState(MusicArtworkPublication())
        setField(fixture.manager, "state", music)
        setField(fixture.manager, "nextTrack", next)
        setField(fixture.manager, "artworkPublicationFlow", artwork)
        val coordinator = HomeMediaCoordinator().apply { attach(fixture.home) }
        try {
            repeat(2) {
                coordinator.observeMusic(scope)
                coordinator.observeNextTrack(scope)
                coordinator.observeArtwork(scope)
            }
            assertEquals(listOf(1, 1, 1), listOf(music.subscribers, next.subscribers, artwork.subscribers))
            val jobs = observerFields.map { field(coordinator, it) as Job }
            jobs.forEach { it.invokeOnCompletion { assertNull(field(coordinator, "activity")) } }

            coordinator.detach()
            assertEquals(listOf(0, 0, 0), listOf(music.subscribers, next.subscribers, artwork.subscribers))
            jobs.forEach { assertTrue(it.isCancelled) }
            assertTrue(parentJob.isActive)
            assertTrue(fixture.managerScope.isActive)
            assertEquals(7L, fixture.generation.get())
            assertDetached(coordinator)
            coordinator.detach()
        } finally {
            scope.cancel()
            fixture.managerScope.cancel()
        }
    }

    @Test fun detachDisconnectsItsCallbacksAndLeavesTheRetainedManagerAlive() {
        val fixture = fixture()
        val coordinator = HomeMediaCoordinator().apply { attach(fixture.home); bindManagerCallbacks() }
        assertNotNull(fixture.manager.onAutoResumeReady)
        assertNotNull(fixture.manager.onMusicAppOpening)
        coordinator.detach()
        assertNull(fixture.manager.onAutoResumeReady)
        assertNull(fixture.manager.onMusicAppOpening)
        assertTrue(fixture.managerScope.isActive)
        assertEquals(7L, fixture.generation.get())
        assertDetached(coordinator)
        fixture.managerScope.cancel()
    }

    @Test fun oldHomeDetachDoesNotClearCallbacksReplacedByTheNextHome() {
        val fixture = fixture()
        val coordinator = HomeMediaCoordinator().apply { attach(fixture.home); bindManagerCallbacks() }
        val nextResume: (String) -> Unit = {}
        val nextOpening: (String) -> Unit = {}
        fixture.manager.onAutoResumeReady = nextResume
        fixture.manager.onMusicAppOpening = nextOpening
        coordinator.detach()
        assertSame(nextResume, fixture.manager.onAutoResumeReady)
        assertSame(nextOpening, fixture.manager.onMusicAppOpening)
        assertDetached(coordinator)
        fixture.managerScope.cancel()
    }

    @Test fun detachIsTerminalAndLatePresentationCreatesNoControllers() {
        val coordinator = HomeMediaCoordinator()
        coordinator.detach()
        coordinator.onMusicStateChanged(MusicManager.MusicState())
        coordinator.onNextTrackChanged(null)
        coordinator.updateMiniEqualizerMotion()
        coordinator.detach()
        assertDetached(coordinator)
    }

    private fun assertDetached(coordinator: HomeMediaCoordinator) {
        listOf("activity", "viewRefs", "output", "callbackManager", "autoResumeCallback", "appOpeningCallback",
            "controlsLayoutView").plus(observerFields).plus(controllerFields(coordinator)).forEach {
            assertNull(it, field(coordinator, it))
        }
        assertFalse(coordinator.hostResumed)
        assertTrue((field(coordinator, "layoutCallbacks") as List<*>).isEmpty())
    }

    private fun controllerFields(coordinator: HomeMediaCoordinator) = coordinator.javaClass.declaredFields
        .filter { it.name.endsWith("ControllerRef") || it.name.endsWith("CoordinatorRef") || it.name == "spotifyLibraryModelRef" }
        .map { it.name }

    private data class Fixture(
        val home: HomeActivity,
        val views: HomeViews,
        val manager: MusicManager,
        val managerScope: CoroutineScope,
        val generation: AtomicLong
    )

    private fun fixture(): Fixture {
        // Only Android constructors are bypassed; attach, subscriptions and detach are production code.
        val home = allocate<HomeActivity>()
        val views = HomeViews()
        val manager = allocate<MusicManager>()
        val model = allocate<HomeViewModel>()
        val scope = CoroutineScope(Job() + Dispatchers.Unconfined)
        val generation = AtomicLong(7L)
        setField(home, "views", views)
        setField(model, "musicManager", manager)
        setField(home, "viewModel\$delegate", lazyOf(model))
        setField(home, "autoLaunchDelegate", lazyOf(allocate<HomeAutoLaunchController>()))
        setField(manager, "scope", scope)
        setField(manager, "lifecycleGeneration", generation)
        return Fixture(home, views, manager, scope, generation)
    }

    @OptIn(InternalCoroutinesApi::class)
    private class TrackedState<T>(override val value: T) : StateFlow<T> {
        var subscribers = 0
        override val replayCache get() = listOf(value)
        override suspend fun collect(collector: FlowCollector<T>): Nothing {
            subscribers++
            try { awaitCancellation() } finally { subscribers-- }
        }
    }

    private fun field(target: Any, name: String): Any? =
        target.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(target)

    private fun setField(target: Any, name: String, value: Any) =
        target.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(target, value)

    private inline fun <reified T> allocate(): T = unsafe.allocateInstance(T::class.java) as T

    private companion object {
        val observerFields = listOf("musicObserver", "nextTrackObserver", "artworkObserver")
        val unsafe = Unsafe::class.java.getDeclaredField("theUnsafe").let {
            it.isAccessible = true
            it.get(null) as Unsafe
        }
    }
}
