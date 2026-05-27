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
 *   FIX 6 (original): Las variables de calibración se agrupan en
 *   CalibrationData, un data class inmutable referenciado por un campo
 *   @Volatile. analyze() lee la referencia una sola vez al inicio
 *   (val c = cal) garantizando coherencia incluso con calibraciones
 *   concurrentes.
 *
 *   FIX 7 (original): smoothedEnergy y holdCounter se acceden
 *   exclusivamente desde el hilo de callback del Visualizer. @Volatile
 *   era innecesario y tenía coste de barrera de memoria en el Cortex-A53.
 *   Se mantienen como variables normales.
 *
 *   FIX 8 (nuevo): reset() se llama desde el UI thread mientras analyze()
 *   puede estar corriendo en el hilo del Visualizer. El @Synchronized
 *   original en reset() protegía el bloque de reset() pero no garantizaba
 *   visibilidad de las escrituras hacia analyze(), que no estaba
 *   sincronizado.
 *   Solución: flag @Volatile pendingReset. Un único @Volatile en lugar
 *   de dos (evita la doble barrera de memoria en smoothedEnergy y
 *   holdCounter). analyze() comprueba el flag al inicio y aplica el
 *   reset en el propio hilo del Visualizer, que es el único que escribe
 *   esas variables. Coste: una lectura @Volatile por frame — barrera de
 *   caché L2 en el Cortex-A53, ~0.1-0.2 ns, irrelevante frente al resto
 *   del cálculo FFT.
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
    // FIX 7 (original): variables normales (sin @Volatile) porque solo se
    // acceden desde el hilo de callback del Visualizer, excepto a través
    // del mecanismo de reset descrito en FIX 8.
    private var smoothedEnergy: Float = 0f
    private var holdCounter: Int = 0

    // FIX 8: flag de reset pendiente.
    // reset() lo activa desde el UI thread. analyze() lo comprueba al
    // inicio de cada frame y, si está activo, aplica el reset en el propio
    // hilo del Visualizer antes de procesar la FFT.
    // Un solo @Volatile aquí en lugar de dos en smoothedEnergy y holdCounter:
    // menor presión sobre la coherencia de caché L2 del Cortex-A53.
    @Volatile private var pendingReset: Boolean = false

    // ── Calibración ───────────────────────────────────────────────────────
    //
    // FIX 6 (original): los límites de bins se agrupan en un data class
    // inmutable. analyze() captura la referencia una vez (val c = cal) y
    // trabaja con ese snapshot, evitando estados parcialmente actualizados.
    private data class CalibrationData(
        val captureSize:    Int,
        val binBassEnd:     Int,
        val binMidEnd:      Int,
        val binHighEnd:     Int,
        val binSystemEnd:   Int,
        val binBassCount:   Int,
        val binMidCount:    Int,
        val binHighCount:   Int,
        val binSystemCount: Int
    )

    // @Volatile garantiza visibilidad de la referencia entre hilos sin
    // necesidad de sincronizar el objeto CalibrationData íntegro.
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
        // FIX 8: aplicar reset pendiente en el propio hilo del Visualizer.
        if (pendingReset) {
            smoothedEnergy = 0f
            holdCounter    = 0
            pendingReset   = false
        }

        // FIX 6 (original): capturar la referencia una sola vez
        val c = cal
        if (fft.size != c.captureSize) {
            calibrar(fft.size)
            return false
        }

        // ── 1. Calcular energía por zona ──────────────────────────────────
        var energyBass   = 0f
        var energyMid    = 0f
        var energyHigh   = 0f
        var energySystem = 0f

        val end = minOf(c.binSystemEnd, fft.size / 2 - 1)

        // WHEN en lugar de IFs encadenados: cumple con S6511 de SonarQube.
        var k = 1
        while (k <= end) {
            val re  = fft[k * 2].toInt()
            val mag = if (re < 0) -re else re

            when {
                k <= c.binBassEnd -> energyBass += mag
                k <= c.binMidEnd  -> energyMid += mag
                k <= c.binHighEnd -> energyHigh += mag
                else              -> energySystem += mag
            }
            k++
        }

        // Normalizar por número de bins en cada banda
        val eBass   = energyBass   / c.binBassCount.toFloat()
        val eMid    = energyMid    / c.binMidCount.toFloat()
        val eHigh   = energyHigh   / c.binHighCount.toFloat()
        val eSystem = energySystem / c.binSystemCount.toFloat()

        // ── 2. Energía total y ratio musical ─────────────────────────────
        val eMusicCore  = eBass + eMid
        val eMusicTotal = eMusicCore + eHigh + eSystem
        val bassRatio   = if (eMusicTotal > 0f) eMusicCore / eMusicTotal else 0f

        // ── 3. RMS² normalizado (0..1) y Smoothing ────────────────────────
        val rawEnergy  = (eMusicCore / 128f) * (eMusicCore / 128f)
        smoothedEnergy = smoothingFactor * rawEnergy + (1f - smoothingFactor) * smoothedEnergy

        // ── 4. Decisión ───────────────────────────────────────────────────
        val esSonidoDeSistema = bassRatio < bassRatioMin && eSystem > eBass * 2f
        val esSilencio        = smoothedEnergy < silenceThreshold

        return updateHoldState(!esSonidoDeSistema && !esSilencio)
    }

    /**
     * Gestiona el contador de mantenimiento para evitar parpadeos en silencios breves.
     * Extraído para reducir la complejidad cognitiva de analyze().
     */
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
     * Solicita un reset del estado interno en el próximo frame.
     *
     * Seguro para llamar desde el UI thread. El reset real ocurre al
     * inicio del siguiente analyze(), en el hilo del Visualizer, evitando
     * cualquier contención de escritura sobre smoothedEnergy y holdCounter.
     *
     * Llamar cuando el Visualizer se detiene para que el próximo
     * iniciarConVisualizer() arranque sin energía residual.
     */
    fun reset() {
        // FIX 8: escritura @Volatile — visible para el hilo del Visualizer
        // en el próximo analyze(). Sin @Synchronized: la escritura de un
        // booleano @Volatile es atómica por especificación JVM.
        pendingReset = true
        // La recalibración también se solicita vía cal para que el próximo
        // analyze() con el nuevo buffer recalibre correctamente.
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

        val bassEnd   = hzToBin(430f,  hzPerBin, halfBins)
        val midEnd    = hzToBin(1500f, hzPerBin, halfBins)
        val highEnd   = hzToBin(3000f, hzPerBin, halfBins)
        val systemEnd = hzToBin(6000f, hzPerBin, halfBins)

        // FIX 6 (original): publicar todos los límites de golpe como objeto
        // inmutable. analyze() nunca ve un estado parcialmente actualizado.
        cal = CalibrationData(
            captureSize    = bufSize,
            binBassEnd     = bassEnd,
            binMidEnd      = midEnd,
            binHighEnd     = highEnd,
            binSystemEnd   = systemEnd,
            binBassCount   = bassEnd,
            binMidCount    = midEnd   - bassEnd,
            binHighCount   = highEnd  - midEnd,
            binSystemCount = systemEnd - highEnd
        )
    }

    private fun hzToBin(hz: Float, hzPerBin: Float, maxBin: Int): Int =
        (hz / hzPerBin).toInt().coerceIn(1, maxBin - 1)
}