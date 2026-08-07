package com.ruben.launcherruby.ui.home.dashboard

import android.view.View
import com.ruben.launcherruby.databinding.ActivityHomePerformanceBinding
import com.ruben.launcherruby.features.maps.MapSafetyState
import com.ruben.launcherruby.hardware.canbus.CarTelemetryManager
import com.ruben.launcherruby.ui.home.HomeViews

class HomePerformanceSafetyController(
    private val renderer: Renderer,
    private val isPerformanceActive: () -> Boolean,
    private val isFpsActive: () -> Boolean
) {
    interface Renderer {
        fun setMode(active: Boolean, showSpeed: Boolean)
        fun render(snapshot: Snapshot)
    }

    data class Snapshot(
        val radarTitle: String? = null,
        val radarDistance: String? = null,
        val radarAhead: Boolean = false,
        val canLogActive: Boolean = false,
        val perfLogActive: Boolean = false,
        val rangeKm: Int = CarTelemetryManager.UNKNOWN_INT,
        val fpsLogActive: Boolean = false
    )

    var isActive: Boolean = false
        private set

    private var mapSafetyState = MapSafetyState.State()
    private var rangeKm = CarTelemetryManager.UNKNOWN_INT
    private var canLogActive = false
    private var perfLogActive = false
    private var fpsLogActive = false
    private var lastRendered: Snapshot? = null

    fun applyMode(safety: Boolean, showSpeed: Boolean) {
        isActive = safety
        renderer.setMode(active = safety, showSpeed = showSpeed)
        if (safety) refresh()
    }

    fun onMapSafetyState(state: MapSafetyState.State) {
        mapSafetyState = state
        renderLatest()
    }

    fun onRange(rangeKm: Int) {
        this.rangeKm = rangeKm
        renderLatest()
    }

    fun onCanLog(active: Boolean) {
        canLogActive = active
        renderLatest()
    }

    fun refresh() {
        if (!isActive) return
        perfLogActive = isPerformanceActive()
        fpsLogActive = isFpsActive()
        renderLatest()
    }

    fun clear() {
        isActive = false
        mapSafetyState = MapSafetyState.State()
        rangeKm = CarTelemetryManager.UNKNOWN_INT
        canLogActive = false
        perfLogActive = false
        fpsLogActive = false
        lastRendered = null
    }

    private fun renderLatest() {
        if (!isActive) return
        val radar = mapSafetyState.radar
        val snapshot = Snapshot(
            radarTitle = radar?.title,
            radarDistance = radar?.distanceText,
            radarAhead = radar?.ahead == true,
            canLogActive = canLogActive,
            perfLogActive = perfLogActive,
            rangeKm = rangeKm,
            fpsLogActive = fpsLogActive
        )
        if (snapshot == lastRendered) return
        lastRendered = snapshot
        renderer.render(snapshot)
    }
}

class AndroidHomePerformanceSafetyRenderer(
    private val performanceBinding: () -> ActivityHomePerformanceBinding?,
    private val views: HomeViews,
    private val cardDashboard: () -> HomeCardDashboardController?,
    private val cruisePanel: () -> HomeCruisePanelController?
) : HomePerformanceSafetyController.Renderer {

    override fun setMode(active: Boolean, showSpeed: Boolean) {
        cardDashboard()?.setSafetyMode(active)

        performanceBinding()?.let { binding ->
            binding.tachoViewPerformance.visibility = visibility(!active)
            views.safeRouteViewPerformance?.visibility = visibility(active)
            cruisePanel()?.setSafetyMode(active)

            val telemetryVisibility = visibility(!active)
            binding.txtRpmPerf.visibility = telemetryVisibility
            binding.txtRpmLabel.visibility = telemetryVisibility
            binding.txtBoostPerf.visibility = telemetryVisibility
            binding.txtBoostLabel.visibility = telemetryVisibility
            binding.txtTelemetryStatusPerf.visibility = telemetryVisibility
            binding.txtThermalStatusPerf.visibility = telemetryVisibility
            binding.txtVelocidadPerf.visibility = telemetryVisibility
            views.txtKmh?.visibility = visibility(!active && showSpeed)
        }
    }

    override fun render(snapshot: HomePerformanceSafetyController.Snapshot) {
        fun render(view: com.ruben.launcherruby.ui.views.SafeRouteView) {
            view.setData(
                radarTitle = snapshot.radarTitle,
                radarDistance = snapshot.radarDistance,
                radarAhead = snapshot.radarAhead,
                canLogActive = snapshot.canLogActive,
                perfLogActive = snapshot.perfLogActive,
                rangeKm = snapshot.rangeKm,
                fpsLogActive = snapshot.fpsLogActive
            )
        }

        views.safeRouteViewCard?.let(::render)
        views.safeRouteViewPerformance?.let(::render)
    }

    private fun visibility(visible: Boolean): Int = if (visible) View.VISIBLE else View.GONE
}
