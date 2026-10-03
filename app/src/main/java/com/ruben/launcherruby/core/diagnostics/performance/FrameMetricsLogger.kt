package com.ruben.launcherruby.core.diagnostics.performance

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.FrameMetrics
import com.ruben.launcherruby.ui.common.AlertUtils
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * FrameMetricsLogger — mide FPS reales **por apartado** (claude_proposal.md 2026-06-26).
 *
 * PerfProbe ya cuenta frames, pero sólo de forma global y burda (>16/>33...). Este logger usa el
 * desglose de [FrameMetrics] para, **por apartado** (dashboard / mapa / música / phone card / fondo
 * animado), agregar % de jank, p50/p90/p99 y frames perdidos en [FrameStatsAccumulator] (núcleo
 * puro, testeado). El apartado activo lo fija la UI con [setSection].
 *
 * **Excluyente con el CanBusDiagnosticLogger** (decisión validada del council): el logger CAN escribe
 * a disco en streaming y su I/O contaminaría la medición de frames. Por eso el toggle de Settings es
 * de 3 estados (Ninguno / CAN / FPS) y nunca corren a la vez.
 *
 * No registra su propio listener de frames: se alimenta de [onFrame], llamado desde el único
 * `OnFrameMetricsAvailableListener` de PerfProbe, para no duplicar coste por frame (que falsearía
 * justo lo que medimos). Diagnóstico temporal, como PerfProbe; quitar antes de la release final.
 */
object FrameMetricsLogger {

    const val ENABLED = true

    const val SECTION_DASHBOARD = FrameSectionPolicy.SECTION_DASHBOARD
    const val SECTION_CLASSIC = FrameSectionPolicy.SECTION_CLASSIC
    const val SECTION_PERFORMANCE = FrameSectionPolicy.SECTION_PERFORMANCE
    const val SECTION_PHONE_CARD = FrameSectionPolicy.SECTION_PHONE_CARD

    private const val FRAME_DIR = "frame_logs"
    private const val MAX_FILES = 10
    private val FILE_DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss")
    private val HUMAN_DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

    private val accumulator = FrameStatsAccumulator()

    @Volatile private var active = false
    @Volatile private var currentSection = SECTION_DASHBOARD
    private var sessionId: String? = null
    private var sessionStartMs = 0L

    @Volatile private var lastSessionId: String? = null
    @Volatile private var lastExportStatus: String? = null

    private val exporting = kotlinx.coroutines.flow.MutableStateFlow(false)
    internal val exportState: kotlinx.coroutines.flow.StateFlow<Boolean> = exporting
    internal val isExporting: Boolean get() = exporting.value
    val isActive: Boolean get() = active
    val section: String get() = currentSection

    /** Fija el apartado al que se atribuyen los siguientes frames. */
    fun setSection(section: String) {
        if (!ENABLED) return
        currentSection = section
    }

    /**
     * Llamado por PerfProbe en el hilo de frames para CADA frame. Sólo agrega si hay sesión FPS
     * activa, así el coste con la sesión parada es una lectura volátil por frame (despreciable).
     */
    fun onFrame(metrics: FrameMetrics) {
        if (!ENABLED || !active || Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return
        val total = metrics.getMetric(FrameMetrics.TOTAL_DURATION)
        val layoutMeasure = metrics.getMetric(FrameMetrics.LAYOUT_MEASURE_DURATION)
        val draw = metrics.getMetric(FrameMetrics.DRAW_DURATION)
        // GPU_DURATION es API 31; en API 28 aproximamos el coste GPU con el envío de comandos
        // + swap de buffers (RenderThread → GPU).
        val gpuApprox = metrics.getMetric(FrameMetrics.COMMAND_ISSUE_DURATION) +
            metrics.getMetric(FrameMetrics.SWAP_BUFFERS_DURATION)
        accumulator.record(currentSection, total, layoutMeasure, draw, gpuApprox)
    }

    /** Inicia una sesión FPS. No-op si ya hay una. La exclusión con CAN la garantiza quien llama. */
    fun start(context: Context) {
        if (!ENABLED || active || isExporting) return
        com.ruben.launcherruby.core.diagnostics.recording.CombinedDiagnosticRecording.clearCompletedResult()
        accumulator.reset()
        sessionId = LocalDateTime.now().format(FILE_DATE)
        lastSessionId = sessionId
        lastExportStatus = null
        currentSection = SECTION_DASHBOARD
        sessionStartMs = SystemClock.elapsedRealtime()
        active = true
    }

    /**
     * Detiene la sesión, toma snapshot y construye+exporta fuera del hilo principal. [onResult]
     * recibe el éxito en el main thread (para coordinar la confirmación con quien llame).
     */
    fun stop(context: Context, onResult: ((Boolean) -> Unit)? = null) {
        if (!ENABLED || !active) {
            onResult?.let { cb -> Handler(Looper.getMainLooper()).post { cb(true) } }
            return
        }
        active = false
        val id = sessionId
        val durationMs = SystemClock.elapsedRealtime() - sessionStartMs
        val sections = accumulator.snapshot()
        val app = context.applicationContext
        exporting.value = true
        Thread({
            val report = runCatching { buildReport(id, durationMs, sections) }
                .getOrElse { "FrameMetricsLogger build error: ${it.javaClass.simpleName}: ${it.message}" }
            val status = runCatching { writeAndExport(app, id, report) }
                .getOrElse { "Error: ${it.javaClass.simpleName}" }
            val saved = !status.startsWith("Error", ignoreCase = true)
            lastSessionId = id
            lastExportStatus = status
            exporting.value = false
            Handler(Looper.getMainLooper()).post {
                if (onResult != null) onResult(saved)
                else AlertUtils.show(app, if (saved) "Registro FPS terminado" else "No se pudo guardar el registro FPS")
            }
        }, "framemetrics-export").apply { isDaemon = true }.start()
    }

    class Status(
        val enabled: Boolean,
        val active: Boolean,
        val section: String,
        val lastSessionId: String?,
        val lastExportStatus: String?
    )

    fun status(): Status = Status(ENABLED, active, currentSection, lastSessionId, lastExportStatus)

    private fun writeAndExport(context: Context, id: String?, content: String): String {
        val dir = File(context.filesDir, FRAME_DIR).apply { mkdirs() }
        val file = File(dir, "frames_${id ?: LocalDateTime.now().format(FILE_DATE)}.txt")
        file.writeText(content)
        prune(dir)
        return CanBusDiagnosticLogger.exportFileToDestination(context, file)
    }

    private fun prune(dir: File) {
        val logs = dir.listFiles { f ->
            f.isFile && f.name.startsWith("frames_") && f.name.endsWith(".txt")
        }?.sortedByDescending { it.lastModified() } ?: return
        logs.drop(MAX_FILES).forEach { runCatching { it.delete() } }
    }

    private fun buildReport(id: String?, durationMs: Long, sections: List<SectionStats>): String = buildString {
        appendLine("BlackBird FrameMetricsLogger — ${LocalDateTime.now().format(HUMAN_DATE)}")
        appendLine("session=${id ?: "?"}  duration=${durationMs / 1000}s")
        appendLine("budget=16.67ms (60fps)  jank = frame > budget")
        appendLine("excluyente con CAN log (su I/O de disco contaminaría la medición)")
        appendLine("gpu = aprox COMMAND_ISSUE+SWAP_BUFFERS (GPU_DURATION es API 31; este equipo es API ${Build.VERSION.SDK_INT})")
        appendLine("(diagnóstico temporal; quitar antes de la release)")
        appendLine()
        appendLine("=== FRAMES POR APARTADO ===")
        if (sections.isEmpty()) {
            appendLine("(sin frames registrados — ¿no se visitó ningún apartado?)")
            return@buildString
        }
        appendLine(
            "%-13s %7s %7s %8s %8s %8s %8s   %6s %6s %6s".format(
                "apartado", "frames", "jank%", "p50ms", "p90ms", "p99ms", "worst", "layout", "draw", "gpu~"
            )
        )
        for (s in sections) {
            appendLine(
                "%-13s %7d %6.1f%% %8.1f %8.1f %8.1f %8.1f   %6.1f %6.1f %6.1f".format(
                    s.section, s.frameCount, s.jankPercent, s.p50Ms, s.p90Ms, s.p99Ms, s.worstMs,
                    s.avgLayoutMeasureMs, s.avgDrawMs, s.avgGpuMs
                )
            )
        }
        appendLine()
        val totalFrames = sections.sumOf { it.frameCount }
        val totalJank = sections.sumOf { it.jankFrames }
        val totalDropped = sections.sumOf { it.droppedFrames }
        appendLine("=== TOTAL ===")
        appendLine("frames=$totalFrames  jank=$totalJank  framesPerdidos=$totalDropped")
    }
}
