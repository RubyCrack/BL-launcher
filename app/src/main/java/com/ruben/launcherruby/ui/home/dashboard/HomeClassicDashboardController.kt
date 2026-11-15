package com.ruben.launcherruby.ui.home.dashboard

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import com.ruben.launcherruby.core.diagnostics.performance.FrameSectionPolicy
import android.view.View
import kotlinx.coroutines.CoroutineScope
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.thermal.ThermalLevel
import com.ruben.launcherruby.databinding.ActivityHomeBinding
import com.ruben.launcherruby.features.maps.location.GnssSignalSnapshot
import com.ruben.launcherruby.ui.home.music.MusicPanelContrastPolicy
import com.ruben.launcherruby.ui.home.music.HomeMusicBackdropProfile
import com.ruben.launcherruby.ui.home.music.HomeMusicBackdropForegroundAnchors
import com.ruben.launcherruby.ui.home.HomeViews
import com.ruben.launcherruby.ui.home.WeatherUiState
import com.ruben.launcherruby.ui.home.TelemetryUiState
import com.ruben.launcherruby.hardware.canbus.state.InstantConsumptionReading
import com.ruben.launcherruby.hardware.canbus.state.ConsumptionSource
import com.ruben.launcherruby.hardware.canbus.state.ConsumptionValidation
import com.ruben.launcherruby.ui.home.telemetry.HomeTelemetryFormatter
import com.ruben.launcherruby.ui.home.map.HomeGpsStatus
import com.ruben.launcherruby.utils.JancarMcuEventMonitor

class HomeClassicDashboardController(
    context: Context,
    lifecycleScope: CoroutineScope,
    internal val binding: ActivityHomeBinding,
    private val views: HomeViews,
    private val onWeatherRefresh: () -> Unit
) : HomeDashboardPresentation {
    override val dashboardType: String get() = "classic"
    override val frameSection: String get() = FrameSectionPolicy.SECTION_CLASSIC
    override val root: View get() = binding.root
    private val speedSource = HomeSpeedSourceCoordinator()
    private var lastThemeColors: Triple<Int, Int, Int>? = null

    override fun renderTelemetry(state: TelemetryUiState, nowMs: Long) {
        if (speedSource.onTelemetry(state.speed)) renderSpeed(speedSource.speedKmh)
    }

    override fun onGpsSpeed(speedKmh: Int?) {
        if (speedSource.onGps(speedKmh)) renderSpeed(speedSource.speedKmh)
    }

    override fun setSpeedUnit(inKm: Boolean) {
        binding.classicSpeedometer.setSpeedUnit(inKm)
        views.txtKmh?.setTextIfChanged(HomeTelemetryFormatter.speedUnit(inKm))
    }

    override fun invalidateTelemetryCache() {
        lastRangeKm = null
        lastConsumption = null
        lastAverage = null
        hasRenderedVehicleReadings = false
        renderSpeed(speedSource.speedKmh)
    }

    private var hasRenderedVehicleReadings = false
    private var lastRangeKm: Int? = null
    private var lastConsumption: InstantConsumptionReading? = null
    private var lastAverage: com.ruben.launcherruby.hardware.canbus.state.AverageConsumptionReading? = null

    override fun renderSweep(rpm: Int, speed: Int?) {}

    private val navigator = ClassicSettingsNavigator.from(context)
    private val volumeController = HomeMediaVolumeController(
        context = context,
        seekBar = binding.classicVolumeCard.classicVolumeSeek,
        decrease = binding.classicVolumeCard.btnVolumeDown,
        increase = binding.classicVolumeCard.btnVolumeUp
    )
    private val connectivityController = HomeClassicConnectivityController(
        context = context,
        lifecycleScope = lifecycleScope,
        bluetoothViews = HomeClassicConnectivityController.RowViews(
            binding.iconBluetooth,
            binding.txtBluetoothTitle,
            binding.txtBluetoothDetail
        ),
        wifiViews = HomeClassicConnectivityController.RowViews(
            binding.iconWifi,
            binding.txtWifiTitle,
            binding.txtWifiDetail
        ),
        gpsViews = HomeClassicConnectivityController.RowViews(
            binding.iconGps,
            binding.txtGpsTitle,
            binding.txtGpsDetail
        )
    )

    fun renderVehicleReadings(
        rangeKm: Int,
        consumption: InstantConsumptionReading?,
        average: com.ruben.launcherruby.hardware.canbus.state.AverageConsumptionReading? = null
    ) {
        if (!hasRenderedVehicleReadings || lastRangeKm != rangeKm) {
            lastRangeKm = rangeKm
            val range = com.ruben.launcherruby.ui.home.telemetry.HomeTelemetryFormatter.formatRange(rangeKm).takeUnless { it == "--" } ?: "— km"
            if (binding.txtClassicRange.text.toString() != range) binding.txtClassicRange.text = range
        }
        val context = binding.root.context
        if (!hasRenderedVehicleReadings || lastConsumption != consumption) {
            lastConsumption = consumption
            val fuel = consumption?.let {
                (if (it.validation == ConsumptionValidation.UNVALIDATED) "≈ " else "") +
                    String.format(java.util.Locale.getDefault(), "%.1f L/100 km", it.litersPer100Km)
            } ?: "— L/100 km"
            if (binding.txtClassicConsumption.text.toString() != fuel) binding.txtClassicConsumption.text = fuel
            val help = context.getString(when (consumption?.source) {
                ConsumptionSource.TORQUE -> R.string.classic_consumption_torque_help
                ConsumptionSource.RAISE_PSA -> R.string.classic_consumption_can_help
                null -> R.string.classic_consumption_unavailable_help
            })
            if (binding.classicConsumptionCell.tooltipText != help) binding.classicConsumptionCell.tooltipText = help
        }
        if (!hasRenderedVehicleReadings || lastAverage != average) {
            lastAverage = average
            binding.txtClassicAverageLabel.setText(when {
                average?.historical == true -> R.string.classic_average_historical
                average?.estimated == true -> R.string.classic_average_estimated
                else -> R.string.classic_average_title
            })
            val mean = average?.let { context.getString(if (it.estimated) R.string.classic_average_value else R.string.classic_average_reported_value, it.litersPer100Km) }
                ?: context.getString(R.string.classic_average_empty)
            if (binding.txtClassicAverage.text.toString() != mean) binding.txtClassicAverage.text = mean
            binding.txtClassicAverage.contentDescription = average?.let {
                context.getString(if (it.estimated) R.string.classic_average_description else R.string.classic_average_reported_description, mean,
                    java.text.DateFormat.getDateTimeInstance().format(java.util.Date(it.recordedAtMs)))
            } ?: context.getString(R.string.classic_average_unavailable)
        }
        hasRenderedVehicleReadings = true
    }

    override fun bindShell() {
        views.txtVelocidad = null
        views.txtTiempoDock = null
        views.stubMapView = null
        views.btnModoNoche = null
        views.txtClock = binding.txtClockMap
        views.txtSongName = binding.txtSongName
        views.txtArtistAndAlbum = binding.txtArtistAndAlbum
        views.txtNextTrack = binding.txtNextTrack
        views.imgAppActual = binding.imgAppActual
        views.btnSpotifyPlaylists = binding.btnSpotifyPlaylists
        views.btnPlayPause = binding.btnPlayPause
        views.imgAlbum = binding.imgAlbum
        views.albumCard = binding.cardAlbum
        views.musicWidget = binding.musicWidget
        views.btnSelectorMusica = binding.btnSelectorMusica
        views.musicProgress = binding.musicProgress
        views.musicProgressBlock = binding.musicProgressBlock
        views.musicProgressRing = binding.musicProgressRing
        views.musicProgressTouch = binding.musicProgressTouch
        views.musicProgressContainer = binding.progressContainer
        views.musicAlbumBackdrop = binding.musicAlbumBackdrop
        views.musicBackdropHost = binding.classicMusicCard
        views.musicBackdropProfile = HomeMusicBackdropProfile.CLASSIC
        views.musicBackdropForegroundAnchors = HomeMusicBackdropForegroundAnchors(
            horizontalContent = listOf(binding.txtSongName, binding.txtArtistAndAlbum),
            bottomControls = listOf(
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
        views.txtTimeCurrent = binding.txtTimeCurrent
        views.txtTimeTotal = binding.txtTimeTotal
        views.radioWaveView = binding.radioWaveView
        views.controlsLayout = binding.controlsLayout
        views.btnPrev = binding.btnPrev
        views.btnNext = binding.btnNext
        views.btnShuffle = binding.btnShuffle
        views.btnRepeat = binding.btnRepeat
        views.animatedBackground = binding.musicAnimatedBackground
        views.musicAnimatedBackground = binding.musicAnimatedBackground.apply {
            setMusicPanelPresentation(true)
            setMaxColorChannel(76)
        }
        views.backgroundGradient = null
        views.txtThermalWarningGlobal = binding.txtThermalWarningGlobal
        views.txtKmh = binding.txtKmh

        views.phoneWidget = binding.phoneWidget
        views.phoneAnimatedBackground = binding.phoneAnimatedBackground
        views.imgPhoneIcon = binding.imgPhoneIcon
        views.txtPhoneStatus = binding.txtPhoneStatus
        views.txtPhonePrimary = binding.txtPhonePrimary
        views.txtPhoneSecondary = binding.txtPhoneSecondary

        views.safeRouteViewClassic = binding.safeRouteViewClassic
        binding.safeRouteViewClassic.setRangeVisible(false)

        with(binding.classicVerticalDock) {
            views.btnHome = btnHome
            views.btnPhone = btnPhone
            views.btnApps = btnApps
            views.btnMusic = btnMusic
            views.btnNav = btnNav
            views.btnWeb = btnWeb
            views.btnSettings = btnSettings
            views.btnProfile = btnProfile
            views.btnProfileTouchTarget = btnProfile
        }

        binding.classicWeatherCard.setOnClickListener { onWeatherRefresh() }
        binding.rowBluetooth.setOnClickListener {
            navigator.open(ClassicSettingsDestination.BLUETOOTH)
        }
        binding.rowWifi.setOnClickListener {
            navigator.open(ClassicSettingsDestination.WIFI)
        }
        binding.rowGps.setOnClickListener {
            navigator.open(ClassicSettingsDestination.LOCATION)
        }
    }

    fun renderSpeed(speedKmh: Int?) {
        binding.classicSpeedometer.setSpeed(speedKmh)
    }

    fun renderBearing(bearingDeg: Float?) {
        binding.classicSpeedometer.setBearing(bearingDeg)
    }

    fun onGpsStatus(status: HomeGpsStatus) {
        connectivityController.onGpsStatus(status)
        if (status != HomeGpsStatus.FRESH) renderBearing(null)
    }

    fun setThermalLevel(level: ThermalLevel) {
        binding.classicSpeedometer.setThermalLevel(level)
    }

    fun setSpeedVisible(visible: Boolean) {
        binding.classicSpeedCard.visibility = if (visible) View.VISIBLE else View.INVISIBLE
    }

    override fun renderWeather(state: WeatherUiState) {
        binding.txtWeatherTemperature.setTextIfChanged(state.tempStr)
        binding.imgWeatherIcon.imageTintList = null
        binding.imgWeatherIcon.setImageResource(state.iconRes)
        binding.txtWeatherDescription.setTextIfChanged(state.weatherDesc)
        binding.txtWeatherCity.setTextIfChanged(state.cityName)
        binding.txtWeatherSource.setTextIfChanged(state.sourceLabel)
        binding.txtWeatherSource.setTextColorIfChanged(MusicPanelContrastPolicy.safeForeground(state.sourceColor))
        binding.txtWeatherTemperature.setAlphaIfChanged(state.staleAlpha)
        binding.imgWeatherIcon.setAlphaIfChanged(state.staleAlpha)
    }

    fun onGnssSignal(snapshot: GnssSignalSnapshot) {
        connectivityController.onGnssSignal(snapshot)
    }

    fun applyThemeColors(primary: Int, secondary: Int, accent: Int) {
        val colors = Triple(primary, secondary, accent)
        if (colors == lastThemeColors) return
        val style = ClassicSpeedThemeStyleResolver.resolve(primary, secondary, accent)
        binding.classicSpeedThemeBackground.background = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(style.startColor, style.endColor)
        ).apply {
            cornerRadius = binding.root.resources.getDimension(R.dimen.classic_card_radius)
        }

        val tint = ColorStateList.valueOf(accent)
        binding.classicSpeedometer.setThemeColors(style.accentColor, style.compassTextColor)
        binding.classicVolumeCard.classicVolumeSeek.progressTintList = tint
        binding.classicVolumeCard.classicVolumeSeek.thumbTintList = tint
        val musicTint = ColorStateList.valueOf(MusicPanelContrastPolicy.safeForeground(accent))
        binding.btnSelectorMusica.imageTintList = musicTint
        binding.btnPlayPause.imageTintList = musicTint
        binding.classicVolumeCard.btnVolumeDown.imageTintList = tint
        binding.classicVolumeCard.btnVolumeUp.imageTintList = tint
        binding.txtWeatherCity.setTextColor(accent)
        binding.txtPhoneStatus.setTextColor(accent)
        lastThemeColors = colors
    }

    override fun start() {
        if (!JancarMcuEventMonitor.state.value.powerAwake) {
            pause()
            return
        }
        binding.classicSpeedometer.setMotionActive(true)
        volumeController.start()
        connectivityController.start()
    }

    override fun resume() = start()

    override fun pause() {
        onGpsStatus(HomeGpsStatus.INACTIVE)
        binding.classicSpeedometer.setMotionActive(false)
        volumeController.stop()
        connectivityController.stop()
    }

    override fun destroy() {
        onGpsStatus(HomeGpsStatus.INACTIVE)
        binding.classicSpeedometer.setMotionActive(false)
        binding.classicWeatherCard.setOnClickListener(null)
        binding.rowBluetooth.setOnClickListener(null)
        binding.rowWifi.setOnClickListener(null)
        binding.rowGps.setOnClickListener(null)
        connectivityController.stop()
        volumeController.release()
    }
}
