package com.ruben.launcherruby.core.diagnostics.performance

import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.content.Intent
import com.ruben.launcherruby.core.diagnostics.recording.DiagnosticSessionContext
import com.ruben.launcherruby.core.diagnostics.recording.DiagnosticGraphicsContext
import com.ruben.launcherruby.core.diagnostics.recording.DiagnosticGraphicsSnapshot
import com.ruben.launcherruby.core.diagnostics.recording.MapWorkDiagnostics
import com.ruben.launcherruby.core.diagnostics.recording.MapWorkSnapshot
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Build
import android.os.Debug
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.FrameMetrics
import android.view.Window
import android.view.WindowManager
import androidx.annotation.RequiresApi
import androidx.core.content.res.ResourcesCompat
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
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * PerfProbe — TEMPORARY diagnostic to explain why BlackBird behaves/renders
 * differently on the real head unit (AC8257 / PowerVR GE8300 / Android 9) than on
 * the emulator. NOT a permanent subsystem.
 *
 * Interaction: Home keeps CAN and performance recording mutually exclusive. The
 * CAN session is stopped and exported before this probe starts, so file I/O from
 * CAN cannot contaminate the performance measurement. Nothing is written unless
 * a performance session is explicitly started.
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
    private const val PERF_DIR = "perf_logs"
    private const val PERFORMANCE_SECTION = "measurement"
    private const val VERBOSE_LOG_TAG = "BBird_PerfVerbose"

    /** Drawables most likely to fail to rasterize on old PowerVR/Skia (vectors). */
    private val SUSPECT_DRAWABLES = listOf(
        "ic_close", "ic_info_outline", "ic_media_play", "ic_more_vertical",
        "ic_music_note", "ic_nav_destination", "ic_nav_roundabout", "ic_nav_straight",
        "ic_nav_turn_left", "ic_nav_turn_right", "ic_nav_uturn", "ic_radio_next",
        "ic_radio_prev", "ic_repeat_one", "ic_sidebar_connections", "ic_sidebar_display",
        "ic_sidebar_features", "ic_sidebar_general", "ic_sidebar_theme", "ic_sidebar_user",
        "glow_papa", "glow_ruben", "bg_album_glow", "custom_progress_bar", "perfil_borde"
    )

    private val HUMAN_DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
    private val FILE_DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss")

    // ── shared frame thread (quit when no Activity is attached and idle) ──
    private val frameLock = Any()
    private var frameThread: HandlerThread? = null
    private var frameHandler: Handler? = null
    private var attachedActivities = 0
    private var startedActivities = 0

    // ── always-on collection ──
    private class Mark(
        val name: String,
        val nanos: Long,
        val over16: Long,
        val over33: Long,
        val startupOver16: Long,
        val startupOver33: Long
    )
    private val marks = ArrayList<Mark>(64)
    private val startupTimeline = StartupTimeline()
    private val startupMapTrace = StartupMapTrace()
    private val startupMapSamplerLock = Any()
    private var startupMapSampler: ScheduledExecutorService? = null

    private class Decode(val label: String, val w: Int, val h: Int, val fmt: String, val ms: Long)
    private val decodes = ArrayList<Decode>(16)

    // Frame counters: written only on the single frame thread, read approximately.
    @Volatile private var frameTotal = 0L
    @Volatile private var frameOver16 = 0L
    @Volatile private var frameOver33 = 0L
    @Volatile private var frameOver50 = 0L
    @Volatile private var frameOver100 = 0L
    @Volatile private var frameWorstNs = 0L
    @Volatile private var sessionWorstNs = 0L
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
    private var sessionFrameBase = LongArray(5)   // total,16,33,50,100 at session start
    private var gcCountBase = 0L
    private var cpuJiffiesBase = 0L
    private var sampler: ScheduledExecutorService? = null
    private var sessionRefreshRateHz = 60f
    private var sessionFrameBudgetNanos = PerformanceReportPolicy.frameBudgetNanos(60f)
    private var sessionFrameStats = FrameStatsAccumulator(sessionFrameBudgetNanos)
    @Volatile private var sessionFrameDiagnostics = PerformanceFrameDiagnostics(sessionFrameBudgetNanos)
    private val settingsFrameLoadMonitor = SettingsFrameLoadMonitor()

    private class Sample(
        val elapsedMs: Long, val javaUsedKb: Long, val javaMaxKb: Long,
        val nativeKb: Long, val pssKb: Long, val gcDelta: Long,
        val cpuJiffies: Long, val activity: String, val thermal: String,
        val thermalLevel: String, val decorativeFrameInterval: String,
        val homeSection: String, val watchdogEnabled: Boolean,
        val watchdogReading: ThermalWatchdogDiagnostics.Reading?, val watchdogAgeMs: Long?,
        val sensors: ThermalSensors,
        val graphics: DiagnosticGraphicsSnapshot,
        val mapWork: MapWorkSnapshot,
        val threadCpu: String
    )
    private class SamplingSession(
        val context: DiagnosticSessionContext,
        val startNanos: Long,
        val gcBase: Long,
        val cpuSampler: CpuThreadSampler = CpuThreadSampler()
    )
    @Volatile private var samplingSession: SamplingSession? = null
    internal val activeRecordingContext: DiagnosticSessionContext?
        get() = samplingSession?.context.takeIf { active }

    private class ThermalSensors(val maxC: Int?, val maxSensor: String?, val zones: String)
    private val samples = ArrayList<Sample>(MAX_SAMPLES)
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

    /** Immutable copy of session data, taken in stop() so a new start() can't race it. */
    private class Snapshot(
        val sessionId: String?, val canFile: String?, val hwAccel: Boolean?,
        val recordingContext: DiagnosticSessionContext?,
        val startupTimeline: StartupTimelineSnapshot,
        val startupMapTrace: StartupMapTraceSnapshot,
        val marks: List<Mark>, val samples: List<Sample>, val dropped: Int, val cpuBase: Long, val decodes: List<Decode>,
        val lifeTotal: Long, val life16: Long, val life33: Long, val life50: Long, val life100: Long,
        val lifeWorstNs: Long, val sesTotal: Long, val ses16: Long, val ses33: Long,
        val ses50: Long, val ses100: Long, val sesWorstNs: Long,
        val durationMs: Long, val refreshRateHz: Float, val frameBudgetNanos: Long,
        val frameStats: SectionStats?,
        val frameDiagnostics: PerformanceFrameDiagnostics.Snapshot
    )

    // ───────────────────────── always-on API (no-ops when disabled) ──────────

    fun mark(name: String) {
        if (!ENABLED) return
        val startupFrames = startupFrameCaptureState.snapshot()
        synchronized(marks) {
            if (marks.size >= MAX_MARKS) marks.removeAt(0)
            marks.add(
                Mark(
                    name,
                    SystemClock.elapsedRealtimeNanos(),
                    frameOver16,
                    frameOver33,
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
                deferredClientsReady =
                    snapshot.timestampNanos(StartupMilestone.DEFERRED_CLIENTS_READY) != null
            )
        ) {
            startupFrameCaptureState.requestStop()
        }
    }

    internal fun mapPhase(
        context: Context,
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
            startStartupMapSampler(context.applicationContext)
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

        val handler = synchronized(frameLock) {
            ensureFrameThreadLocked()
            frameHandler?.also { attachedActivities++ }
        }
        if (handler == null) {
            if (label == HOME_ACTIVITY_LABEL) {
                decor.doOnPreDraw {
                    startupMilestone(StartupMilestone.FIRST_FRAME_PRESENTED_ESTIMATED)
                }
            }
            return
        }

        val window = activity.window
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

        if (!listenerAttached && label == HOME_ACTIVITY_LABEL) {
            decor.doOnPreDraw {
                startupMilestone(StartupMilestone.FIRST_FRAME_PRESENTED_ESTIMATED)
            }
        }

        observeLifecycle(activity, label, window, listener)
    }

    private fun recordFrame(metrics: FrameMetrics, activityLabel: String, droppedReports: Int) {
        val isHomeFrame = activityLabel == HOME_ACTIVITY_LABEL
        // Capture collector + clock origin together before inspecting the active flag.
        // A stop/start while this callback runs cannot rebase it into the new session.
        val diagnostics = sessionFrameDiagnostics
        val startupFrameNanos = startupFrameCaptureState.recordFrame(isHomeFrame) {
            metrics.getMetric(FrameMetrics.TOTAL_DURATION)
        }
        val perfActive = active
        val fpsActive = FrameMetricsLogger.isActive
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
        if (perfActive) {
            diagnostics.record(
                activity = activityLabel,
                section = when {
                    isHomeFrame -> FrameMetricsLogger.section
                    activityLabel == "Settings" -> "settings"
                    else -> "other"
                },
                observedAtMs = ((SystemClock.elapsedRealtimeNanos() - diagnostics.startedAtNanos) / 1_000_000L)
                    .coerceAtLeast(0L),
                durationNanos = ns,
                droppedReports = droppedReports,
                commandIssueNanos = metrics.getMetric(FrameMetrics.COMMAND_ISSUE_DURATION),
                swapBuffersNanos = metrics.getMetric(FrameMetrics.SWAP_BUFFERS_DURATION),
                layoutMeasureNanos = metrics.getMetric(FrameMetrics.LAYOUT_MEASURE_DURATION),
                drawNanos = metrics.getMetric(FrameMetrics.DRAW_DURATION)
            )
            frameTotal++
            if (ns > 16_700_000L) frameOver16++
            if (ns > 33_300_000L) frameOver33++
            if (ns > 50_000_000L) frameOver50++
            if (ns > 100_000_000L) frameOver100++
            if (ns > frameWorstNs) frameWorstNs = ns
            if (ns > sessionWorstNs) sessionWorstNs = ns
            sessionFrameStats.record(
                section = PERFORMANCE_SECTION,
                frameDurationNanos = ns,
                layoutMeasureNanos = metrics.getMetric(FrameMetrics.LAYOUT_MEASURE_DURATION),
                drawNanos = metrics.getMetric(FrameMetrics.DRAW_DURATION),
                gpuNanos = metrics.getMetric(FrameMetrics.COMMAND_ISSUE_DURATION) +
                    metrics.getMetric(FrameMetrics.SWAP_BUFFERS_DURATION)
            )
        }
        if (settingsResourceActive) {
            settingsFrameLoadMonitor.record(
                frameDurationNanos = ns,
                gpuApproxNanos = metrics.getMetric(FrameMetrics.COMMAND_ISSUE_DURATION) +
                    metrics.getMetric(FrameMetrics.SWAP_BUFFERS_DURATION)
            )
        }
        // Reusar este único listener para alimentar la sesión FPS activa: un segundo listener
        // añadiría coste por frame y falsearía la medida.
        if (fpsActive) FrameMetricsLogger.onFrame(metrics)
    }

    private fun observeLifecycle(
        activity: Activity, label: String, window: Window,
        listener: Window.OnFrameMetricsAvailableListener
    ) {
        val owner = activity as? LifecycleOwner ?: return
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
                    startedActivities--
                    if (startedActivities <= 0) currentActivity = "BACKGROUND"
                }
                if (active) mark("$label.ON_STOP")
            }
            Lifecycle.Event.ON_DESTROY -> {
                runCatching { window.removeOnFrameMetricsAvailableListener(listener) }
                removeSelf()
                synchronized(frameLock) {
                    attachedActivities--
                    maybeQuitFrameThreadLocked()
                }
            }
            else -> {}
        }
    }

    // ───────────────────────────── session control ───────────────────────────

    /** Begin a perf session. No-op if already active. */
    fun start(context: Context, recording: DiagnosticSessionContext? = null): Boolean {
        if (!ENABLED || active || isExporting) return false
        val session = recording ?: DiagnosticSessionContext(
            "${LocalDateTime.now().format(FILE_DATE)}_${java.util.UUID.randomUUID().toString().take(8)}",
            SystemClock.elapsedRealtime(), DiagnosticSessionContext.Mode.PERFORMANCE
        )
        if (session.mode != DiagnosticSessionContext.Mode.COMBINED) {
            com.ruben.launcherruby.core.diagnostics.recording.CombinedDiagnosticRecording.clearCompletedResult()
        }
        sessionId = session.id
        // Refleja la sesión en curso de inmediato y borra el resultado anterior, para que un
        // diagnóstico durante la grabación no muestre el export de una sesión previa.
        lastSessionId = sessionId
        lastExportStatus = null
        sessionStartNanos = session.startedAtElapsedMs * 1_000_000L
        sessionRefreshRateHz = readDisplayRefreshRate(context)
        sessionFrameBudgetNanos = PerformanceReportPolicy.frameBudgetNanos(sessionRefreshRateHz)
        sessionFrameStats = FrameStatsAccumulator(sessionFrameBudgetNanos)
        sessionFrameDiagnostics = PerformanceFrameDiagnostics(sessionFrameBudgetNanos, sessionStartNanos)
        sessionFrameBase = longArrayOf(frameTotal, frameOver16, frameOver33, frameOver50, frameOver100)
        sessionWorstNs = 0L
        gcCountBase = readGcCount()
        cpuJiffiesBase = readProcCpuJiffies()
        val sampling = SamplingSession(session, sessionStartNanos, gcCountBase)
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
            it.scheduleWithFixedDelay({ runCatching { sample(app, sampling) } }, 0, SAMPLE_PERIOD_MS, TimeUnit.MILLISECONDS)
        }
        return true
    }

    /**
     * Stop the session, snapshot immutably, then build+export off-thread. No-op if inactive.
     * If [onResult] is given, it receives the export success on the main thread and no toast
     * is shown — the caller owns the final confirmation (e.g. to coordinate with CAN).
     */
    fun stop(context: Context, onResult: ((Boolean) -> Unit)? = null) {
        if (!ENABLED || !active) { onResult?.let { cb -> Handler(android.os.Looper.getMainLooper()).post { cb(true) } }; return }
        mark("SESSION_STOP")
        val recording = samplingSession?.context
        synchronized(samples) {
            active = false
            samplingSession = null
        }
        val frameDiagnostics = sessionFrameDiagnostics.finish()
        sampler?.shutdownNow()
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
            lifeTotal = frameTotal, life16 = frameOver16, life33 = frameOver33,
            life50 = frameOver50, life100 = frameOver100, lifeWorstNs = frameWorstNs,
            sesTotal = frameTotal - sessionFrameBase[0], ses16 = frameOver16 - sessionFrameBase[1],
            ses33 = frameOver33 - sessionFrameBase[2], ses50 = frameOver50 - sessionFrameBase[3],
            ses100 = frameOver100 - sessionFrameBase[4], sesWorstNs = sessionWorstNs,
            durationMs = durationMs,
            refreshRateHz = sessionRefreshRateHz,
            frameBudgetNanos = sessionFrameBudgetNanos,
            frameStats = sessionFrameStats.sectionStats(PERFORMANCE_SECTION),
            frameDiagnostics = frameDiagnostics
        )

        val app = context.applicationContext
        exporting.value = true
        Thread({
            val report = runCatching { buildReport(app, snap) }
                .getOrElse { "PerfProbe build error: ${it.javaClass.simpleName}: ${it.message}" }
            val exportResult = runCatching { writeAndExport(app, snap.sessionId, report) }
                .getOrElse { error ->
                    DiagnosticExportResult(
                        success = false,
                        verified = false,
                        destination = DiagnosticExportDestination.DOWNLOADS,
                        usedFallback = false,
                        preferredConfigured = false,
                        message = "Error: ${error.javaClass.simpleName}"
                    )
                }
            val saved = exportResult.success && exportResult.verified
            lastSessionId = snap.sessionId
            lastExportStatus = exportResult.message
            exporting.value = false
            Handler(android.os.Looper.getMainLooper()).post {
                if (onResult != null) onResult(saved)
                else AlertUtils.show(app, if (saved) "Registro terminado" else "No se pudo guardar el registro")
            }
        }, "perfprobe-export").apply { isDaemon = true }.start()
    }

    // ───────────────────────────── internals ─────────────────────────────────

    private fun ensureFrameThreadLocked() {
        if (frameThread != null) return
        val thread = HandlerThread("perfprobe-frames").apply { start() }
        frameThread = thread
        frameHandler = Handler(thread.looper)
    }

    private fun maybeQuitFrameThreadLocked() {
        if (attachedActivities <= 0 && !active) {
            frameThread?.quitSafely()
            frameThread = null
            frameHandler = null
        }
    }

    private fun startStartupMapSampler(context: Context) {
        synchronized(startupMapSamplerLock) {
            if (startupMapSampler != null || !startupMapTrace.isCapturing()) return
            val executor = Executors.newSingleThreadScheduledExecutor { runnable ->
                Thread(runnable, "startup-map-sampler").apply { isDaemon = true }
            }
            startupMapSampler = executor
            executor.schedule({ runStartupMapSample(context, executor) }, 0L, TimeUnit.MILLISECONDS)
        }
    }

    private fun runStartupMapSample(context: Context, executor: ScheduledExecutorService) {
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
                    { runStartupMapSample(context, executor) },
                    delayMs,
                    TimeUnit.MILLISECONDS
                )
            }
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
        val stat = File("/proc/self/stat").readText()
        val after = stat.substring(stat.lastIndexOf(')') + 1).trim().split(Regex("\\s+"))
        // Tras ')' el primer token es el campo 3 (state); utime=campo14 -> [11], stime=campo15 -> [12].
        after[11].toLong() + after[12].toLong()
    }.getOrDefault(-1L)

    private fun sample(context: Context, session: SamplingSession) {
        if (!active || samplingSession !== session) return
        val rt = Runtime.getRuntime()
        val health = LauncherEventBus.health.value
        val watchdog = ThermalWatchdogDiagnostics.latest
        val sensors = readThermalSensors()
        val graphics = DiagnosticGraphicsContext.capture(context)
        val s = Sample(
            (SystemClock.elapsedRealtimeNanos() - session.startNanos) / 1_000_000,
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
            session.cpuSampler.sampleLine(sensors.maxC)
        )
        synchronized(samples) {
            if (!active || samplingSession !== session) return
            if (addRetainingFirstAndLatest(samples, s, MAX_SAMPLES)) droppedSamples++
        }
        if (session.context.mode == DiagnosticSessionContext.Mode.COMBINED) {
            CanBusDiagnosticLogger.recordGraphicsContext(session.context.id, graphics)
            CanBusDiagnosticLogger.recordMapWork(session.context.id, s.mapWork)
        }
    }

    /** API 29 thermal status if present, plus a best-effort sysfs zone temp (works on API 28). */
    private fun thermal(context: Context, zone: Int?): String {
        val status = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            (context.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.let(::thermalStatusName) ?: "?"
        } else "n/a"
        return if (zone != null) "$status/${zone}C" else status
    }

    private fun readThermalSensors(): ThermalSensors {
        val zones = File("/sys/class/thermal").listFiles { f -> f.name.startsWith("thermal_zone") }
            ?: return ThermalSensors(null, null, "unreadable")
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
        return ThermalSensors(maxC.takeUnless { it == Int.MIN_VALUE }, maxSensor,
            readings.joinToString(",").ifEmpty { "unreadable" })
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

    private fun writeAndExport(
        context: Context,
        id: String?,
        content: String
    ): DiagnosticExportResult {
        val dir = File(context.filesDir, PERF_DIR).apply { mkdirs() }
        val file = File(dir, "performance_${id ?: LocalDateTime.now().format(FILE_DATE)}.txt")
        file.writeText(content)
        prune(dir)                       // write first, then prune to MAX_FILES (no off-by-one)
        return CanBusDiagnosticLogger.exportFileToDestinationResult(context, file)
    }

    private fun prune(dir: File) {
        val logs = dir.listFiles { f ->
            f.isFile && f.name.startsWith("performance_") && f.name.endsWith(".txt")
        }?.sortedByDescending { it.lastModified() } ?: return
        logs.drop(MAX_FILES).forEach { runCatching { it.delete() } }
    }

    // ───────────────────────────── report ────────────────────────────────────

    private fun buildReport(context: Context, s: Snapshot): String = buildString {
        appendLine("BlackBird PerfProbe - ${LocalDateTime.now().format(HUMAN_DATE)}")
        s.recordingContext?.let { appendLine(it.reportLine()) }
        appendLine("session=${s.sessionId ?: "?"} durationMs=${s.durationMs} can_log=${s.canFile ?: "(exclusive/off)"}")
        if (PerformanceReportPolicy.isTooShort(s.durationMs)) {
            appendLine("WARNING SESSION_TOO_SHORT minimumMs=60000")
        }
        appendDevice(context, s)
        appendAnimation(context)
        appendStartupTimeline(s.startupTimeline)
        appendStartupMapTrace(s.startupMapTrace)
        appendStartup(s)
        appendFrames(s)
        appendSamples(s)
        if (Log.isLoggable(VERBOSE_LOG_TAG, Log.DEBUG)) {
            appendLine()
            appendLine("=== GPU ===")
            appendLine("not collected during live session (unsafe on the shared GE8300 display).")
            appendRenderCheck(context)
            appendDecodes(s)
        }
    }

    private fun StringBuilder.appendStartupMapTrace(snapshot: StartupMapTraceSnapshot) {
        appendLine()
        appendLine("=== STARTUP MAP TRACE ===")
        StartupMapTraceReport.lines(snapshot).forEach(::appendLine)
    }

    private fun StringBuilder.appendDevice(context: Context, s: Snapshot) {
        appendLine(); appendLine("=== DEVICE ===")
        val appVer = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull() ?: "?"
        appendLine("app ${context.packageName} v$appVer")
        appendLine("${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})")
        appendLine("Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        val dm = context.resources.displayMetrics
        appendLine("density=${dm.density} (${dm.densityDpi}dpi) ${dm.widthPixels}x${dm.heightPixels}")
        appendLine("hwAccel(window)=${s.hwAccel ?: "unknown"}")
        appendLine("display=refreshRate=${format(s.refreshRateHz.toDouble())}Hz " +
            "frameBudget=${format(s.frameBudgetNanos / 1_000_000.0)}ms")
        // defaultDisplay remains the reliable API 28 path for active/supported modes on this HU.
        appendLine(runCatching {
            val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            @Suppress("DEPRECATION") val d = wm.defaultDisplay
            val mode = d.mode
            "activeMode=%dx%d@%.1f supported=[%s]".format(
                Locale.US, mode.physicalWidth, mode.physicalHeight, mode.refreshRate,
                d.supportedModes.joinToString(",") { String.format(Locale.US, "%.0f", it.refreshRate) }
            )
        }.getOrDefault("activeMode=unknown"))
    }

    private fun StringBuilder.appendAnimation(context: Context) {
        appendLine(); appendLine("=== ANIMATION ===")
        appendLine("snapshotAt=export historicalGraphics=RUNTIME_SAMPLES")
        val cr = context.contentResolver
        fun scale(key: String) =
            runCatching { Settings.Global.getFloat(cr, key) }.getOrNull()?.toString() ?: "?"
        appendLine("animator_scale=${scale(Settings.Global.ANIMATOR_DURATION_SCALE)}")
        appendLine("window_anim_scale=${scale(Settings.Global.WINDOW_ANIMATION_SCALE)}")
        appendLine("transition_scale=${scale(Settings.Global.TRANSITION_ANIMATION_SCALE)}")
        appendLine("animatorsEnabled=${ValueAnimator.areAnimatorsEnabled()}")
        val thermalLevel = LauncherEventBus.health.value.thermalLevel
        appendLine("thermalRenderLevel=$thermalLevel")
        appendLine("decorativeFrameIntervalMs=${ThermalRenderBudget.intervalMs(thermalLevel) ?: "off"}")
        appendLine("note: scale=0 makes every ValueAnimator/animate() snap instantly (no motion).")
    }

    private fun StringBuilder.appendRenderCheck(context: Context) {
        appendLine(); appendLine("=== RENDER CHECK (software raster, 64px) ===")
        appendLine("flags EMPTY/NULL/ERROR (a vector that fails to draw). Monochrome-for-tint")
        appendLine("icons show a dark avg color; that is normal, not a fault.")
        val res = context.resources
        val pkg = context.packageName
        val size = 64
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val pixels = IntArray(size * size)
        for (name in SUSPECT_DRAWABLES) {
            val id = res.getIdentifier(name, "drawable", pkg)
            if (id == 0) { appendLine("${name.padEnd(22)} MISSING"); continue }
            val verdict = runCatching {
                val d = ResourcesCompat.getDrawable(res, id, null) ?: return@runCatching "NULL"
                bmp.eraseColor(Color.TRANSPARENT)
                d.setBounds(0, 0, size, size)
                d.draw(canvas)
                bmp.getPixels(pixels, 0, size, 0, 0, size, size)
                classify(pixels)
            }.getOrElse { "ERROR:${it.javaClass.simpleName}" }
            appendLine("${name.padEnd(22)} $verdict")
        }
        bmp.recycle()
    }

    /** EMPTY when nothing was drawn; otherwise OK with coverage + average color. */
    private fun classify(pixels: IntArray): String {
        var opaque = 0
        var rSum = 0L; var gSum = 0L; var bSum = 0L
        for (p in pixels) {
            val a = (p ushr 24) and 0xFF
            if (a < 16) continue
            opaque++
            rSum += (p ushr 16) and 0xFF
            gSum += (p ushr 8) and 0xFF
            bSum += p and 0xFF
        }
        if (opaque == 0) return "EMPTY  <-- nothing drawn"
        val coverage = opaque * 100 / pixels.size
        val avg = "#%02X%02X%02X".format(rSum / opaque, gSum / opaque, bSum / opaque)
        return "OK   (cov=${coverage}% avg=$avg)"
    }

    private fun StringBuilder.appendStartup(s: Snapshot) {
        appendLine(); appendLine("=== STARTUP / NAVIGATION (ms from first mark) ===")
        if (s.marks.isEmpty()) { appendLine("(no marks)"); return }
        val base = s.marks.first().nanos
        var prev: Mark? = null
        for (m in s.marks) {
            val ms = (m.nanos - base) / 1_000_000.0
            val delta = prev?.let { " [frames>16:${m.over16 - it.over16} >33:${m.over33 - it.over33}]" } ?: ""
            appendLine("%-34s +%9.1f ms%s".format(m.name, ms, delta))
            prev = m
        }
    }

    private fun StringBuilder.appendStartupTimeline(snapshot: StartupTimelineSnapshot) {
        appendLine()
        appendLine("=== STARTUP TIMELINE ===")
        StartupTimelineReport.lines(snapshot).forEach(::appendLine)
    }

    private fun StringBuilder.appendFrames(s: Snapshot) {
        appendLine(); appendLine("=== FRAMES ===")
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) { appendLine("FrameMetrics unavailable (API < 24)"); return }
        appendLine("SINCE_PROCESS_START total=${s.lifeTotal} >16.7=${s.life16} >33.3=${s.life33} " +
            ">50=${s.life50} >100=${s.life100} worst=${ms(s.lifeWorstNs)}")
        appendLine("MEASUREMENT_WINDOW durationMs=${s.durationMs} total=${s.sesTotal} >16.7=${s.ses16} " +
            ">33.3=${s.ses33} >50=${s.ses50} >100=${s.ses100} worst=${ms(s.sesWorstNs)}")
        val stats = s.frameStats
        if (stats == null) {
            appendLine("WINDOW_STATS none")
        } else {
            appendLine("WINDOW_STATS budgetMs=${format(s.frameBudgetNanos / 1_000_000.0)} " +
                "frames=${stats.frameCount} jank=${stats.jankFrames} (${format(stats.jankPercent)}%) " +
                "dropped=${stats.droppedFrames}")
            appendLine("WINDOW_PERCENTILES p50=${format(stats.p50Ms)}ms p90=${format(stats.p90Ms)}ms " +
                "p99=${format(stats.p99Ms)}ms worst=${format(stats.worstMs)}ms")
            appendLine("WINDOW_STAGES avgLayout=${format(stats.avgLayoutMeasureMs)}ms " +
                "avgDraw=${format(stats.avgDrawMs)}ms avgGpuApprox=${format(stats.avgGpuMs)}ms")
        }
        val diagnostic = s.frameDiagnostics
        appendLine("FRAME_CALLBACK_REPORTS_DROPPED count=${diagnostic.callbackReportsDropped} " +
            "note=missing_metric_reports_not_display_frames")
        appendLine("RENDER_STAGES avgCommandIssueMs=${format(diagnostic.avgCommandIssueMs)} " +
            "avgSwapBuffersMs=${format(diagnostic.avgSwapBuffersMs)} note=not_direct_gpu_execution_time")
        diagnostic.worst?.let { worst ->
            appendLine("WORST_FRAME observedAtMs=${worst.observedAtMs} " +
                "activity=${worst.activity} section=${worst.section} " +
                "durationMs=${format(worst.durationNanos / 1_000_000.0)} " +
                "commandIssueMs=${measuredStageMs(worst.commandIssueNanos)} " +
                "swapBuffersMs=${measuredStageMs(worst.swapBuffersNanos)} " +
                "timestamp=callback_receipt_relative_to_session")
        }
        appendLine("dropped in WINDOW_STATS = estimated exceeded frame budgets, not observed compositor drops")
        appendLine("=== FRAMES BY WINDOW / HOME SECTION ===")
        diagnostic.sections.forEach { section ->
            appendLine("section=${section.section} frames=${section.frameCount} " +
                "jankPct=${format(section.jankPercent)} p50Ms=${format(section.p50Ms)} " +
                "p90Ms=${format(section.p90Ms)} p99Ms=${format(section.p99Ms)} " +
                "worstMs=${format(section.worstMs)}")
        }
    }

    private fun ms(ns: Long) = "%.1fms".format(ns / 1_000_000.0)

    private fun StringBuilder.appendSamples(s: Snapshot) {
        appendLine(); appendLine("=== RUNTIME SAMPLES (${SAMPLE_PERIOD_MS / 1000}s; heap KB) ===")
        if (s.dropped > 0) appendLine("(${s.dropped} intermediate samples omitted; first and latest retained)")
        if (s.samples.isEmpty()) { appendLine("(none)"); return }
        appendRuntimeSummary(s)
        appendLine("cpuJ = process CPU jiffies since previous retained sample (no system total on API 28, so not a %; n/a = unreadable).")
        appendLine("%-8s %-8s %-8s %-8s %-8s %-4s %-6s %-12s %-7s %-6s %s".format(
            "t(ms)", "javaU", "javaMax", "native", "pss", "gc", "cpuJ", "thermal", "level", "fxMs", "activity"))
        var prevCpu = s.cpuBase
        for (x in s.samples) {
            val cpuStr = if (x.cpuJiffies < 0L || prevCpu < 0L) "n/a"
                         else (x.cpuJiffies - prevCpu).coerceAtLeast(0L).toString()
            if (x.cpuJiffies >= 0L) prevCpu = x.cpuJiffies   // un fallo puntual no contamina el resto
            appendLine("%-8d %-8d %-8d %-8d %-8d %-4d %-6s %-12s %-7s %-6s %s".format(
                x.elapsedMs, x.javaUsedKb, x.javaMaxKb, x.nativeKb, x.pssKb, x.gcDelta,
                cpuStr, x.thermal, x.thermalLevel, x.decorativeFrameInterval, x.activity))
        }
        appendLine("=== RUNTIME CONTEXT / THERMAL WATCHDOG ===")
        s.samples.forEach { x ->
            x.graphics.lines.forEach { line -> appendLine("sampleMs=${x.elapsedMs} $line") }
            appendLine("sampleMs=${x.elapsedMs} ${x.mapWork.reportLine()}")
            appendLine("sampleMs=${x.elapsedMs} ${x.threadCpu}")
            appendLine("sampleMs=${x.elapsedMs} activity=${x.activity} homeSection=${x.homeSection} " +
                "watchdogEnabled=${x.watchdogEnabled} watchdogTempC=${x.watchdogReading?.temperatureC ?: "n/a"} " +
                "watchdogSensor=${diagnosticToken(x.watchdogReading?.sensor)} " +
                "watchdogReadingAgeMs=${x.watchdogAgeMs ?: "n/a"} " +
                "maxZoneSensor=${x.sensors.maxSensor ?: "n/a"} zones=${x.sensors.zones}")
        }
    }

    private fun StringBuilder.appendRuntimeSummary(s: Snapshot) {
        val javaMin = s.samples.minOf { it.javaUsedKb }
        val javaMax = s.samples.maxOf { it.javaUsedKb }
        val nativePeak = s.samples.maxOf { it.nativeKb }
        val pssMin = s.samples.minOf { it.pssKb }
        val pssMax = s.samples.maxOf { it.pssKb }
        val pssDelta = s.samples.last().pssKb - s.samples.first().pssKb
        val gcTotal = s.samples.maxOf { it.gcDelta }.coerceAtLeast(0L)
        val lastCpu = s.samples.lastOrNull { it.cpuJiffies >= 0L }?.cpuJiffies
        val cpuTotal = if (lastCpu == null || s.cpuBase < 0L) "n/a"
            else (lastCpu - s.cpuBase).coerceAtLeast(0L).toString()
        val temperatures = s.samples.mapNotNull { sample ->
            Regex("/(-?\\d+)C").find(sample.thermal)?.groupValues?.get(1)?.toIntOrNull()
        }
        val thermalRange = if (temperatures.isEmpty()) "n/a"
            else "${temperatures.minOrNull()}..${temperatures.maxOrNull()}C"
        val thermalLevels = s.samples.map { it.thermalLevel }.distinct().joinToString("->")
        appendLine("SUMMARY javaKb=$javaMin..$javaMax nativePeakKb=$nativePeak " +
            "pssKb=$pssMin..$pssMax pssDeltaKb=$pssDelta gc=$gcTotal cpuJ=$cpuTotal " +
            "thermal=$thermalRange thermalLevels=$thermalLevels")
    }

    private fun format(value: Double): String =
        if (value.isFinite()) String.format(Locale.US, "%.2f", value) else "n/a"

    private fun measuredStageMs(nanos: Long): String =
        if (nanos < 0L) "n/a" else format(nanos / 1_000_000.0)

    private fun StringBuilder.appendDecodes(s: Snapshot) {
        appendLine(); appendLine("=== DECODES ===")
        if (s.decodes.isEmpty()) { appendLine("(none recorded)"); return }
        for (d in s.decodes) {
            val dims = if (d.w > 0) "${d.w}x${d.h}" else "?"
            appendLine("%-24s %-10s %-8s %d ms".format(d.label, dims, d.fmt, d.ms))
        }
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
