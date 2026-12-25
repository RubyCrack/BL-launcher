package com.ruben.launcherruby.core.diagnostics.performance

/**
 * Núcleo puro (sin Android) del FrameMetricsLogger (claude_proposal.md 2026-06-26).
 *
 * Recibe duraciones de frame ([record]) etiquetadas por apartado (mapa / música / phone card /
 * fondo animado / dashboard) y, por apartado, calcula:
 *  - **% de jank**: frames que superan el presupuesto de vsync (60 fps → 16,67 ms).
 *  - **p50/p90/p99**: percentiles de duración por *nearest-rank* sobre un histograma acotado.
 *  - **frames perdidos**: deadlines de vsync incumplidos = floor((dur-1) / presupuesto) por frame.
 *
 * Se usa un histograma de cubos fijos en vez de guardar cada frame: una sesión a 60 fps generaría
 * miles de muestras y la radio sólo tiene 1 GB. La memoria queda acotada por apartado. El "worst"
 * se guarda exacto aparte porque es la cola que más importa y el histograma la cuantizaría.
 *
 * Contrato de hilos: [record] se llama desde el hilo de frames de PerfProbe; [snapshot] desde el
 * hilo de export. Ambos están sincronizados sobre [lock] (coste despreciable frente al I/O).
 */
class FrameStatsAccumulator(
    private val frameBudgetNanos: Long = 16_666_667L, // 1/60 s
    histogramBucketUs: Long = 250L,                   // 0,25 ms por cubo
    maxTrackedMs: Long = 250L                          // los valores peores caen al cubo de desbordamiento
) {

    private val bucketNanos = histogramBucketUs * 1_000L
    private val bucketCount = ((maxTrackedMs * 1_000_000L) / bucketNanos).toInt() + 1 // +1 = overflow

    private class Section(bucketCount: Int) {
        val histogram = LongArray(bucketCount)
        var frameCount = 0L
        var jankFrames = 0L
        var droppedFrames = 0L
        var worstNanos = 0L
        var layoutMeasureSumNanos = 0L
        var drawSumNanos = 0L
        var gpuSumNanos = 0L
    }

    private val lock = Any()
    private val sections = LinkedHashMap<String, Section>()

    /**
     * Registra un frame en [section]. [frameDurationNanos] es TOTAL_DURATION (base de jank y
     * percentiles). Las etapas son opcionales (0 = no medidas) y sólo alimentan promedios; "gpu"
     * es aproximado (COMMAND_ISSUE + SWAP_BUFFERS) porque GPU_DURATION no existe en API 28.
     */
    fun record(
        section: String,
        frameDurationNanos: Long,
        layoutMeasureNanos: Long = 0L,
        drawNanos: Long = 0L,
        gpuNanos: Long = 0L
    ) {
        if (frameDurationNanos < 0) return
        synchronized(lock) {
            val s = sections.getOrPut(section) { Section(bucketCount) }
            s.frameCount++
            if (frameDurationNanos > frameBudgetNanos) s.jankFrames++
            s.droppedFrames += ((frameDurationNanos - 1) / frameBudgetNanos).coerceAtLeast(0L)
            if (frameDurationNanos > s.worstNanos) s.worstNanos = frameDurationNanos
            val bucket = (frameDurationNanos / bucketNanos).coerceIn(0L, (bucketCount - 1).toLong()).toInt()
            s.histogram[bucket]++
            s.layoutMeasureSumNanos += layoutMeasureNanos.coerceAtLeast(0L)
            s.drawSumNanos += drawNanos.coerceAtLeast(0L)
            s.gpuSumNanos += gpuNanos.coerceAtLeast(0L)
        }
    }

    fun sectionStats(section: String): SectionStats? = synchronized(lock) {
        sections[section]?.let { statsOf(section, it) }
    }

    internal fun jankFrames(): Long = synchronized(lock) { sections.values.sumOf { it.jankFrames } }

    fun snapshot(): List<SectionStats> = synchronized(lock) {
        sections.entries.sortedBy { it.key }.map { statsOf(it.key, it.value) }
    }

    internal fun totalStats(name: String): SectionStats? = synchronized(lock) {
        if (sections.isEmpty()) return@synchronized null
        val total = Section(bucketCount)
        for (section in sections.values) {
            total.frameCount += section.frameCount
            total.jankFrames += section.jankFrames
            total.droppedFrames += section.droppedFrames
            total.worstNanos = maxOf(total.worstNanos, section.worstNanos)
            total.layoutMeasureSumNanos += section.layoutMeasureSumNanos
            total.drawSumNanos += section.drawSumNanos
            total.gpuSumNanos += section.gpuSumNanos
            for (bucket in total.histogram.indices) total.histogram[bucket] += section.histogram[bucket]
        }
        statsOf(name, total)
    }

    fun reset() = synchronized(lock) { sections.clear() }

    private fun statsOf(name: String, s: Section): SectionStats {
        val n = s.frameCount
        val avg = { sum: Long -> if (n == 0L) 0.0 else sum / n / 1_000_000.0 }
        return SectionStats(
            section = name,
            frameCount = n,
            jankFrames = s.jankFrames,
            jankPercent = if (n == 0L) 0.0 else s.jankFrames * 100.0 / n,
            droppedFrames = s.droppedFrames,
            p50Ms = percentileMs(s, 50),
            p90Ms = percentileMs(s, 90),
            p99Ms = percentileMs(s, 99),
            worstMs = s.worstNanos / 1_000_000.0,
            avgLayoutMeasureMs = avg(s.layoutMeasureSumNanos),
            avgDrawMs = avg(s.drawSumNanos),
            avgGpuMs = avg(s.gpuSumNanos)
        )
    }

    /** Percentil por nearest-rank: cubo cuyo acumulado alcanza el rango objetivo; valor = punto medio. */
    private fun percentileMs(s: Section, percentile: Int): Double {
        val n = s.frameCount
        if (n == 0L) return 0.0
        val targetRank = Math.ceil(percentile / 100.0 * n).toLong().coerceIn(1L, n)
        var cumulative = 0L
        for (bucket in s.histogram.indices) {
            cumulative += s.histogram[bucket]
            if (cumulative >= targetRank) {
                return ((bucket + 0.5) * bucketNanos) / 1_000_000.0
            }
        }
        return s.worstNanos / 1_000_000.0
    }
}

data class SectionStats(
    val section: String,
    val frameCount: Long,
    val jankFrames: Long,
    val jankPercent: Double,
    val droppedFrames: Long,
    val p50Ms: Double,
    val p90Ms: Double,
    val p99Ms: Double,
    val worstMs: Double,
    val avgLayoutMeasureMs: Double = 0.0,
    val avgDrawMs: Double = 0.0,
    val avgGpuMs: Double = 0.0
)
