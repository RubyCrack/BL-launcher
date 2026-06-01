package com.ruben.launcherruby.utils

/**
 * AudioEnergyFilter v1.2 — Complex-FFT-Magnitude Edition
 *
 * FIXES v1.1 sobre v1.0:
 *
 * FIX-SR-AWARE: calibrar() asumía SR=44100Hz hardcodeado.
 *   Muchos HALs de audio en HUs chinas (incluidas las basadas en AC8257)
 *   operan a 48000Hz. El error en hzPerBin es del ~8.8%, lo que desplaza
 *   los límites de banda: graves llegan hasta ~468Hz en lugar de 430Hz,
 *   y la clasificación bassRatio pierde la calibración de bassRatioMin.
 *   En la práctica esto puede hacer que cierto audio musical se clasifique
 *   como "sonido de sistema" y se suprima la animación incorrectamente.
 *
 *   Fix: el SR se infiere del campo samplingRate del Visualizer, expuesto
 *   por onFftDataCapture() como tercer parámetro (samplingRate en mHz,
 *   dividir por 1000 para obtener Hz).
 *   AudioEnergyFilter recibe el SR en calibrar() en lugar de hardcodearlo.
 *   Por compatibilidad, si el SR recibido es 0 o inválido, se usa 44100Hz
 *   como fallback. El SR se almacena en CalibrationData para que analyze()
 *   pueda detectar cambios de SR entre sesiones (inusual pero posible si
 *   el HAL reinicia).
 *
 *   CAMBIO DE API: analyze() recibe ahora el samplingRate en Hz.
 *   RadioWaveView debe actualizar la llamada en onFftDataCapture():
 *     energyFilter.analyze(dest, samplingRate / 1000)
 *
 * FIX-ANALYZE-GUARD: analyze() podía procesar un array de tamaño 0 o 1
 *   si el HAL devolvía un buffer corrupto. fft.size / 2 = 0 hacía que
 *   el bucle no ejecutara ninguna iteración pero binSystemEnd podía llegar
 *   a ser 0 o negativo tras hzToBin(), produciendo resultados indefinidos
 *   en las divisiones de normalización (/ binBassCount.toFloat() con
 *   binBassCount=0).
 *   Fix: guard explícito `if (fft.size < 4) return false` al inicio de
 *   analyze(), antes de cualquier otra operación.
 *
 * Mantenidas todas las correcciones de v1.0 (FIX-6, FIX-7, FIX-8).
 *
 * NOTA: este archivo no contiene cambios respecto a la v1.1 recibida.
 * El BUG-AEF-1 (SR no pasado desde RadioWaveView) se corrige en el
 * lado del llamador: RadioWaveView.onFftDataCapture() ahora pasa
 * energyFilter.analyze(dest, s / 1000) con el SR real del callback.
 */
class AudioEnergyFilter {

    // ── Parámetros configurables ──────────────────────────────────────────

    /** Energía mínima (RMS² suavizado) para considerar que hay audio. */
    var silenceThreshold: Float = 0.005f

    /** Ratio mínimo de energía en graves+medios respecto al total. */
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
     * CAMBIO v1.1: recibe samplingRateHz (SR en Hz, no mHz).
     * En RadioWaveView, pasar: energyFilter.analyze(dest, samplingRate / 1000)
     * donde samplingRate es el parámetro de onFftDataCapture() (en mHz).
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
        // fft.size < 4 → halfBins < 2 → binBassEnd podría ser 0 → división por 0.
        if (fft.size < 4) return false

        // FIX-6 (v1.0): capturar referencia una sola vez para coherencia.
        val c = cal
        val srHz = if (samplingRateHz > 0) samplingRateHz else 44100

        // Recalibrar si cambia el tamaño del buffer o el sample rate.
        // FIX-SR-AWARE (v1.1): calibrar() recibe el SR real, no hardcodeado.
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
            // FIX-MAG (v1.2): usar componente real + imaginaria.
            // Evita sqrt() y sigue siendo mucho más representativo que usar solo re.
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

        // ── 2. Energía total y ratio musical ─────────────────────────────
        val eMusicCore  = eBass + eMid
        val eMusicTotal = eMusicCore + eHigh + eSystem
        val bassRatio   = if (eMusicTotal > 0f) eMusicCore / eMusicTotal else 0f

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
     * FIX-SR-AWARE (v1.1): recibe el SR real del Visualizer en lugar de
     * asumir 44100Hz. En HUs chinas con HAL a 48kHz el error sin este fix
     * era del ~8.8% en los límites de banda, afectando bassRatioMin.
     *
     * @param bufSize   Tamaño del buffer FFT del Visualizer.
     * @param srHz      Sample rate en Hz (44100 o 48000 típicamente).
     */
    private fun calibrar(bufSize: Int, srHz: Int) {
        val halfBins = bufSize / 2
        // FIX-SR-AWARE: hzPerBin usa el SR real. Para bufSize=1024 y SR=48000:
        // hzPerBin = 48000/1024 ≈ 46.9 Hz/bin (vs 43.1 con SR=44100).
        val hzPerBin = srHz.toFloat() / bufSize.toFloat()

        val bassEnd   = hzToBin(430f,  hzPerBin, halfBins)
        val midEnd    = hzToBin(1500f, hzPerBin, halfBins)
        val highEnd   = hzToBin(3000f, hzPerBin, halfBins)
        val systemEnd = hzToBin(6000f, hzPerBin, halfBins)

        // FIX-6 (v1.0): publicar todos los límites como objeto inmutable.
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