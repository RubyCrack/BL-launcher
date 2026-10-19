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
                val coordinator = home.dashboardCoordinator.apply { attach(home) }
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
                    is HomeClassicDashboardController -> presentation.bindShell()
                    is HomeCardDashboardController -> presentation.bindShell()
                    is HomePerformanceDashboardController -> presentation.bindShell()
                }
                val bindingClass = Class.forName("${HomeDashboardCoordinator::class.java.name}\$Binding\$$type")
                val boxed = bindingClass.declaredConstructors.single().apply { isAccessible = true }.newInstance(binding)
                setField(coordinator, "ui", boxed)
                setField(coordinator, "activeDashboard", presentation)
                val descendants = descendants(binding.root)
                descendants.forEach { it.setOnClickListener {}; it.isSelected = true }
                views.tachoViewCard?.setMotionActive(true)
                descendants.filterIsInstance<CircularGaugeView>().forEach {
                    it.javaClass.getDeclaredMethod("runCalibration").apply { isAccessible = true }.invoke(it)
                }
                coordinator.detach()
                assertNull(field(home.telemetryCoordinator, "activity"))
                assertNull(field(home.mediaCoordinator, "activity"))
                home.mediaCoordinator.onMusicStateChanged(com.ruben.launcherruby.features.music.MusicManager.MusicState())
                assertNull(field(coordinator, "activity"))
                assertNull(field(coordinator, "ui"))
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
                val coordinator = home.dashboardCoordinator.apply { attach(home) }
                home.mediaCoordinator.attach(home)
                home.telemetryCoordinator.attach(home)
                val binding = ActivityHomeCardBinding.inflate(activity.layoutInflater)
                val boxed = Class.forName("${HomeDashboardCoordinator::class.java.name}\$Binding\$Card")
                    .declaredConstructors.single().apply { isAccessible = true }.newInstance(binding)
                setField(coordinator, "ui", boxed)
                HomeDashboardCoordinator::class.java.getDeclaredMethod("scheduleMapInitializationAfterFirstFrame", android.os.Bundle::class.java)
                    .apply { isAccessible = true }.invoke(coordinator, null)
                HomeDashboardCoordinator::class.java.getDeclaredMethod("limpiarFondoArranqueTrasPrimerFrame")
                    .apply { isAccessible = true }.invoke(coordinator)
                assertNotNull(field(coordinator, "mapPreDraw"))
                assertNotNull(field(coordinator, "backgroundPreDraw"))
                val map = field(coordinator, "mapInitializationRunnable") as Runnable
                val post = field(coordinator, "postMapStartupRunnable") as Runnable
                activity.window.decorView.post(map)
                activity.window.decorView.post(post)
                coordinator.detach()
                activity.window.decorView.viewTreeObserver.dispatchOnPreDraw()
                map.run()
                post.run()
                listOf("mapPreDraw", "backgroundPreDraw", "pendingMapSavedState", "mapManager", "stagedStartupControllerRef",
                    "activity", "viewRefs", "ui").forEach { assertNull(it, field(coordinator, it)) }
                assertFalse(field(coordinator, "mapInitializationPending") as Boolean)
                assertFalse(field(coordinator, "mapFirstFrameReached") as Boolean)
            }
        }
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
