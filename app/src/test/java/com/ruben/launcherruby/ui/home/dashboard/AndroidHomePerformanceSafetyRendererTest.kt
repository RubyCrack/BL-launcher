package com.ruben.launcherruby.ui.home.dashboard

import com.ruben.launcherruby.features.maps.RadarPosition
import android.app.Application
import android.view.View
import android.widget.TextView
import com.ruben.launcherruby.databinding.ActivityHomePerformanceBinding
import com.ruben.launcherruby.features.maps.radar.RadarRuntimeStatus
import com.ruben.launcherruby.testing.MapSettingsTestActivity
import com.ruben.launcherruby.ui.home.HomeViews
import com.ruben.launcherruby.ui.home.telemetry.TripComputer
import com.ruben.launcherruby.ui.views.SafeRouteLogBadgeState
import com.ruben.launcherruby.ui.views.SafeRouteView
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class AndroidHomePerformanceSafetyRendererTest {

    @Test
    fun safetyModeShowsSafetySurfacesAndHidesPerformanceAndSpeed() {
        val owner = Robolectric.buildActivity(MapSettingsTestActivity::class.java).setup()
        val activity = owner.get()
        val binding = ActivityHomePerformanceBinding.inflate(activity.layoutInflater)
        val perfSafeRoute = SafeRouteView(activity)
        val kmh = TextView(activity)
        val views = HomeViews().apply {
            safeRouteViewPerformance = perfSafeRoute
            txtKmh = kmh
        }
        val cardDashboard = mockk<HomeCardDashboardController>(relaxed = true)
        val cruisePanel = mockk<HomeCruisePanelController>(relaxed = true)
        val performance = HomePerformanceDashboardController(binding, views, TripComputer())
        val renderer = AndroidHomePerformanceSafetyRenderer(
            performanceDashboard = { performance },
            views = views,
            cardDashboard = { cardDashboard },
            cruisePanel = { cruisePanel }
        )
        try {
            renderer.setMode(active = true, showSpeed = true)

            verify { cardDashboard.setSafetyMode(true) }
            verify { cruisePanel.setSafetyMode(true) }
            assertEquals(View.GONE, binding.tachoViewPerformance.visibility)
            assertEquals(View.VISIBLE, perfSafeRoute.visibility)
            assertEquals(View.GONE, binding.txtRpmPerf.visibility)
            assertEquals(View.GONE, binding.txtVelocidadPerf.visibility)
            assertEquals(View.GONE, kmh.visibility)
        } finally {
            owner.pause().stop().destroy()
        }
    }

    @Test
    fun tachoModeRestoresPerformanceSurfacesAndConfiguredSpeed() {
        val owner = Robolectric.buildActivity(MapSettingsTestActivity::class.java).setup()
        val activity = owner.get()
        val binding = ActivityHomePerformanceBinding.inflate(activity.layoutInflater)
        val perfSafeRoute = SafeRouteView(activity)
        val kmh = TextView(activity)
        val views = HomeViews().apply {
            safeRouteViewPerformance = perfSafeRoute
            txtKmh = kmh
        }
        val cardDashboard = mockk<HomeCardDashboardController>(relaxed = true)
        val cruisePanel = mockk<HomeCruisePanelController>(relaxed = true)
        val performance = HomePerformanceDashboardController(binding, views, TripComputer())
        val renderer = AndroidHomePerformanceSafetyRenderer(
            performanceDashboard = { performance },
            views = views,
            cardDashboard = { cardDashboard },
            cruisePanel = { cruisePanel }
        )
        try {
            renderer.setMode(active = false, showSpeed = true)

            verify { cardDashboard.setSafetyMode(false) }
            verify { cruisePanel.setSafetyMode(false) }
            assertEquals(View.VISIBLE, binding.tachoViewPerformance.visibility)
            assertEquals(View.GONE, perfSafeRoute.visibility)
            assertEquals(View.VISIBLE, binding.txtRpmPerf.visibility)
            assertEquals(View.VISIBLE, binding.txtVelocidadPerf.visibility)
            assertEquals(View.VISIBLE, kmh.visibility)

            renderer.setMode(active = false, showSpeed = false)
            assertEquals(View.GONE, binding.txtVelocidadPerf.visibility)
            assertEquals(View.GONE, kmh.visibility)
        } finally {
            owner.pause().stop().destroy()
        }
    }

    @Test
    fun renderDeliversTheSameSnapshotToAllSafetySurfaces() {
        val owner = Robolectric.buildActivity(MapSettingsTestActivity::class.java).setup()
        val activity = owner.get()
        val cardView = SafeRouteView(activity)
        val perfView = SafeRouteView(activity)
        val classicView = SafeRouteView(activity)
        val views = HomeViews().apply {
            safeRouteViewCard = cardView
            safeRouteViewPerformance = perfView
            safeRouteViewClassic = classicView
        }
        val renderer = AndroidHomePerformanceSafetyRenderer(
            performanceDashboard = { null },
            views = views,
            cardDashboard = { null },
            cruisePanel = { null }
        )
        val badge = SafeRouteLogBadgeState.resolve(canLogActive = true, perfLogActive = false, fpsLogActive = false)
        val snapshot = HomePerformanceSafetyController.Snapshot(
            radarTitle = "RADAR",
            radarDistance = "300 m",
            radarAhead = true,
            radarStatus = RadarRuntimeStatus.READY,
            radarPosition = RadarPosition.FRESH,
            rangeKm = 420,
            recordingBadge = badge
        )
        try {
            renderer.render(snapshot)

            listOf(cardView, perfView, classicView).forEach { view ->
                val text = view.contentDescription?.toString().orEmpty()
                assertTrue(text, text.contains("RADAR"))
                assertTrue(text, text.contains("420"))
                assertTrue(text, text.contains("CAN"))
            }
        } finally {
            owner.pause().stop().destroy()
        }
    }
}
