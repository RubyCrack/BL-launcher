package com.ruben.launcherruby.ui.home.dashboard

import com.ruben.launcherruby.features.maps.RadarPosition
import android.view.View
import com.ruben.launcherruby.databinding.ActivityHomePerformanceBinding
import com.ruben.launcherruby.features.maps.MapSafetyState
import com.ruben.launcherruby.features.maps.radar.RadarRuntimeStatus
import com.ruben.launcherruby.hardware.canbus.CarTelemetryManager
import com.ruben.launcherruby.ui.home.HomeViews
import com.ruben.launcherruby.ui.views.SafeRouteLogBadgeState

class HomePerformanceSafetyController(
    private val renderer: Renderer
) {
    interface Renderer {
        fun setMode(active: Boolean, showSpeed: Boolean)
        fun render(snapshot: Snapshot)
    }

    @ConsistentCopyVisibility
    data class Snapshot internal constructor(
        val radarTitle: String? = null,
        val radarDistance: String? = null,
        val radarAhead: Boolean = false,
        internal val radarStatus: RadarRuntimeStatus = RadarRuntimeStatus.DISABLED,
        internal val radarPosition: RadarPosition = RadarPosition.MISSING,
        val rangeKm: Int = CarTelemetryManager.UNKNOWN_INT,
        internal val recordingBadge: SafeRouteLogBadgeState = SafeRouteLogBadgeState.IDLE
    )

    var isActive: Boolean = false
        private set

    private var mapSafetyState = MapSafetyState.State()
    private var rangeKm = CarTelemetryManager.UNKNOWN_INT
    private var recordingBadge = SafeRouteLogBadgeState.IDLE
    private var lastRendered: Snapshot? = null

    fun applyMode(safety: Boolean, showSpeed: Boolean) {
        if (!safety) lastRendered = null
        isActive = safety
        renderer.setMode(active = safety, showSpeed = showSpeed)
        if (safety) renderLatest()
    }

    fun onMapSafetyState(state: MapSafetyState.State) {
        mapSafetyState = state
        renderLatest()
    }

    fun onRange(rangeKm: Int) {
        this.rangeKm = rangeKm
        renderLatest()
    }

    internal fun onRecordingBadge(badge: SafeRouteLogBadgeState) {
        recordingBadge = badge
        renderLatest()
    }

    fun clear() {
        isActive = false
        mapSafetyState = MapSafetyState.State()
        rangeKm = CarTelemetryManager.UNKNOWN_INT
        recordingBadge = SafeRouteLogBadgeState.IDLE
        lastRendered = null
    }

    private fun renderLatest() {
        if (!isActive) return
        val radar = mapSafetyState.radar
        val snapshot = Snapshot(
            radarTitle = radar?.title,
            radarDistance = radar?.distanceText,
            radarAhead = radar?.ahead == true,
            radarStatus = mapSafetyState.radarStatus,
            radarPosition = mapSafetyState.radarPosition,
            rangeKm = rangeKm,
            recordingBadge = recordingBadge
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
        performanceBinding()?.tachoViewPerformance?.visibility = visibility(!active)
        views.safeRouteViewPerformance?.visibility = visibility(active)
        if (performanceBinding() != null) cruisePanel()?.setSafetyMode(active)
        performanceBinding()?.let { binding ->
            val telemetryVisibility = visibility(!active)
            binding.txtRpmPerf.visibility = telemetryVisibility
            binding.txtRpmLabel.visibility = telemetryVisibility
            binding.txtBoostPerf.visibility = telemetryVisibility
            binding.txtBoostLabel.visibility = telemetryVisibility
            binding.txtTelemetryStatusPerf.visibility = telemetryVisibility
            binding.txtThermalStatusPerf.visibility = telemetryVisibility

            val speedVisibility = visibility(!active && showSpeed)
            binding.txtVelocidadPerf.visibility = speedVisibility
            views.txtKmh?.visibility = speedVisibility
        }
    }

    override fun render(snapshot: HomePerformanceSafetyController.Snapshot) {
        views.safeRouteViewCard?.render(snapshot)
        views.safeRouteViewPerformance?.render(snapshot)
        views.safeRouteViewClassic?.render(snapshot)
    }

    private fun visibility(visible: Boolean): Int = if (visible) View.VISIBLE else View.GONE

    private fun com.ruben.launcherruby.ui.views.SafeRouteView.render(
        snapshot: HomePerformanceSafetyController.Snapshot
    ) {
        setData(
            radarTitle = snapshot.radarTitle,
            radarDistance = snapshot.radarDistance,
            radarAhead = snapshot.radarAhead,
            radarStatus = snapshot.radarStatus,
            position = snapshot.radarPosition,
            rangeKm = snapshot.rangeKm,
            recordingBadge = snapshot.recordingBadge
        )
    }
}
