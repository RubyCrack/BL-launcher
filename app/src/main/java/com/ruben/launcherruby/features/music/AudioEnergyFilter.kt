package com.ruben.launcherruby.features.music
import com.ruben.launcherruby.core.prefs.*
import com.ruben.launcherruby.core.events.*
import com.ruben.launcherruby.core.common.*
import com.ruben.launcherruby.hardware.canbus.*
import com.ruben.launcherruby.hardware.apps.*
import com.ruben.launcherruby.features.music.*
import com.ruben.launcherruby.features.maps.*
import com.ruben.launcherruby.features.weather.*
import com.ruben.launcherruby.features.theme.*
import com.ruben.launcherruby.ui.views.*

/**
 * AudioEnergyFilter v1.3 — BassRatio-Denominator Fix Edition
 *
 * FIXES v1.3 sobre v1.2:
 *
 * FIX-BASSRATIO-DENOM: en v1.2 el denominador de bassRatio incluía eSystem:
 *   eMusicTotal = eMusicCore + eHigh + eSystem
 *   bassRatio   = eMusicCore / eMusicTotal
 *
 *   Problema: si hay ruido de sistema alto, eMusicTotal sube → bassRatio baja
 *   → activa el filtro de "sonido de sistema". Pero esSonidoDeSistema ya
 *   detecta ese caso de forma independiente con (eSystem > eBass * 2f).
 *   La inclusión de eSystem en el denominador hacía que ambas condiciones se
 *   reforzaran mutuamente, suprimiendo la animación con audio musical legítimo
 *   que tuviera algo de ruido de sistema de fondo (p.ej. notificaciones breves
 *   mientras suena música).
 *
 *   Fix: el denominador de bassRatio usa solo las bandas de audio musical
 *   (eMusicCore + eHigh). eSystem participa únicamente en esSonidoDeSistema,
 *   donde sí es semánticamente correcto compararlo contra eBass.
 *
 *   Resultado: bassRatio es ahora un ratio puro de distribución espectral
 *   musical, independiente de la energía de sistema, lo que elimina la
 *   supresión falsa en escenarios mixtos.
 *
 * Mantenidas todas las correcciones de v1.2 (FIX-MAG) y v1.1
 * (FIX-SR-AWARE, FIX-ANALYZE-GUARD) y v1.0 (FIX-6, FIX-7, FIX-8).
 */
class AudioEnergyFilter {

    // ── Parámetros configurables ──────────────────────────────────────────

    /** Energía mínima (RMS² suavizado) para considerar que hay audio. */
    var silenceThreshold: Float = 0.005f

    /** Ratio mínimo de energía en graves+medios respecto al total musical. */
    var bassRatioMin: Float = 0.15f

    /** Frames a mantener activo tras detectar silencio antes de congelar. */
    var holdFrames: Int = 15

    /** Factor de suavizado exponencial para el RMS. */
    var smoothingFactor: Float = 0.25f

    // ── Estado interno ────────────────────────────────────────────────────
    //
    // FIX-7 (v1.0): variables normales (sin @Volatile) porque solo se acceden
    // desde el hilo de callback del Visualizer, vía mecanismo pendingReset.
    private var smoothedEnergy: Float = 0f
    private var holdCounter: Int = 0

    // FIX-8 (v1.0): flag de reset pendiente. @Volatile para visibilidad cross-thread.
    @Volatile private var pendingReset: Boolean = false

    // ── Calibración ───────────────────────────────────────────────────────
    //
    // FIX-6 (v1.0): los límites de bins se agrupan en un data class inmutable.
    // analyze() captura la referencia una vez (val c = cal) → sin estados parciales.
    // FIX-SR-AWARE (v1.1): se añade sampleRate a CalibrationData para detectar
    // cambios de SR entre sesiones sin necesidad de un flag adicional.
    private data class CalibrationData(
        val captureSize:    Int,
        val sampleRate:     Int,   // FIX-SR-AWARE: SR en Hz (no mHz)
        val binBassEnd:     Int,
        val binMidEnd:      Int,
        val binHighEnd:     Int,
        val binSystemEnd:   Int,
        val binBassCount:   Int,
        val binMidCount:    Int,
        val binHighCount:   Int,
        val binSystemCount: Int
    )

    // @Volatile garantiza visibilidad de la referencia entre hilos.
    @Volatile private var cal = CalibrationData(
        captureSize    = 0,
        sampleRate     = 0,
        binBassEnd     = 10,
        binMidEnd      = 35,
        binHighEnd     = 70,
        binSystemEnd   = 140,
        binBassCount   = 10,
        binMidCount    = 25,
        binHighCount   = 35,
        binSystemCount = 70
    )

    // ── API pública ───────────────────────────────────────────────────────

    /**
     * Analiza el array FFT del Visualizer y decide si hay audio musical.
     *
     * @param fft            Array FFT del Visualizer
     * @param samplingRateHz Sample rate en Hz (p.ej. 44100 o 48000).
     *                       0 o negativo → fallback a 44100Hz.
     * @return true → hay audio musical → proceder con postInvalidate().
     *         false → silencio o sonido de sistema → NO postInvalidate().
     */
    fun analyze(fft: ByteArray, samplingRateHz: Int = 44100): Boolean {
        // FIX-8 (v1.0): aplicar reset pendiente en el hilo del Visualizer.
        if (pendingReset) {
            smoothedEnergy = 0f
            holdCounter    = 0
            pendingReset   = false
        }

        // FIX-ANALYZE-GUARD (v1.1): buffer corrupto o vacío del HAL.
        if (fft.size < 4) return false

        // FIX-6 (v1.0): capturar referencia una sola vez para coherencia.
        val c = cal
        val srHz = if (samplingRateHz > 0) samplingRateHz else 44100

        // Recalibrar si cambia el tamaño del buffer o el sample rate.
        if (fft.size != c.captureSize || srHz != c.sampleRate) {
            calibrar(fft.size, srHz)
            return false
        }

        // ── 1. Calcular energía por zona ──────────────────────────────────
        var energyBass   = 0f
        var energyMid    = 0f
        var energyHigh   = 0f
        var energySystem = 0f

        val end = minOf(c.binSystemEnd, fft.size / 2 - 1)

        var k = 1
        while (k <= end) {
            val base = k * 2
            val re   = fft[base].toInt()
            val im   = fft[base + 1].toInt()
            // FIX-MAG (v1.2): magnitud aproximada sin sqrt.
            val absRe = if (re < 0) -re else re
            val absIm = if (im < 0) -im else im
            val mag   = absRe + absIm

            when {
                k <= c.binBassEnd -> energyBass   += mag
                k <= c.binMidEnd  -> energyMid    += mag
                k <= c.binHighEnd -> energyHigh   += mag
                else              -> energySystem += mag
            }
            k++
        }

        // Normalizar por número de bins en cada banda.
        val eBass   = energyBass   / c.binBassCount.toFloat()
        val eMid    = energyMid    / c.binMidCount.toFloat()
        val eHigh   = energyHigh   / c.binHighCount.toFloat()
        val eSystem = energySystem / c.binSystemCount.toFloat()

        // ── 2. Energía total musical y ratio espectral ────────────────────
        //
        // FIX-BASSRATIO-DENOM (v1.3): denominador excluye eSystem.
        // eSystem ya tiene su propia condición de detección (esSonidoDeSistema).
        // Incluirlo aquí causaba supresión falsa de audio musical con ruido
        // de sistema de fondo (notificaciones, pitidos de sistema, etc.).
        val eMusicCore    = eBass + eMid
        val eMusicSpectro = eMusicCore + eHigh   // denominador solo bandas musicales
        val bassRatio     = if (eMusicSpectro > 0f) eMusicCore / eMusicSpectro else 0f

        // ── 3. RMS² normalizado y smoothing ──────────────────────────────
        val rawEnergy  = (eMusicCore / 128f) * (eMusicCore / 128f)
        smoothedEnergy = smoothingFactor * rawEnergy + (1f - smoothingFactor) * smoothedEnergy

        // ── 4. Decisión ───────────────────────────────────────────────────
        val esSonidoDeSistema = bassRatio < bassRatioMin && eSystem > eBass * 2f
        val esSilencio        = smoothedEnergy < silenceThreshold

        return updateHoldState(!esSonidoDeSistema && !esSilencio)
    }

    private fun updateHoldState(active: Boolean): Boolean {
        return if (active) {
            holdCounter = holdFrames
            true
        } else {
            if (holdCounter > 0) {
                holdCounter--
                true
            } else {
                false
            }
        }
    }

    /**
     * Solicita reset del estado en el próximo frame.
     * Seguro para llamar desde el UI thread (FIX-8 v1.0).
     */
    fun reset() {
        pendingReset = true
        cal          = cal.copy(captureSize = 0, sampleRate = 0)
    }

    // ── Calibración ───────────────────────────────────────────────────────

    /**
     * FIX-SR-AWARE (v1.1): recibe el SR real del Visualizer.
     *
     * @param bufSize   Tamaño del buffer FFT del Visualizer.
     * @param srHz      Sample rate en Hz (44100 o 48000 típicamente).
     */
    private fun calibrar(bufSize: Int, srHz: Int) {
        val halfBins = bufSize / 2
        val hzPerBin = srHz.toFloat() / bufSize.toFloat()

        val bassEnd   = hzToBin(430f,  hzPerBin, halfBins)
        val midEnd    = hzToBin(1500f, hzPerBin, halfBins)
        val highEnd   = hzToBin(3000f, hzPerBin, halfBins)
        val systemEnd = hzToBin(6000f, hzPerBin, halfBins)

        cal = CalibrationData(
            captureSize    = bufSize,
            sampleRate     = srHz,
            binBassEnd     = bassEnd,
            binMidEnd      = midEnd,
            binHighEnd     = highEnd,
            binSystemEnd   = systemEnd,
            binBassCount   = bassEnd.coerceAtLeast(1),
            binMidCount    = (midEnd    - bassEnd).coerceAtLeast(1),
            binHighCount   = (highEnd   - midEnd).coerceAtLeast(1),
            binSystemCount = (systemEnd - highEnd).coerceAtLeast(1)
        )
    }

    private fun hzToBin(hz: Float, hzPerBin: Float, maxBin: Int): Int =
        (hz / hzPerBin).toInt().coerceIn(1, maxBin - 1)
}