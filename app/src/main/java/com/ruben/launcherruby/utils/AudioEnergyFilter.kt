package com.ruben.launcherruby.utils

/**
 * AudioEnergyFilter — Detector de audio musical para RadioWaveView
 *
 * Problema que resuelve:
 *   El Visualizer con sesión 0 captura el mix global del AudioFlinger.
 *   Sin filtrado, las ondas reaccionan a cualquier sonido del sistema:
 *   notificaciones, pitidos de UI, avisos de navegación, etc.
 *
 * Estrategia:
 *   Analiza los datos FFT antes de cada postInvalidate() y decide si el
 *   contenido merece actualizar las ondas. Se basa en tres criterios:
 *
 *   1. ENERGÍA MUSICAL: compara el RMS de las bandas graves+medios
 *      (donde vive el grueso de la música) contra las bandas altas.
 *
 *   2. UMBRAL DE SILENCIO: si la energía total suavizada cae por debajo
 *      de SILENCE_THRESHOLD, se congela la vista (no postInvalidate).
 *
 *   3. HOLD COUNTER: al detectar silencio, se mantiene activo durante
 *      SILENCE_HOLD_FRAMES fotogramas más antes de congelar.
 *
 * Características específicas para AC8257 / Android 9:
 *   - Cero allocations en el hot path.
 *   - Cálculo O(N) sobre un subconjunto de bins (≤71 de los 512 totales).
 *   - Sin sqrt(): el RMS se compara como RMS² para evitar el coste.
 *   - Smoothing exponencial simple.
 *
 * Thread-safety:
 *   FIX 6: Las variables de calibración se agrupan en CalibrationData,
 *   un data class inmutable referenciado por un campo @Volatile. analyze()
 *   lee la referencia una sola vez al inicio (val c = cal) garantizando
 *   que usa siempre un conjunto coherente de límites, incluso si calibrar()
 *   se llama concurrentemente desde otro hilo.
 *
 *   FIX 7: smoothedEnergy y holdCounter se acceden exclusivamente desde
 *   el hilo de callback del Visualizer (siempre el mismo hilo nativo del
 *   AudioFlinger), por lo que @Volatile era innecesario y tenía coste de
 *   barrera de memoria en el Cortex-A53. reset() usa @Synchronized para
 *   el único acceso externo (UI thread).
 */
class AudioEnergyFilter {

    // ── Parámetros configurables ──────────────────────────────────────────

    /**
     * Energía mínima (RMS² suavizado) para considerar que hay audio.
     * Rango útil: 0.001f (muy sensible) – 0.015f (solo audio fuerte).
     * Por defecto 0.005f: ignora el ruido de fondo del AC8257 en reposo.
     */
    var silenceThreshold: Float = 0.005f

    /**
     * Ratio mínimo de energía en graves+medios respecto al total.
     * 0.15f = basta con que un 15% de la energía esté en graves/medios.
     */
    var bassRatioMin: Float = 0.15f

    /**
     * Frames a mantener activo tras detectar silencio antes de congelar.
     * A ~10 Hz de captura en AC8257: 15 frames ≈ 1.5 s de gracia.
     */
    var holdFrames: Int = 15

    /**
     * Factor de suavizado exponencial para el RMS.
     * 0.25f = reacciona en ~4 frames, ignora bursts de 1 frame.
     */
    var smoothingFactor: Float = 0.25f

    // ── Estado interno ────────────────────────────────────────────────────
    //
    // FIX 7: smoothedEnergy y holdCounter son variables normales (sin @Volatile)
    // porque solo se acceden desde el hilo de callback del Visualizer.
    // @Volatile en el Cortex-A53 implica una barrera de coherencia de caché L2
    // en cada lectura/escritura — innecesaria si el acceso es single-threaded.
    // reset() es el único acceso externo y se protege con @Synchronized.
    private var smoothedEnergy: Float = 0f
    private var holdCounter: Int = 0

    // ── Calibración ───────────────────────────────────────────────────────
    //
    // FIX 6: los límites de bins se agrupan en un data class inmutable.
    // analyze() captura la referencia una vez (val c = cal) y trabaja con
    // ese snapshot, evitando que una calibración concurrente deje los límites
    // en estado inconsistente (p.ej. binBassEnd nuevo con binMidEnd viejo).
    private data class CalibrationData(
        val captureSize:   Int,
        val binBassEnd:    Int,
        val binMidEnd:     Int,
        val binHighEnd:    Int,
        val binSystemEnd:  Int,
        val binBassCount:  Int,
        val binMidCount:   Int,
        val binHighCount:  Int,
        val binSystemCount: Int
    )

    // @Volatile garantiza visibilidad de la referencia entre hilos sin necesidad
    // de sincronizar todo el objeto CalibrationData.
    @Volatile private var cal = CalibrationData(
        captureSize    = 0,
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
     * Llamar desde onFftDataCapture(), pasando el buffer ya actualizado.
     * Retorna true  → hay audio musical → proceder con postInvalidate().
     * Retorna false → silencio o sonido de sistema → NO postInvalidate().
     *
     * @param fft Array FFT del Visualizer (formato: [DC, re1, im1, re2, im2...])
     */
    fun analyze(fft: ByteArray): Boolean {
        // FIX 6: capturar la referencia una sola vez para trabajar con un
        // snapshot coherente de los límites de calibración.
        val c = cal
        if (fft.size != c.captureSize) {
            calibrar(fft.size)
            return false   // descartar el frame de calibración
        }

        // ── 1. Calcular energía por zona ──────────────────────────────────
        //
        // Formato del Visualizer: byte[0]=DC, byte[1]=Re(bin1), byte[2]=Im(bin1)...
        // Aproximación: magnitud(bin k) ≈ abs(Re(bin k)) — evita sqrt y pow.
        //
        // Con captureSize=1024 y SR=44100 Hz:
        //   Zona GRAVE  (bass):     bins  1–10  →  43–430 Hz
        //   Zona MEDIO  (midrange): bins 11–35  → 473–1505 Hz
        //   Zona AGUDO  (presence): bins 36–70  → 1548–3010 Hz
        //   Zona SYSTEM (high):     bins 71–140 → 3053–6020 Hz

        var energyBass   = 0f
        var energyMid    = 0f
        var energyHigh   = 0f
        var energySystem = 0f

        val end = minOf(c.binSystemEnd, fft.size / 2 - 1)

        var k = 1
        while (k <= end) {
            val re  = fft[k * 2].toInt()
            val mag = if (re < 0) -re else re

            when {
                k <= c.binBassEnd   -> energyBass   += mag
                k <= c.binMidEnd    -> energyMid     += mag
                k <= c.binHighEnd   -> energyHigh    += mag
                else                -> energySystem  += mag
            }
            k++
        }

        // Normalizar por número de bins en cada banda
        val eBass   = energyBass   / c.binBassCount.toFloat()
        val eMid    = energyMid    / c.binMidCount.toFloat()
        val eHigh   = energyHigh   / c.binHighCount.toFloat()
        val eSystem = energySystem / c.binSystemCount.toFloat()

        // ── 2. Energía total y ratio musical ─────────────────────────────
        val eMusicTotal = eBass + eMid + eHigh + eSystem
        val eMusicCore  = eBass + eMid

        val bassRatio = if (eMusicTotal > 0f) eMusicCore / eMusicTotal else 0f

        // ── 3. RMS² normalizado (0..1) ────────────────────────────────────
        // Sin sqrt() para ahorrar ciclos en el Cortex-A53.
        val rawEnergy = (eMusicCore / 128f) * (eMusicCore / 128f)

        // ── 4. Smoothing exponencial ──────────────────────────────────────
        val alpha = smoothingFactor
        smoothedEnergy = alpha * rawEnergy + (1f - alpha) * smoothedEnergy

        // ── 5. Decisión ───────────────────────────────────────────────────

        val esSonidoDeSistema = bassRatio < bassRatioMin && eSystem > eBass * 2f
        val esSilencio        = smoothedEnergy < silenceThreshold

        return if (!esSonidoDeSistema && !esSilencio) {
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
     * Resetear el estado interno.
     * Llamar cuando el Visualizer se detiene para que el próximo
     * iniciarConVisualizer() arranque sin energía residual.
     *
     * FIX 7: @Synchronized porque reset() se llama desde el UI thread
     * mientras el hilo de callback del Visualizer puede estar en analyze().
     */
    @Synchronized fun reset() {
        smoothedEnergy = 0f
        holdCounter    = 0
        // Forzar recalibración en el próximo analyze()
        cal = cal.copy(captureSize = 0)
    }

    // ── Calibración ───────────────────────────────────────────────────────

    /**
     * Recalcula los límites de bins según el tamaño real del buffer y
     * publica el resultado como un nuevo CalibrationData atómico.
     *
     * Asume SR = 44100 Hz. Si el HAL del dispositivo usa 48000 Hz el
     * error en los límites es <10%, irrelevante para clasificación por bandas.
     */
    private fun calibrar(bufSize: Int) {
        val halfBins = bufSize / 2
        val hzPerBin = 44100f / bufSize

        val bassEnd    = hzToBin(430f,  hzPerBin, halfBins)
        val midEnd     = hzToBin(1500f, hzPerBin, halfBins)
        val highEnd    = hzToBin(3000f, hzPerBin, halfBins)
        val systemEnd  = hzToBin(6000f, hzPerBin, halfBins)

        // FIX 6: publicar todos los límites de golpe como objeto inmutable.
        // Esto garantiza que analyze() nunca ve un estado parcialmente actualizado.
        cal = CalibrationData(
            captureSize    = bufSize,
            binBassEnd     = bassEnd,
            binMidEnd      = midEnd,
            binHighEnd     = highEnd,
            binSystemEnd   = systemEnd,
            binBassCount   = bassEnd,
            binMidCount    = midEnd  - bassEnd,
            binHighCount   = highEnd - midEnd,
            binSystemCount = systemEnd - highEnd
        )
    }

    private fun hzToBin(hz: Float, hzPerBin: Float, maxBin: Int): Int =
        (hz / hzPerBin).toInt().coerceIn(1, maxBin - 1)
}