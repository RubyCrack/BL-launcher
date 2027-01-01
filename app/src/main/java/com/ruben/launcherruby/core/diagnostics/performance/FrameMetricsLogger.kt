package com.ruben.launcherruby.core.diagnostics.performance

import com.ruben.launcherruby.hardware.canbus.diagnostics.DiagnosticLogStorage
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.ruben.launcherruby.ui.common.AlertUtils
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
 * No registra su propio listener de frames: se alimenta de [activeFrames], escrito desde el único
 * `OnFrameMetricsAvailableListener` de PerfProbe, para no duplicar coste por frame (que falsearía
 * justo lo que medimos). Diagnóstico temporal, como PerfProbe; quitar antes de la release final.
 */
object FrameMetricsLogger {

    const val ENABLED = true

    const val SECTION_DASHBOARD = FrameSectionPolicy.SECTION_DASHBOARD
    const val SECTION_DASHBOARD_FREEFORM = FrameSectionPolicy.SECTION_DASHBOARD_FREEFORM
    const val SECTION_CLASSIC = FrameSectionPolicy.SECTION_CLASSIC
    const val SECTION_PERFORMANCE = FrameSectionPolicy.SECTION_PERFORMANCE
    const val SECTION_PHONE_CARD = FrameSectionPolicy.SECTION_PHONE_CARD

    private const val FRAME_DIR = "frame_logs"
    private val FILE_DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss")
    private val HUMAN_DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

    private val sessionLock = Any()
    private val exportExecutor = java.util.concurrent.Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "framemetrics-export").apply { isDaemon = true }
    }

    @Volatile internal var activeFrames: PerformanceFrameDiagnostics? = null
        private set

    @Volatile private var active = false
    @Volatile private var currentSection = SECTION_DASHBOARD
    @Volatile private var sessionId: String? = null
    private var sessionStartMs = 0L
    private var refreshRateHz = 60f

    @Volatile private var lastSessionId: String? = null
    @Volatile private var lastExportStatus: String? = null

    private val exporting = kotlinx.coroutines.flow.MutableStateFlow(false)
    internal val exportState: kotlinx.coroutines.flow.StateFlow<Boolean> = exporting
    internal val isExporting: Boolean get() = exporting.value
    val isActive: Boolean get() = active
    val section: String get() = currentSection
    internal val activeRecordingId: String? get() = synchronized(sessionLock) { if (active) sessionId else null }

    /** Fija el apartado al que se atribuyen los siguientes frames. */
    fun setSection(section: String) {
        if (!ENABLED) return
        currentSection = section
    }

    /** Inicia una sesión FPS. No-op si ya hay una. La exclusión con CAN la garantiza quien llama. */
    fun start(context: Context) {
        val started = synchronized(sessionLock) {
            if (!ENABLED || active || isExporting) return@synchronized false
            refreshRateHz = PerfProbe.readDisplayRefreshRate(context)
            activeFrames = PerformanceFrameDiagnostics(
                PerformanceReportPolicy.frameBudgetNanos(refreshRateHz), SystemClock.elapsedRealtimeNanos()
            )
            sessionId = "${LocalDateTime.now().format(FILE_DATE)}_${java.util.UUID.randomUUID().toString().take(8)}"
            lastSessionId = sessionId
            lastExportStatus = null
            sessionStartMs = SystemClock.elapsedRealtime()
            active = true
            true
        }
        if (started) {
            PerfProbe.syncFrameListeners()
            com.ruben.launcherruby.core.diagnostics.recording.CombinedDiagnosticRecording.clearCompletedResult()
            com.ruben.launcherruby.core.diagnostics.recording.DiagnosticRecordingState.refresh()
        }
    }

    /**
     * Detiene la sesión, toma snapshot y construye+exporta fuera del hilo principal. [onResult]
     * recibe el éxito en el main thread (para coordinar la confirmación con quien llame).
     */
    fun stop(context: Context, onResult: ((Boolean) -> Unit)? = null) {
        val snapshot = synchronized(sessionLock) {
            if (!ENABLED || !active) return@synchronized null
            val frames = activeFrames ?: return@synchronized null
            exporting.value = true
            active = false
            activeFrames = null
            val sections = frames.finish().sections
            Report(sessionId, SystemClock.elapsedRealtime() - sessionStartMs, sections, refreshRateHz)
        }
        if (snapshot == null) {
            onResult?.let { cb -> Handler(Looper.getMainLooper()).post { cb(false) } }
            return
        }
        val id = snapshot.id
        PerfProbe.syncFrameListeners()
        com.ruben.launcherruby.core.diagnostics.recording.DiagnosticRecordingState.refresh()
        val app = context.applicationContext
        try {
            exportExecutor.execute {
                var saved = false
                var status = "Error al guardar el registro FPS"
                try {
                    val reportResult = runCatching { buildReport(snapshot) }
                    val exportResult = reportResult.fold(
                        onSuccess = { report -> runCatching { writeAndExport(app, id, report) }
                            .getOrElse { failedExportResult("Error: ${it.javaClass.simpleName}") } },
                        onFailure = { failedExportResult("Error al crear informe: ${it.javaClass.simpleName}") }
                    )
                    status = exportResult.message
                    saved = exportResult.success && exportResult.verified
                } finally {
                    lastSessionId = id
                    lastExportStatus = status
                    exporting.value = false
                    com.ruben.launcherruby.core.diagnostics.recording.DiagnosticRecordingState.refresh()
                    Handler(Looper.getMainLooper()).post {
                        if (onResult != null) onResult(saved)
                        else AlertUtils.show(app, if (saved) "Registro FPS terminado" else "No se pudo guardar el registro FPS")
                    }
                }
            }
        } catch (error: Throwable) {
            lastSessionId = id
            lastExportStatus = "Error: ${error.javaClass.simpleName}"
            exporting.value = false
            com.ruben.launcherruby.core.diagnostics.recording.DiagnosticRecordingState.refresh()
            Handler(Looper.getMainLooper()).post {
                if (onResult != null) onResult(false)
                else AlertUtils.show(app, "No se pudo guardar el registro FPS")
            }
        }
    }

    class Status(
        val enabled: Boolean,
        val active: Boolean,
        val section: String,
        val lastSessionId: String?,
        val lastExportStatus: String?
    )

    fun status(): Status = Status(ENABLED, active, currentSection, lastSessionId, lastExportStatus)

    private fun writeAndExport(context: Context, id: String?, content: String): com.ruben.launcherruby.hardware.canbus.diagnostics.DiagnosticExportResult {
        val dir = File(context.filesDir, FRAME_DIR).apply { mkdirs() }
        val file = DiagnosticLogStorage.allocatePinned(dir, "frames_${id ?: LocalDateTime.now().format(FILE_DATE)}")
        return try {
            file.writeText(content)
            val result = DiagnosticLogStorage.export(context.applicationContext, file)
            DiagnosticLogStorage.pruneAuxiliaryLogs(dir, "frames_", file.name)
            result
        } finally {
            DiagnosticLogStorage.unpin(file)
        }
    }

    private data class Report(
        val id: String?, val durationMs: Long, val sections: List<SectionStats>, val refreshRateHz: Float
    )

    private fun buildReport(report: Report): String = buildString {
        val (id, durationMs, sections, hz) = report
        val budgetMs = PerformanceReportPolicy.frameBudgetNanos(hz) / 1_000_000.0
        appendLine("BlackBird FrameMetricsLogger — ${LocalDateTime.now().format(HUMAN_DATE)}")
        appendLine("session=${id ?: "?"}  duration=${durationMs / 1000}s")
        appendLine(String.format(java.util.Locale.US, "budget=%.2fms (%.2fHz)  jank = frame > budget", budgetMs, hz))
        appendLine("excluyente con CAN log (su I/O de disco contaminaría la medición)")
        appendLine("gpu = aprox COMMAND_ISSUE+SWAP_BUFFERS (GPU_DURATION es API 31; este equipo es API ${Build.VERSION.SDK_INT})")
        appendLine("(diagnóstico temporal; quitar antes de la release)")
        appendLine()
        appendLine("=== FRAMES POR APARTADO ===")
        if (sections.isEmpty()) {
            appendLine("(sin frames registrados — ¿no se visitó ningún apartado?)")
            return@buildString
        }
        val col = maxOf(13, sections.maxOf { it.section.length })
        appendLine(
            String.format(
                java.util.Locale.US,
                "%-${col}s %7s %7s %8s %8s %8s %8s   %6s %6s %6s",
                "apartado", "frames", "jank%", "p50ms", "p90ms", "p99ms", "worst", "layout", "draw", "gpu~"
            )
        )
        fun stage(value: Double) = if (value.isFinite()) String.format(java.util.Locale.US, "%.1f", value) else "n/a"
        for (s in sections) {
            appendLine(
                String.format(
                    java.util.Locale.US,
                    "%-${col}s %7d %6.1f%% %8.1f %8.1f %8.1f %8.1f   %6s %6s %6s",
                    s.section, s.frameCount, s.jankPercent, s.p50Ms, s.p90Ms, s.p99Ms, s.worstMs,
                    stage(s.avgLayoutMeasureMs), stage(s.avgDrawMs), stage(s.avgGpuMs)
                )
            )
        }
        appendLine()
        val totalFrames = sections.sumOf { it.frameCount }
        val totalJank = sections.sumOf { it.jankFrames }
        val totalDropped = sections.sumOf { it.droppedFrames }
        appendLine("=== TOTAL ===")
        appendLine("frames=$totalFrames  jank=$totalJank  framesPerdidos=$totalDropped")
        if (sections.any { it.worstMs >= FrameStatsAccumulator.HISTOGRAM_LIMIT_MS }) {
            appendLine(FrameStatsAccumulator.HISTOGRAM_NOTE)
        }
    }
}
