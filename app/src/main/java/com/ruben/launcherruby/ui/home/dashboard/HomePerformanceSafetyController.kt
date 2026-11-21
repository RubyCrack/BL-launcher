package com.ruben.launcherruby.ui.home.dashboard

import android.view.View
import com.ruben.launcherruby.databinding.ActivityHomePerformanceBinding
import com.ruben.launcherruby.features.maps.MapSafetyState
import com.ruben.launcherruby.features.maps.radar.RadarRuntimeStatus
import com.ruben.launcherruby.hardware.canbus.CarTelemetryManager
import com.ruben.launcherruby.ui.home.HomeViews

class HomePerformanceSafetyController(
    private val renderer: Renderer,
    private val isPerformanceActive: () -> Boolean,
    private val isFpsActive: () -> Boolean,
    private val combinedPhase: () -> String? = { null }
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
        internal val radarPositionFresh: Boolean = false,
        val canLogActive: Boolean = false,
        val perfLogActive: Boolean = false,
        val rangeKm: Int = CarTelemetryManager.UNKNOWN_INT,
        val fpsLogActive: Boolean = false,
        val combinedPhase: String? = null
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
        if (!safety) lastRendered = null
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
            radarStatus = mapSafetyState.radarStatus,
            radarPositionFresh = mapSafetyState.radarPositionFresh,
            canLogActive = canLogActive,
            perfLogActive = perfLogActive,
            rangeKm = rangeKm,
            fpsLogActive = fpsLogActive,
            combinedPhase = combinedPhase()
        )
        if (snapshot == lastRendered) return
        lastRendered = snapshot
        renderer.render(snapshot)
    }
}

interface HomePerformanceSafetyViewPort {
    fun setCardSafetyMode(active: Boolean)
    fun setPerformanceTachoVisible(visible: Boolean)
    fun setPerformanceSafetyVisible(visible: Boolean)
    fun setCruiseSafetyMode(active: Boolean)
    fun setPerformanceTelemetryVisible(visible: Boolean)
    fun setSpeedVisible(visible: Boolean)
    fun renderCard(snapshot: HomePerformanceSafetyController.Snapshot)
    fun renderPerformance(snapshot: HomePerformanceSafetyController.Snapshot)
    fun renderClassic(snapshot: HomePerformanceSafetyController.Snapshot)
}

class AndroidHomePerformanceSafetyRenderer(
    private val viewPort: HomePerformanceSafetyViewPort
) : HomePerformanceSafetyController.Renderer {

    constructor(
        performanceBinding: () -> ActivityHomePerformanceBinding?,
        views: HomeViews,
        cardDashboard: () -> HomeCardDashboardController?,
        cruisePanel: () -> HomeCruisePanelController?
    ) : this(
        BindingHomePerformanceSafetyViewPort(
            performanceBinding = performanceBinding,
            views = views,
            cardDashboard = cardDashboard,
            cruisePanel = cruisePanel
        )
    )

    override fun setMode(active: Boolean, showSpeed: Boolean) {
        viewPort.setCardSafetyMode(active)
        viewPort.setPerformanceTachoVisible(!active)
        viewPort.setPerformanceSafetyVisible(active)
        viewPort.setCruiseSafetyMode(active)
        viewPort.setPerformanceTelemetryVisible(!active)
        viewPort.setSpeedVisible(!active && showSpeed)
    }

    override fun render(snapshot: HomePerformanceSafetyController.Snapshot) {
        viewPort.renderCard(snapshot)
        viewPort.renderPerformance(snapshot)
        viewPort.renderClassic(snapshot)
    }
}

private class BindingHomePerformanceSafetyViewPort(
    private val performanceBinding: () -> ActivityHomePerformanceBinding?,
    private val views: HomeViews,
    private val cardDashboard: () -> HomeCardDashboardController?,
    private val cruisePanel: () -> HomeCruisePanelController?
) : HomePerformanceSafetyViewPort {

    override fun setCardSafetyMode(active: Boolean) {
        cardDashboard()?.setSafetyMode(active)
    }

    override fun setPerformanceTachoVisible(visible: Boolean) {
        performanceBinding()?.tachoViewPerformance?.visibility = visibility(visible)
    }

    override fun setPerformanceSafetyVisible(visible: Boolean) {
        views.safeRouteViewPerformance?.visibility = visibility(visible)
    }

    override fun setCruiseSafetyMode(active: Boolean) {
        if (performanceBinding() != null) cruisePanel()?.setSafetyMode(active)
    }

    override fun setPerformanceTelemetryVisible(visible: Boolean) {
        performanceBinding()?.let { binding ->
            val telemetryVisibility = visibility(visible)
            binding.txtRpmPerf.visibility = telemetryVisibility
            binding.txtRpmLabel.visibility = telemetryVisibility
            binding.txtBoostPerf.visibility = telemetryVisibility
            binding.txtBoostLabel.visibility = telemetryVisibility
            binding.txtTelemetryStatusPerf.visibility = telemetryVisibility
            binding.txtThermalStatusPerf.visibility = telemetryVisibility
        }
    }

    override fun setSpeedVisible(visible: Boolean) {
        performanceBinding()?.let { binding ->
            val speedVisibility = visibility(visible)
            binding.txtVelocidadPerf.visibility = speedVisibility
            views.txtKmh?.visibility = speedVisibility
        }
    }

    override fun renderCard(snapshot: HomePerformanceSafetyController.Snapshot) {
        views.safeRouteViewCard?.render(snapshot)
    }

    override fun renderPerformance(snapshot: HomePerformanceSafetyController.Snapshot) {
        views.safeRouteViewPerformance?.render(snapshot)
    }

    override fun renderClassic(snapshot: HomePerformanceSafetyController.Snapshot) {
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
            positionFresh = snapshot.radarPositionFresh,
            canLogActive = snapshot.canLogActive,
            perfLogActive = snapshot.perfLogActive,
            rangeKm = snapshot.rangeKm,
            fpsLogActive = snapshot.fpsLogActive,
            combinedPhase = snapshot.combinedPhase
        )
    }
}
