package com.ruben.launcherruby.ui.home.dashboard

import androidx.core.graphics.toColorInt

/**
 * Zonas de color para el TEXTO del valor numérico de cada gauge del dashboard
 * performance. Solo colorea el número (no el arco/acento), para que el conductor
 * lea de un vistazo si el valor está frío, normal, en precaución o en peligro.
 *
 * Calibrado para el Citroen C4 Hatchback II 2012 1.6 HDi 92cv (motor DV6). Los
 * umbrales son específicos de ese motor diésel; no son genéricos.
 *
 * Cada métrica tiene su propia semántica: temperaturas tienen zona "fría" (azul),
 * pero voltaje es bidireccional (ambos extremos peligrosos) y boost/intake no
 * tienen zona fría. `NaN` (sin dato) → neutro, nunca una alarma falsa.
 */
object GaugeThresholds {
    const val RPM_MAX = 5000
    const val RPM_YELLOW = 3000
    const val RPM_REDLINE = 4000

    private val BLUE    = "#2196F3".toColorInt()   // frío / por debajo
    private val GREEN   = "#4CAF50".toColorInt()   // normal
    private val YELLOW  = "#FFC107".toColorInt()   // precaución
    private val RED     = "#F44336".toColorInt()   // peligro
    private val NEUTRAL = "#B0FFFFFF".toColorInt() // sin dato (NaN)

    /** Refrigerante °C. Diésel DV6: régimen normal ~85-95°C. */
    fun coolant(v: Float): Int = when {
        v.isNaN() -> NEUTRAL
        v < 70f   -> BLUE
        v <= 100f -> GREEN
        v <= 108f -> YELLOW
        else      -> RED
    }

    /** Aceite °C. Ideal ~90-110°C; degradación por encima de ~125°C. */
    fun oil(v: Float): Int = when {
        v.isNaN() -> NEUTRAL
        v < 80f   -> BLUE
        v <= 115f -> GREEN
        v <= 125f -> YELLOW
        else      -> RED
    }

    /** Tensión V (sistema 12V). Bidireccional: descarga y sobrecarga son peligro. */
    fun voltage(v: Float): Int = when {
        v.isNaN()  -> NEUTRAL
        v < 12.0f  -> RED
        v < 13.3f  -> YELLOW
        v <= 14.8f -> GREEN
        v <= 15.0f -> YELLOW
        else       -> RED
    }

    /** Presión turbo bar. DV6: pico ~1.0-1.2 bar; por encima, sobrepresión. */
    fun boost(v: Float): Int = when {
        v.isNaN() -> NEUTRAL
        v <= 1.3f -> GREEN
        v <= 1.6f -> YELLOW
        else      -> RED
    }

    /** Temperatura del aire de admisión °C. Aire frío no es malo → sin zona azul. */
    fun intake(v: Float): Int = when {
        v.isNaN() -> NEUTRAL
        v < 45f   -> GREEN
        v <= 55f  -> YELLOW
        else      -> RED
    }
}
