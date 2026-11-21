package com.ruben.launcherruby.ui.home.dashboard

import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.R
import com.ruben.launcherruby.databinding.ActivityHomeCardBinding
import com.ruben.launcherruby.databinding.ActivityHomePerformanceBinding
import com.ruben.launcherruby.ui.home.HomeViews
import com.ruben.launcherruby.ui.home.TelemetryUiState
import com.ruben.launcherruby.ui.home.telemetry.TripComputer
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HomeDashboardSpeedUnitsTest {
    @Test fun cardRetainsCanPriorityAndPerformanceUsesGpsInBothUnits() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val context = ContextThemeWrapper(instrumentation.targetContext, R.style.Theme_LauncherRuby)
            val inflater = LayoutInflater.from(context)
            val cardViews = HomeViews()
            val card = HomeCardDashboardController(ActivityHomeCardBinding.inflate(inflater), cardViews, {}, {}, {}, {}, {})
                .also { it.bindShell() }
            val perfViews = HomeViews()
            val perf = HomePerformanceDashboardController(ActivityHomePerformanceBinding.inflate(inflater), perfViews, TripComputer())
                .also { it.bindShell() }
            listOf(card to cardViews, perf to perfViews).forEach { (dashboard, views) ->
                try {
                    dashboard.setSpeedUnit(false)
                    dashboard.onGpsSpeed(50)
                    assertEquals("31", views.txtVelocidad?.text.toString())
                    assertEquals("mph", views.txtKmh?.text.toString())
                    dashboard.renderTelemetry(TelemetryUiState(speed = 0), 100L)
                    dashboard.onGpsSpeed(60)
                    assertEquals(if (dashboard === perf) "37" else "0", views.txtVelocidad?.text.toString())
                    dashboard.onGpsSpeed(null)
                    if (dashboard === perf) assertEquals("--", views.txtVelocidad?.text.toString())
                    dashboard.renderTelemetry(TelemetryUiState(speed = null), 200L)
                    assertEquals("--", views.txtVelocidad?.text.toString())
                    dashboard.onGpsSpeed(50)
                    dashboard.setSpeedUnit(true)
                    assertEquals("50", views.txtVelocidad?.text.toString())
                    assertEquals("km/h", views.txtKmh?.text.toString())
                } finally {
                    dashboard.destroy()
                }
            }
        }
    }
}
