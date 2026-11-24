package com.ruben.launcherruby.ui.settings.tweaks

import java.util.Locale
import kotlin.math.abs

data class TweakStep(
    val id: String,
    val title: String,
    val settingName: String,
    val recommendedValue: String,
    val benefit: String,
    val warning: String,
    val optional: Boolean = false
)

object AndroidTweaksGuidePolicy {

    val steps = listOf(
        TweakStep(
            id = "enable",
            title = "Activar opciones de desarrollador",
            settingName = "Número de compilación o Versión",
            recommendedValue = "Pulsar 7 veces",
            benefit = "Desbloquea el menú donde se encuentran los ajustes de rendimiento.",
            warning = "Android puede solicitar el PIN. El launcher no activa este menú automáticamente."
        ),
        TweakStep(
            id = "animations",
            title = "Acelerar las animaciones",
            settingName = "Ventana, transición y duración de animador",
            recommendedValue = "0.5x en las tres",
            benefit = "Reduce el tiempo de espera visual sin eliminar las transiciones.",
            warning = "No uses 0x: las pantallas cambiarían sin animación ni contexto visual."
        ),
        TweakStep(
            id = "wifi_scan",
            title = "Limitar el escaneo Wi-Fi",
            settingName = "Limitación de escaneo Wi-Fi",
            recommendedValue = "Activado",
            benefit = "Evita escaneos repetidos en segundo plano y reduce trabajo innecesario.",
            warning = "Algunas versiones de Android 9 no muestran esta opción.",
            optional = true
        ),
        TweakStep(
            id = "running_services",
            title = "Revisar servicios en ejecución",
            settingName = "Servicios en ejecución",
            recommendedValue = "Detener solo apps prescindibles",
            benefit = "Permite localizar aplicaciones de terceros que ocupan RAM continuamente.",
            warning = "No detengas BL-LAUNCHER, Jancar, Radio, Bluetooth, CAN, Home OEM, mapas ni ubicación."
        ),
        TweakStep(
            id = "background_check",
            title = "Revisar actividad en segundo plano",
            settingName = "Comprobación en segundo plano",
            recommendedValue = "Restringir solo apps prescindibles",
            benefit = "Reduce la actividad de aplicaciones que no necesitas mientras conduces.",
            warning = "No restrinjas servicios OEM, navegación, audio, Bluetooth o telemetría.",
            optional = true
        ),
        TweakStep(
            id = "protective_defaults",
            title = "Proteger estabilidad y temperatura",
            settingName = "Opciones que deben quedar sin forzar",
            recommendedValue = "Límite estándar y depuraciones desactivadas",
            benefit = "Evita cierres de audio, más carga de GPU y calentamiento innecesario.",
            warning = "Deja desactivados No conservar actividades, 4x MSAA, Desactivar superposiciones HW, " +
                "Forzar renderizado GPU y las depuraciones visuales."
        )
    )

    val validStepIds: Set<String> = steps.mapTo(LinkedHashSet(steps.size)) { it.id }

    const val restoreSummary =
        "Escalas a 0.5x · Límite de procesos estándar · No conservar actividades desactivado · " +
            "4x MSAA desactivado · Superposiciones HW activas · Renderizado GPU sin forzar"

    fun normalizedIndex(index: Int): Int = index.coerceIn(0, steps.lastIndex)

    fun stepAt(index: Int): TweakStep = steps[normalizedIndex(index)]

    fun animationScaleStatus(window: Float?, transition: Float?, animator: Float?): String {
        if (window == null || transition == null || animator == null) return "No se puede comprobar"
        if (listOf(window, transition, animator).all { abs(it - RECOMMENDED_SCALE) < SCALE_EPSILON }) {
            return "Detectado: 0.5x"
        }
        return "Detectado: ventana ${formatScale(window)}x · transición ${formatScale(transition)}x · " +
            "animador ${formatScale(animator)}x"
    }

    private fun formatScale(value: Float): String =
        if (value % 1f == 0f) value.toInt().toString()
        else String.format(Locale.US, "%.1f", value)

    private const val RECOMMENDED_SCALE = 0.5f
    private const val SCALE_EPSILON = 0.01f
}
