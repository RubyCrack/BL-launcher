package com.ruben.launcherruby.core.diagnostics.performance

import com.ruben.launcherruby.hardware.canbus.diagnostics.DiagnosticLogStorage
import android.app.Activity
import android.content.Context
import android.content.Intent
import com.ruben.launcherruby.core.diagnostics.recording.DiagnosticSessionContext
import com.ruben.launcherruby.core.diagnostics.recording.DiagnosticGraphicsContext
import com.ruben.launcherruby.core.diagnostics.recording.MapWorkDiagnostics
import android.os.Build
import android.os.Debug
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import android.os.SystemClock
import android.view.FrameMetrics
import android.view.Window
import android.view.WindowManager
import androidx.annotation.RequiresApi
import androidx.core.view.doOnPreDraw
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import com.ruben.launcherruby.ui.common.AlertUtils
import com.ruben.launcherruby.core.events.LauncherEventBus
import com.ruben.launcherruby.core.thermal.ThermalRenderBudget
import com.ruben.launcherruby.core.thermal.ThermalWatchdogDiagnostics
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
import com.ruben.launcherruby.hardware.canbus.diagnostics.DiagnosticExportDestination
import com.ruben.launcherruby.hardware.canbus.diagnostics.DiagnosticExportResult
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

private typealias Mark = PerformanceRuntimeReport.Mark
private typealias Decode = PerformanceRuntimeReport.Decode
private typealias Snapshot = PerformanceRuntimeReport.Snapshot

private typealias PerfSample = PerformanceRuntimeReport.Sample
/**
 * PerfProbe — TEMPORARY diagnostic to explain why BlackBird behaves/renders
 * differently on the real head unit (AC8257 / PowerVR GE8300 / Android 9) than on
 * the emulator. NOT a permanent subsystem.
 *
 * Manual recordings may run alone or share a COMBINED context with CAN.
 * Nothing is written unless a performance session is explicitly started.
 *
 * Always-on (cheap, RAM only): startup marks and bounded Home startup frames.
 * Manual FrameMetrics counters remain active only during Performance/FPS sessions.
 * While a session is active it samples heap/GC/thermal every 5 s and records
 * foreground/background transitions (Spotify open, return to Home).
 *
 * Deliberately NOT done here: no EGL probe during a live session (terminating a
 * context on the shared default display is unsafe on GE8300); no SAF pending/retry,
 * Logcat, TTS/Maps hooks (the permanent subsystem, out of scope).
 *
 * Disable without removing: flip [ENABLED] to false. Remove entirely: delete this
 * file and the few `PerfProbe.` call sites tagged `// PerfProbe (temporary diagnostic)`.
 */
object PerfProbe {

    /** Master switch. false => every public method is a no-op. */
    const val ENABLED = true

    private const val SAMPLE_PERIOD_MS = 5_000L
    private const val MAX_MARKS = 256
    private const val MAX_SAMPLES = 120          // primera muestra + ~10 min recientes a 5 s
    private const val MAX_FILES = 10
    private const val SAMPLER_GRACE_SECONDS = 5L
    private const val SAMPLER_FORCE_SECONDS = 1L
    private const val PERF_DIR = "perf_logs"
    private val FILE_DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss")

    // ── shared frame thread (quit when no Activity is attached and idle) ──
    private val frameLock = Any()
    private val attachedWindows = ArrayList<java.lang.ref.WeakReference<Window>>()
    private var frameThread: HandlerThread? = null
    private var frameHandler: Handler? = null
    private var startedActivities = 0
    private val sessionLock = Any()
    private val exportExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "perfprobe-export").apply { isDaemon = true }
    }

    // ── always-on collection ──
    private val marks = ArrayList<Mark>(64)
    private val startupTimeline = StartupTimeline()
    private val startupMapTrace = StartupMapTrace()
    private val startupMapSamplerLock = Any()
    private var startupMapSampler: ScheduledExecutorService? = null

    private val decodes = ArrayList<Decode>(16)

    @Volatile private var completedFrameCounts = PerformanceFrameDiagnostics.Counts()
    @Volatile private var startupMapFrameOver33 = 0L
    @Volatile private var startupMapFrameOver100 = 0L
    private val startupFrameCaptureState = StartupFrameCaptureState()

    @Volatile private var currentActivity: String = "?"
    @Volatile private var processEntryClassified = false
    @Volatile private var hwAccelerated: Boolean? = null

    // ── session state ──
    @Volatile private var active = false
    private var sessionId: String? = null
    private var sessionStartNanos = 0L
    private var cpuJiffiesBase = 0L
    private var sampler: ScheduledExecutorService? = null
    @Volatile private var retiringSampler: RetiringSampler? = null
    private var sessionRefreshRateHz = 60f
    private var sessionFrameBudgetNanos = PerformanceReportPolicy.frameBudgetNanos(60f)
    private val settingsFrameLoadMonitor = SettingsFrameLoadMonitor()

    private class SamplingSession(
        val context: DiagnosticSessionContext,
        val startNanos: Long,
        val gcBase: Long,
        val journalDirectory: File,
        val frames: PerformanceFrameDiagnostics,
        val cpuSampler: CpuThreadSampler = CpuThreadSampler()
    ) {
        @Volatile var journal: PerformanceRuntimeJournal? = null
        @Volatile var journalFailure: String? = null
        val runtimeSummary = PerformanceRuntimeReport.Summary()
        val closeLock = Any()
        var sampleInFlight = false
        var closeIncompleteRequested = false
    }
    private class RetiringSampler(
        val executor: ScheduledExecutorService,
        val session: SamplingSession,
        val sessionId: String?
    )
    @Volatile private var samplingSession: SamplingSession? = null
    internal val activeRecordingContext: DiagnosticSessionContext?
        get() = samplingSession?.context.takeIf { active }

    private val samples = ArrayList<PerfSample>(MAX_SAMPLES)
    private var droppedSamples = 0               // guarded by `samples` lock

    private val exporting = kotlinx.coroutines.flow.MutableStateFlow(false)
    internal val exportState: kotlinx.coroutines.flow.StateFlow<Boolean> = exporting
    internal val isExporting: Boolean get() = exporting.value
    val isActive: Boolean get() = active

    fun startSettingsResourceMonitoring(refreshRateHz: Float): Long =
        settingsFrameLoadMonitor.start(PerformanceReportPolicy.frameBudgetNanos(refreshRateHz))

    fun stopSettingsResourceMonitoring(session: Long) {
        settingsFrameLoadMonitor.stop(session)
    }

    fun settingsResourceFrameStats(): SectionStats? = settingsFrameLoadMonitor.snapshot()

    // Resultado de la última sesión, para que el diagnóstico explique por qué hay (o no) archivo.
    // Escrito en el hilo de export, leído desde el hilo del diagnóstico → @Volatile.
    @Volatile private var lastSessionId: String? = null
    @Volatile private var lastExportStatus: String? = null

    /** Estado de PerfProbe para la sección [performance_log] del diagnóstico. */
    class Status(
        val enabled: Boolean,
        val active: Boolean,
        val lastSessionId: String?,
        val lastExportStatus: String?
    )

    fun status(): Status = Status(ENABLED, active, lastSessionId, lastExportStatus)


    // ───────────────────────── always-on API (no-ops when disabled) ──────────

    fun mark(name: String) {
        if (!ENABLED) return
        val startupFrames = startupFrameCaptureState.snapshot()
        val lifetimeFrames = completedFrameCounts + (samplingSession?.frames?.counts() ?: PerformanceFrameDiagnostics.Counts())
        synchronized(marks) {
            if (marks.size >= MAX_MARKS) marks.removeAt(0)
            marks.add(
                Mark(
                    name,
                    SystemClock.elapsedRealtimeNanos(),
                    lifetimeFrames.over16,
                    lifetimeFrames.over33,
                    startupFrames.markFrameOver16,
                    startupFrames.markFrameOver33
                )
            )
        }
    }

    internal fun startupMilestone(milestone: StartupMilestone) {
        if (!ENABLED) return
        val now = SystemClock.elapsedRealtimeNanos()
        if (startupTimeline.record(milestone, now)) {
            mark("startup.${milestone.reportName}")
            requestStartupFrameStopIfSettled()
        }
    }

    private fun requestStartupFrameStopIfSettled() {
        val snapshot = startupTimeline.snapshot()
        if (
            StartupFrameCapturePolicy.shouldStop(
                postFrameReady =
                    snapshot.timestampNanos(StartupMilestone.POST_FRAME_WORK_READY) != null,
                deferredClientsSettled =
                    snapshot.timestampNanos(StartupMilestone.DEFERRED_CLIENTS_READY) != null ||
                        snapshot.timestampNanos(StartupMilestone.DEFERRED_CLIENTS_DEGRADED) != null
            )
        ) {
            startupFrameCaptureState.requestStop()
        }
    }

    internal fun mapPhase(
        phase: StartupMapPhase,
        failureClass: String? = null
    ) {
        if (!ENABLED) return
        val nowMs = SystemClock.elapsedRealtime()
        if (!startupMapTrace.recordPhase(phase, nowMs, failureClass)) return
        mark("Home.map.phase.${phase.name.lowercase(Locale.US)}")
        if (phase == StartupMapPhase.INFLATE_START) {
            startupMapTrace.recordCounterBaseline(
                atMs = nowMs,
                gcCount = readGcCount(),
                frameOver33Count = startupMapFrameOver33,
                frameOver100Count = startupMapFrameOver100
            )
            startStartupMapSampler()
        } else if (!startupMapTrace.isCapturing()) {
            stopStartupMapSampler()
        }
    }

    internal fun cancelStartupMapTrace() {
        startupMapTrace.cancel(SystemClock.elapsedRealtime())
        stopStartupMapSampler()
    }

    internal fun startupMapTraceLines(): List<String> =
        StartupMapTraceReport.lines(startupMapTrace.snapshot())

    internal fun startupTimelineLines(): List<String> =
        StartupTimelineReport.lines(startupTimeline.snapshot())

    internal fun startupHealthSummary(): StartupHealthSummary =
        StartupHealthSummaryPolicy.resolve(startupTimeline.snapshot())

    internal fun startupStageMarkLines(): List<String> {
        val origin = startupTimeline.snapshot()
            .timestampNanos(StartupMilestone.PROCESS_STARTED)
        val snapshot = synchronized(marks) {
            marks.map {
                StartupStageMark(
                    name = it.name,
                    nanos = it.nanos,
                    frameOver16 = it.startupOver16,
                    frameOver33 = it.startupOver33
                )
            }
        }
        return StartupStageMarkReport.lines(origin, snapshot)
    }

    internal fun startupFrameSummaryLines(): List<String> =
        StartupFrameSummaryReport.lines(
            startupFrameCaptureState.snapshot().summary
        )

    fun decode(label: String, w: Int, h: Int, fmt: String, ms: Long) {
        if (!ENABLED) return
        synchronized(decodes) {
            if (decodes.size >= 64) return
            decodes.add(Decode(label, w, h, fmt, ms))
        }
    }

    /**
     * Attach FrameMetrics + lifecycle to [activity] (call from each Activity's
     * onCreate). Records entry classification, marks creation/first frame, tracks
     * foreground/background, and removes its own listener on ON_DESTROY — fresh
     * listener per Activity, no Window leak, frame thread quit when idle.
     */
    fun attachFrames(activity: Activity, label: String) {
        if (!ENABLED) return
        if ((activity as? LifecycleOwner)?.lifecycle?.currentState == Lifecycle.State.DESTROYED) return
        if (synchronized(frameLock) { containsWindowLocked(activity.window) }) return
        val cold = !processEntryClassified
        processEntryClassified = true
        mark("$label.onCreate [${if (cold) "COLD" else "WARM"} ${launchPath(activity)}]")
        currentActivity = label

        val decor = activity.window.decorView
        decor.post { hwAccelerated = decor.isHardwareAccelerated }
        decor.doOnPreDraw { mark("$label.firstFrame") }

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
            if (label == HOME_ACTIVITY_LABEL) {
                decor.doOnPreDraw {
                    startupMilestone(StartupMilestone.FIRST_FRAME_PRESENTED_ESTIMATED)
                }
            }
            return
        }

        val window = activity.window
        val owner = activity as? LifecycleOwner ?: return
        val handler = synchronized(frameLock) {
            if (containsWindowLocked(window)) return
            ensureFrameThreadLocked()
            frameHandler?.also {
                attachedWindows.add(java.lang.ref.WeakReference(window))
            }
        }
        if (handler == null) {
            if (label == HOME_ACTIVITY_LABEL) {
                decor.doOnPreDraw {
                    startupMilestone(StartupMilestone.FIRST_FRAME_PRESENTED_ESTIMATED)
                }
            }
            return
        }

        val firstHomeFrame = AtomicBoolean(false)
        val listener = Window.OnFrameMetricsAvailableListener { _, metrics, droppedReports ->
            if (label == HOME_ACTIVITY_LABEL && firstHomeFrame.compareAndSet(false, true)) {
                startupMilestone(StartupMilestone.FIRST_FRAME_PRESENTED)
            }
            recordFrame(metrics, label, droppedReports)
        }
        val listenerAttached = runCatching {
            window.addOnFrameMetricsAvailableListener(listener, handler)
        }.isSuccess

        if (!listenerAttached) {
            synchronized(frameLock) {
                if (removeWindowLocked(window)) {
                    maybeQuitFrameThreadLocked()
                }
            }
            if (label == HOME_ACTIVITY_LABEL) {
                decor.doOnPreDraw {
                    startupMilestone(StartupMilestone.FIRST_FRAME_PRESENTED_ESTIMATED)
                }
            }
            return
        }

        observeLifecycle(owner, label, window, listener)
    }

    private fun recordFrame(metrics: FrameMetrics, activityLabel: String, droppedReports: Int) {
        val isHomeFrame = activityLabel == HOME_ACTIVITY_LABEL
        // Capture ownership before reading metrics; finished sessions reject late callbacks.
        val diagnostics = samplingSession?.frames
        val fpsDiagnostics = FrameMetricsLogger.activeFrames
        val section = if (isHomeFrame) FrameMetricsLogger.section else if (activityLabel == "Settings") "settings" else "other"
        val startupFrameNanos = startupFrameCaptureState.recordFrame(isHomeFrame) {
            metrics.getMetric(FrameMetrics.TOTAL_DURATION)
        }
        val perfActive = diagnostics != null
        val fpsActive = fpsDiagnostics != null
        val startupMapActive = startupMapTrace.isCapturing()
        val startupStageActive = startupFrameNanos != null
        val settingsResourceActive = settingsFrameLoadMonitor.isActive
        if (
            !PerformanceReportPolicy.shouldCaptureFrame(
                perfActive = perfActive,
                fpsActive = fpsActive,
                startupMapActive = startupMapActive,
                startupStageActive = startupStageActive,
                settingsResourceActive = settingsResourceActive
            )
        ) {
            return
        }

        val ns = startupFrameNanos ?: metrics.getMetric(FrameMetrics.TOTAL_DURATION)
        if (startupMapActive) {
            if (ns > 33_300_000L) startupMapFrameOver33++
            if (ns > 100_000_000L) startupMapFrameOver100++
        }
        fun record(collector: PerformanceFrameDiagnostics) {
            collector.record(
                activity = activityLabel,
                section = section,
                observedAtMs = ((SystemClock.elapsedRealtimeNanos() - collector.startedAtNanos) / 1_000_000L).coerceAtLeast(0L),
                durationNanos = ns,
                droppedReports = droppedReports,
                commandIssueNanos = metrics.getMetric(FrameMetrics.COMMAND_ISSUE_DURATION),
                swapBuffersNanos = metrics.getMetric(FrameMetrics.SWAP_BUFFERS_DURATION),
                layoutMeasureNanos = metrics.getMetric(FrameMetrics.LAYOUT_MEASURE_DURATION),
                drawNanos = metrics.getMetric(FrameMetrics.DRAW_DURATION)
            )
        }
        diagnostics?.let(::record)
        fpsDiagnostics?.let(::record)
        if (settingsResourceActive) {
            settingsFrameLoadMonitor.record(
                frameDurationNanos = ns,
                gpuApproxNanos = metrics.getMetric(FrameMetrics.COMMAND_ISSUE_DURATION) +
                    metrics.getMetric(FrameMetrics.SWAP_BUFFERS_DURATION)
            )
        }

    }

    private fun observeLifecycle(
        owner: LifecycleOwner, label: String, window: Window,
        listener: Window.OnFrameMetricsAvailableListener
    ) {
        // Lambda SAM (S6516) con auto-referencia vía var para poder auto-eliminarse en ON_DESTROY.
        var observer: LifecycleEventObserver? = null
        observer = LifecycleEventObserver { source, event ->
            handleLifecycleEvent(label, event, window, listener) {
                observer?.let { source.lifecycle.removeObserver(it) }
            }
        }
        owner.lifecycle.addObserver(observer)
    }

    private fun handleLifecycleEvent(
        label: String, event: Lifecycle.Event, window: Window,
        listener: Window.OnFrameMetricsAvailableListener, removeSelf: () -> Unit
    ) {
        when (event) {
            Lifecycle.Event.ON_START -> synchronized(frameLock) {
                startedActivities++; currentActivity = label
            }
            Lifecycle.Event.ON_RESUME -> {
                currentActivity = label
                if (active) mark("$label.ON_RESUME")
            }
            Lifecycle.Event.ON_PAUSE -> if (active) mark("$label.ON_PAUSE")
            Lifecycle.Event.ON_STOP -> {
                synchronized(frameLock) {
                    startedActivities = (startedActivities - 1).coerceAtLeast(0)
                    if (startedActivities <= 0) currentActivity = "BACKGROUND"
                }
                if (active) mark("$label.ON_STOP")
            }
            Lifecycle.Event.ON_DESTROY -> {
                runCatching { window.removeOnFrameMetricsAvailableListener(listener) }
                removeSelf()
                synchronized(frameLock) {
                    removeWindowLocked(window)
                    maybeQuitFrameThreadLocked()
                }
            }
            else -> {}
        }
    }

    // ───────────────────────────── session control ───────────────────────────

    /** Begin a perf session. No-op if already active. */
    fun start(context: Context, recording: DiagnosticSessionContext? = null): Boolean {
        val session = recording ?: DiagnosticSessionContext.create(DiagnosticSessionContext.Mode.PERFORMANCE)
        val started = synchronized(sessionLock) {
            if (!ENABLED || active || isExporting) return@synchronized false
            val retiring = retiringSampler
            if (retiring != null) {
                if (!retiring.executor.isTerminated) return@synchronized false
                retiring.session.journal?.closeIncomplete()
                retiringSampler = null
            }
            sessionId = session.id
            // Refleja la sesión en curso de inmediato y borra el resultado anterior, para que un
            // diagnóstico durante la grabación no muestre el export de una sesión previa.
            lastSessionId = sessionId
            lastExportStatus = null
            sessionStartNanos = session.startedAtElapsedMs * 1_000_000L
            sessionRefreshRateHz = readDisplayRefreshRate(context)
            sessionFrameBudgetNanos = PerformanceReportPolicy.frameBudgetNanos(sessionRefreshRateHz)
            val gcBase = readGcCount()
            cpuJiffiesBase = readProcCpuJiffies()
            val sampling = SamplingSession(
                session, sessionStartNanos, gcBase, File(context.applicationContext.filesDir, PERF_DIR),
                PerformanceFrameDiagnostics(sessionFrameBudgetNanos, sessionStartNanos)
            )
            synchronized(samples) {
                samplingSession = sampling
                samples.clear()
                droppedSamples = 0
                active = true
            }
            mark("SESSION_START id=$sessionId")
            val app = context.applicationContext
            sampler = Executors.newSingleThreadScheduledExecutor { r ->
                Thread(r, "perfprobe-sampler").apply { isDaemon = true }
            }.also {
                it.scheduleWithFixedDelay({
                    val shouldRun = synchronized(sampling.closeLock) {
                        if (sampling.closeIncompleteRequested) false
                        else {
                            sampling.sampleInFlight = true
                            true
                        }
                    }
                    if (!shouldRun) return@scheduleWithFixedDelay
                    try {
                        runCatching { sample(app, sampling) }
                            .onFailure { sampling.journalFailure = it.javaClass.simpleName }
                    } finally {
                        val shouldClose = synchronized(sampling.closeLock) {
                            sampling.sampleInFlight = false
                            sampling.closeIncompleteRequested
                        }
                        if (shouldClose) sampling.journal?.closeIncomplete()
                    }
                }, 0, SAMPLE_PERIOD_MS, TimeUnit.MILLISECONDS)
            }
            true
        }
        if (started) {
            if (session.mode != DiagnosticSessionContext.Mode.COMBINED) {
                com.ruben.launcherruby.core.diagnostics.recording.CombinedDiagnosticRecording.clearCompletedResult()
            }
            com.ruben.launcherruby.core.diagnostics.recording.DiagnosticRecordingState.refresh()
        }
        return started
    }

    /**
     * Stop the session, snapshot immutably, then build+export off-thread. No-op if inactive.
     * If [onResult] is given, it receives the export success on the main thread and no toast
     * is shown — the caller owns the final confirmation (e.g. to coordinate with CAN).
     */
    fun stop(context: Context, onResult: ((Boolean) -> Unit)? = null) {
        data class StopPayload(
            val snap: Snapshot,
            val sampling: SamplingSession,
            val samplerToStop: ScheduledExecutorService?,
            val durationMs: Long
        )
        val payload = synchronized(sessionLock) {
            if (!ENABLED || !active) return@synchronized null
            val sampling = samplingSession ?: return@synchronized null
            mark("SESSION_STOP")
            val recording = sampling.context
            synchronized(samples) {
                active = false
                samplingSession = null
            }
            val frameDiagnostics = sampling.frames.finish()
            completedFrameCounts += frameDiagnostics.counts
            val samplerToStop = sampler
            samplerToStop?.shutdown()
            sampler = null
            synchronized(frameLock) { maybeQuitFrameThreadLocked() }
            val durationMs = ((SystemClock.elapsedRealtimeNanos() - sessionStartNanos) / 1_000_000L)
                .coerceAtLeast(0L)

            // Snapshot synchronously so a concurrent start() can't mutate what we export.
            val snap = Snapshot(
                sessionId = sessionId,
                recordingContext = recording,
                canFile = CanBusDiagnosticLogger.state.value.fileName
                    .takeIf { CanBusDiagnosticLogger.isAcceptingEvents },
                hwAccel = hwAccelerated,
                startupTimeline = startupTimeline.snapshot(),
                startupMapTrace = startupMapTrace.snapshot(),
                marks = synchronized(marks) { marks.toList() },
                samples = synchronized(samples) { samples.toList() },
                dropped = synchronized(samples) { droppedSamples },
                cpuBase = cpuJiffiesBase,
                decodes = synchronized(decodes) { decodes.toList() },
                lifeFrames = completedFrameCounts,
                durationMs = durationMs,
                refreshRateHz = sessionRefreshRateHz,
                frameBudgetNanos = sessionFrameBudgetNanos,
                frameDiagnostics = frameDiagnostics,
                thermalLevel = LauncherEventBus.health.value.thermalLevel
            )
            exporting.value = true
            StopPayload(snap, sampling, samplerToStop, durationMs)
        }
        if (payload == null) {
            onResult?.let { cb -> Handler(android.os.Looper.getMainLooper()).post { cb(false) } }
            return
        }

        val (snap, sampling, samplerToStop, durationMs) = payload
        com.ruben.launcherruby.core.diagnostics.recording.DiagnosticRecordingState.refresh()
        val app = context.applicationContext
        try {
            exportExecutor.execute {
                var finished = false
                try {
                    // Never touch the journal while its sampler can still append to it.
                    val terminated = try {
                        samplerToStop == null || samplerToStop.awaitTermination(SAMPLER_GRACE_SECONDS, TimeUnit.SECONDS) ||
                            samplerToStop.run {
                                shutdownNow()
                                awaitTermination(SAMPLER_FORCE_SECONDS, TimeUnit.SECONDS)
                            }
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                        false
                    }
                    if (!terminated) {
                        val closeNow = synchronized(sessionLock) {
                            synchronized(sampling.closeLock) {
                                sampling.closeIncompleteRequested = true
                                val inFlight = sampling.sampleInFlight
                                if (inFlight && samplerToStop != null) {
                                    retiringSampler = RetiringSampler(samplerToStop, sampling, snap.sessionId)
                                }
                                !inFlight
                            }
                        }
                        if (closeNow) sampling.journal?.closeIncomplete()
                        val pruneWarning = runCatching { pruneRuntimeFiles(app, snap.sessionId) }
                            .exceptionOrNull()?.let { "Limpieza local pendiente: ${it.javaClass.simpleName}" }
                        finished = true
                        finishExport(
                            snap,
                            false,
                            listOfNotNull("Captura incompleta (sampler no terminó); diario local conservado", pruneWarning)
                                .joinToString("; "),
                            onResult,
                            app
                        )
                        return@execute
                    }
                    sampling.journal?.finish(sampling.frames.totals(durationMs))
                    val journalFailure = sampling.journalFailure ?: sampling.journal?.failure
                    val reportResult = runCatching {
                        PerformanceRuntimeReport.build(app, snap, sampling.runtimeSummary.reportLine(), journalFailure, SAMPLE_PERIOD_MS)
                    }
                    val exportResult = reportResult.fold(
                        onSuccess = { report -> runCatching { writeAndExport(app, snap.sessionId, report, sampling.journal?.file) }
                            .getOrElse { failedExportResult("Error: ${it.javaClass.simpleName}") }
                        },
                        onFailure = { failedExportResult("Error al crear informe: ${it.javaClass.simpleName}") }
                    )
                    val saved = exportResult.success && exportResult.verified && journalFailure == null
                    val cleanupWarning = if (saved) runCatching {
                        finalizeVerifiedReport(sampling.journal?.file)
                        null
                    }.getOrElse { "Limpieza local pendiente: ${it.javaClass.simpleName}" } else null
                    val pruneWarning = runCatching { pruneRuntimeFiles(app, snap.sessionId) }
                        .exceptionOrNull()?.let { "Limpieza local pendiente: ${it.javaClass.simpleName}" }
                    val status = listOfNotNull(
                        if (journalFailure == null) exportResult.message else "Captura incompleta ($journalFailure); ${exportResult.message}",
                        cleanupWarning,
                        pruneWarning
                    ).joinToString("; ")
                    finished = true
                    finishExport(snap, saved, PerformanceReportPolicy.exportFeedback(saved, status, durationMs), onResult, app)
                } finally {
                    if (!finished) {
                        finishExport(snap, false, "Error inesperado al exportar rendimiento", onResult, app)
                    }
                }
            }
        } catch (error: Throwable) {
            finishExport(snap, false, "Error al programar exportación: ${error.javaClass.simpleName}", onResult, app)
        }
    }

    private fun finishExport(
        snap: Snapshot,
        saved: Boolean,
        status: String,
        onResult: ((Boolean) -> Unit)?,
        app: Context
    ) {
        lastSessionId = snap.sessionId
        lastExportStatus = status
        exporting.value = false
        com.ruben.launcherruby.core.diagnostics.recording.DiagnosticRecordingState.refresh()
        Handler(android.os.Looper.getMainLooper()).post {
            if (onResult != null) onResult(saved)
            else AlertUtils.show(app, status)
        }
    }

    // ───────────────────────────── internals ─────────────────────────────────

    private fun ensureFrameThreadLocked() {
        if (frameThread != null) return
        val thread = HandlerThread("perfprobe-frames").apply { start() }
        frameThread = thread
        frameHandler = Handler(thread.looper)
    }

    private fun pruneWindowsLocked() {
        attachedWindows.removeAll { it.get() == null }
    }

    private fun containsWindowLocked(window: Window): Boolean {
        pruneWindowsLocked()
        return attachedWindows.any { it.get() === window }
    }

    private fun removeWindowLocked(window: Window): Boolean {
        var removed = false
        val iterator = attachedWindows.iterator()
        while (iterator.hasNext()) {
            val current = iterator.next().get()
            if (current == null || current === window) {
                iterator.remove()
                if (current === window) removed = true
            }
        }
        return removed
    }

    private fun maybeQuitFrameThreadLocked() {
        pruneWindowsLocked()
        if (attachedWindows.isEmpty() && !active) {
            frameThread?.quitSafely()
            frameThread = null
            frameHandler = null
        }
    }

    private fun startStartupMapSampler() {
        synchronized(startupMapSamplerLock) {
            if (startupMapSampler != null || !startupMapTrace.isCapturing()) return
            val executor = Executors.newSingleThreadScheduledExecutor { runnable ->
                Thread(runnable, "startup-map-sampler").apply { isDaemon = true }
            }
            startupMapSampler = executor
            executor.schedule({ runStartupMapSample(executor) }, 0L, TimeUnit.MILLISECONDS)
        }
    }

    private fun runStartupMapSample(executor: ScheduledExecutorService) {
        try {
            val nowMs = SystemClock.elapsedRealtime()
            startupMapTrace.advanceTime(nowMs)
            if (!startupMapTrace.isCapturing()) {
                stopStartupMapSampler(executor)
                return
            }

            val readPss = startupMapTrace.shouldReadPss(nowMs)
            val runtime = Runtime.getRuntime()
            startupMapTrace.recordSample(
                StartupMapRawSample(
                    atMs = nowMs,
                    javaUsedKb = (runtime.totalMemory() - runtime.freeMemory()) / 1024L,
                    javaCapacityKb = runtime.totalMemory() / 1024L,
                    nativeAllocatedKb = Debug.getNativeHeapAllocatedSize() / 1024L,
                    pssKb = if (readPss) runCatching { Debug.getPss() }.getOrNull() else null,
                    gcCount = readGcCount(),
                    frameOver33Count = startupMapFrameOver33,
                    frameOver100Count = startupMapFrameOver100,
                    activity = currentActivity,
                    pssReadAttempted = readPss
                )
            )

            val delayMs = startupMapTrace.nextDelayMs(nowMs)
            if (delayMs == null) {
                stopStartupMapSampler(executor)
            } else {
                executor.schedule(
                    { runStartupMapSample(executor) },
                    delayMs,
                    TimeUnit.MILLISECONDS
                )
            }
        } catch (error: RejectedExecutionException) {
            if (!executor.isShutdown && startupMapTrace.isCapturing()) {
                startupMapTrace.recordSamplingFailure(SystemClock.elapsedRealtime(), error)
            }
            stopStartupMapSampler(executor)
        } catch (error: Exception) {
            startupMapTrace.recordSamplingFailure(SystemClock.elapsedRealtime(), error)
            stopStartupMapSampler(executor)
        }
    }

    private fun stopStartupMapSampler(expected: ScheduledExecutorService? = null) {
        synchronized(startupMapSamplerLock) {
            val current = startupMapSampler ?: return
            if (expected != null && current !== expected) return
            startupMapSampler = null
            current.shutdownNow()
        }
    }

    private fun launchPath(activity: Activity): String {
        val intent: Intent? = activity.intent
        val cats = intent?.categories
        return when {
            cats?.contains(Intent.CATEGORY_HOME) == true -> "HOME"
            intent?.action == Intent.ACTION_MAIN && cats?.contains(Intent.CATEGORY_LAUNCHER) == true -> "LAUNCHER"
            else -> "INTERNAL"
        }
    }

    private fun readDisplayRefreshRate(context: Context): Float = runCatching {
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        @Suppress("DEPRECATION")
        wm.defaultDisplay.refreshRate
    }.getOrDefault(60f)

    private fun readGcCount(): Long =
        runCatching { Debug.getRuntimeStat("art.gc.gc-count")?.toLong() ?: 0L }.getOrDefault(0L)

    /**
     * CPU del PROPIO proceso en jiffies (utime+stime de /proc/self/stat). En API 28 /proc/self
     * es legible pero /proc/stat (total del sistema) está bloqueado por SELinux, así que NO se
     * puede calcular un "% de CPU" fiable: esto es un contador de jiffies; el delta entre dos
     * muestras = CPU consumida por el launcher en ese intervalo. El campo comm (entre paréntesis)
     * puede contener espacios, por eso se parsea tras el último ')'. Devuelve -1 si no se puede
     * leer (SELinux, formato raro): el informe lo muestra como "n/a", no como 0, para no confundir
     * "no medido" con "inactivo".
     */
    private fun readProcCpuJiffies(): Long = runCatching {
        CpuThreadSampler.parseStatJiffies(File("/proc/self/stat").readText()) ?: -1L
    }.getOrDefault(-1L)

    private fun sample(context: Context, session: SamplingSession) {
        if (!active || samplingSession !== session) return
        val rt = Runtime.getRuntime()
        val health = LauncherEventBus.health.value
        val watchdog = ThermalWatchdogDiagnostics.current()
        val sensors = readSensors()
        val graphics = DiagnosticGraphicsContext.capture(context)
        val cpuLine = session.cpuSampler.sampleLine(sensors.maxC)
        val elapsedMs = (SystemClock.elapsedRealtimeNanos() - session.startNanos) / 1_000_000
        val frameTotals = session.frames.totals(elapsedMs)
        val s = PerfSample(
            elapsedMs,
            (rt.totalMemory() - rt.freeMemory()) / 1024,
            rt.maxMemory() / 1024,
            Debug.getNativeHeapAllocatedSize() / 1024,
            runCatching { Debug.getPss() }.getOrDefault(0L),
            readGcCount() - session.gcBase,
            readProcCpuJiffies(),                 // crudo acumulado; el delta se calcula en el informe vs cpuBase
            currentActivity,
            thermal(context, sensors.maxC),
            health.thermalLevel.name,
            ThermalRenderBudget.intervalMs(health.thermalLevel)?.toString() ?: "off",
            FrameMetricsLogger.section,
            context.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
                .getBoolean(Prefs.Key.THERMAL_WATCHDOG_ON, Prefs.Default.THERMAL_WATCHDOG_ON),
            watchdog,
            watchdog?.let { (SystemClock.elapsedRealtime() - it.checkedAtMs).coerceAtLeast(0L) },
            sensors,
            graphics,
            MapWorkDiagnostics.snapshot(SystemClock.elapsedRealtime()),
            cpuLine
        )
        synchronized(samples) {
            if (!active || samplingSession !== session) return
            if (addRetainingFirstAndLatest(samples, s, MAX_SAMPLES)) droppedSamples++
        }
        session.runtimeSummary.add(s)
        val journal = runCatching {
            session.journal ?: PerformanceRuntimeJournal.open(
                session.journalDirectory, session.context.id, session.context.startedAtElapsedMs
            ).also { session.journal = it }
        }.getOrElse { error ->
            session.journalFailure = error.javaClass.simpleName
            return
        }
        journal.appendSample(PerformanceRuntimeReport.journalLines(s), frameTotals)
        journal.failure?.let { session.journalFailure = it }
        if (session.context.includesCanAndPerformance) {
            CanBusDiagnosticLogger.recordGraphicsContext(session.context.id, graphics)
            CanBusDiagnosticLogger.recordMapWork(session.context.id, s.mapWork)
            CanBusDiagnosticLogger.recordPerformanceCpu(session.context.id, s.elapsedMs, cpuLine)
        }
    }

    private fun writeAndExport(
        context: Context,
        id: String?,
        content: String,
        runtimeJournal: File?
    ): DiagnosticExportResult {
        val dir = File(context.filesDir, PERF_DIR).apply { mkdirs() }
        val file = File(dir, "performance_${id ?: LocalDateTime.now().format(FILE_DATE)}.txt")
        file.bufferedWriter().use { writer ->
            writer.write(content)
            runtimeJournal?.takeIf { it.isFile }?.forEachLine { line ->
                if (line.startsWith("SESSION_INCOMPLETE")) writer.appendLine("=== FULL RUNTIME JOURNAL ===")
                writer.appendLine(line)
            }
        }
        val result = DiagnosticLogStorage.export(context.applicationContext, file)
        return result
    }

    private fun finalizeVerifiedReport(journal: File?) {
        if (journal != null && journal.exists() && !journal.delete()) {
            throw IllegalStateException("No se pudo borrar el diario verificado")
        }
    }

    private fun pruneRuntimeFiles(context: Context, currentId: String?) {
        val protected = buildSet {
            currentId?.let(::add)
            retiringSampler?.takeIf { !it.executor.isTerminated }?.sessionId?.let(::add)
        }
        PerformanceRuntimeRetention.prune(File(context.filesDir, PERF_DIR), protected, MAX_FILES)
    }

    private fun thermal(context: Context, zone: Int?): String {
        val status = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            (context.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.let(::thermalStatusName) ?: "?"
        } else "n/a"
        return if (zone != null) "$status/${zone}C" else status
    }

    private fun readSensors(): PerformanceRuntimeReport.Sensors {
        val zones = File("/sys/class/thermal").listFiles { f -> f.name.startsWith("thermal_zone") }
            ?: return PerformanceRuntimeReport.Sensors(null, null, "unreadable")
        var maxC = Int.MIN_VALUE
        var maxSensor: String? = null
        val readings = ArrayList<String>()
        for (z in zones) {
            val raw = runCatching { File(z, "temp").readText().trim().toInt() }.getOrNull() ?: continue
            val c = if (raw > 1000) raw / 1000 else raw
            if (c !in -40..150) continue
            val type = diagnosticToken(runCatching { File(z, "type").readText() }.getOrNull())
            val sensor = "${z.name}:$type"
            if (c > maxC) { maxC = c; maxSensor = sensor }
            if (readings.size < 16) readings.add("$sensor:${c}C")
        }
        return PerformanceRuntimeReport.Sensors(
            maxC.takeUnless { it == Int.MIN_VALUE },
            maxSensor,
            readings.joinToString(",").ifEmpty { "unreadable" }
        )
    }

    private val unsafeDiagnosticToken = Regex("[^A-Za-z0-9._:-]")
    private fun diagnosticToken(value: String?): String =
        value?.trim()?.take(96)?.replace(unsafeDiagnosticToken, "_")?.ifEmpty { "unknown" } ?: "unknown"

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun thermalStatusName(pm: PowerManager): String = when (pm.currentThermalStatus) {
        PowerManager.THERMAL_STATUS_NONE -> "NONE"
        PowerManager.THERMAL_STATUS_LIGHT -> "LIGHT"
        PowerManager.THERMAL_STATUS_MODERATE -> "MODERATE"
        PowerManager.THERMAL_STATUS_SEVERE -> "SEVERE"
        PowerManager.THERMAL_STATUS_CRITICAL -> "CRITICAL"
        PowerManager.THERMAL_STATUS_EMERGENCY -> "EMERGENCY"
        PowerManager.THERMAL_STATUS_SHUTDOWN -> "SHUTDOWN"
        else -> "UNKNOWN"
    }

    private const val HOME_ACTIVITY_LABEL = "Home"
}

/** Conserva punto inicial y tramo final sin hacer crecer memoria en sesiones largas. */
internal fun <T> addRetainingFirstAndLatest(samples: MutableList<T>, sample: T, limit: Int): Boolean {
    require(limit >= 2)
    if (samples.size < limit) {
        samples.add(sample)
        return false
    }
    samples.removeAt(1)
    samples.add(sample)
    return true
}

internal fun failedExportResult(message: String) = DiagnosticExportResult(
    success = false,
    verified = false,
    destination = DiagnosticExportDestination.DOWNLOADS,
    usedFallback = false,
    preferredConfigured = false,
    message = message
)
