package com.ruben.launcherruby.ui.home.dashboard

import com.ruben.launcherruby.ui.common.LauncherDialogBuilder

import com.ruben.launcherruby.core.diagnostics.performance.FrameSectionPolicy
import android.view.View
import androidx.appcompat.app.AlertDialog
import com.ruben.launcherruby.hardware.obd.C4FapProbe
import com.ruben.launcherruby.hardware.obd.C4FapReading
import com.ruben.launcherruby.hardware.obd.ObdDashboardReading
import com.ruben.launcherruby.ui.home.WeatherUiState
import androidx.core.graphics.toColorInt
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.events.LauncherEventBus
import com.ruben.launcherruby.utils.JancarMcuEventMonitor
import com.ruben.launcherruby.core.thermal.ThermalLevel
import com.ruben.launcherruby.databinding.ActivityHomePerformanceBinding
import com.ruben.launcherruby.ui.home.HomeViews
import com.ruben.launcherruby.ui.home.music.HomeMusicBackdropProfile
import com.ruben.launcherruby.ui.home.music.HomeMusicBackdropForegroundAnchors
import com.ruben.launcherruby.ui.home.TelemetryUiState
import com.ruben.launcherruby.ui.home.telemetry.HomeTelemetryFormatter
import com.ruben.launcherruby.ui.home.telemetry.TripComputer
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Owns Performance's view binding and presentation; capture and safety stay in their owners. */
class HomePerformanceDashboardController(
    internal val binding: ActivityHomePerformanceBinding,
    private val views: HomeViews,
    private val tripComputer: TripComputer,
    private val renderCruiseWeather: (WeatherUiState) -> Unit = {}
) : HomeDashboardPresentation {
    override val dashboardType: String get() = "performance"
    override val frameSection: String get() = FrameSectionPolicy.SECTION_PERFORMANCE
    override val root: View get() = binding.root
    private val speedSource = HomeSpeedSourceCoordinator()
    private var speedInKm = true
    private var tripResetDialog: AlertDialog? = null
    private var vehicleTelemetry: TelemetryUiState? = null
    private var obdReading: ObdDashboardReading? = null
    private var lastTelemetryStatus: LauncherEventBus.TelemetryStatus = LauncherEventBus.TelemetryStatus.UNKNOWN
    private val _obdActiveState = MutableStateFlow(false)
    internal val obdActiveState: StateFlow<Boolean> = _obdActiveState.asStateFlow()

    override fun resume() {
        _obdActiveState.value = true
        setMotionActive(true)
    }

    override fun pause() {
        _obdActiveState.value = false
        tripResetDialog?.dismiss()
        setMotionActive(false)
        onObdReading(null)
    }

    private fun setMotionActive(active: Boolean) {
        binding.tachoViewPerformance.setMotionActive(active)
        views.gaugeTurbo?.setMotionActive(active)
        views.gaugeCoolant?.setMotionActive(active)
        views.gaugeLoad?.setMotionActive(active)
        views.gaugeIntake?.setMotionActive(active)
        views.gaugeVoltage?.setMotionActive(active)
        views.gaugeOil?.setMotionActive(active)
        views.gaugeThrottle?.setMotionActive(active)
        views.gaugeMap?.setMotionActive(active)
    }

    override fun destroy() = pause()

    override fun onGpsSpeed(speedKmh: Int?) {
        if (speedSource.onGps(speedKmh)) renderSpeed(speedSource.speedKmh)
    }

    override fun setSpeedUnit(inKm: Boolean) {
        speedInKm = inKm
        lastRenderedSpeedInKm = null
        views.txtKmh?.setTextIfChanged(HomeTelemetryFormatter.speedUnit(inKm))
        renderTripUnitLabels()
        renderSpeed(speedSource.speedKmh)
        renderTrip()
        cacheFap = null
        renderFapReading(lastFapReading)
    }

    private var lastRenderedSpeedKmh: Int? = null
    private var lastRenderedSpeedInKm: Boolean? = null

    private fun renderSpeed(speedKmh: Int?) {
        if (lastRenderedSpeedInKm == speedInKm && lastRenderedSpeedKmh == speedKmh) return
        lastRenderedSpeedInKm = speedInKm
        lastRenderedSpeedKmh = speedKmh
        views.txtVelocidad?.setTextIfChanged(HomeTelemetryFormatter.formatSpeed(speedKmh, speedInKm))
    }

    override fun renderTelemetry(state: TelemetryUiState, nowMs: Long) {
        vehicleTelemetry = state
        renderCurrentTelemetry(state)
    }

    internal fun onObdReading(reading: ObdDashboardReading?) {
        if (obdReading == reading) return
        obdReading = reading
        renderTelemetryStatus()
        renderCurrentTelemetry(vehicleTelemetry ?: TelemetryUiState())
    }

    private fun renderCurrentTelemetry(vehicle: TelemetryUiState) {
        val state = mergePerformanceTelemetry(vehicle, obdReading)
        binding.tachoViewPerformance.setRpm(state.rpm)
        onTelemetry(state)
    }

    override fun renderWeather(state: WeatherUiState) = renderCruiseWeather(state)

    override fun invalidateTelemetryCache() {
        cacheBoost = null
        cacheTelemetry = null
        cacheFap = null
        cacheTripDist = null
        cacheTripAvg = null
        cacheTripTime = null
        cacheDoorStatus = null
        cacheLightsStatus = null
        lastRenderedSpeedInKm = null
        renderSpeed(speedSource.speedKmh)
        renderTrip()
        renderFapReading(lastFapReading)
    }

    private var lastFapReading: C4FapReading? = null

    // Dirty-check caches: evitan relayout por tick cuando el texto no cambia.
    private var cacheBoost: String? = null
    private var cacheTelemetry: String? = null
    private var cacheFap: String? = null
    private var cacheTripDist: String? = null
    private var cacheTripAvg: String? = null
    private var cacheTripTime: String? = null
    private var cacheDoorStatus: String? = null
    private var cacheLightsStatus: String? = null

    override fun bindShell() {
        views.txtClock = binding.txtWeatherTimeCruise; views.txtVelocidad = binding.txtVelocidadPerf; views.txtTiempoDock = null
        views.txtSongName = null; views.txtArtistAndAlbum = null; views.imgAppActual = null
        views.txtNextTrack = null
        views.btnPlayPause = null; views.imgAlbum = binding.albumArtCruise; views.albumCard = binding.cardAlbumCruise; views.musicWidget = null
        views.musicAlbumBackdrop = binding.musicAlbumBackdropPerf
        views.musicBackdropHost = binding.cruiseMusicStripPerf
        views.musicBackdropProfile = HomeMusicBackdropProfile.PERFORMANCE
        views.musicBackdropForegroundAnchors = HomeMusicBackdropForegroundAnchors(
            horizontalContent = listOf(
                binding.txtTitleCruise,
                binding.txtArtistCruise,
                binding.musicExtraControlsCruise,
                binding.btnPrevCruise,
                binding.btnNextCruise
            )
        )
        views.musicProgress = null; views.musicProgressBlock = null; views.musicProgressRing = null; views.btnSelectorMusica = null
        views.musicProgressTouch = null

        views.iconGps = binding.root.findViewById(R.id.iconGps)
        views.iconBluetooth = binding.root.findViewById(R.id.iconBluetooth)
        views.txtThermalWarningGlobal = binding.root.findViewById(R.id.txtThermalWarningGlobal)

        views.btnHome = binding.bottomDock.btnHome; views.btnPhone = binding.bottomDock.btnPhone; views.btnApps = binding.bottomDock.btnApps; views.btnMusic = binding.bottomDock.btnMusic
        views.btnNav = binding.bottomDock.btnNav; views.btnWeb = binding.bottomDock.btnWeb; views.btnSettings = binding.bottomDock.btnSettings
        views.btnProfile = binding.bottomDock.btnProfile
        views.btnProfileTouchTarget = binding.bottomDock.profileCell
        views.animatedBackground = binding.animatedBackground; views.radioWaveView = null
        views.musicAnimatedBackground = binding.musicAnimatedBackgroundPerf.apply {
            setMusicPanelPresentation(true)
            setMaxColorChannel(76)
        }

        views.safeRouteViewPerformance = binding.safeRouteViewPerformance
        views.txtKmh = binding.root.findViewById(R.id.txtKmh)
        bindGauges()
        renderTripUnitLabels()
        renderTrip()
        renderFapReading(C4FapProbe.currentReading())
    }

    override fun renderSweep(rpm: Int, speed: Int?) {
        binding.tachoViewPerformance.renderSweep(rpm)
    }

    fun renderDate(date: String) { binding.txtWeatherDateCruise.setTextIfChanged(date) }

    fun renderThermalStatus(text: String, hot: Boolean) {
        val color = if (hot) COLOR_TEXT_WARNING else COLOR_TEXT_MUTED
        binding.txtThermalStatusPerf.setTextIfChanged(text)
        binding.txtThermalStatusPerf.setTextColorIfChanged(color)
        binding.txtThermalStatusCruise.setTextIfChanged(text)
        binding.txtThermalStatusCruise.setTextColorIfChanged(color)
    }

    fun bindTripReset() {
        binding.btnResetTripPerf.setOnClickListener {
            if (!root.isAttachedToWindow || tripResetDialog?.isShowing == true) return@setOnClickListener
            val dialog = LauncherDialogBuilder(root.context)
                .setTitle(R.string.trip_reset_title)
                .setMessage(R.string.trip_reset_message)
                .setNegativeButton(R.string.trip_cancel, null)
                .setPositiveButton(R.string.trip_reset) { _, _ ->
                    if (root.isAttachedToWindow) {
                        tripComputer.reset()
                        renderTrip()
                    }
                }
                .create()
            dialog.setOnDismissListener { if (tripResetDialog === dialog) tripResetDialog = null }
            tripResetDialog = dialog
            dialog.show()
        }
    }

    /** Integra la última muestra mientras Performance está visible. */
    fun onTripTick(speedKmh: Int?, sampledAtMs: Long?, nowMillis: Long) {
        val power = JancarMcuEventMonitor.state.value
        tripComputer.tick(speedKmh, sampledAtMs, nowMillis, power.powerAwake, power.powerRevision)
        renderTrip()
    }

    fun pauseTrip() {
        tripComputer.pause()
    }

    /** Publica los 8 gauges de este binding en el holder compartido HomeViews. */
    fun bindGauges() {
        views.gaugeTurbo = binding.gaugeTurbo
        views.gaugeCoolant = binding.gaugeCoolant
        views.gaugeLoad = binding.gaugeLoad
        views.gaugeIntake = binding.gaugeIntake
        views.gaugeVoltage = binding.gaugeVoltage
        views.gaugeOil = binding.gaugeOil
        views.gaugeThrottle = binding.gaugeThrottle
        views.gaugeMap = binding.gaugeMap
        setThermalLevel(LauncherEventBus.health.value.thermalLevel)
    }

    fun setThermalLevel(level: ThermalLevel) {
        binding.tachoViewPerformance.setThermalLevel(level)
        binding.gaugeTurbo.setThermalLevel(level)
        binding.gaugeCoolant.setThermalLevel(level)
        binding.gaugeLoad.setThermalLevel(level)
        binding.gaugeIntake.setThermalLevel(level)
        binding.gaugeVoltage.setThermalLevel(level)
        binding.gaugeOil.setThermalLevel(level)
        binding.gaugeThrottle.setThermalLevel(level)
        binding.gaugeMap.setThermalLevel(level)
    }

    fun applyVisualEffects(neon: Boolean, metal: Boolean) {
        binding.tachoViewPerformance.isNeonGlowEnabled = neon
        views.gaugeTurbo?.isMetalGlowEnabled = metal
        views.gaugeCoolant?.isMetalGlowEnabled = metal
        views.gaugeLoad?.isMetalGlowEnabled = metal
        views.gaugeIntake?.isMetalGlowEnabled = metal
        views.gaugeVoltage?.isMetalGlowEnabled = metal
        views.gaugeOil?.isMetalGlowEnabled = metal
        views.gaugeThrottle?.isMetalGlowEnabled = metal
        views.gaugeMap?.isMetalGlowEnabled = metal
    }

    fun onTelemetry(state: TelemetryUiState) {
        binding.txtRpmPerf.setTextIfChanged(state.rpmText)

        if (speedSource.onTelemetry(state.speed)) renderSpeed(speedSource.speedKmh)

        if (state.boostText != cacheBoost) {
            binding.txtBoostPerf.text = state.boostText
            cacheBoost = state.boostText
        }

        // Valor desconocido → NaN → el gauge muestra "--" en vez de un cero falso pegado al mínimo
        // (antes aceite desconocido se veía como 40°C y voltaje como 10V).
        // El arco mantiene su color fijo por gauge; SOLO el texto del valor cambia de
        // color según la zona (frío/normal/precaución/peligro), calibrado para el C4 1.6 HDi.
        val turbo   = HomeTelemetryFormatter.floatValueOrNaN(state.turboBoost)
        val coolant = HomeTelemetryFormatter.intValueOrNaN(state.coolantTemp)
        val load    = HomeTelemetryFormatter.floatValueOrNaN(state.engineLoad)
        val intake  = HomeTelemetryFormatter.intValueOrNaN(state.intakeTemp)
        val voltage = HomeTelemetryFormatter.floatValueOrNaN(state.batteryVoltage)
        val oil     = HomeTelemetryFormatter.intValueOrNaN(state.oilTemp)

        views.gaugeTurbo?.apply { setData(turbo, 0f, 2f, "TURBO", "BAR", COLOR_GAUGE_TURBO); setValueColor(GaugeThresholds.boost(turbo)) }
        views.gaugeCoolant?.apply { setData(coolant, 40f, 120f, "COOLANT", "°C", COLOR_GAUGE_COOLANT); setValueColor(GaugeThresholds.coolant(coolant)) }
        // Load no es métrica de seguridad → sin coloreado de zona (arco fijo).
        views.gaugeLoad?.setData(load, 0f, 100f, "LOAD", "%", COLOR_GAUGE_LOAD)
        views.gaugeIntake?.apply { setData(intake, 0f, 60f, "INTAKE", "°C", COLOR_GAUGE_INTAKE); setValueColor(GaugeThresholds.intake(intake)) }
        views.gaugeVoltage?.apply { setData(voltage, 10f, 15f, "VOLTAGE", "V", COLOR_GAUGE_VOLTAGE); setValueColor(GaugeThresholds.voltage(voltage)) }
        views.gaugeOil?.apply { setData(oil, 40f, 150f, "OIL", "°C", COLOR_GAUGE_OIL); setValueColor(GaugeThresholds.oil(oil)) }

        // Sin coloreado de zona: no son métricas de seguridad, igual que LOAD.
        val throttle = HomeTelemetryFormatter.floatValueOrNaN(state.throttlePosition)
        val map      = HomeTelemetryFormatter.floatValueOrNaN(state.mapPressure)
        views.gaugeThrottle?.setData(throttle, 0f, 100f, "THROTTLE", "%", COLOR_GAUGE_THROTTLE)
        views.gaugeMap?.setData(map, 0f, 250f, "MAP", "KPA", COLOR_GAUGE_MAP)

        // Puertas/luces: ya parseados de CAN, sin mostrar en ningún dashboard hasta ahora.
        val doorText = HomeTelemetryFormatter.formatDoorStatus(state.doorsMask)
        if (doorText != cacheDoorStatus) {
            binding.txtDoorStatusCruise.text = doorText
            binding.txtDoorStatusCruise.setTextColor(
                if (HomeTelemetryFormatter.telemetryBooleanOrNull(state.doorsMask) == true) COLOR_TEXT_WARNING else COLOR_TEXT_NORMAL
            )
            cacheDoorStatus = doorText
        }
        val lightsText = HomeTelemetryFormatter.formatLightsStatus(state.lightsMask)
        if (lightsText != cacheLightsStatus) {
            binding.txtLightsStatusCruise.text = lightsText
            binding.txtLightsStatusCruise.setTextColor(
                if (HomeTelemetryFormatter.telemetryBooleanOrNull(state.lightsMask) == true) COLOR_TEXT_NORMAL else COLOR_TEXT_DIM
            )
            cacheLightsStatus = lightsText
        }
    }

    private fun renderTripUnitLabels() {
        binding.txtTripDistanceUnitPerf.setTextIfChanged(root.context.getString(
            R.string.trip_distance_unit, if (speedInKm) "km" else "mi"))
        binding.txtTripAvgUnitPerf.setTextIfChanged(root.context.getString(
            R.string.trip_average_unit, HomeTelemetryFormatter.speedUnit(speedInKm)))
        binding.txtFapLastRegenUnitPerf.setTextIfChanged(
            if (speedInKm) "ÚLT. REGEN · km" else "ÚLT. REGEN · mi"
        )
    }

    internal fun onC4FapReading(reading: C4FapReading?) {
        renderFapReading(reading)
    }

    private fun renderFapReading(reading: C4FapReading?) {
        lastFapReading = reading
        val key = "${reading?.regenerationActive}|${reading?.distanceSinceRegenerationKm}|$speedInKm"
        if (key == cacheFap) return
        cacheFap = key
        if (reading == null) {
            binding.txtFapRegenPerf.text = "--"
            binding.txtFapRegenPerf.setTextColor(COLOR_TEXT_DIM)
            binding.txtFapLastRegenPerf.text = "--"
            binding.txtFapLastRegenPerf.setTextColor(COLOR_TEXT_DIM)
            return
        }
        if (reading.regenerationActive) {
            binding.txtFapRegenPerf.text = "ACTIVA"
            binding.txtFapRegenPerf.setTextColor(COLOR_TEXT_WARNING)
        } else {
            binding.txtFapRegenPerf.text = "INACTIVA"
            binding.txtFapRegenPerf.setTextColor(COLOR_TEXT_BRIGHT)
        }
        val distance = if (speedInKm) reading.distanceSinceRegenerationKm
            else (reading.distanceSinceRegenerationKm * KM_TO_MILES).roundToInt()
        binding.txtFapLastRegenPerf.text = distance.toString()
        binding.txtFapLastRegenPerf.setTextColor(COLOR_TEXT_BRIGHT)
    }

    private fun renderTrip() {
        val tripDistText = HomeTelemetryFormatter.formatTripDistance(tripComputer.distanceKm, speedInKm)
        if (tripDistText != cacheTripDist) {
            binding.txtTripDistPerf.text = tripDistText
            cacheTripDist = tripDistText
        }
        val tripAvgText = HomeTelemetryFormatter.formatTripAvgSpeed(tripComputer.avgSpeedKmh, speedInKm)
        if (tripAvgText != cacheTripAvg) {
            binding.txtTripAvgSpeedPerf.text = tripAvgText
            cacheTripAvg = tripAvgText
        }
        val tripTimeText = HomeTelemetryFormatter.formatTripTime(tripComputer.elapsedMillis)
        if (tripTimeText != cacheTripTime) {
            binding.txtTripTimePerf.text = tripTimeText
            cacheTripTime = tripTimeText
        }
    }

    fun onStatus(status: LauncherEventBus.TelemetryStatus) {
        lastTelemetryStatus = status
        renderTelemetryStatus()
    }

    private fun renderTelemetryStatus() {
        val (texto, color) = if (obdReading != null) {
            val label = if (lastTelemetryStatus == LauncherEventBus.TelemetryStatus.CANBUS) {
                "CAN + OBD"
            } else {
                "OBD OK"
            }
            label to COLOR_TEXT_NORMAL
        } else {
            val label = when (lastTelemetryStatus) {
                LauncherEventBus.TelemetryStatus.CANBUS -> "CANBUS OK"
                LauncherEventBus.TelemetryStatus.TIMEOUT -> "SIN DATOS"
                LauncherEventBus.TelemetryStatus.UNKNOWN -> "CANBUS --"
            }
            val textColor = if (lastTelemetryStatus == LauncherEventBus.TelemetryStatus.TIMEOUT) {
                COLOR_TEXT_WARNING
            } else {
                COLOR_TEXT_NORMAL
            }
            label to textColor
        }
        if (texto == cacheTelemetry) return
        binding.txtTelemetryStatusPerf.text = texto
        binding.txtTelemetryStatusPerf.setTextColor(color)
        cacheTelemetry = texto
    }

    internal companion object {
        private const val KM_TO_MILES = 0.621371f
        private val COLOR_TEXT_BRIGHT = "#FFFFFFFF".toColorInt()
        private val COLOR_TEXT_MUTED = "#66FFFFFF".toColorInt()
        private val COLOR_GAUGE_TURBO   = "#4CAF50".toColorInt()
        private val COLOR_GAUGE_COOLANT = "#2196F3".toColorInt()
        private val COLOR_GAUGE_LOAD    = "#FF9800".toColorInt()
        private val COLOR_GAUGE_INTAKE  = "#9C27B0".toColorInt()
        private val COLOR_GAUGE_VOLTAGE = "#FFEB3B".toColorInt()
        private val COLOR_GAUGE_OIL     = "#F44336".toColorInt()
        private val COLOR_GAUGE_THROTTLE = "#00BCD4".toColorInt()
        private val COLOR_GAUGE_MAP     = "#8BC34A".toColorInt()
        private val COLOR_TEXT_WARNING  = "#FFFF7043".toColorInt()
        private val COLOR_TEXT_NORMAL   = "#88FFFFFF".toColorInt()
        private val COLOR_TEXT_DIM      = "#55FFFFFF".toColorInt()

        internal fun mergePerformanceTelemetry(
            vehicle: TelemetryUiState,
            obd: ObdDashboardReading?
        ): TelemetryUiState {
            if (obd == null) return vehicle
            val rpm = obd.rpm ?: vehicle.rpm
            val boost = obd.boostBar
            return vehicle.copy(
                rpm = rpm,
                rpmText = if (rpm > 0) rpm.toString() else "--",
                rpmBorderColor = when {
                    rpm >= GaugeThresholds.RPM_REDLINE -> 0xFFFF1744.toInt()
                    rpm >= GaugeThresholds.RPM_YELLOW -> 0xFFFF9100.toInt()
                    else -> 0x33FFFFFF
                },
                turboBoost = boost ?: vehicle.turboBoost,
                boostText = boost?.let(HomeTelemetryFormatter::formatBoost) ?: vehicle.boostText,
                coolantTemp = obd.coolantC ?: vehicle.coolantTemp,
                engineLoad = obd.loadPercent ?: vehicle.engineLoad,
                intakeTemp = obd.intakeC ?: vehicle.intakeTemp,
                batteryVoltage = obd.moduleVoltage ?: vehicle.batteryVoltage,
                oilTemp = obd.oilC ?: vehicle.oilTemp,
                throttlePosition = obd.throttlePercent ?: vehicle.throttlePosition,
                mapPressure = obd.mapKpa?.toFloat() ?: vehicle.mapPressure
            )
        }
    }
}
