package com.ruben.launcherruby.ui.home.music

import android.app.Application
import android.view.View
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.thermal.ThermalLevel
import com.ruben.launcherruby.features.music.MusicManager
import com.ruben.launcherruby.features.music.MusicArtworkPublication
import com.ruben.launcherruby.features.music.policy.PlaybackStatus
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
import com.ruben.launcherruby.ui.activities.HomeActivity
import com.ruben.launcherruby.ui.home.HomeViewModel
import com.ruben.launcherruby.ui.home.HomeViews
import com.ruben.launcherruby.ui.home.startup.HomeAutoLaunchController
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.spyk
import io.mockk.unmockkObject
import io.mockk.verify
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class HomeMediaCoordinatorTest {
    @Test fun controlsLayoutLogCoalescesWithinTheSessionAndCancelsOnDetach() {
        val fixture = fixture()
        val view = mockk<View>(relaxed = true)
        val callbacks = mutableListOf<Runnable>()
        val cancelled = mutableListOf<Runnable>()
        every { view.post(capture(callbacks)) } returns true
        every { view.removeCallbacks(capture(cancelled)) } returns true
        fixture.views.controlsLayout = view
        val coordinator = HomeMediaCoordinator().apply { attach(fixture.home) }
        val schedule = HomeMediaCoordinator::class.java.getDeclaredMethod("registrarPosicionControles").apply {
            isAccessible = true
        }
        mockkObject(CanBusDiagnosticLogger)
        try {
            every { CanBusDiagnosticLogger.isAcceptingEvents } returns true
            every { CanBusDiagnosticLogger.activeSessionToken } returns 1L
            schedule.invoke(coordinator)
            schedule.invoke(coordinator)
            assertEquals(1, callbacks.size)
            every { CanBusDiagnosticLogger.activeSessionToken } returns 2L
            schedule.invoke(coordinator)
            assertEquals(2, callbacks.size)
            assertSame(callbacks.first(), cancelled.single())
            coordinator.detach()
            assertEquals(2, cancelled.size)
            assertSame(callbacks.last(), cancelled.last())
        } finally {
            coordinator.detach()
            unmockkObject(CanBusDiagnosticLogger)
            fixture.managerScope.cancel()
        }
    }

    @Test fun artworkUpdatesOnlyWhileHomeOrFreeformIsVisible() {
        val fixture = fixture()
        val scope = CoroutineScope(Job() + Dispatchers.Unconfined)
        val publications = MutableStateFlow(MusicArtworkPublication())
        setField(fixture.manager, "artworkPublicationFlow", publications)
        val art = mockk<HomeAlbumArtController>(relaxed = true)
        val coordinator = spyk(HomeMediaCoordinator()).apply { attach(fixture.home) }
        every { coordinator.onMusicStateChanged(any()) } returns Unit
        setField(coordinator, "albumArtControllerRef", art)
        try {
            coordinator.observeArtwork(scope)
            verify(exactly = 0) { art.onMusicPublication(any()) }
            coordinator.setPresentationVisibility(hostResumed = false, visibleFreeformMusic = true)
            verify(exactly = 1) { art.onMusicPublication(any()) }
            publications.value = publications.value.copy(state = MusicManager.MusicState(titulo = "Visible"))
            verify(exactly = 1) { art.onMusicPublication(publications.value) }
            verify(exactly = 2) { art.onMusicPublication(any()) }
            // Staying visible across RESUMED <-> FREEFORM must not trigger a redundant catch-up refresh.
            coordinator.setPresentationVisibility(hostResumed = true, visibleFreeformMusic = false)
            verify(exactly = 2) { art.onMusicPublication(any()) }
            coordinator.setPresentationVisibility(hostResumed = false, visibleFreeformMusic = false)
            publications.value = publications.value.copy(state = MusicManager.MusicState(titulo = "Hidden"))
            verify(exactly = 2) { art.onMusicPublication(any()) }
            coordinator.setPresentationVisibility(hostResumed = true, visibleFreeformMusic = false)
            verify(exactly = 1) { art.onMusicPublication(publications.value) }
            verify(exactly = 3) { art.onMusicPublication(any()) }
        } finally {
            coordinator.detach()
            scope.cancel()
            fixture.managerScope.cancel()
        }
    }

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
        val artwork = TrackedState(MusicArtworkPublication())
        setField(fixture.manager, "state", music)
        setField(fixture.manager, "artworkPublicationFlow", artwork)
        val coordinator = HomeMediaCoordinator().apply { attach(fixture.home) }
        try {
            repeat(2) {
                coordinator.observeMusic(scope)
                coordinator.observeArtwork(scope)
            }
            assertEquals(listOf(1, 1), listOf(music.subscribers, artwork.subscribers))
            val jobs = observerFields.map { field(coordinator, it) as Job }
            jobs.forEach { it.invokeOnCompletion { assertNull(field(coordinator, "activity")) } }

            coordinator.detach()
            assertEquals(listOf(0, 0), listOf(music.subscribers, artwork.subscribers))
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
        coordinator.updateMiniEqualizerMotion()
        coordinator.detach()
        assertDetached(coordinator)
    }

    @Test fun trimArtworkMemoryIfInitializedDoesNotCreateControllerWhenMissing() {
        val fixture = fixture()
        val coordinator = HomeMediaCoordinator().apply { attach(fixture.home) }
        coordinator.onArtworkUiHidden()
        coordinator.trimArtworkMemoryIfInitialized(lowMemory = false)
        coordinator.trimArtworkMemoryIfInitialized(lowMemory = true)
        assertNull(field(coordinator, "albumArtControllerRef"))

        val albumArt = mockk<HomeAlbumArtController>(relaxed = true)
        setField(coordinator, "albumArtControllerRef", albumArt)
        coordinator.onArtworkUiHidden()
        coordinator.trimArtworkMemoryIfInitialized(lowMemory = false)
        coordinator.trimArtworkMemoryIfInitialized(lowMemory = true)
        io.mockk.verify(exactly = 1) { albumArt.onUiHidden() }
        io.mockk.verify(exactly = 1) { albumArt.onTrimMemory() }
        io.mockk.verify(exactly = 1) { albumArt.onLowMemory() }
        coordinator.detach()
        fixture.managerScope.cancel()
    }

    @Test fun widgetClickShortCircuitsNotificationPermissionWhenMediaIsActive() {
        val context = RuntimeEnvironment.getApplication()
        val views = HomeViews().apply { musicWidget = android.view.View(context) }
        val spiedManager = spyk(MusicManager(context, ProfilePrefsManager(context)))
        val state = MutableStateFlow(
            MusicManager.MusicState(
                paqueteApp = "com.spotify.music",
                playbackStatus = PlaybackStatus.PLAYING
            )
        )
        every { spiedManager.state } returns state
        every { spiedManager.tienePermisoNotificaciones() } returns false
        every { spiedManager.esRadioActiva() } returns false
        val model = mockk<HomeViewModel>(relaxed = true) {
            every { musicManager } returns spiedManager
        }
        val home = mockk<HomeActivity>(relaxed = true) {
            every { this@mockk.views } returns views
            every { viewModel } returns model
        }
        val coordinator = HomeMediaCoordinator().apply { attach(home); bindWidgetAccess() }
        try {
            views.musicWidget!!.performClick()
            verify(exactly = 0) { spiedManager.tienePermisoNotificaciones() }

            state.value = MusicManager.MusicState()
            views.musicWidget!!.performClick()
            verify(exactly = 1) { spiedManager.tienePermisoNotificaciones() }
        } finally {
            coordinator.detach()
            spiedManager.liberar()
        }
    }

    private fun assertDetached(coordinator: HomeMediaCoordinator) {
        listOf("activity", "viewRefs", "output", "callbackManager", "autoResumeCallback", "appOpeningCallback",
            "pendingControlsLayout").plus(observerFields).plus(controllerFields(coordinator)).forEach {
            assertNull(it, field(coordinator, it))
        }
        assertFalse(coordinator.hostResumed)
        assertEquals(false, field(coordinator, "observingAnimatorScale"))
    }

    @Test fun animatorScaleObserverRespectsLifecycleAndPowerAndStopsTextOnHide() {
        val context = RuntimeEnvironment.getApplication()
        val home = mockk<HomeActivity>(relaxed = true) {
            every { applicationContext } returns context
            every { contentResolver } returns context.contentResolver
        }
        val coordinator = HomeMediaCoordinator().apply { attach(home) }
        var bgUpdates = 0
        setField(coordinator, "output", HomeMediaCoordinator.Output(updateAnimatedBackground = { bgUpdates++ }))
        val powerField = com.ruben.launcherruby.utils.JancarMcuEventMonitor::class.java
            .getDeclaredField("_state").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val power = powerField.get(com.ruben.launcherruby.utils.JancarMcuEventMonitor)
            as MutableStateFlow<com.ruben.launcherruby.utils.McuState>
        val previousPower = power.value
        val scaleUri = android.provider.Settings.Global.getUriFor(android.provider.Settings.Global.ANIMATOR_DURATION_SCALE)
        val looper = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
        try {
            coordinator.startAnimatorScaleObserver()
            coordinator.startAnimatorScaleObserver()
            assertEquals(true, field(coordinator, "observingAnimatorScale"))

            // Inactive / ACC_OFF must ignore changes.
            context.contentResolver.notifyChange(scaleUri, null)
            looper.idleFor(500, java.util.concurrent.TimeUnit.MILLISECONDS)
            assertEquals(0, bgUpdates)
            coordinator.setPresentationVisibility(hostResumed = true, visibleFreeformMusic = false)
            power.value = previousPower.copy(powerAwake = false, accActive = false)
            context.contentResolver.notifyChange(scaleUri, null)
            looper.idleFor(500, java.util.concurrent.TimeUnit.MILLISECONDS)
            assertEquals(0, bgUpdates)

            // Active + awake runs immediately and schedules one delayed retry.
            power.value = previousPower.copy(powerAwake = true, accActive = true)
            context.contentResolver.notifyChange(scaleUri, null)
            looper.idle()
            assertEquals(1, bgUpdates)
            looper.idleFor(500, java.util.concurrent.TimeUnit.MILLISECONDS)
            assertEquals(2, bgUpdates)

            val text = mockk<HomeMusicTextController>(relaxed = true)
            val art = mockk<HomeAlbumArtController>(relaxed = true)
            setField(coordinator, "musicTextControllerRef", text)
            setField(coordinator, "albumArtControllerRef", art)
            coordinator.onMusicVisibilityChanged()
            verify(exactly = 1) { art.onBackdropHostVisibilityChanged() }
            verify(exactly = 1) { text.onStop() }

            coordinator.stopAnimatorScaleObserver()
            assertEquals(false, field(coordinator, "observingAnimatorScale"))
            context.contentResolver.notifyChange(scaleUri, null)
            looper.idleFor(500, java.util.concurrent.TimeUnit.MILLISECONDS)
            assertEquals(2, bgUpdates)
            coordinator.detach()
            assertEquals(false, field(coordinator, "observingAnimatorScale"))
        } finally {
            power.value = previousPower
            coordinator.detach()
        }
    }

    @Test fun hidingMusicForCallDismissesOverlaysOnlyWhileHidden() {
        val fixture = fixture()
        val widget = View(RuntimeEnvironment.getApplication())
        fixture.views.musicWidget = widget
        val coordinator = HomeMediaCoordinator()
        coordinator.attach(fixture.home)
        val library = mockk<HomeSpotifyLibraryController>(relaxed = true)
        val selector = mockk<HomeMusicAppSelectorController>(relaxed = true)
        try {
            setField(coordinator, "spotifyLibraryControllerRef", library)
            setField(coordinator, "musicAppSelectorControllerRef", selector)
            widget.visibility = View.GONE
            coordinator.onMusicVisibilityChanged()
            verify(exactly = 1) { library.onPause() }
            verify(exactly = 1) { selector.dismiss() }

            widget.visibility = View.VISIBLE
            coordinator.onMusicVisibilityChanged()
            verify(exactly = 1) { library.onPause() }
            verify(exactly = 1) { selector.dismiss() }
            verify(exactly = 0) { selector.destroy() }
        } finally {
            coordinator.detach()
        }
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
        val context = RuntimeEnvironment.getApplication()
        val views = HomeViews()
        val manager = MusicManager(context, ProfilePrefsManager(context))
        val autoLaunch = mockk<HomeAutoLaunchController>(relaxed = true)
        val model = mockk<HomeViewModel>(relaxed = true) {
            every { musicManager } returns manager
        }
        val home = mockk<HomeActivity>(relaxed = true) {
            every { this@mockk.views } returns views
            every { viewModel } returns model
            every { autoLaunchController } returns autoLaunch
        }
        val scope = CoroutineScope(Job() + Dispatchers.Unconfined)
        val generation = AtomicLong(7L)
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

    private companion object {
        val observerFields = listOf("musicObserver", "artworkObserver")
    }
}
