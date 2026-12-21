package com.ruben.launcherruby.ui.home.dashboard

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import com.ruben.launcherruby.core.diagnostics.performance.FrameSectionPolicy
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import com.ruben.launcherruby.hardware.canbus.CarTelemetryManager
import com.ruben.launcherruby.hardware.obd.ObdDashboardTelemetry
import com.ruben.launcherruby.hardware.obd.C4FapReading
import com.ruben.launcherruby.hardware.obd.ObdLiveStage
import com.ruben.launcherruby.hardware.obd.ObdLiveState
import com.ruben.launcherruby.hardware.canbus.diagnostics.HvacSetpoint
import java.text.DateFormat
import java.text.NumberFormat
import java.util.Date
import kotlin.math.roundToInt
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.thermal.ThermalLevel
import com.ruben.launcherruby.databinding.ActivityHomeBinding
import com.ruben.launcherruby.databinding.LayoutClassicPhoneWidgetBinding
import com.ruben.launcherruby.features.maps.BestEffortCleanupRunner
import com.ruben.launcherruby.features.maps.location.GnssSignalSnapshot
import com.ruben.launcherruby.ui.home.music.MusicPanelContrastPolicy
import com.ruben.launcherruby.ui.home.music.HomeMusicBackdropProfile
import com.ruben.launcherruby.ui.home.music.HomeMusicBackdropForegroundAnchors
import com.ruben.launcherruby.ui.home.HomeViews
import com.ruben.launcherruby.ui.home.WeatherUiState
import com.ruben.launcherruby.ui.home.TelemetryUiState
import com.ruben.launcherruby.hardware.canbus.state.InstantConsumptionReading
import com.ruben.launcherruby.ui.home.telemetry.HomeTelemetryFormatter
import com.ruben.launcherruby.ui.home.telemetry.VehicleReadingsFormatter
import com.ruben.launcherruby.ui.home.map.HomeGpsStatus
import com.ruben.launcherruby.utils.JancarMcuEventMonitor

class HomeClassicDashboardController(
    context: Context,
    private val lifecycleScope: CoroutineScope,
    internal val binding: ActivityHomeBinding,
    private val views: HomeViews,
    private val onWeatherRefresh: () -> Unit
) : HomeDashboardPresentation {
    override val dashboardType: String get() = "classic"
    override val frameSection: String get() = FrameSectionPolicy.SECTION_CLASSIC
    override val root: View get() = binding.root
    private val weather = binding.classicWeatherCard
    private val speedSource = HomeSpeedSourceCoordinator()
    private val minimalLayout by lazy { ClassicMinimalLayout(binding) }
    private var minimal = false
    internal val isMinimal: Boolean get() = minimal
    private var showObd = true
    private var speedVisible = true
    private var lightMinimalSurface = false
    private var inKm = true
    private var started = false
    private var resumed = false
    private var lastWeatherSourceColor = 0x66FFFFFF
    private var fapJob: Job? = null
    private var fapReading: C4FapReading? = null
    private var batteryVoltage = Float.NaN
    private var vehicleRpm = 0
    private var driverHvacSetpoint: HvacSetpoint? = null
    private var coolantTemp = CarTelemetryManager.UNKNOWN_INT
    private var obdState = ObdLiveState.unavailable
    private var obdPage = 0
    private var obdPagerBound = false
    private val gearEstimator = com.ruben.launcherruby.hardware.obd.ObdGearEstimator()
    private var lastGearInput: Pair<Int?, Int?>? = null
    private var lastGearRpmMs: Long? = null
    private var lastGearSpeedMs: Long? = null
    private val _obdActiveState = MutableStateFlow(false)
    internal val obdActiveState: StateFlow<Boolean> = _obdActiveState.asStateFlow()
    private val hvacNumberFormat by lazy { NumberFormat.getNumberInstance().apply { maximumFractionDigits = 1 } }
    private var lastThemeColors: Triple<Int, Int, Int>? = null

    override fun renderTelemetry(state: TelemetryUiState, nowMs: Long) {
        if (speedSource.onTelemetry(state.speed)) renderSpeed(speedSource.speedKmh)
        if (!JancarMcuEventMonitor.state.value.powerAwake) return
        if (batteryVoltage.toBits() != state.batteryVoltage.toBits()) {
            batteryVoltage = state.batteryVoltage
            if (minimal) renderBattery()
        }
        if (driverHvacSetpoint != state.driverHvacSetpoint) {
            driverHvacSetpoint = state.driverHvacSetpoint
            if (minimal) renderHvac()
        }
        if (coolantTemp != state.coolantTemp) {
            coolantTemp = state.coolantTemp
            if (minimal) renderQuickStatus()
        }
        if (vehicleRpm != state.rpm) {
            vehicleRpm = state.rpm
            if (minimal && showObd && obdState.reading?.rpm == null) renderObdRpm()
        }
    }

    override fun onGpsSpeed(speedKmh: Int?) {
        if (speedSource.onGps(speedKmh)) renderSpeed(speedSource.speedKmh)
    }

    override fun setSpeedUnit(inKm: Boolean) {
        this.inKm = inKm
        renderSpeed(speedSource.speedKmh)
        binding.classicSpeedometer.setSpeedUnit(inKm)
        views.txtKmh?.setTextIfChanged(HomeTelemetryFormatter.speedUnit(inKm))
        binding.txtMinimalUnit.setTextIfChanged(HomeTelemetryFormatter.speedUnit(inKm))
        renderFap(fapReading)
    }

    override fun invalidateTelemetryCache() {
        resetMinimalReadings()
        lastRangeKm = null
        lastConsumption = null
        lastAverage = null
        hasRenderedVehicleReadings = false
        renderSpeed(speedSource.speedKmh)
    }

    private fun resetMinimalReadings() {
        batteryVoltage = Float.NaN
        vehicleRpm = 0
        driverHvacSetpoint = null
        coolantTemp = CarTelemetryManager.UNKNOWN_INT
        obdState = ObdLiveState.unavailable
        gearEstimator.reset()
        lastGearInput = null
        lastGearRpmMs = null
        lastGearSpeedMs = null
        if (minimal) {
            if (showObd) renderSpeed(speedSource.speedKmh)
            renderBattery()
            renderHvac()
            renderObdStatus()
            renderQuickStatus()
            renderMotorMetrics()
            if (showObd) renderObdRpm()
        }
    }

    private fun stopFapUpdates() {
        fapJob?.cancel()
        fapJob = null
        renderFap(null)
    }

    private var hasRenderedVehicleReadings = false
    private var lastRangeKm: Int? = null
    private var lastConsumption: InstantConsumptionReading? = null
    private var lastAverage: com.ruben.launcherruby.hardware.canbus.state.AverageConsumptionReading? = null

    override fun renderSweep(rpm: Int, speed: Int?) {
        if (minimal && showObd) binding.classicObdTacho.renderSweep(rpm)
    }

    private val navigator = ClassicSettingsNavigator.from(context)
    private val volumeController = HomeMediaVolumeController(
        context = context,
        seekBar = binding.classicVolumeCard.classicVolumeSeek,
        decrease = binding.classicVolumeCard.btnVolumeDown,
        increase = binding.classicVolumeCard.btnVolumeUp,
        verticalSlider = binding.classicVolumeCard.classicVolumeVerticalSeek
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
            val range = VehicleReadingsFormatter.formatRange(rangeKm, compact = false)
            if (binding.txtClassicRange.text.toString() != range) binding.txtClassicRange.text = range
        }
        val context = binding.root.context
        if (!hasRenderedVehicleReadings || lastConsumption != consumption) {
            lastConsumption = consumption
            val fuel = VehicleReadingsFormatter.formatInstant(consumption, compact = false)
            if (binding.txtClassicConsumption.text.toString() != fuel) binding.txtClassicConsumption.text = fuel
            val help = context.getString(VehicleReadingsFormatter.instantHelpRes(consumption))
            if (binding.classicConsumptionCell.tooltipText != help) binding.classicConsumptionCell.tooltipText = help
        }
        if (!hasRenderedVehicleReadings || lastAverage != average) {
            lastAverage = average
            binding.txtClassicAverageLabel.setText(VehicleReadingsFormatter.averageLabelRes(average))
            val mean = VehicleReadingsFormatter.formatAverage(context, average, compact = false)
            if (binding.txtClassicAverage.text.toString() != mean) binding.txtClassicAverage.text = mean
            binding.txtClassicAverage.contentDescription =
                VehicleReadingsFormatter.formatAverageContentDescription(context, average, mean)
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
        views.musicBackdropHost = binding.classicMusicPresentation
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

        weather.root.setOnClickListener { onWeatherRefresh() }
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
        if (minimal) {
            val displaySpeed = if (showObd) obdState.reading?.speedKmh ?: speedKmh else speedKmh
            val speed = HomeTelemetryFormatter.formatSpeed(displaySpeed, inKm)
            if (showObd) {
                binding.txtClassicObdSpeed.setTextIfChanged(
                    binding.root.context.getString(R.string.classic_obd_speed_value, speed, HomeTelemetryFormatter.speedUnit(inKm))
                )
            } else binding.txtMinimalSpeed.setTextIfChanged(speed)
        } else binding.classicSpeedometer.setSpeed(speedKmh)
    }

    fun setMinimal(enabled: Boolean, showObd: Boolean = true) {
        if (minimal == enabled && (!enabled || this.showObd == showObd)) return
        minimal = enabled
        this.showObd = showObd
        if (enabled && showObd) {
            binding.classicObdTacho.allowStartupCalibration = false
            binding.classicObdTacho.setMinFrameIntervalMs(50L)
        } else {
            binding.classicObdTacho.setMinFrameIntervalMs(0L)
        }
        minimalLayout.apply(enabled, showObd, speedVisible)
        if (enabled) {
            if (showObd) {
                minimalLayout.fap?.let(::bindObdPager)
                renderBattery()
                renderObdStatus()
                renderQuickStatus()
                renderMotorMetrics()
                renderObdRpm()
                renderFap(fapReading)
            } else {
                obdState = ObdLiveState.unavailable
                gearEstimator.reset()
                lastGearInput = null
                lastGearRpmMs = null
                lastGearSpeedMs = null
            }
            renderHvac()
            if (resumed && showObd) startFapUpdates() else stopFapUpdates()
        } else {
            lightMinimalSurface = false
            binding.classicObdTacho.setLightSurface(false)
            obdState = ObdLiveState.unavailable
            gearEstimator.reset()
            lastGearInput = null
            lastGearRpmMs = null
            lastGearSpeedMs = null
            stopFapUpdates()
        }
        syncObdActive()
        renderWeatherSourceBadge()
        binding.classicSpeedometer.setMotionActive(started && !enabled)
        binding.classicObdTacho.setMotionActive(started && enabled && showObd)
        renderSpeed(speedSource.speedKmh)
    }

    internal fun setMinimalSurfaceTone(lightMinimal: Boolean) {
        if (!minimal || lightMinimalSurface == lightMinimal) return
        lightMinimalSurface = lightMinimal
        binding.classicObdTacho.setLightSurface(lightMinimal)
        minimalLayout.fap?.let(::updateObdPageDots)
        renderWeatherSourceBadge()
    }

    internal fun onObdState(state: ObdLiveState) {
        // PID timestamps and raw diagnostics are displayed in Connections, not on this dashboard.
        val displayState = ObdLiveState(state.stage, state.reading)
        val rpmMs = state.pids["010C"]?.receivedAtMs
        val speedMs = state.pids["010D"]?.receivedAtMs
        val hasObdTimestamps = rpmMs != null || speedMs != null
        val newGearSample = if (hasObdTimestamps) {
            rpmMs != lastGearRpmMs || speedMs != lastGearSpeedMs
        } else {
            obdState.reading?.rpm != state.reading?.rpm || obdState.reading?.speedKmh != state.reading?.speedKmh
        }
        if (obdState == displayState && !newGearSample) return
        val speedChanged = obdState.reading?.speedKmh != state.reading?.speedKmh
        obdState = displayState
        if (minimal && showObd) {
            if (speedChanged) renderSpeed(speedSource.speedKmh)
            renderBattery()
            renderObdStatus()
            renderQuickStatus()
            renderMotorMetrics()
            renderObdRpm(forceGearSample = newGearSample)
            if (hasObdTimestamps) {
                lastGearRpmMs = rpmMs
                lastGearSpeedMs = speedMs
            } else {
                lastGearRpmMs = null
                lastGearSpeedMs = null
            }
        }
    }

    private fun bindObdPager(panel: com.ruben.launcherruby.databinding.LayoutClassicFapBinding) {
        if (obdPagerBound) {
            setObdPage(obdPage)
            return
        }
        obdPagerBound = true
        val touchSlop = ViewConfiguration.get(panel.root.context).scaledTouchSlop
        var downX = 0f
        var downY = 0f
        var swiped = false
        panel.classicObdPageDots.setOnClickListener {
            setObdPage(if (obdPage == 0) 1 else 0)
        }
        panel.classicFapReading.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.x
                    downY = event.y
                    swiped = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!swiped) {
                        val dx = event.x - downX
                        val dy = event.y - downY
                        if (abs(dx) > touchSlop && abs(dx) > abs(dy) * 1.2f) {
                            setObdPage(if (dx < 0f) 1 else 0)
                            swiped = true
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!swiped) view.performClick()
                    true
                }
                else -> false
            }
        }
        setObdPage(obdPage)
    }

    internal fun setObdPage(index: Int) {
        val panel = minimalLayout.fap ?: return
        obdPage = index.coerceIn(0, 1)
        if (panel.classicObdPages.displayedChild != obdPage) {
            panel.classicObdPages.displayedChild = obdPage
        }
        updateObdPageDots(panel)
    }

    private fun updateObdPageDots(panel: com.ruben.launcherruby.databinding.LayoutClassicFapBinding) {
        val density = panel.root.resources.displayMetrics.density
        val activeColor = if (lightMinimalSurface) 0xFF14181F.toInt() else 0xFFFFFFFF.toInt()
        val inactiveColor = if (lightMinimalSurface) 0x5514181F else 0x55FFFFFF
        listOf(panel.dotClassicObdPage0, panel.dotClassicObdPage1).forEachIndexed { idx, dot ->
            val active = idx == obdPage
            dot.layoutParams = dot.layoutParams.apply {
                width = ((if (active) 14f else 6f) * density + 0.5f).toInt()
            }
            dot.background = GradientDrawable().apply {
                setColor(if (active) activeColor else inactiveColor)
                cornerRadius = 999f * density
            }
        }
        panel.classicObdPageDots.contentDescription = panel.root.context.getString(
            if (obdPage == 0) R.string.classic_obd_page_fap else R.string.classic_obd_page_motor
        )
    }

    private fun renderObdRpm(forceGearSample: Boolean = false) {
        if (!minimal || !showObd) return
        val reading = obdState.reading
        val rpm = reading?.rpm ?: vehicleRpm.takeIf { it > 0 }
        binding.classicObdTacho.setRpm(rpm ?: 0)
        val context = binding.root.context
        val unavailable = context.getString(R.string.classic_reading_unavailable)
        val label = rpm?.let { context.getString(R.string.classic_obd_rpm_value, it) } ?: unavailable
        binding.txtClassicObdRpm.setTextIfChanged(label)
        renderObdGear(forceGearSample)
    }

    private fun renderObdGear(forceGearSample: Boolean = false) {
        val reading = obdState.reading
        val rpm = reading?.rpm
        val speed = reading?.speedKmh
        val input = rpm to speed
        if (!forceGearSample && input == lastGearInput) return
        lastGearInput = input
        val context = binding.root.context
        val unavailable = context.getString(R.string.classic_reading_unavailable)
        val gear = gearEstimator.estimate(rpm, speed)
        val gearLabel = gear?.let { context.getString(R.string.classic_obd_gear_value, it) } ?: unavailable
        binding.txtClassicObdGear.setTextIfChanged(gearLabel)
    }

    private fun renderMotorMetrics() {
        val panel = minimalLayout.fap ?: return
        val context = binding.root.context
        val unavailable = context.getString(R.string.classic_reading_unavailable)
        val reading = obdState.reading
        val intake = reading?.intakeC?.takeIf { it in -40..160 }
        val railBar = reading?.fuelRailKpa?.takeIf { it in 1..300_000 }?.let { (it / 100.0).roundToInt() }
        val baro = reading?.barometricKpa?.takeIf { it > 0 }
        val maf = reading?.mafGps?.takeIf { it.isFinite() && it >= 0.0 }
        panel.txtClassicIntake.setTextIfChanged(
            intake?.let { context.getString(R.string.classic_obd_intake_value, it) } ?: unavailable
        )
        panel.txtClassicThrottle.setTextIfChanged(
            railBar?.let { context.getString(R.string.classic_obd_fuel_rail_value, it) } ?: unavailable
        )
        panel.txtClassicBarometric.setTextIfChanged(
            baro?.let { context.getString(R.string.classic_obd_barometric_value, it) } ?: unavailable
        )
        panel.txtClassicMaf.setTextIfChanged(
            maf?.let { context.getString(R.string.classic_obd_maf_value, it) } ?: unavailable
        )
    }

    private fun syncObdActive() {
        _obdActiveState.value = resumed && minimal && showObd
    }

    private fun renderBattery() {
        val panel = minimalLayout.fap ?: return
        val context = binding.root.context
        val effectiveVoltage = HomeTelemetryFormatter.resolveBatteryVoltage(
            primary = batteryVoltage,
            secondary = obdState.reading?.moduleVoltage,
            adapter = obdState.reading?.adapterVoltage
        )
        val value = effectiveVoltage?.let { context.getString(R.string.classic_battery_value, it) }
        panel.txtClassicBattery.setTextIfChanged(value ?: context.getString(R.string.classic_reading_unavailable))
    }

    private fun renderHvac() {
        val context = binding.root.context
        val setpoint = driverHvacSetpoint
        val value = setpoint?.limit?.name
            ?: setpoint?.celsius?.takeIf(Float::isFinite)
                ?.let { context.getString(R.string.classic_hvac_celsius, hvacNumberFormat.format(it)) }
        weather.txtClassicHvac.setTextIfChanged(value ?: context.getString(R.string.classic_reading_unavailable))
    }

    private fun renderObdStatus() {
        val panel = minimalLayout.fap ?: return
        val label = when {
            obdState.stage == ObdLiveStage.LIVE && obdState.reading?.hasEcuData == true -> R.string.classic_obd_live
            obdState.stage == ObdLiveStage.READING_FAP -> R.string.classic_obd_reading_fap
            obdState.stage == ObdLiveStage.CONNECTING ||
                obdState.stage == ObdLiveStage.INITIALIZING ||
                obdState.stage == ObdLiveStage.CHECKING_ECU -> R.string.classic_obd_connecting
            else -> R.string.classic_obd_unavailable
        }
        panel.txtClassicObdStatus.setTextIfChanged(binding.root.context.getString(label))
    }

    private fun renderQuickStatus() {
        val panel = minimalLayout.quickStatus ?: return
        val context = binding.root.context
        val unavailable = context.getString(R.string.classic_reading_unavailable)
        val coolant = (obdState.reading?.coolantC ?: coolantTemp.takeIf { it != CarTelemetryManager.UNKNOWN_INT })
            ?.takeIf { it in -40..160 }
        val turbo = obdState.reading?.boostBar?.takeIf(Float::isFinite)
        val load = obdState.reading?.loadPercent?.takeIf(Float::isFinite)?.roundToInt()?.coerceIn(0, 100)
        panel.txtClassicCoolant.setTextIfChanged(
            coolant?.let { context.getString(R.string.classic_quick_temp_c, it) } ?: unavailable
        )
        panel.txtClassicTurbo.setTextIfChanged(
            turbo?.let { context.getString(R.string.classic_quick_turbo_bar, it) } ?: unavailable
        )
        panel.txtClassicLoad.setTextIfChanged(
            load?.let { context.getString(R.string.classic_quick_load_pct, it) } ?: unavailable
        )
    }

    internal fun renderFap(reading: C4FapReading?) {
        fapReading = reading
        if (!minimal || !showObd) return
        val panel = minimalLayout.fap ?: return
        val context = binding.root.context
        val unavailable = context.getString(R.string.classic_reading_unavailable)
        panel.txtClassicFapTitle.setTextIfChanged(if (reading != null && reading.readAtMillis > 0) {
            val time = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(reading.readAtMillis))
            context.getString(R.string.classic_fap_title_time, time)
        } else context.getString(R.string.classic_fap_title))
        panel.txtClassicFapDistance.setTextIfChanged(if (reading == null) {
            context.getString(R.string.classic_fap_no_reading)
        } else {
            val distance = if (inKm) reading.distanceSinceRegenerationKm
                else HomeTelemetryFormatter.kmToMiles(reading.distanceSinceRegenerationKm.toFloat()).roundToInt()
            context.getString(R.string.classic_fap_distance, distance, if (inKm) "km" else "mi")
        })
        panel.txtClassicFapSoot.setTextIfChanged(
            reading?.let { context.getString(R.string.classic_fap_soot_value, it.sootGramsPerLitre) } ?: unavailable)
        panel.txtClassicFapPressure.setTextIfChanged(
            reading?.let { context.getString(R.string.classic_fap_pressure_value, it.differentialPressureMbar) } ?: unavailable)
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
        binding.classicObdTacho.setThermalLevel(level)
    }

    fun setSpeedVisible(visible: Boolean) {
        speedVisible = visible
        if (minimal) {
            minimalLayout.applySpeedVisibility(minimal = true, speedVisible = visible, showObd = showObd)
        } else {
            binding.classicSpeedCard.visibility = if (visible) View.VISIBLE else View.INVISIBLE
            binding.txtKmh.visibility = if (visible) View.VISIBLE else View.GONE
        }
    }

    override fun renderWeather(state: WeatherUiState) {
        weather.txtWeatherTemperature.setTextIfChanged(state.tempStr)
        weather.imgWeatherIcon.imageTintList = null
        weather.imgWeatherIcon.setImageResource(state.iconRes)
        weather.txtWeatherDescription.setTextIfChanged(state.weatherDesc)
        weather.txtWeatherCity.setTextIfChanged(state.cityName)
        weather.txtWeatherSource.setTextIfChanged(state.sourceLabel)
        lastWeatherSourceColor = state.sourceColor
        renderWeatherSourceTextColor()
        weather.txtWeatherTemperature.setAlphaIfChanged(state.staleAlpha)
        weather.imgWeatherIcon.setAlphaIfChanged(state.staleAlpha)
    }

    private fun renderWeatherSourceBadge() {
        val badge = weather.txtWeatherSource
        if (minimal && lightMinimalSurface) {
            badge.background = GradientDrawable().apply {
                setColor(0x14000000)
                cornerRadius = 999f * badge.resources.displayMetrics.density
            }
        } else {
            badge.setBackgroundResource(R.drawable.bg_classic_pill_badge)
        }
        renderWeatherSourceTextColor()
    }

    private fun renderWeatherSourceTextColor() {
        val textColor = if (minimal && lightMinimalSurface) {
            androidx.core.graphics.ColorUtils.blendARGB(lastWeatherSourceColor or 0xFF000000.toInt(), android.graphics.Color.BLACK, 0.78f)
        } else {
            MusicPanelContrastPolicy.safeForeground(lastWeatherSourceColor)
        }
        weather.txtWeatherSource.setTextColorIfChanged(textColor)
    }

    fun onGnssSignal(snapshot: GnssSignalSnapshot) {
        connectivityController.onGnssSignal(snapshot)
    }

    fun bindPhoneWidget() {
        if (views.phoneWidget != null) return
        val phone = LayoutClassicPhoneWidgetBinding.bind(binding.classicPhoneStub.inflate())
        views.phoneWidget = phone.root
        views.phoneAnimatedBackground = phone.phoneAnimatedBackground
        views.imgPhoneIcon = phone.imgPhoneIcon
        lastThemeColors?.third?.let { phone.txtPhoneStatus.setTextColor(it) }
        views.txtPhoneStatus = phone.txtPhoneStatus
        views.txtPhonePrimary = phone.txtPhonePrimary
        views.txtPhoneSecondary = phone.txtPhoneSecondary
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
        binding.classicVolumeCard.classicVolumeVerticalSeek.setColors(
            accent,
            androidx.core.content.ContextCompat.getColor(binding.root.context, R.color.classic_track_inactive)
        )
        val musicTint = ColorStateList.valueOf(MusicPanelContrastPolicy.safeForeground(accent))
        binding.btnSelectorMusica.imageTintList = musicTint
        binding.btnPlayPause.imageTintList = musicTint
        binding.classicVolumeCard.btnVolumeDown.imageTintList = tint
        binding.classicVolumeCard.btnVolumeUp.imageTintList = tint
        weather.txtWeatherCity.setTextColor(accent)
        views.txtPhoneStatus?.setTextColor(accent)
        lastThemeColors = colors
    }

    private fun startFapUpdates() {
        if (!(minimal && resumed && showObd)) return
        val fap = ObdDashboardTelemetry.live(root.context).fap
        renderFap(fap.current()?.lastReading)
        if (fapJob == null) fapJob = lifecycleScope.launch {
            fap.readings.collect { reading -> if (minimal && resumed && showObd) renderFap(reading) }
        }
    }

    override fun start() {
        if (!JancarMcuEventMonitor.state.value.powerAwake) {
            pause()
            return
        }
        started = true
        binding.classicSpeedometer.setMotionActive(!minimal)
        binding.classicObdTacho.setMotionActive(minimal && showObd)
        volumeController.start()
        connectivityController.start()
    }

    override fun resume() {
        start()
        if (!started) return
        resumed = true
        syncObdActive()
        startFapUpdates()
    }

    override fun pause() {
        started = false
        resumed = false
        if (minimal && showObd) setObdPage(0)
        syncObdActive()
        resetMinimalReadings()
        stopFapUpdates()
        onGpsStatus(HomeGpsStatus.INACTIVE)
        binding.classicSpeedometer.setMotionActive(false)
        binding.classicObdTacho.setMotionActive(false)
        volumeController.stop()
        connectivityController.stop()
    }

    override fun destroy() {
        started = false
        resumed = false
        BestEffortCleanupRunner.run(
            ::syncObdActive,
            ::stopFapUpdates,
            { onGpsStatus(HomeGpsStatus.INACTIVE) },
            { binding.classicSpeedometer.setMotionActive(false) },
            { binding.classicObdTacho.setMotionActive(false) },
            { minimalLayout.fap?.classicObdPageDots?.setOnClickListener(null) },
            { minimalLayout.fap?.classicFapReading?.setOnTouchListener(null) },
            { weather.root.setOnClickListener(null) },
            { binding.rowBluetooth.setOnClickListener(null) },
            { binding.rowWifi.setOnClickListener(null) },
            { binding.rowGps.setOnClickListener(null) },
            connectivityController::release,
            volumeController::release
        )?.let { throw it }
    }
}
