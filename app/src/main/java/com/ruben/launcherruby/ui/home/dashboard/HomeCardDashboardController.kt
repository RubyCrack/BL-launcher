package com.ruben.launcherruby.ui.home.dashboard

import com.ruben.launcherruby.core.diagnostics.performance.FrameSectionPolicy
import android.view.View
import com.ruben.launcherruby.ui.home.telemetry.HomeTelemetryFormatter
import com.ruben.launcherruby.R
import com.ruben.launcherruby.databinding.ActivityHomeCardBinding
import com.ruben.launcherruby.ui.home.TelemetryUiState
import com.ruben.launcherruby.ui.home.HomeViews
import com.ruben.launcherruby.ui.home.music.HomeMusicBackdropProfile
import com.ruben.launcherruby.ui.home.music.HomeMusicBackdropForegroundAnchors
import com.ruben.launcherruby.ui.home.WeatherUiState
import com.ruben.launcherruby.ui.home.theme.HomeArtworkAccentPolicy
import com.ruben.launcherruby.hardware.canbus.state.AverageConsumptionReading
import com.ruben.launcherruby.hardware.canbus.state.InstantConsumptionReading
import com.ruben.launcherruby.ui.home.telemetry.VehicleReadingsFormatter
import com.ruben.launcherruby.ui.views.SafeRouteLogBadgeState

/** Owns Card view binding; panel controls remain independent of the optional MapView. */
class HomeCardDashboardController(
    private val binding: ActivityHomeCardBinding,
    private val views: HomeViews,
    private val onWeatherRefresh: () -> Unit,
    private val onMapZoomIn: () -> Unit,
    private val onMapZoomOut: () -> Unit,
    private val onMapVolume: () -> Unit,
    private val onMapCenter: () -> Unit
) : HomeDashboardPresentation {
    override val dashboardType: String get() = "card"
    override val frameSection: String
        get() = if (freeformModeActive) FrameSectionPolicy.SECTION_DASHBOARD_FREEFORM else FrameSectionPolicy.SECTION_DASHBOARD
    override val root: View get() = binding.root
    private val speedSource = HomeSpeedSourceCoordinator()
    private var speedInKm = true

    override fun onGpsSpeed(speedKmh: Int?) {
        if (speedSource.onGps(speedKmh)) renderSpeed(speedSource.speedKmh)
    }

    override fun setSpeedUnit(inKm: Boolean) {
        speedInKm = inKm
        lastRenderedSpeedInKm = null
        views.txtKmh?.setTextIfChanged(HomeTelemetryFormatter.speedUnit(inKm))
        renderSpeed(speedSource.speedKmh)
    }

    private var lastRenderedSpeedKmh: Int? = null
    private var lastRenderedSpeedInKm: Boolean? = null

    private fun renderSpeed(speedKmh: Int?) {
        if (lastRenderedSpeedInKm == speedInKm && lastRenderedSpeedKmh == speedKmh) return
        lastRenderedSpeedInKm = speedInKm
        lastRenderedSpeedKmh = speedKmh
        views.txtVelocidad?.setTextIfChanged(HomeTelemetryFormatter.formatSpeed(speedKmh, speedInKm))
    }
    private var mapContentInflated = false
    private var mapSurfaceEnabled = true
    private var freeformModeActive = false
    private var safetyModeActive = false
    private var wazeFuelPanelEnabled = false
    private var onRecordingClick: (() -> Unit)? = null
    private var recordingState = SafeRouteLogBadgeState.IDLE
    private var renderedRecordingState: SafeRouteLogBadgeState? = null
    private var hasFuelReadings = false
    private var lastFuelRange: Int? = null
    private var lastFuelInstant: InstantConsumptionReading? = null
    private var lastFuelAverage: AverageConsumptionReading? = null
    val isWazeFuelPanelVisible: Boolean get() = safetyModeActive && wazeFuelPanelEnabled
    val isRecordingCardVisible: Boolean get() = onRecordingClick != null && (!safetyModeActive || isWazeFuelPanelVisible)
    private val defaultMapCardBgColor = binding.mapContainer.cardBackgroundColor
    private val defaultMapCardStrokeWidth = binding.mapContainer.strokeWidth
    private var cachedRpmText: String? = null
    private var cachedRpmBorderColor: Int? = null
    private var weatherState: WeatherUiState? = null
    private var weatherSurfaceAccent: Int? = null

    override fun bindShell() {
        views.cardRpm = binding.rpmWidget
        views.cardWeather = binding.weatherWidget
        views.cardMusic = binding.musicWidget
        views.txtClock = binding.txtClockStrip
        views.txtTiempoDock = binding.txtTiempoDock
        views.txtSongName = binding.txtSongName
        views.txtArtistAndAlbum = binding.txtArtistAndAlbum
        views.txtNextTrack = binding.txtNextTrack
        views.imgAppActual = binding.imgAppActual
        views.btnSpotifyPlaylists = binding.btnSpotifyPlaylists
        views.btnPlayPause = binding.btnPlayPause
        views.imgAlbum = binding.imgAlbum
        views.albumCard = binding.cardAlbum
        views.musicWidget = binding.musicWidget
        views.musicProgressContainer = binding.progressContainer
        views.musicProgress = binding.musicProgress
        views.btnSelectorMusica = binding.btnSelectorMusica
        views.musicProgressBlock = binding.musicProgressBlock
        views.musicProgressRing = binding.musicProgressRing
        views.musicProgressTouch = binding.musicProgressTouch
        views.musicAlbumBackdrop = binding.musicAlbumBackdrop
        views.musicBackdropHost = binding.musicWidget
        views.musicBackdropProfile = HomeMusicBackdropProfile.CARD
        views.musicBackdropForegroundAnchors = HomeMusicBackdropForegroundAnchors(
            headerContent = listOf(binding.imgAppActual, binding.btnSelectorMusica),
            lowerContent = listOf(
                binding.txtSongName,
                binding.txtArtistAndAlbum,
                binding.txtNextTrack,
                binding.progressContainer,
                binding.musicProgressTouch,
                binding.txtTimeCurrent,
                binding.txtTimeTotal,
                binding.controlsLayout,
                binding.musicProgressRing,
                binding.btnShuffle,
                binding.btnRepeat
            )
        )
        views.btnHome = binding.bottomDock.btnHome
        views.btnPhone = binding.bottomDock.btnPhone
        views.btnApps = binding.bottomDock.btnApps
        views.btnMusic = binding.bottomDock.btnMusic
        views.btnNav = binding.bottomDock.btnNav
        views.btnWeb = binding.bottomDock.btnWeb
        views.btnSettings = binding.bottomDock.btnSettings
        views.btnProfile = binding.bottomDock.btnProfile
        views.btnProfileTouchTarget = binding.bottomDock.profileCell
        views.animatedBackground = binding.musicAnimatedBackground
        views.musicAnimatedBackground = binding.musicAnimatedBackground.apply {
            setMusicPanelPresentation(true)
            setMaxColorChannel(76)
        }
        views.backgroundGradient = binding.backgroundGradient
        views.radioWaveView = binding.radioWaveView
        views.controlsLayout = binding.controlsLayout
        views.txtTimeCurrent = binding.txtTimeCurrent
        views.txtTimeTotal = binding.txtTimeTotal
        views.tachoViewCard = binding.tachoViewCard
        binding.tachoViewCard.setThermalLevel(com.ruben.launcherruby.core.events.LauncherEventBus.health.value.thermalLevel)
        views.safeRouteViewCard = binding.safeRouteViewCard
        views.phoneWidget = binding.phoneWidget
        views.phoneAnimatedBackground = binding.phoneAnimatedBackground
        views.imgPhoneIcon = binding.imgPhoneIcon
        views.txtPhoneStatus = binding.txtPhoneStatus
        views.txtPhonePrimary = binding.txtPhonePrimary
        views.txtPhoneSecondary = binding.txtPhoneSecondary
        views.btnNext = binding.btnNext
        views.btnPrev = binding.btnPrev
        views.btnShuffle = binding.btnShuffle
        views.btnRepeat = binding.btnRepeat
        views.txtThermalWarningGlobal = binding.root.findViewById(R.id.txtThermalWarningGlobal)
        views.txtVelocidad = binding.txtVelocidad
        views.txtKmh = binding.txtKmh
        views.stubMapView = binding.stubMapView
        binding.weatherWidget.setOnClickListener { onWeatherRefresh() }
        bindMapPanelControls()
    }

    fun inflateMapContent(): Boolean {
        if (!mapSurfaceEnabled || mapContentInflated) return false
        binding.stubMapView.inflate()
        mapContentInflated = true
        return true
    }

    private fun bindMapPanelControls() {
        val root = binding.root
        views.txtVelocidad = views.txtVelocidad ?: root.findViewById(R.id.txtVelocidad)
        views.txtKmh = views.txtKmh ?: root.findViewById(R.id.txtKmh)
        views.iconGps = root.findViewById(R.id.iconGps)
        views.iconBluetooth = root.findViewById(R.id.iconBluetooth)
        views.navInfoCard = root.findViewById(R.id.navInfoCard)
        views.navProgressBar = root.findViewById(R.id.navProgressBar)
        views.txtNavDist = root.findViewById(R.id.txtNavDist)
        views.txtNavStreet = root.findViewById(R.id.txtNavStreet)
        views.imgNavTurn = root.findViewById(R.id.imgNavTurn)
        views.txtNavEta = root.findViewById(R.id.txtNavEta)
        views.btnZoomInCard = root.findViewById(R.id.btnZoomInCard)
        views.btnZoomOutCard = root.findViewById(R.id.btnZoomOutCard)
        views.btnVolume = root.findViewById(R.id.btnVolume)
        views.btnCompass = root.findViewById(R.id.btnCompass)

        views.btnZoomInCard?.setOnClickListener { onMapZoomIn() }
        views.btnZoomOutCard?.setOnClickListener { onMapZoomOut() }
        views.btnVolume?.setOnClickListener { onMapVolume() }
        views.btnCompass?.setOnClickListener { onMapCenter() }
    }

    val mapContainerView: View get() = binding.mapContainer

    fun showFreeformLaunchFailure() {
        if (!freeformModeActive) return
        binding.cardMapDisabledMessage.setText(R.string.card_freeform_map_open_prompt)
        binding.cardMapDisabledMessage.visibility = View.VISIBLE
    }

    fun clearFreeformLaunchFailure() {
        if (freeformModeActive) binding.cardMapDisabledMessage.visibility = View.GONE
    }

    fun setMapSurfaceEnabled(
        enabled: Boolean,
        freeformEnabled: Boolean = false,
        onLaunchFreeform: (() -> Unit)? = null
    ) {
        mapSurfaceEnabled = enabled
        freeformModeActive = !enabled && freeformEnabled
        binding.cardMapDisabledMessage.visibility = if (!enabled && !freeformModeActive) View.VISIBLE else View.GONE
        binding.cardMapDisabledMessage.setText(R.string.card_map_disabled_message)
        if (!enabled) {
            binding.mapFlashbangShield.visibility = View.GONE
        }
        if (freeformModeActive) {
            binding.mapContainer.tag = "freeform_hidden"
            binding.mapContainer.setCardBackgroundColor(android.graphics.Color.TRANSPARENT)
            binding.mapContainer.strokeWidth = 0
        } else {
            binding.mapContainer.tag = null
            binding.mapContainer.setCardBackgroundColor(defaultMapCardBgColor)
            binding.mapContainer.strokeWidth = defaultMapCardStrokeWidth
        }
        (binding.btnCompass.parent as? View)?.visibility = if (freeformModeActive) View.GONE else View.VISIBLE
        val clickAction: View.OnClickListener? =
            if (freeformModeActive && onLaunchFreeform != null) View.OnClickListener { onLaunchFreeform() }
            else null
        binding.mapContainer.setOnClickListener(clickAction)
        binding.mapContainer.isClickable = clickAction != null
        listOf(binding.btnZoomInCard, binding.btnZoomOutCard, binding.btnCompass).forEach {
            it.isEnabled = enabled
            it.alpha = if (enabled) 1f else 0.4f
        }
    }

    override fun renderWeather(state: WeatherUiState) {
        weatherState = state
        // WeatherManager already selects CAN/API/cache and the display unit for the dock.
        binding.txtTiempoDock.setTextIfChanged(state.textoCorto)
        binding.txtTiempoDock.setAlphaIfChanged(state.staleAlpha)
        binding.txtWeatherDesc.setTextIfChanged(state.weatherDesc)
        binding.txtWeatherDesc.setAlphaIfChanged(state.staleAlpha)
        binding.txtTempSourceLabel.setTextIfChanged(state.sourceLabel)
        binding.txtTempSourceLabel.setTextColorIfChanged(state.sourceColor)
        binding.txtWeatherCity.setTextIfChanged(state.cityName)
        applyWeatherSurface(state)
    }

    /** Called after graphics styling so an artwork/theme change preserves the latest weather. */
    fun updateWeatherSurfaceAccent(artworkAccentColor: Int?) {
        weatherSurfaceAccent = artworkAccentColor
        weatherState?.let(::applyWeatherSurface)
    }

    private fun applyWeatherSurface(state: WeatherUiState) {
        val color = HomeArtworkAccentPolicy.weatherBackgroundColor(state.backgroundColor, weatherSurfaceAccent)
        if (binding.weatherWidget.cardBackgroundColor.defaultColor != color) {
            binding.weatherWidget.setCardBackgroundColor(color)
        }
    }

    override fun renderTelemetry(state: TelemetryUiState, nowMs: Long) {
        if (speedSource.onTelemetry(state.speed)) renderSpeed(speedSource.speedKmh)
        if (state.rpmText != cachedRpmText) {
            binding.txtRpmCard.text = state.rpmText
            cachedRpmText = state.rpmText
        }
        if (state.rpmBorderColor != cachedRpmBorderColor) {
            binding.rpmWidget.strokeColor = state.rpmBorderColor
            cachedRpmBorderColor = state.rpmBorderColor
        }
        binding.tachoViewCard.setRpm(state.rpm)
    }

    override fun renderSweep(rpm: Int, speed: Int?) {
        binding.tachoViewCard.renderSweep(rpm)
    }

    fun setSafetyMode(active: Boolean) {
        safetyModeActive = active
        updateTopPanel()
    }

    fun setWazeFuelPanel(enabled: Boolean) {
        wazeFuelPanelEnabled = enabled
        updateTopPanel()
    }

    fun setOnRecordingClick(callback: (() -> Unit)?) {
        onRecordingClick = callback
        updateTopPanel()
    }

    private fun updateTopPanel() {
        val active = safetyModeActive
        val showFuel = isWazeFuelPanelVisible
        binding.tachoViewCard.visibility = if (active) View.GONE else View.VISIBLE
        binding.safeRouteViewCard.visibility = if (active && !showFuel) View.VISIBLE else View.GONE
        binding.txtRpmCard.visibility = if (active) View.GONE else View.VISIBLE
        binding.cardFuelPanel.visibility = if (showFuel) View.VISIBLE else View.GONE
        binding.cardRecordingStatus.visibility = if (isRecordingCardVisible) View.VISIBLE else View.GONE
        val click = onRecordingClick.takeIf { isRecordingCardVisible }
        binding.rpmWidget.setOnClickListener(if (click == null) null else View.OnClickListener { click() })
        binding.rpmWidget.isClickable = click != null
        binding.rpmWidget.contentDescription = if (click == null) null else
            binding.root.context.getString(R.string.card_recording_action, recordingState.description, recordingState.actionDescription)
    }

    internal fun renderRecordingState(state: SafeRouteLogBadgeState) {
        if (renderedRecordingState == state) return
        renderedRecordingState = state
        recordingState = state
        binding.cardRecordingStatus.setTextIfChanged(recordingState.label)
        binding.cardRecordingStatus.setBackgroundColor(
            when (recordingState.tone) {
                SafeRouteLogBadgeState.Tone.Active -> 0xCC2E7D32.toInt()
                SafeRouteLogBadgeState.Tone.Can -> 0xCCE65100.toInt()
                SafeRouteLogBadgeState.Tone.Idle -> 0xCC001010.toInt()
            }
        )
        if (binding.rpmWidget.isClickable) {
            binding.rpmWidget.contentDescription = binding.root.context.getString(
                R.string.card_recording_action, recordingState.description, recordingState.actionDescription
            )
        }
    }

    fun renderVehicleReadings(rangeKm: Int, consumption: InstantConsumptionReading?, average: AverageConsumptionReading?) {
        val context = binding.root.context
        if (!hasFuelReadings || lastFuelRange != rangeKm) {
            lastFuelRange = rangeKm
            binding.cardFuelRange.setTextIfChanged(VehicleReadingsFormatter.formatRange(rangeKm, compact = true))
        }
        if (!hasFuelReadings || lastFuelInstant != consumption) {
            lastFuelInstant = consumption
            binding.cardFuelInstant.setTextIfChanged(VehicleReadingsFormatter.formatInstant(consumption, compact = true))
            binding.cardFuelInstant.tooltipText = context.getString(VehicleReadingsFormatter.instantHelpRes(consumption))
        }
        if (!hasFuelReadings || lastFuelAverage != average) {
            lastFuelAverage = average
            val averageTitle = context.getString(VehicleReadingsFormatter.averageLabelRes(average))
            binding.cardFuelAverageLabel.setTextIfChanged(context.getString(R.string.card_fuel_average_label, averageTitle))
            val mean = VehicleReadingsFormatter.formatAverage(context, average, compact = true)
            binding.cardFuelAverage.setTextIfChanged(mean)
            binding.cardFuelAverage.contentDescription =
                VehicleReadingsFormatter.formatAverageContentDescription(context, average, mean)
        }
        hasFuelReadings = true
    }

    override fun invalidateTelemetryCache() {
        hasFuelReadings = false
        cachedRpmText = null
        cachedRpmBorderColor = null
        lastRenderedSpeedInKm = null
        renderSpeed(speedSource.speedKmh)
    }
}
