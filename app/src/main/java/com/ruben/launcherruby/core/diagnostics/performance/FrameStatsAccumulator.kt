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
    maxTrackedMs: Long = HISTOGRAM_LIMIT_MS
) {

    private val bucketNanos = histogramBucketUs * 1_000L
    private val bucketCount = ((maxTrackedMs * 1_000_000L) / bucketNanos).toInt() + 1 // +1 = overflow

    private class Stage {
        private var sumNanos = 0L
        private var samples = 0L

        fun record(nanos: Long) {
            if (nanos < 0L) return
            sumNanos += nanos
            samples++
        }

        fun merge(other: Stage) {
            sumNanos += other.sumNanos
            samples += other.samples
        }

        fun averageMs() = if (samples == 0L) Double.NaN else sumNanos / 1_000_000.0 / samples
    }

    private class Section(bucketCount: Int) {
        val histogram = LongArray(bucketCount)
        var frameCount = 0L
        var jankFrames = 0L
        var droppedFrames = 0L
        var worstNanos = 0L
        var bestNanos = Long.MAX_VALUE
        var overflowMinNanos = Long.MAX_VALUE
        val layout = Stage()
        val draw = Stage()
        val gpu = Stage()
    }

    private val lock = Any()
    private val sections = LinkedHashMap<String, Section>()

    /**
     * Registra un frame en [section]. [frameDurationNanos] es TOTAL_DURATION (base de jank y
     * percentiles). Cada etapa excluye los valores negativos de FrameMetrics y admite ceros; "gpu"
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
            if (frameDurationNanos < s.bestNanos) s.bestNanos = frameDurationNanos
            val bucket = (frameDurationNanos / bucketNanos).coerceIn(0L, (bucketCount - 1).toLong()).toInt()
            s.histogram[bucket]++
            if (bucket == s.histogram.lastIndex) {
                s.overflowMinNanos = minOf(s.overflowMinNanos, frameDurationNanos)
            }
            s.layout.record(layoutMeasureNanos)
            s.draw.record(drawNanos)
            s.gpu.record(gpuNanos)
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
            total.bestNanos = minOf(total.bestNanos, section.bestNanos)
            total.overflowMinNanos = minOf(total.overflowMinNanos, section.overflowMinNanos)
            total.layout.merge(section.layout)
            total.draw.merge(section.draw)
            total.gpu.merge(section.gpu)
            for (bucket in total.histogram.indices) total.histogram[bucket] += section.histogram[bucket]
        }
        statsOf(name, total)
    }

    fun reset() = synchronized(lock) { sections.clear() }

    private fun statsOf(name: String, s: Section): SectionStats {
        val n = s.frameCount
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
            avgLayoutMeasureMs = s.layout.averageMs(),
            avgDrawMs = s.draw.averageMs(),
            avgGpuMs = s.gpu.averageMs()
        )
    }

    /** Extremos exactos, punto medio en cubos cerrados y cota inferior en el de desbordamiento. */
    private fun percentileMs(s: Section, percentile: Int): Double {
        val n = s.frameCount
        if (n == 0L) return 0.0
        val targetRank = (percentile * n + 99L) / 100L
        if (targetRank == n) return s.worstNanos / 1_000_000.0
        if (targetRank == 1L) return s.bestNanos / 1_000_000.0
        var cumulative = 0L
        for (bucket in s.histogram.indices) {
            cumulative += s.histogram[bucket]
            if (cumulative >= targetRank) {
                if (bucket == s.histogram.lastIndex) return s.overflowMinNanos / 1_000_000.0
                val midpoint = bucket * bucketNanos + bucketNanos / 2L
                return midpoint.coerceIn(s.bestNanos, s.worstNanos) / 1_000_000.0
            }
        }
        return s.worstNanos / 1_000_000.0
    }

    internal companion object {
        const val HISTOGRAM_LIMIT_MS = 250L
        const val HISTOGRAM_NOTE = "PERCENTILES overflowFromMs=$HISTOGRAM_LIMIT_MS " +
            "overflow=lower_bound_except_exact_extremes"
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
