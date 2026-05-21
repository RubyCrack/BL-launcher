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
 *      Un sonido con energía solo en frecuencias altas (>3 kHz) sin
 *      base grave se descarta como pitido de sistema.
 *
 *   2. UMBRAL DE SILENCIO: si la energía total suavizada cae por debajo
 *      de SILENCE_THRESHOLD, se congela la vista (no postInvalidate).
 *      Evita que las barras tiemblen con el ruido de fondo del hardware.
 *
 *   3. HOLD COUNTER: al detectar silencio, se mantiene activo durante
 *      SILENCE_HOLD_FRAMES fotogramas más antes de congelar. Evita el
 *      parpadeo en silencios breves entre estrofas o compases.
 *
 * Características específicas para AC8257 / Android 9:
 *   - Cero allocations en el hot path (analyze() trabaja sobre el array
 *     ya existente del double-buffer, sin copias ni boxing).
 *   - Cálculo O(N) sobre un subconjunto de bins (≤71 de los 512 totales).
 *   - Sin sqrt(): el RMS se compara como RMS² para evitar el coste.
 *   - Smoothing exponencial simple (una multiplicación + suma por llamada).
 *   - Thread-safe para uso desde el callback nativo de Visualizer:
 *     todas las variables de estado son @Volatile o accedidas solo desde
 *     el hilo de callback (siempre el mismo hilo nativo del AudioFlinger).
 *
 * Uso mínimo en RadioWaveView (ver comentario INTEGRATION_POINT):
 *
 *   private val energyFilter = AudioEnergyFilter()
 *
 *   // En onFftDataCapture, sustituir postInvalidate() por:
 *   if (energyFilter.analyze(dest)) postInvalidate()
 *
 *   // Al detener el Visualizer:
 *   energyFilter.reset()
 *
 * Ajuste fino (opcional):
 *   energyFilter.silenceThreshold = 0.003f   // más sensible al silencio
 *   energyFilter.bassRatioMin     = 0.20f    // exigir más presencia de graves
 *   energyFilter.holdFrames       = 25       // más tiempo antes de congelar
 */
class AudioEnergyFilter {

    // ── Parámetros configurables ──────────────────────────────────────────

    /**
     * Energía mínima (RMS² suavizado) para considerar que hay audio.
     * Rango útil: 0.001f (muy sensible, reacciona a susurros) –
     *             0.015f (solo audio claro y fuerte).
     * Por defecto 0.005f: ignora el ruido de fondo del AC8257 en reposo
     * pero responde a música a volumen normal.
     */
    var silenceThreshold: Float = 0.005f

    /**
     * Ratio mínimo de energía en graves+medios respecto al total.
     * Si la energía "musical" es menos de este porcentaje del total,
     * se clasifica como sonido de sistema (pitido, notificación).
     * 0.15f = basta con que un 15% de la energía esté en graves/medios.
     * Bajar este valor hace el filtro más permisivo con sonidos agudos.
     */
    var bassRatioMin: Float = 0.15f

    /**
     * Frames a mantener activo tras detectar silencio antes de congelar.
     * A ~10 Hz de captura (getMaxCaptureRate()/2 ≈ 10 Hz en AC8257):
     *   10 frames ≈ 1 segundo de gracia antes de congelar.
     *   20 frames ≈ 2 segundos (recomendado para radio con silencios breves).
     */
    var holdFrames: Int = 15

    /**
     * Factor de suavizado exponencial para el RMS.
     * 0.0f = sin suavizado (máxima reactividad, puede parpadear).
     * 1.0f = sin reactividad (nunca cambia).
     * 0.25f = equilibrio: reacciona en ~4 frames, ignora bursts de 1 frame.
     */
    var smoothingFactor: Float = 0.25f

    // ── Estado interno (solo accedido desde el hilo de callback) ─────────

    @Volatile private var smoothedEnergy: Float = 0f
    @Volatile private var holdCounter:    Int   = 0
    @Volatile private var captureSize:    Int   = 0

    // ── API pública ───────────────────────────────────────────────────────

    /**
     * Analiza el array FFT del Visualizer y decide si hay audio musical.
     *
     * Llamar desde onFftDataCapture(), pasando el buffer ya actualizado.
     * Retorna true  → hay audio musical → proceder con postInvalidate().
     * Retorna false → silencio o sonido de sistema → NO postInvalidate().
     *
     * @param fft Array FFT del Visualizer (formato: [DC, re1, im1, re2, im2...])
     *            con longitud = captureSize (máximo del dispositivo).
     */
    fun analyze(fft: ByteArray): Boolean {
        // Calibrar el tamaño la primera vez (o si cambia el buffer)
        if (fft.size != captureSize) calibrar(fft.size)

        // ── 1. Calcular energía por zona ──────────────────────────────────
        //
        // El formato del Visualizer es: byte[0]=DC, byte[1]=Re(bin1),
        // byte[2]=Im(bin1), byte[3]=Re(bin2), byte[4]=Im(bin2), ...
        // Magnitud del bin k = sqrt(Re² + Im²) ≈ abs(Re) (aproximación
        // válida para nuestros propósitos, evita sqrt y pow).
        //
        // Con captureSize=1024 y SR=44100:
        //   resolución = 44100/1024 ≈ 43 Hz/bin
        //   bin k → frecuencia central ≈ k * 43 Hz
        //
        //   Zona GRAVE  (bass):     bins  1–10  →  43–430 Hz
        //   Zona MEDIO  (midrange): bins 11–35  → 473–1505 Hz
        //   Zona AGUDO  (presence): bins 36–70  → 1548–3010 Hz
        //   Zona SYSTEM (high):     bins 71–140 → 3053–6020 Hz
        //
        // Solo analizamos hasta bin 140 (≈6 kHz): la mayoría de la música
        // relevante vive ahí y es el rango más caro de calcular si fuéramos
        // hasta Nyquist. Recortamos el trabajo a la mitad sin perder info.

        var energyBass   = 0f   // graves: base musical
        var energyMid    = 0f   // medios: voz e instrumentos
        var energyHigh   = 0f   // agudos musicales (armónicos)
        var energySystem = 0f   // rango de pitidos de sistema

        val end = minOf(binSystemEnd, fft.size / 2 - 1)

        var k = 1   // empezar en 1 para saltar el bin DC
        while (k <= end) {
            // Índice en el array: bin k ocupa bytes [2k, 2k+1]
            val re  = fft[k * 2].toInt()
            val mag = if (re < 0) -re else re   // abs sin boxing

            when {
                k <= binBassEnd   -> energyBass   += mag
                k <= binMidEnd    -> energyMid     += mag
                k <= binHighEnd   -> energyHigh    += mag
                else              -> energySystem  += mag
            }
            k++
        }

        // Normalizar por número de bins en cada banda para que sean comparables
        val eBass   = energyBass   / binBassCount.toFloat()
        val eMid    = energyMid    / binMidCount.toFloat()
        val eHigh   = energyHigh   / binHighCount.toFloat()
        val eSystem = energySystem / binSystemCount.toFloat()

        // ── 2. Energía total y ratio musical ─────────────────────────────
        val eMusicTotal = eBass + eMid + eHigh + eSystem
        val eMusicCore  = eBass + eMid   // "carne" musical: graves + medios

        // Ratio musical: qué fracción de la energía total está en graves+medios
        val bassRatio = if (eMusicTotal > 0f) eMusicCore / eMusicTotal else 0f

        // ── 3. RMS² normalizado (0..1) de la zona musical ─────────────────
        // Dividimos por 128 para llevar el rango del byte (0–128) a (0–1).
        // Usamos RMS² (sin sqrt) para ahorrar ciclos en el Cortex-A53.
        val rawEnergy = (eMusicCore / 128f) * (eMusicCore / 128f)

        // ── 4. Smoothing exponencial ──────────────────────────────────────
        // smoothedEnergy = α * rawEnergy + (1-α) * smoothedEnergy
        val alpha = smoothingFactor
        smoothedEnergy = alpha * rawEnergy + (1f - alpha) * smoothedEnergy

        // ── 5. Decisión ───────────────────────────────────────────────────

        // Caso A: sonido de sistema — energía alta pero casi todo en agudos
        // sin base grave (pitido de notificación, aviso de navegación, etc.)
        val esSonidoDeSistema = bassRatio < bassRatioMin && eSystem > eBass * 2f

        // Caso B: silencio — energía suavizada bajo el umbral
        val esSilencio = smoothedEnergy < silenceThreshold

        return if (!esSonidoDeSistema && !esSilencio) {
            // ✅ Audio musical detectado → resetear hold y permitir draw
            holdCounter = holdFrames
            true
        } else {
            // Audio de sistema o silencio
            if (holdCounter > 0) {
                // ⏳ Aún en período de gracia → seguir dibujando
                holdCounter--
                true
            } else {
                // 🔇 Congelar ondas
                false
            }
        }
    }

    /**
     * Resetear el estado interno.
     * Llamar cuando el Visualizer se detiene para que el próximo
     * iniciarConVisualizer() arranque sin energía residual del ciclo anterior.
     */
    fun reset() {
        smoothedEnergy = 0f
        holdCounter    = 0
        captureSize    = 0
    }

    // ── Calibración de rangos de bins ─────────────────────────────────────

    private var binBassEnd    = 10
    private var binMidEnd     = 35
    private var binHighEnd    = 70
    private var binSystemEnd  = 140
    private var binBassCount  = 10
    private var binMidCount   = 25
    private var binHighCount  = 35
    private var binSystemCount = 70

    /**
     * Recalcula los límites de bins según el tamaño real del buffer.
     * Se llama automáticamente la primera vez o si el tamaño cambia.
     *
     * Asume SR = 44100 Hz (estándar en Android; el Visualizer siempre
     * trabaja a la frecuencia interna del AudioFlinger, que en el AC8257
     * es 44100 Hz según el HAL de MediaTek).
     *
     * Si en algún dispositivo fuera 48000 Hz, los límites se escalarían
     * proporcionalmente manteniendo las mismas frecuencias en Hz.
     */
    private fun calibrar(bufSize: Int) {
        captureSize = bufSize
        val halfBins   = bufSize / 2            // bins disponibles (1..halfBins-1)
        // Estimar SR: en Android el HAL casi siempre es 44100 o 48000.
        // Usamos 44100 como base; el error en 48000 es <10% en los límites,
        // irrelevante para una clasificación por bandas.
        val hzPerBin   = 44100f / bufSize       // resolución Hz por bin

        // Convertir frecuencias objetivo a índices de bin
        binBassEnd    = hzToBin(430f,  hzPerBin, halfBins)
        binMidEnd     = hzToBin(1500f, hzPerBin, halfBins)
        binHighEnd    = hzToBin(3000f, hzPerBin, halfBins)
        binSystemEnd  = hzToBin(6000f, hzPerBin, halfBins)

        binBassCount   = binBassEnd
        binMidCount    = binMidEnd  - binBassEnd
        binHighCount   = binHighEnd - binMidEnd
        binSystemCount = binSystemEnd - binHighEnd
    }

    private fun hzToBin(hz: Float, hzPerBin: Float, maxBin: Int): Int =
        (hz / hzPerBin).toInt().coerceIn(1, maxBin - 1)
}