package com.ruben.launcherruby.ui.home.dashboard

import com.ruben.launcherruby.ui.common.LauncherDialogBuilder

import com.ruben.launcherruby.core.diagnostics.performance.FrameSectionPolicy
import android.view.View
import androidx.appcompat.app.AlertDialog
import com.ruben.launcherruby.hardware.obd.ObdDashboardTelemetry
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
    private var gpsSpeedKmh: Int? = null
    private val gauges = listOf(
        binding.gaugeTurbo,
        binding.gaugeCoolant,
        binding.gaugeLoad,
        binding.gaugeIntake,
        binding.gaugeVoltage,
        binding.gaugeOil,
        binding.gaugeThrottle,
        binding.gaugeMap
    )
    private val throttleLabel: String by lazy(LazyThreadSafetyMode.NONE) {
        root.context.getString(R.string.performance_throttle)
    }
    private val adapterVoltageLabel: String by lazy(LazyThreadSafetyMode.NONE) {
        root.context.getString(R.string.performance_adapter_voltage)
    }
    private var voltageAdapterLabelActive = false
    private var sweepActive = false
    private var speedInKm = true
    private var tripResetDialog: AlertDialog? = null
    private var vehicleTelemetry: TelemetryUiState? = null
    private var lastObdBoostBar: Float = Float.NaN
    private var lastObdBoostText: String? = null
    private var obdReading: ObdDashboardReading? = null
    private var readingFap = false
    private var lastTelemetryStatus: LauncherEventBus.TelemetryStatus = LauncherEventBus.TelemetryStatus.UNKNOWN
    private var lightMinimalSurface = false
    private var lastThermal: Triple<String, Boolean, Boolean>? = null
    private val _obdActiveState = MutableStateFlow(false)
    internal val obdActiveState: StateFlow<Boolean> = _obdActiveState.asStateFlow()

    override fun resume() {
        if (!JancarMcuEventMonitor.state.value.powerAwake) {
            pause()
            return
        }
        renderFapReading(ObdDashboardTelemetry.live(root.context).fap.current()?.lastReading)
        _obdActiveState.value = true
        setMotionActive(true)
    }

    override fun pause() {
        _obdActiveState.value = false
        sweepActive = false
        tripComputer.pause()
        val dialog = tripResetDialog
        tripResetDialog = null
        dialog?.dismiss()
        setMotionActive(false)
        onObdReading(null)
        renderFapReading(null)
    }

    private fun setMotionActive(active: Boolean) {
        binding.tachoViewPerformance.setMotionActive(active)
        gauges.forEach { it.setMotionActive(active) }
    }

    override fun destroy() = pause()

    override fun onGpsSpeed(speedKmh: Int?) {
        gpsSpeedKmh = speedKmh
        renderSpeed(gpsSpeedKmh)
    }

    override fun setSpeedUnit(inKm: Boolean) {
        if (speedInKm != inKm) invalidateTripUnits()
        speedInKm = inKm
        lastRenderedSpeedInKm = null
        views.txtKmh?.setTextIfChanged(HomeTelemetryFormatter.speedUnit(inKm))
        renderTripUnitLabels()
        renderSpeed(gpsSpeedKmh)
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

    internal fun onObdReading(reading: ObdDashboardReading?, readingFap: Boolean = false) {
        val previous = obdReading
        val readingChanged = previous != reading
        if (!readingChanged && this.readingFap == readingFap) return
        val statusChanged = previous?.hasEcuData != reading?.hasEcuData || this.readingFap != readingFap
        obdReading = reading
        this.readingFap = readingFap
        if (statusChanged) renderTelemetryStatus()
        if (readingChanged) renderCurrentTelemetry(vehicleTelemetry ?: TelemetryUiState())
    }

    internal fun setSweepActive(active: Boolean) {
        sweepActive = active
    }

    internal fun currentMergedRpm(): Int = obdReading?.rpm ?: vehicleTelemetry?.rpm ?: 0

    internal fun setTachoVisible(visible: Boolean) {
        val visibility = if (visible) View.VISIBLE else View.GONE
        if (binding.tachoViewPerformance.visibility == visibility) return
        if (visible) renderCurrentTelemetry(vehicleTelemetry ?: TelemetryUiState(), forceTacho = true)
        binding.tachoViewPerformance.visibility = visibility
    }

    private fun renderCurrentTelemetry(vehicle: TelemetryUiState, forceTacho: Boolean = false) {
        val obd = obdReading
        if (forceTacho || binding.tachoViewPerformance.visibility == View.VISIBLE) {
            val state = if (obd == null) {
                vehicle
            } else {
                val boost = obd.boostBar
                val cachedBoost = lastObdBoostText
                val boostText = when {
                    boost == null -> vehicle.boostText
                    boost == lastObdBoostBar && cachedBoost != null -> cachedBoost
                    else -> HomeTelemetryFormatter.formatBoost(boost).also {
                        lastObdBoostBar = boost
                        lastObdBoostText = it
                    }
                }
                mergePerformanceTelemetry(vehicle, obd, preformattedBoostText = boostText)
            }
            if (!sweepActive) binding.tachoViewPerformance.setRpm(state.rpm)
            onTelemetry(state)
        } else {
            renderGauges(vehicle, obd)
        }
    }

    override fun renderWeather(state: WeatherUiState) = renderCruiseWeather(state)

    override fun invalidateTelemetryCache() {
        cacheTelemetry = null
        cacheFap = null
        invalidateTripUnits()
        lastTripMinute = -1L
        lastRenderedSpeedInKm = null
        renderSpeed(gpsSpeedKmh)
        renderTrip()
        renderFapReading(lastFapReading)
        renderTelemetryStatus()
    }

    private var lastFapReading: C4FapReading? = null

    // Dirty-check caches: evitan relayout por tick cuando el texto no cambia.
    private var cacheTelemetry: String? = null
    private var cacheFap: Pair<C4FapReading?, Boolean>? = null
    private var lastTripDistanceKm = Double.NaN
    private var lastTripAverageKmh = Double.NaN
    private var lastTripMinute = -1L

    override fun bindShell() {
        views.txtClock = binding.txtWeatherTimeCruise; views.txtVelocidad = binding.txtVelocidadPerf; views.txtTiempoDock = null
        views.txtSongName = null; views.txtArtistAndAlbum = null; views.imgAppActual = null
        views.txtNextTrack = null
        views.btnPlayPause = null; views.imgAlbum = binding.albumArtCruise; views.albumCard = binding.cardAlbumCruise; views.musicWidget = null
        views.musicAlbumBackdrop = binding.musicAlbumBackdropPerf
        views.musicBackdropHost = binding.cruiseMusicStripPerf
        views.musicBackdropProfile = HomeMusicBackdropProfile.PERFORMANCE
        views.musicProgress = null; views.musicProgressBlock = null; views.musicProgressRing = null; views.btnSelectorMusica = null
        views.musicProgressTouch = null

        views.iconGps = binding.root.findViewById(R.id.iconGps)
        views.iconBluetooth = binding.root.findViewById(R.id.iconBluetooth)
        views.txtThermalWarningGlobal = binding.root.findViewById(R.id.txtThermalWarningGlobal)

        views.btnHome = binding.bottomDock.btnHome; views.btnPhone = binding.bottomDock.btnPhone; views.btnApps = binding.bottomDock.btnApps; views.btnMusic = binding.bottomDock.btnMusic
        views.btnNav = binding.bottomDock.btnNav; views.btnWeb = binding.bottomDock.btnWeb; views.btnSettings = binding.bottomDock.btnSettings
        views.btnProfile = binding.bottomDock.btnProfile
        views.btnProfileTouchTarget = binding.bottomDock.profileCell
        views.animatedBackground = binding.animatedBackground.apply {
            setMaxColorChannel(76)
        }
        views.radioWaveView = null
        views.musicAnimatedBackground = binding.musicAnimatedBackgroundPerf.apply {
            setMusicPanelPresentation(true)
            setMaxColorChannel(76)
        }

        views.safeRouteViewPerformance = binding.safeRouteViewPerformance
        views.txtKmh = binding.root.findViewById(R.id.txtKmh)
        bindGauges()
        renderTripUnitLabels()
        renderTrip()
    }

    override fun renderSweep(rpm: Int, speed: Int?) {
        binding.tachoViewPerformance.renderSweep(rpm)
    }

    internal fun setLightSurface(light: Boolean) {
        if (lightMinimalSurface == light) return
        lightMinimalSurface = light
        cacheFap = null
        renderFapReading(lastFapReading)
        lastThermal?.let { (text, hot, available) -> renderThermalStatus(text, hot, available) }
    }

    fun renderDate(date: String) { binding.txtWeatherDateCruise.setTextIfChanged(date) }

    fun renderThermalStatus(text: String, hot: Boolean, temperatureAvailable: Boolean = true) {
        lastThermal = Triple(text, hot, temperatureAvailable)
        val perfColor = if (hot) COLOR_TEXT_WARNING else COLOR_TEXT_MUTED
        val cruiseColor = if (hot) COLOR_TEXT_WARNING else if (lightMinimalSurface) COLOR_LIGHT_MUTED else COLOR_TEXT_MUTED
        binding.txtThermalStatusPerf.setTextIfChanged(text)
        binding.txtThermalStatusPerf.setTextColorIfChanged(perfColor)
        binding.txtThermalStatusCruise.setTextIfChanged(text)
        binding.txtThermalStatusCruise.setTextColorIfChanged(cruiseColor)
        val occupancy = if (temperatureAvailable || hot) View.VISIBLE else View.GONE
        binding.txtThermalStatusCruise.visibility = occupancy
        binding.thermalStatusDividerCruise.visibility = occupancy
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

    /** Configures the 8 gauges once and applies the current thermal budget. */
    fun bindGauges() {
        binding.gaugeTurbo.configure(0f, 2f, "TURBO", "BAR", COLOR_GAUGE_TURBO)
        binding.gaugeCoolant.configure(40f, 120f, "COOLANT", "°C", COLOR_GAUGE_COOLANT)
        binding.gaugeLoad.configure(0f, 100f, "LOAD", "%", COLOR_GAUGE_LOAD)
        binding.gaugeIntake.configure(0f, 60f, "INTAKE", "°C", COLOR_GAUGE_INTAKE)
        voltageAdapterLabelActive = false
        binding.gaugeVoltage.configure(10f, 15f, LABEL_VOLTAGE, "V", COLOR_GAUGE_VOLTAGE)
        binding.gaugeOil.configure(40f, 150f, "OIL", "°C", COLOR_GAUGE_OIL)
        binding.gaugeThrottle.configure(0f, 100f, throttleLabel, "%", COLOR_GAUGE_THROTTLE)
        binding.gaugeMap.configure(0f, 250f, "MAP", "KPA", COLOR_GAUGE_MAP)
        setThermalLevel(LauncherEventBus.health.value.thermalLevel)
    }

    fun setThermalLevel(level: ThermalLevel) {
        binding.tachoViewPerformance.setThermalLevel(level)
        gauges.forEach { it.setThermalLevel(level) }
    }

    fun applyVisualEffects(neon: Boolean, metal: Boolean) {
        binding.tachoViewPerformance.isNeonGlowEnabled = neon
        gauges.forEach { it.isMetalGlowEnabled = metal }
    }

    fun onTelemetry(state: TelemetryUiState) {
        binding.txtRpmPerf.setTextIfChanged(state.rpmText)
        binding.txtBoostPerf.setTextIfChanged(state.boostText)
        renderGauges(state, obd = null)
    }

    private fun renderGauges(state: TelemetryUiState, obd: ObdDashboardReading?) {
        // Valor desconocido → NaN → el gauge muestra "--" en vez de un cero falso pegado al mínimo
        // (antes aceite desconocido se veía como 40°C y voltaje como 10V).
        // El arco mantiene su color fijo por gauge; SOLO el texto del valor cambia de
        // color según la zona (frío/normal/precaución/peligro), calibrado para el C4 1.6 HDi.
        val turbo   = HomeTelemetryFormatter.floatValueOrNaN(obd?.boostBar ?: state.turboBoost)
        val coolant = HomeTelemetryFormatter.intValueOrNaN(obd?.coolantC ?: state.coolantTemp)
        val load    = HomeTelemetryFormatter.floatValueOrNaN(obd?.loadPercent ?: state.engineLoad)
        val intake  = HomeTelemetryFormatter.intValueOrNaN(obd?.intakeC ?: state.intakeTemp)
        val rawBattery = obd?.moduleVoltage ?: state.batteryVoltage
        val adapterVoltage = obdReading?.adapterVoltage.takeIf { rawBattery.isNaN() }
        val voltage = adapterVoltage ?: HomeTelemetryFormatter.floatValueOrNaN(rawBattery)
        val rawOil  = obd?.oilC ?: state.oilTemp
        val oil     = if (rawOil == -40) Float.NaN else HomeTelemetryFormatter.intValueOrNaN(rawOil)

        binding.gaugeTurbo.apply { updateValue(turbo); setValueColor(GaugeThresholds.boost(turbo)) }
        binding.gaugeCoolant.apply { updateValue(coolant); setValueColor(GaugeThresholds.coolant(coolant)) }
        // Load no es métrica de seguridad → sin coloreado de zona (arco fijo).
        binding.gaugeLoad.updateValue(load)
        binding.gaugeIntake.apply { updateValue(intake); setValueColor(GaugeThresholds.intake(intake)) }
        binding.gaugeVoltage.apply {
            val useAdapterLabel = adapterVoltage != null
            if (useAdapterLabel != voltageAdapterLabelActive) {
                voltageAdapterLabelActive = useAdapterLabel
                val label = if (useAdapterLabel) adapterVoltageLabel else LABEL_VOLTAGE
                configure(10f, 15f, label, "V", COLOR_GAUGE_VOLTAGE)
            }
            updateValue(voltage)
            setValueColor(GaugeThresholds.voltage(voltage))
        }
        binding.gaugeOil.apply { updateValue(oil); setValueColor(GaugeThresholds.oil(oil)) }

        // Sin coloreado de zona: no son métricas de seguridad, igual que LOAD.
        val throttle = HomeTelemetryFormatter.floatValueOrNaN(obd?.throttlePercent ?: state.throttlePosition)
        val map      = HomeTelemetryFormatter.floatValueOrNaN(obd?.mapKpa?.toFloat() ?: state.mapPressure)
        binding.gaugeThrottle.updateValue(throttle)
        binding.gaugeMap.updateValue(map)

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
        val key = reading to speedInKm
        if (key == cacheFap) return
        cacheFap = key
        val label = if (reading != null && reading.readAtMillis > 0) {
            val time = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT)
                .format(java.util.Date(reading.readAtMillis))
            val title = if (reading.format.provisional) {
                R.string.performance_fap_provisional_time
            } else R.string.performance_fap_regeneration_time
            root.context.getString(title, time)
        } else binding.root.context.getString(R.string.performance_fap_regeneration_sample)
        binding.txtFapRegenLabelPerf.text = label
        val dimColor = if (lightMinimalSurface) COLOR_LIGHT_MUTED else COLOR_TEXT_DIM
        val brightColor = if (lightMinimalSurface) COLOR_LIGHT_PRIMARY else COLOR_TEXT_BRIGHT
        if (reading == null) {
            binding.txtFapRegenPerf.text = "--"
            binding.txtFapRegenPerf.setTextColor(dimColor)
            binding.txtFapLastRegenPerf.text = "--"
            binding.txtFapLastRegenPerf.setTextColor(dimColor)
            return
        }
        if (reading.regenerationActive) {
            binding.txtFapRegenPerf.text = "ACTIVA"
            binding.txtFapRegenPerf.setTextColor(COLOR_TEXT_WARNING)
        } else {
            binding.txtFapRegenPerf.text = "INACTIVA"
            binding.txtFapRegenPerf.setTextColor(brightColor)
        }
        val distance = if (speedInKm) reading.distanceSinceRegenerationKm
            else HomeTelemetryFormatter.kmToMiles(reading.distanceSinceRegenerationKm.toFloat()).roundToInt()
        binding.txtFapLastRegenPerf.text = distance.toString()
        binding.txtFapLastRegenPerf.setTextColor(brightColor)
    }

    private fun invalidateTripUnits() {
        lastTripDistanceKm = Double.NaN
        lastTripAverageKmh = Double.NaN
    }

    private fun renderTrip() {
        val distance = tripComputer.distanceKm
        if (distance != lastTripDistanceKm) {
            lastTripDistanceKm = distance
            binding.txtTripDistPerf.setTextIfChanged(HomeTelemetryFormatter.formatTripDistance(distance, speedInKm))
        }
        val average = tripComputer.avgSpeedKmh
        if (average != lastTripAverageKmh) {
            lastTripAverageKmh = average
            binding.txtTripAvgSpeedPerf.setTextIfChanged(HomeTelemetryFormatter.formatTripAvgSpeed(average, speedInKm))
        }
        val minutes = tripComputer.elapsedMillis / 60_000L
        if (minutes != lastTripMinute) {
            lastTripMinute = minutes
            binding.txtTripTimePerf.setTextIfChanged(HomeTelemetryFormatter.formatTripTime(tripComputer.elapsedMillis))
        }
    }

    fun onStatus(status: LauncherEventBus.TelemetryStatus) {
        if (lastTelemetryStatus == status && cacheTelemetry != null) return
        lastTelemetryStatus = status
        renderTelemetryStatus()
    }

    private fun renderTelemetryStatus() {
        val (texto, color) = if (obdReading?.hasEcuData == true) {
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
        if (texto != cacheTelemetry) {
            binding.txtTelemetryStatusPerf.text = texto
            binding.txtTelemetryStatusPerf.setTextColor(color)
            cacheTelemetry = texto
        }
        val obdLabel = when {
            readingFap -> R.string.performance_obd_reading_fap
            obdReading?.hasEcuData == true -> R.string.performance_obd_ok
            else -> R.string.performance_obd_no_data
        }
        binding.txtObdStatusCruise.setTextIfChanged(root.context.getString(obdLabel))
    }

    internal companion object {
        private const val LABEL_VOLTAGE = "VOLTAGE"
        private val COLOR_TEXT_BRIGHT = "#FFFFFFFF".toColorInt()
        private val COLOR_TEXT_MUTED = "#B3FFFFFF".toColorInt()
        private val COLOR_LIGHT_PRIMARY = 0xFF14181F.toInt()
        private val COLOR_LIGHT_MUTED = 0xFF4A5568.toInt()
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
        private val COLOR_TEXT_DIM      = "#99FFFFFF".toColorInt()

        internal fun mergePerformanceTelemetry(
            vehicle: TelemetryUiState,
            obd: ObdDashboardReading?,
            preformattedBoostText: String? = null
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
                    else -> 0x24FFFFFF
                },
                turboBoost = boost ?: vehicle.turboBoost,
                boostText = boost?.let { preformattedBoostText ?: HomeTelemetryFormatter.formatBoost(it) }
                    ?: vehicle.boostText,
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
