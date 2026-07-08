package com.ruben.launcherruby.ui.home.dashboard

import androidx.core.graphics.toColorInt
import com.ruben.launcherruby.core.events.LauncherEventBus
import com.ruben.launcherruby.databinding.ActivityHomePerformanceBinding
import com.ruben.launcherruby.ui.home.HomeViews
import com.ruben.launcherruby.ui.home.TelemetryUiState
import com.ruben.launcherruby.ui.home.telemetry.HomeTelemetryFormatter

/**
 * Rendering del dashboard "performance": los 6 gauges circulares (turbo, coolant,
 * load, intake, voltage, oil), los textos de RPM/velocidad/boost y la etiqueta de
 * estado de telemetría. Extraído de HomeActivity para adelgazarla (regla #5).
 *
 * Alcance INTENCIONADAMENTE limitado a *pintado*. La captura/handoff CAN, el widget
 * de seguridad (safe-route) y el toggle tacho/safety siguen en HomeActivity porque
 * son gestión de ciclo de vida de captura, no renderizado de dashboard, y mezclarlos
 * aquí reconstruiría un god-object más pequeño. El tacho se sigue actualizando desde
 * HomeActivity (compartido con el gating del Card).
 */
class HomePerformanceDashboardController(
    private val binding: ActivityHomePerformanceBinding,
    private val views: HomeViews,
) {
    // Dirty-check caches: evitan relayout por tick cuando el texto no cambia.
    private var cacheSpeed: String? = null
    private var cacheBoost: String? = null
    private var cacheTelemetry: String? = null

    /** Publica los 6 gauges de este binding en el holder compartido HomeViews. */
    fun bindGauges() {
        views.gaugeTurbo = binding.gaugeTurbo
        views.gaugeCoolant = binding.gaugeCoolant
        views.gaugeLoad = binding.gaugeLoad
        views.gaugeIntake = binding.gaugeIntake
        views.gaugeVoltage = binding.gaugeVoltage
        views.gaugeOil = binding.gaugeOil
    }

    fun setMetalGlow(metal: Boolean) {
        views.gaugeTurbo?.isMetalGlowEnabled = metal
        views.gaugeCoolant?.isMetalGlowEnabled = metal
        views.gaugeLoad?.isMetalGlowEnabled = metal
        views.gaugeIntake?.isMetalGlowEnabled = metal
        views.gaugeVoltage?.isMetalGlowEnabled = metal
        views.gaugeOil?.isMetalGlowEnabled = metal
    }

    /** Fuerza el repintado de velocidad tras el barrido de agujas (invalida el cache). */
    fun invalidateSpeedCache() {
        cacheSpeed = null
    }

    fun onTelemetry(state: TelemetryUiState) {
        binding.txtRpmPerf.text = state.rpmText

        if (state.speedText != cacheSpeed) {
            binding.txtVelocidadPerf.text = state.speedText
            cacheSpeed = state.speedText
        }

        if (state.boostText != cacheBoost) {
            binding.txtBoostPerf.text = state.boostText
            cacheBoost = state.boostText
        }

        val s = state.rawState
        // Valor desconocido → NaN → el gauge muestra "--" en vez de un cero falso pegado al mínimo
        // (antes aceite desconocido se veía como 40°C y voltaje como 10V).
        views.gaugeTurbo?.setData(HomeTelemetryFormatter.floatValueOrNaN(s.turboBoost), 0f, 2f, "TURBO", "BAR", COLOR_GAUGE_TURBO)
        views.gaugeCoolant?.setData(HomeTelemetryFormatter.intValueOrNaN(s.coolantTemp), 40f, 120f, "COOLANT", "°C", COLOR_GAUGE_COOLANT)
        views.gaugeLoad?.setData(HomeTelemetryFormatter.floatValueOrNaN(s.engineLoad), 0f, 100f, "LOAD", "%", COLOR_GAUGE_LOAD)

        // INTAKE (PID 0x0F) y OIL (PID 0x5C) llegan por OBD-II/Torque. Si el vehículo
        // no responde ese PID, el valor queda en UNKNOWN → NaN → el gauge pinta "--"
        // en vez de un cero falso pegado al mínimo de la escala.
        views.gaugeIntake?.setData(HomeTelemetryFormatter.intValueOrNaN(s.intakeTemp), 0f, 60f, "INTAKE", "°C", COLOR_GAUGE_INTAKE)
        views.gaugeVoltage?.setData(HomeTelemetryFormatter.floatValueOrNaN(s.batteryVoltage), 10f, 15f, "VOLTAGE", "V", COLOR_GAUGE_VOLTAGE)
        views.gaugeOil?.setData(HomeTelemetryFormatter.intValueOrNaN(s.oilTemp), 40f, 150f, "OIL", "°C", COLOR_GAUGE_OIL)
    }

    fun onStatus(status: LauncherEventBus.TelemetryStatus) {
        val texto = when (status) {
            LauncherEventBus.TelemetryStatus.TORQUE -> "TORQUE OK"
            LauncherEventBus.TelemetryStatus.HYBRID -> "HYBRID OK"
            LauncherEventBus.TelemetryStatus.CANBUS -> "CANBUS OK"
            LauncherEventBus.TelemetryStatus.TIMEOUT -> "SIN DATOS"
            LauncherEventBus.TelemetryStatus.UNKNOWN -> "OBD --"
        }
        if (texto == cacheTelemetry) return
        binding.txtTelemetryStatusPerf.text = texto
        binding.txtTelemetryStatusPerf.setTextColor(
            if (status == LauncherEventBus.TelemetryStatus.TIMEOUT) COLOR_TEXT_WARNING else COLOR_TEXT_NORMAL
        )
        cacheTelemetry = texto
    }

    private companion object {
        val COLOR_GAUGE_TURBO   = "#4CAF50".toColorInt()
        val COLOR_GAUGE_COOLANT = "#2196F3".toColorInt()
        val COLOR_GAUGE_LOAD    = "#FF9800".toColorInt()
        val COLOR_GAUGE_INTAKE  = "#9C27B0".toColorInt()
        val COLOR_GAUGE_VOLTAGE = "#FFEB3B".toColorInt()
        val COLOR_GAUGE_OIL     = "#F44336".toColorInt()
        val COLOR_TEXT_WARNING  = "#FFFF7043".toColorInt()
        val COLOR_TEXT_NORMAL   = "#88FFFFFF".toColorInt()
    }
}
