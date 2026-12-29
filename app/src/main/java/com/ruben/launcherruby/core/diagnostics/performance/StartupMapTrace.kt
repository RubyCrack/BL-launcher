package com.ruben.launcherruby.core.diagnostics.performance

import java.util.EnumMap
import java.util.Locale

enum class StartupMapPhase {
    DEFERRED,
    INFLATE_START,
    INFLATE_END,
    MAP_VIEW_CREATE_START,
    MAP_VIEW_CREATE_END,
    GET_MAP_ASYNC_START,
    GET_MAP_ASYNC_END,
    MAP_READY_START,
    MAP_READY_CONFIGURED,
    MAP_LOADED,
    STABILIZED,
    UNAVAILABLE,
    FAILED
}

internal enum class StartupMapTraceState {
    WAITING,
    CAPTURING,
    STABILIZING,
    STABILIZED,
    UNAVAILABLE,
    FAILED,
    INCOMPLETE
}

internal data class StartupMapRawSample(
    val atMs: Long,
    val javaUsedKb: Long,
    val javaCapacityKb: Long,
    val nativeAllocatedKb: Long,
    val pssKb: Long?,
    val gcCount: Long,
    val frameOver33Count: Long,
    val frameOver100Count: Long,
    val activity: String,
    val pssReadAttempted: Boolean = pssKb != null
)

internal data class StartupMapSample(
    val atMs: Long,
    val phase: StartupMapPhase,
    val javaUsedKb: Long,
    val javaCapacityKb: Long,
    val nativeAllocatedKb: Long,
    val pssKb: Long?,
    val javaDeltaKb: Long?,
    val nativeDeltaKb: Long?,
    val pssDeltaKb: Long?,
    val gcDelta: Long,
    val frameOver33Delta: Long,
    val frameOver100Delta: Long,
    val activity: String
)

internal data class StartupMapTraceSnapshot(
    private val phases: Map<StartupMapPhase, Long>,
    val state: StartupMapTraceState,
    val samples: List<StartupMapSample>,
    val failureClass: String?,
    val startedAtMs: Long?,
    val droppedSamples: Int
) {
    val isCapturing: Boolean
        get() = state == StartupMapTraceState.CAPTURING || state == StartupMapTraceState.STABILIZING

    fun phaseAtMs(phase: StartupMapPhase): Long? = phases[phase]

    fun orderedPhaseEvents(): List<Pair<StartupMapPhase, Long>> = phases.entries
        .sortedWith(compareBy<Map.Entry<StartupMapPhase, Long>> { it.value }.thenBy { it.key.ordinal })
        .map { it.key to it.value }

    fun elapsedMs(phase: StartupMapPhase): Long? {
        val start = startedAtMs ?: return null
        val timestamp = phases[phase] ?: return null
        return (timestamp - start).coerceAtLeast(0L)
    }
}

internal class StartupMapTrace {
    private data class CounterBaseline(
        val atMs: Long,
        val gcCount: Long,
        val frameOver33Count: Long,
        val frameOver100Count: Long
    )

    private val phases = EnumMap<StartupMapPhase, Long>(StartupMapPhase::class.java)
    private val samples = ArrayList<StartupMapSample>(MAX_SAMPLES)
    @Volatile private var capturingFast = false
    private var state = StartupMapTraceState.WAITING
        set(value) {
            field = value
            capturingFast = value == StartupMapTraceState.CAPTURING || value == StartupMapTraceState.STABILIZING
        }
    private var currentPhase = StartupMapPhase.DEFERRED
    private var startedAtMs: Long? = null
    private var stabilizationDeadlineMs: Long? = null
    private var previousRawSample: StartupMapRawSample? = null
    private var counterBaseline: CounterBaseline? = null
    private var previousPssKb: Long? = null
    private var lastPssAttemptAtMs: Long? = null
    private var failureClass: String? = null
    private var droppedSamples = 0

    @Synchronized
    fun recordPhase(
        phase: StartupMapPhase,
        nowMs: Long,
        failureClass: String? = null
    ): Boolean {
        if (isTerminal() || phases.containsKey(phase)) return false
        phases[phase] = nowMs
        currentPhase = phase

        when (phase) {
            StartupMapPhase.INFLATE_START -> {
                startedAtMs = nowMs
                state = StartupMapTraceState.CAPTURING
            }
            StartupMapPhase.MAP_LOADED -> if (state == StartupMapTraceState.CAPTURING) {
                stabilizationDeadlineMs = nowMs + STABILIZATION_MS
                state = StartupMapTraceState.STABILIZING
            }
            StartupMapPhase.STABILIZED -> state = StartupMapTraceState.STABILIZED
            StartupMapPhase.UNAVAILABLE -> state = StartupMapTraceState.UNAVAILABLE
            StartupMapPhase.FAILED -> {
                this.failureClass = failureClass?.takeIf(String::isNotBlank)
                state = StartupMapTraceState.FAILED
            }
            else -> Unit
        }
        return true
    }

    @Synchronized
    fun recordSample(raw: StartupMapRawSample): Boolean {
        if (!captureActive()) return false
        if (samples.size >= MAX_SAMPLES) {
            droppedSamples++
            return false
        }
        if (raw.pssReadAttempted) lastPssAttemptAtMs = raw.atMs
        val previous = previousRawSample
        val baseline = counterBaseline?.takeIf { it.atMs <= raw.atMs }
        val sample = StartupMapSample(
            atMs = raw.atMs,
            phase = phaseAt(raw.atMs),
            javaUsedKb = raw.javaUsedKb,
            javaCapacityKb = raw.javaCapacityKb,
            nativeAllocatedKb = raw.nativeAllocatedKb,
            pssKb = raw.pssKb,
            javaDeltaKb = previous?.let { raw.javaUsedKb - it.javaUsedKb },
            nativeDeltaKb = previous?.let { raw.nativeAllocatedKb - it.nativeAllocatedKb },
            pssDeltaKb = raw.pssKb?.let { current -> previousPssKb?.let { current - it } },
            gcDelta = counterDelta(raw.gcCount, previous?.gcCount ?: baseline?.gcCount),
            frameOver33Delta = counterDelta(
                raw.frameOver33Count,
                previous?.frameOver33Count ?: baseline?.frameOver33Count
            ),
            frameOver100Delta = counterDelta(
                raw.frameOver100Count,
                previous?.frameOver100Count ?: baseline?.frameOver100Count
            ),
            activity = raw.activity
        )
        previousRawSample = raw
        counterBaseline = null
        if (raw.pssKb != null) previousPssKb = raw.pssKb
        samples += sample
        return true
    }

    @Synchronized
    fun recordCounterBaseline(
        atMs: Long,
        gcCount: Long,
        frameOver33Count: Long,
        frameOver100Count: Long
    ): Boolean {
        if (!captureActive() || previousRawSample != null || counterBaseline != null) return false
        counterBaseline = CounterBaseline(
            atMs = atMs,
            gcCount = gcCount,
            frameOver33Count = frameOver33Count,
            frameOver100Count = frameOver100Count
        )
        return true
    }

    @Synchronized
    fun recordSamplingFailure(nowMs: Long, error: Exception): Boolean =
        recordPhase(StartupMapPhase.FAILED, nowMs, error.javaClass.simpleName)

    @Synchronized
    fun nextDelayMs(nowMs: Long): Long? {
        advanceTime(nowMs)
        return when (state) {
            StartupMapTraceState.CAPTURING -> FAST_SAMPLE_MS
            StartupMapTraceState.STABILIZING -> SLOW_SAMPLE_MS
            else -> null
        }
    }

    @Synchronized
    fun shouldReadPss(nowMs: Long): Boolean =
        captureActive() && (lastPssAttemptAtMs?.let { nowMs - it >= PSS_SAMPLE_MS } != false)

    fun isCapturing(): Boolean = capturingFast

    @Synchronized
    fun advanceTime(nowMs: Long): Boolean {
        when (state) {
            StartupMapTraceState.CAPTURING -> {
                val start = startedAtMs ?: return false
                if (nowMs - start >= LOAD_TIMEOUT_MS) {
                    state = StartupMapTraceState.INCOMPLETE
                    return true
                }
            }
            StartupMapTraceState.STABILIZING -> {
                val deadline = stabilizationDeadlineMs ?: return false
                if (nowMs >= deadline) {
                    phases[StartupMapPhase.STABILIZED] = nowMs
                    currentPhase = StartupMapPhase.STABILIZED
                    state = StartupMapTraceState.STABILIZED
                    return true
                }
            }
            else -> Unit
        }
        return false
    }

    @Synchronized
    fun cancel(nowMs: Long) {
        if (state == StartupMapTraceState.WAITING && phases.isEmpty()) return
        if (!isTerminal()) {
            advanceTime(nowMs)
            if (!isTerminal()) state = StartupMapTraceState.INCOMPLETE
        }
    }

    @Synchronized
    fun snapshot(): StartupMapTraceSnapshot = StartupMapTraceSnapshot(
        phases = phases.toMap(),
        state = state,
        samples = samples.toList(),
        failureClass = failureClass,
        startedAtMs = startedAtMs,
        droppedSamples = droppedSamples
    )

    private fun captureActive(): Boolean =
        state == StartupMapTraceState.CAPTURING || state == StartupMapTraceState.STABILIZING

    private fun isTerminal(): Boolean = when (state) {
        StartupMapTraceState.STABILIZED,
        StartupMapTraceState.UNAVAILABLE,
        StartupMapTraceState.FAILED,
        StartupMapTraceState.INCOMPLETE -> true
        else -> false
    }

    private fun counterDelta(current: Long, previous: Long?): Long =
        if (previous == null) 0L else (current - previous).coerceAtLeast(0L)

    private fun phaseAt(atMs: Long): StartupMapPhase = phases.entries
        .asSequence()
        .filter { it.value <= atMs }
        .maxWithOrNull(compareBy<Map.Entry<StartupMapPhase, Long>> { it.value }.thenBy { it.key.ordinal })
        ?.key
        ?: StartupMapPhase.DEFERRED

    internal companion object {
        const val FAST_SAMPLE_MS = 250L
        const val SLOW_SAMPLE_MS = 1_000L
        const val PSS_SAMPLE_MS = 1_000L
        const val STABILIZATION_MS = 15_000L
        const val LOAD_TIMEOUT_MS = 20_000L
        const val MAX_SAMPLES = 128
    }
}

internal object StartupMapTraceReport {
    fun lines(snapshot: StartupMapTraceSnapshot): List<String> = buildList {
        add("state=${snapshot.state.name.reportName()}")
        add("result=${classify(snapshot)}")
        add("failureClass=${snapshot.failureClass ?: "--"}")
        add("startedAtMs=${snapshot.startedAtMs ?: "n/a"}")
        add("droppedSamples=${snapshot.droppedSamples}")
        add("peakJavaKb=${snapshot.samples.maxOfOrNull(StartupMapSample::javaUsedKb) ?: "n/a"}")
        add("peakNativeKb=${snapshot.samples.maxOfOrNull(StartupMapSample::nativeAllocatedKb) ?: "n/a"}")
        add("peakPssKb=${snapshot.samples.mapNotNull(StartupMapSample::pssKb).maxOrNull() ?: "n/a"}")
        add("deltaAttribution=interval_end_phase")
        if (snapshot.samples.isEmpty()) add("pssKb=n/a")

        StartupMapPhase.values().forEach { phase ->
            add("phase.${phase.name.reportName()}=${snapshot.elapsedMs(phase)?.let { "${it}ms" } ?: "missing"}")
        }
        snapshot.orderedPhaseEvents().zipWithNext().forEach { (start, end) ->
            add(
                "phaseDuration=${start.first.name.reportName()}->${end.first.name.reportName()} " +
                    "durationMs=${end.second - start.second}"
            )
        }

        snapshot.samples.groupBy(StartupMapSample::phase).forEach { (phase, samples) ->
            add(
                "phaseSummary=${phase.name.reportName()} " +
                    "samples=${samples.size} " +
                    "javaDeltaKb=${samples.map(StartupMapSample::javaDeltaKb).sumOrNa()} " +
                    "nativeDeltaKb=${samples.map(StartupMapSample::nativeDeltaKb).sumOrNa()} " +
                    "pssDeltaKb=${samples.map(StartupMapSample::pssDeltaKb).sumOrNa()} " +
                    "gcDelta=${samples.sumOf(StartupMapSample::gcDelta)} " +
                    "over33Delta=${samples.sumOf(StartupMapSample::frameOver33Delta)} " +
                    "over100Delta=${samples.sumOf(StartupMapSample::frameOver100Delta)}"
            )
        }

        add("reportedSamples=${minOf(snapshot.samples.size, MAX_REPORT_SAMPLES)}/${snapshot.samples.size}")
        snapshot.samples.take(MAX_REPORT_SAMPLES).forEach { sample ->
            add(sample.toReportLine(snapshot.startedAtMs))
        }
    }

    private fun classify(snapshot: StartupMapTraceSnapshot): String = when (snapshot.state) {
        StartupMapTraceState.UNAVAILABLE -> "unavailable"
        StartupMapTraceState.FAILED -> "failed"
        StartupMapTraceState.WAITING,
        StartupMapTraceState.CAPTURING,
        StartupMapTraceState.STABILIZING,
        StartupMapTraceState.INCOMPLETE -> "incomplete"
        StartupMapTraceState.STABILIZED -> classifyStabilization(snapshot)
    }

    private fun classifyStabilization(snapshot: StartupMapTraceSnapshot): String {
        val loadedAtMs = snapshot.phaseAtMs(StartupMapPhase.MAP_LOADED) ?: return "incomplete"
        val samples = snapshot.samples.filter { it.atMs >= loadedAtMs }
        if (samples.size < 2) return "incomplete"
        return when {
            hasMonotonicGrowth(samples) -> "monotonic_growth"
            samples.drop(1).sumOf(StartupMapSample::gcDelta) >= 2L -> "allocation_churn"
            else -> "stable"
        }
    }

    private fun hasMonotonicGrowth(samples: List<StartupMapSample>): Boolean {
        if (samples.size < 3) return false
        val first = samples.first()
        val last = samples.last()
        val javaGrowth = last.javaUsedKb - first.javaUsedKb >= GROWTH_THRESHOLD_KB &&
            samples.zipWithNext().all { (before, after) -> after.javaUsedKb >= before.javaUsedKb }
        val nativeGrowth = last.nativeAllocatedKb - first.nativeAllocatedKb >= GROWTH_THRESHOLD_KB &&
            samples.zipWithNext().all { (before, after) ->
                after.nativeAllocatedKb >= before.nativeAllocatedKb
            }
        return javaGrowth || nativeGrowth
    }

    private fun StartupMapSample.toReportLine(startedAtMs: Long?): String {
        val elapsed = startedAtMs?.let { (atMs - it).coerceAtLeast(0L) }
        return "sampleMs=${elapsed ?: "n/a"} phase=${phase.name.reportName()} " +
            "javaKb=$javaUsedKb javaCapacityKb=$javaCapacityKb nativeKb=$nativeAllocatedKb " +
            "pssKb=${pssKb ?: "n/a"} javaDeltaKb=${javaDeltaKb ?: "n/a"} " +
            "nativeDeltaKb=${nativeDeltaKb ?: "n/a"} pssDeltaKb=${pssDeltaKb ?: "n/a"} " +
            "gcDelta=$gcDelta over33Delta=$frameOver33Delta " +
            "over100Delta=$frameOver100Delta activity=$activity"
    }

    private fun List<Long?>.sumOrNa(): String {
        val values = mapNotNull { it }
        return values.takeIf(List<Long>::isNotEmpty)?.sum()?.toString() ?: "n/a"
    }

    private fun String.reportName(): String = lowercase(Locale.US)

    private const val GROWTH_THRESHOLD_KB = 1_024L
    private const val MAX_REPORT_SAMPLES = StartupMapTrace.MAX_SAMPLES
}
