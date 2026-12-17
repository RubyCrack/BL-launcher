package com.ruben.launcherruby.ui.home.dashboard

import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.lifecycleScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.viewbinding.ViewBinding
import com.ruben.launcherruby.R
import com.ruben.launcherruby.databinding.ActivityHomeBinding
import com.ruben.launcherruby.databinding.ActivityHomeCardBinding
import com.ruben.launcherruby.databinding.ActivityHomePerformanceBinding
import com.ruben.launcherruby.ui.activities.HomeActivity
import com.ruben.launcherruby.ui.home.telemetry.TripComputer
import com.ruben.launcherruby.ui.views.CircularGaugeView
import kotlinx.coroutines.cancel
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HomeDashboardCoordinatorRuntimeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test fun detachDropsEveryDashboardViewAndStopsMotionInAllLayouts() = instrumentation.runOnMainSync {
        val context = ContextThemeWrapper(instrumentation.targetContext, R.style.Theme_LauncherRuby)
        val inflater = LayoutInflater.from(context)
        val owner = object : LifecycleOwner {
            private val registry = LifecycleRegistry(this)
            override val lifecycle: Lifecycle get() = registry
        }
        try {
            listOf("Classic", "Card", "Performance").forEach { type ->
                val home = HomeActivity()
                val views = home.views
                val coordinator = home.dashboardCoordinator.apply {
                    attach(home, HomeDashboardCoordinator.Output(onDetach = {
                        home.telemetryCoordinator.detach()
                        home.mediaCoordinator.detach()
                    }))
                }
                home.telemetryCoordinator.attach(home)
                home.mediaCoordinator.attach(home)
                val binding: ViewBinding = when (type) {
                    "Classic" -> ActivityHomeBinding.inflate(inflater)
                    "Card" -> ActivityHomeCardBinding.inflate(inflater)
                    else -> ActivityHomePerformanceBinding.inflate(inflater)
                }
                val presentation: HomeDashboardPresentation = when (binding) {
                    is ActivityHomeBinding -> HomeClassicDashboardController(context, owner.lifecycleScope, binding, views) {}
                    is ActivityHomeCardBinding -> HomeCardDashboardController(binding, views, {}, {}, {}, {}, {})
                    is ActivityHomePerformanceBinding -> HomePerformanceDashboardController(binding, views, TripComputer())
                    else -> error(type)
                }
                when (presentation) {
                    is HomeClassicDashboardController -> {
                        presentation.bindShell()
                        assertNull(views.phoneWidget)
                        assertNull(binding.root.findViewById<View>(R.id.phoneWidget))
                        presentation.bindPhoneWidget()
                        val phone = requireNotNull(views.phoneWidget)
                        assertEquals(View.GONE, phone.visibility)
                        presentation.bindPhoneWidget()
                        assertSame(phone, views.phoneWidget)
                    }
                    is HomeCardDashboardController -> presentation.bindShell()
                    is HomePerformanceDashboardController -> presentation.bindShell()
                }
                var destructions = 0
                val tracked = object : HomeDashboardPresentation by presentation {
                    override fun destroy() { destructions++; presentation.destroy() }
                }
                assertEquals(type.lowercase(), tracked.dashboardType)
                assertEquals(if (type == "Card") "dashboard" else type.lowercase(), tracked.frameSection)
                setField(coordinator, "activeDashboard", tracked)
                val descendants = descendants(binding.root)
                descendants.forEach { it.setOnClickListener {}; it.isSelected = true }
                views.tachoViewCard?.setMotionActive(true)
                descendants.filterIsInstance<CircularGaugeView>().forEach {
                    it.javaClass.getDeclaredMethod("runCalibration").apply { isAccessible = true }.invoke(it)
                }
                coordinator.prepareDestroy()
                coordinator.prepareDestroy()
                assertEquals(1, destructions)
                assertSame(binding.root, coordinator.activeRoot())
                coordinator.detach()
                assertEquals(1, destructions)
                assertNull(field(home.telemetryCoordinator, "activity"))
                assertNull(field(home.mediaCoordinator, "activity"))
                home.mediaCoordinator.onMusicStateChanged(com.ruben.launcherruby.features.music.MusicManager.MusicState())
                assertNull(field(coordinator, "activity"))
                assertNull(field(coordinator, "viewRefs"))
                assertNull(field(coordinator, "activeDashboard"))
                descendants.forEach {
                    assertFalse("$type listener ${it.id}", it.hasOnClickListeners())
                    assertFalse("$type marquee ${it.id}", it.isSelected)
                }
                descendants.filterIsInstance<CircularGaugeView>().forEach {
                    assertFalse(field(it, "isCalibrating") as Boolean)
                    assertFalse((field(it, "calibrationAnimator") as android.animation.ValueAnimator).isRunning)
                }
                // Music fields are released by their own coordinator; every remaining View belongs to Dashboard.
                views.javaClass.declaredFields.filter { View::class.java.isAssignableFrom(it.type) }
                    .filterNot { it.name in musicFields }.forEach {
                        it.isAccessible = true
                        assertNull("$type ${it.name}", it.get(views))
                    }
                coordinator.detach()
            }
        } finally { owner.lifecycleScope.cancel() }
    }

    @Test fun detachBeforeFirstFrameRemovesMapAndBackgroundWorkFromLiveDecor() {
        androidx.test.core.app.ActivityScenario.launch(com.ruben.launcherruby.testing.MapSettingsTestActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val home = HomeActivity()
                android.content.ContextWrapper::class.java.getDeclaredField("mBase").apply {
                    isAccessible = true
                    set(home, activity)
                }
                android.app.Activity::class.java.getDeclaredField("mWindow").apply {
                    isAccessible = true
                    set(home, activity.window)
                }
                val mapOwner = com.ruben.launcherruby.ui.home.map.HomeMapPresentationController()
                val binding = ActivityHomeCardBinding.inflate(activity.layoutInflater)
                mapOwner.attach(home, binding.root, "card", true,
                    inflateCardMap = { false }, onPanelBound = {}, onMapSubmitted = {},
                    onPhase = { _, _ -> }, onInitialized = {}, motionAllowed = { false },
                    thermalLevel = { com.ruben.launcherruby.core.thermal.ThermalLevel.NORMAL },
                    radarRecords = { emptyList() }, applyMotion = {})
                mapOwner.scheduleAfterFirstFrame(null)
                val firstListener = field(mapOwner, "mapPreDraw")
                mapOwner.scheduleAfterFirstFrame(null)
                assertSame(firstListener, field(mapOwner, "mapPreDraw"))
                assertNotNull(field(mapOwner, "mapPreDraw"))
                assertNotNull(field(mapOwner, "backgroundPreDraw"))
                val map = field(mapOwner, "mapInitializationRunnable") as Runnable
                val post = field(mapOwner, "postMapStartupRunnable") as Runnable
                activity.window.decorView.post(map)
                activity.window.decorView.post(post)
                mapOwner.detach()
                activity.window.decorView.viewTreeObserver.dispatchOnPreDraw()
                map.run()
                post.run()
                listOf("mapPreDraw", "backgroundPreDraw", "pendingSavedState", "manager", "root", "activity",
                    "lastRealPosition", "mapStartupJob", "sdkPreparation",
                    "inflateCardMap", "onPanelBound", "onMapSubmitted", "onPhase", "onInitialized",
                    "motionAllowed", "thermalLevel", "radarRecords", "applyMotion", "isRealPositionFresh").forEach {
                    assertNull(it, field(mapOwner, it))
                }
                assertFalse(field(mapOwner, "initializationPending") as Boolean)
                assertFalse(field(mapOwner, "firstFrameReached") as Boolean)
            }
        }
    }

    @Test fun failedPreparationAndRuntimeStillReleaseTheTreeAndKeepTheFirstFailure() = instrumentation.runOnMainSync {
        val home = HomeActivity()
        val coordinator = home.dashboardCoordinator
        val tree = android.widget.FrameLayout(instrumentation.targetContext)
        tree.setOnClickListener {}
        val failure = IllegalStateException("preparation")
        val later = IllegalArgumentException("runtime")
        var destructions = 0
        val presentation = object : HomeDashboardPresentation {
            override val root: View get() = tree
            override val dashboardType = "classic"
            override val frameSection = "classic"
            override fun bindShell() {}
            override fun renderTelemetry(state: com.ruben.launcherruby.ui.home.TelemetryUiState, nowMs: Long) {}
            override fun renderWeather(state: com.ruben.launcherruby.ui.home.WeatherUiState) {}
            override fun onGpsSpeed(speedKmh: Int?) {}
            override fun setSpeedUnit(inKm: Boolean) {}
            override fun renderSweep(rpm: Int, speed: Int?) {}
            override fun destroy() { destructions++; throw failure }
        }
        coordinator.attach(home, HomeDashboardCoordinator.Output(onDetach = {
            assertSame(tree, coordinator.activeRoot())
            throw later
        }))
        setField(coordinator, "activeDashboard", presentation)
        assertSame(failure, assertThrows(IllegalStateException::class.java) { coordinator.detach() })
        assertTrue(failure.suppressed.contains(later))
        assertEquals(1, destructions)
        assertFalse(tree.hasOnClickListeners())
        assertNull(coordinator.activeDashboard)
        assertFalse(coordinator.isAttached)
        coordinator.detach()
        assertEquals(1, destructions)
    }

    private fun descendants(view: View): List<View> = buildList {
        add(view)
        if (view is ViewGroup) for (index in 0 until view.childCount) addAll(descendants(view.getChildAt(index)))
    }

    private fun field(target: Any, name: String): Any? = target.javaClass.getDeclaredField(name)
        .apply { isAccessible = true }.get(target)
    private fun setField(target: Any, name: String, value: Any) = target.javaClass.getDeclaredField(name)
        .apply { isAccessible = true }.set(target, value)

    private val musicFields = setOf("cardMusic", "txtSongName", "txtArtistAndAlbum", "txtNextTrack", "imgAppActual",
        "btnSpotifyPlaylists", "btnPlayPause", "imgAlbum", "albumCard", "musicWidget", "btnSelectorMusica",
        "musicProgress", "musicProgressBlock", "musicProgressRing", "musicProgressTouch", "musicProgressContainer",
        "musicAlbumBackdrop", "musicBackdropHost", "musicAnimatedBackground", "txtTimeCurrent", "txtTimeTotal",
        "radioWaveView", "controlsLayout", "btnNext", "btnPrev", "btnShuffle", "btnRepeat")
}
