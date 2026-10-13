package com.ruben.launcherruby.core.diagnostics.performance

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Build
import android.provider.Settings
import android.util.Log
import android.view.WindowManager
import androidx.core.content.res.ResourcesCompat
import com.ruben.launcherruby.core.diagnostics.recording.DiagnosticGraphicsSnapshot
import com.ruben.launcherruby.core.diagnostics.recording.DiagnosticSessionContext
import com.ruben.launcherruby.core.diagnostics.recording.MapWorkSnapshot
import com.ruben.launcherruby.core.events.LauncherEventBus
import com.ruben.launcherruby.core.thermal.ThermalRenderBudget
import com.ruben.launcherruby.core.thermal.ThermalWatchdogDiagnostics
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

internal object PerformanceRuntimeReport {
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
    private val thermalTempPattern = Regex("/(-?\\d+)C")

    class Mark(
        val name: String,
        val nanos: Long,
        val over16: Long,
        val over33: Long,
        val startupOver16: Long,
        val startupOver33: Long
    )

    class Decode(val label: String, val w: Int, val h: Int, val fmt: String, val ms: Long)

    /** Immutable copy of session data, taken in stop() so a new start() can't race it. */
    class Snapshot(
        val sessionId: String?, val canFile: String?, val hwAccel: Boolean?,
        val recordingContext: DiagnosticSessionContext?,
        val startupTimeline: StartupTimelineSnapshot,
        val startupMapTrace: StartupMapTraceSnapshot,
        val marks: List<Mark>, val samples: List<Sample>, val dropped: Int, val cpuBase: Long, val decodes: List<Decode>,
        val lifeFrames: PerformanceFrameDiagnostics.Counts,
        val durationMs: Long, val refreshRateHz: Float, val frameBudgetNanos: Long,
        val frameDiagnostics: PerformanceFrameDiagnostics.Snapshot
    )

    data class Sensors(val maxC: Int?, val maxSensor: String?, val zones: String)
    data class Sample(
        val elapsedMs: Long, val javaUsedKb: Long, val javaMaxKb: Long, val nativeKb: Long, val pssKb: Long,
        val gcDelta: Long, val cpuJiffies: Long, val activity: String, val thermal: String, val thermalLevel: String,
        val decorativeFrameInterval: String, val homeSection: String, val watchdogEnabled: Boolean,
        val watchdogReading: ThermalWatchdogDiagnostics.Reading?, val watchdogAgeMs: Long?, val sensors: Sensors,
        val graphics: DiagnosticGraphicsSnapshot, val mapWork: MapWorkSnapshot, val threadCpu: String
    )
    class Summary {
        private var count = 0L
        private var javaMin = Long.MAX_VALUE
        private var javaMax = Long.MIN_VALUE
        private var nativePeak = Long.MIN_VALUE
        private var pssMin = Long.MAX_VALUE
        private var pssMax = Long.MIN_VALUE
        private var gcPeak = 0L

        fun add(sample: Sample) {
            count++
            javaMin = minOf(javaMin, sample.javaUsedKb)
            javaMax = maxOf(javaMax, sample.javaUsedKb)
            nativePeak = maxOf(nativePeak, sample.nativeKb)
            pssMin = minOf(pssMin, sample.pssKb)
            pssMax = maxOf(pssMax, sample.pssKb)
            gcPeak = maxOf(gcPeak, sample.gcDelta)
        }

        fun reportLine(): String? = if (count == 0L) null else
            "FULL_SUMMARY samples=$count javaKb=$javaMin..$javaMax nativePeakKb=$nativePeak pssKb=$pssMin..$pssMax gc=$gcPeak"
    }
    fun journalLines(s: Sample): List<String> = buildList {
        add("SAMPLE elapsedMs=${s.elapsedMs} javaUsedKb=${s.javaUsedKb} javaMaxKb=${s.javaMaxKb} nativeKb=${s.nativeKb} pssKb=${s.pssKb} gc=${s.gcDelta} cpuJ=${s.cpuJiffies} thermal=${s.thermal} level=${s.thermalLevel} fxMs=${s.decorativeFrameInterval} activity=${s.activity} homeSection=${s.homeSection} watchdogEnabled=${s.watchdogEnabled} watchdogTempC=${s.watchdogReading?.temperatureC ?: "n/a"} watchdogSensor=${s.watchdogReading?.sensor ?: "n/a"} watchdogAgeMs=${s.watchdogAgeMs ?: "n/a"} maxZoneSensor=${s.sensors.maxSensor ?: "n/a"} zones=${s.sensors.zones}")
        add("sampleMs=${s.elapsedMs} ${s.threadCpu}")
        add("sampleMs=${s.elapsedMs} ${s.mapWork.reportLine()}")
        s.graphics.lines.forEach { add("sampleMs=${s.elapsedMs} ${it.replace('\n',' ').replace('\r',' ')}") }
    }
    fun appendRetainedPreview(
        out: StringBuilder,
        samples: List<Sample>,
        dropped: Int,
        cpuBase: Long,
        periodMs: Long
    ) = with(out) {
        appendLine()
        appendLine("=== RUNTIME SAMPLES (${periodMs / 1000}s; heap KB; retained preview) ===")
        if (dropped > 0) appendLine("($dropped intermediate samples omitted; full journey is in FULL RUNTIME JOURNAL)")
        if (samples.isEmpty()) { appendLine("(none)"); return@with }
        val javaMin = samples.minOf { it.javaUsedKb }
        val javaMax = samples.maxOf { it.javaUsedKb }
        val nativePeak = samples.maxOf { it.nativeKb }
        val pssMin = samples.minOf { it.pssKb }
        val pssMax = samples.maxOf { it.pssKb }
        val pssDelta = samples.last().pssKb - samples.first().pssKb
        val gcTotal = samples.maxOf { it.gcDelta }.coerceAtLeast(0L)
        val temperatures = samples.mapNotNull { thermalTempPattern.find(it.thermal)?.groupValues?.get(1)?.toIntOrNull() }
        val thermalRange = if (temperatures.isEmpty()) "n/a" else "${temperatures.minOrNull()}..${temperatures.maxOrNull()}C"
        val thermalLevels = samples.map { it.thermalLevel }.distinct().joinToString("->")
        val cpuLast = samples.lastOrNull { it.cpuJiffies >= 0L }?.cpuJiffies
        val cpuTotal = if (cpuLast == null || cpuBase < 0L) "n/a" else (cpuLast - cpuBase).coerceAtLeast(0L)
        appendLine("SUMMARY retainedPreview javaKb=$javaMin..$javaMax nativePeakKb=$nativePeak pssKb=$pssMin..$pssMax pssDeltaKb=$pssDelta gc=$gcTotal cpuJ=$cpuTotal thermal=$thermalRange thermalLevels=$thermalLevels")
        appendLine("cpuJ = process CPU jiffies since previous retained sample (no system total on API 28, so not a %; n/a = unreadable).")
        appendLine("t(ms) javaU javaMax native pss gc cpuJ thermal level fxMs activity")
        var previousCpu = cpuBase
        samples.forEach { sample ->
            val cpu = if (sample.cpuJiffies < 0L || previousCpu < 0L) "n/a" else (sample.cpuJiffies - previousCpu).coerceAtLeast(0L)
            if (sample.cpuJiffies >= 0L) previousCpu = sample.cpuJiffies
            appendLine("${sample.elapsedMs} ${sample.javaUsedKb} ${sample.javaMaxKb} ${sample.nativeKb} ${sample.pssKb} ${sample.gcDelta} $cpu ${sample.thermal} ${sample.thermalLevel} fxMs=${sample.decorativeFrameInterval} activity=${sample.activity}")
        }
        appendLine("=== RUNTIME CONTEXT / THERMAL WATCHDOG ===")
        samples.forEach { sample ->
            sample.graphics.lines.forEach { appendLine("sampleMs=${sample.elapsedMs} $it") }
            appendLine("sampleMs=${sample.elapsedMs} ${sample.mapWork.reportLine()}")
            appendLine("sampleMs=${sample.elapsedMs} ${sample.threadCpu}")
            appendLine("sampleMs=${sample.elapsedMs} activity=${sample.activity} homeSection=${sample.homeSection} watchdogEnabled=${sample.watchdogEnabled} watchdogTempC=${sample.watchdogReading?.temperatureC ?: "n/a"} watchdogSensor=${sample.watchdogReading?.sensor ?: "n/a"} watchdogReadingAgeMs=${sample.watchdogAgeMs ?: "n/a"} maxZoneSensor=${sample.sensors.maxSensor ?: "n/a"} zones=${sample.sensors.zones}")
        }
    }

    fun build(
        context: Context,
        s: Snapshot,
        fullSummary: String?,
        journalFailure: String?,
        samplePeriodMs: Long
    ): String = buildString {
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
        appendRetainedPreview(this, s.samples, s.dropped, s.cpuBase, samplePeriodMs)
        fullSummary?.let { appendLine(it) }
        journalFailure?.let { appendLine("WARNING RUNTIME_JOURNAL_WRITE_FAILED type=$it") }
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
        PerformanceFrameReport.lines(
            s.frameDiagnostics, s.lifeFrames, s.durationMs, s.frameBudgetNanos,
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.N
        ).forEach(::appendLine)
    }

    private fun format(value: Double): String =
        if (value.isFinite()) String.format(Locale.US, "%.2f", value) else "n/a"

    private fun StringBuilder.appendDecodes(s: Snapshot) {
        appendLine(); appendLine("=== DECODES ===")
        if (s.decodes.isEmpty()) { appendLine("(none recorded)"); return }
        for (d in s.decodes) {
            val dims = if (d.w > 0) "${d.w}x${d.h}" else "?"
            appendLine("%-24s %-10s %-8s %d ms".format(d.label, dims, d.fmt, d.ms))
        }
    }

}
