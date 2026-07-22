# Startup Map Allocation Profiling Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Capture exact deferred Google Maps startup phases and bounded allocation/GC/frame evidence so the post-startup jank can be attributed and then removed at its real source.

**Architecture:** A pure Kotlin `StartupMapTrace` owns typed phases, bounded samples, cadence, terminal state and deterministic reporting. `PerfProbe` adapts Android runtime/frame metrics into that trace on a background sampler, while `HomeActivity` and `MapManager` publish only the phase boundaries they authoritatively own through a no-op-by-default callback.

**Tech Stack:** Kotlin, Android Views, Google Maps `MapView`/`GoogleMap`, `FrameMetrics`, ART `Debug` metrics, JUnit 4, Gradle.

## Global Constraints

- Capture only the first cold Home map trace in each process.
- Perform no file I/O, thermal sysfs reads, package inspection or thread enumeration during capture.
- Sample every 250 ms before `MAP_LOADED`, then every 1 second for 15 seconds.
- Stop no later than 20 seconds after `INFLATE_START` if Maps never loads.
- Keep at most 128 samples in RAM and expose missing metrics as `n/a`.
- Preserve `MAP_INITIALIZED`, manual performance sessions, map lifecycle and visual behavior.
- Do not add dependencies, UI controls or APK generation.

---

### Task 1: Pure Startup Map Trace

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/core/diagnostics/performance/StartupMapTrace.kt`
- Test: `app/src/test/java/com/ruben/launcherruby/core/diagnostics/performance/StartupMapTraceTest.kt`
- Test: `app/src/test/java/com/ruben/launcherruby/core/diagnostics/performance/StartupMapTraceReportTest.kt`

**Interfaces:**
- Consumes: monotonic milliseconds and already-read metric counters.
- Produces: `StartupMapPhase`, `StartupMapRawSample`, `StartupMapTrace`, `StartupMapTraceSnapshot`, `StartupMapTraceReport.lines(snapshot)`.

- [ ] **Step 1: Write failing phase, cadence and capacity tests**

```kotlin
class StartupMapTraceTest {
    @Test fun `phase timestamps are first-write-wins`() {
        val trace = StartupMapTrace()
        assertTrue(trace.recordPhase(StartupMapPhase.DEFERRED, 100L))
        assertFalse(trace.recordPhase(StartupMapPhase.DEFERRED, 900L))
        assertEquals(100L, trace.snapshot().phaseAtMs(StartupMapPhase.DEFERRED))
    }

    @Test fun `capture changes from fast to stabilization cadence`() {
        val trace = StartupMapTrace()
        trace.recordPhase(StartupMapPhase.INFLATE_START, 1_000L)
        assertEquals(250L, trace.nextDelayMs(1_000L))
        trace.recordPhase(StartupMapPhase.MAP_LOADED, 2_000L)
        assertEquals(1_000L, trace.nextDelayMs(2_000L))
        assertTrue(trace.advanceTime(17_000L))
        assertEquals(StartupMapTraceState.STABILIZED, trace.snapshot().state)
    }

    @Test fun `capture times out and never exceeds fixed capacity`() {
        val trace = StartupMapTrace()
        trace.recordPhase(StartupMapPhase.INFLATE_START, 1_000L)
        repeat(200) { index -> trace.recordSample(sample(index.toLong())) }
        assertEquals(128, trace.snapshot().samples.size)
        assertTrue(trace.advanceTime(21_000L))
        assertEquals(StartupMapTraceState.INCOMPLETE, trace.snapshot().state)
    }
}
```

- [ ] **Step 2: Run the focused test and verify RED**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.core.diagnostics.performance.StartupMapTraceTest --console=plain`

Expected: Kotlin compilation fails because `StartupMapTrace` does not exist.

- [ ] **Step 3: Implement the typed state machine and bounded samples**

```kotlin
internal enum class StartupMapPhase {
    DEFERRED, INFLATE_START, INFLATE_END,
    MAP_VIEW_CREATE_START, MAP_VIEW_CREATE_END,
    GET_MAP_ASYNC_START, GET_MAP_ASYNC_END,
    MAP_READY_START, MAP_READY_CONFIGURED,
    MAP_LOADED, STABILIZED, UNAVAILABLE, FAILED
}

internal enum class StartupMapTraceState {
    WAITING, CAPTURING, STABILIZING, STABILIZED, UNAVAILABLE, FAILED, INCOMPLETE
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
    val activity: String
)

internal data class StartupMapSample(
    val atMs: Long,
    val phase: StartupMapPhase,
    val javaUsedKb: Long,
    val javaCapacityKb: Long,
    val nativeAllocatedKb: Long,
    val pssKb: Long?,
    val gcDelta: Long,
    val frameOver33Delta: Long,
    val frameOver100Delta: Long,
    val activity: String
)

internal class StartupMapTrace {
    @Synchronized fun recordPhase(
        phase: StartupMapPhase,
        nowMs: Long,
        failureClass: String? = null
    ): Boolean

    @Synchronized fun recordSample(raw: StartupMapRawSample): Boolean
    @Synchronized fun nextDelayMs(nowMs: Long): Long?
    @Synchronized fun shouldReadPss(nowMs: Long): Boolean
    @Synchronized fun advanceTime(nowMs: Long): Boolean
    @Synchronized fun cancel(nowMs: Long)
    @Synchronized fun snapshot(): StartupMapTraceSnapshot
}
```

Use `EnumMap` for first-write-wins timestamps, `ArrayDeque` capped at 128 for samples, a 20,000 ms absolute timeout from `INFLATE_START`, and a 15,000 ms stabilization deadline from `MAP_LOADED`. `recordSample` derives GC/frame deltas from the prior raw counters and tags the sample with the latest phase.

- [ ] **Step 4: Run the focused state tests and verify GREEN**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.core.diagnostics.performance.StartupMapTraceTest --console=plain`

Expected: `BUILD SUCCESSFUL`.

- [ ] **Step 5: Write failing deterministic report tests**

```kotlin
class StartupMapTraceReportTest {
    @Test fun `report attributes gc and jank deltas to active phases`() {
        val snapshot = completedTrace(
            sample(1_250L, gc = 4L, over33 = 1L, over100 = 0L),
            sample(1_500L, gc = 6L, over33 = 3L, over100 = 1L)
        )
        val lines = StartupMapTraceReport.lines(snapshot)
        assertTrue(lines.contains("result=allocation_churn"))
        assertTrue(lines.any { it.contains("gcDelta=2") })
        assertTrue(lines.any { it.contains("over100Delta=1") })
    }

    @Test fun `report distinguishes unavailable failed and incomplete traces`() {
        assertTrue(reportFor(StartupMapPhase.UNAVAILABLE).contains("result=unavailable"))
        assertTrue(reportFor(StartupMapPhase.FAILED).contains("result=failed"))
        assertTrue(incompleteReport().contains("result=incomplete"))
    }
}
```

- [ ] **Step 6: Run report tests and verify RED**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.core.diagnostics.performance.StartupMapTraceReportTest --console=plain`

Expected: compilation fails because `StartupMapTraceReport` does not exist.

- [ ] **Step 7: Implement stable report rows and classification**

```kotlin
internal object StartupMapTraceReport {
    fun lines(snapshot: StartupMapTraceSnapshot): List<String> = buildList {
        add("state=${snapshot.state.name.lowercase(Locale.US)}")
        add("result=${classify(snapshot)}")
        StartupMapPhase.entries.forEach { phase ->
            add("phase.${phase.name.lowercase(Locale.US)}=${snapshot.elapsedMs(phase)?.let { "${it}ms" } ?: "missing"}")
        }
        addAll(snapshot.phaseSummaries().map { it.toReportLine() })
        addAll(snapshot.samples.map { it.toReportLine(snapshot.startedAtMs) })
    }
}
```

Classification order is terminal state first, then `monotonic_growth` when Java or native rises at least 1,024 KB and the last three samples do not decrease, then `allocation_churn` when cumulative `gcDelta >= 2`, otherwise `stable`.

- [ ] **Step 8: Run both trace test classes and verify GREEN**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.core.diagnostics.performance.StartupMapTrace*' --console=plain`

Expected: `BUILD SUCCESSFUL`.

- [ ] **Step 9: Commit the pure trace**

```bash
git add app/src/main/java/com/ruben/launcherruby/core/diagnostics/performance/StartupMapTrace.kt app/src/test/java/com/ruben/launcherruby/core/diagnostics/performance/StartupMapTraceTest.kt app/src/test/java/com/ruben/launcherruby/core/diagnostics/performance/StartupMapTraceReportTest.kt
git commit -m "feat: add bounded startup map trace"
```

### Task 2: Automatic PerfProbe Adapter

**Files:**
- Modify: `app/src/main/java/com/ruben/launcherruby/core/diagnostics/performance/PerfProbe.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/core/diagnostics/performance/PerformanceReportPolicy.kt`
- Modify: `app/src/test/java/com/ruben/launcherruby/core/diagnostics/performance/PerformanceReportPolicyTest.kt`

**Interfaces:**
- Consumes: `StartupMapTrace.recordPhase`, cadence and snapshots from Task 1.
- Produces: `PerfProbe.mapPhase(Context, StartupMapPhase, String? = null)`, `PerfProbe.cancelStartupMapTrace()`, `PerfProbe.startupMapTraceLines()`.

- [ ] **Step 1: Write the failing frame-capture policy test**

```kotlin
@Test fun startupMapTraceCapturesFramesWithoutManualSession() {
    assertTrue(PerformanceReportPolicy.shouldCaptureFrame(
        perfActive = false,
        fpsActive = false,
        startupMapActive = true
    ))
}
```

Update existing calls in the test to pass `startupMapActive = false`.

- [ ] **Step 2: Run the policy test and verify RED**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.core.diagnostics.performance.PerformanceReportPolicyTest --console=plain`

Expected: compilation fails because the third parameter is missing.

- [ ] **Step 3: Extend the policy and add the automatic sampler**

```kotlin
fun shouldCaptureFrame(
    perfActive: Boolean,
    fpsActive: Boolean,
    startupMapActive: Boolean
): Boolean = perfActive || fpsActive || startupMapActive
```

In `PerfProbe`, add one process-lifetime `StartupMapTrace`, one daemon
`ScheduledExecutorService?`, and this API:

```kotlin
internal fun mapPhase(
    context: Context,
    phase: StartupMapPhase,
    failureClass: String? = null
) {
    if (!ENABLED) return
    val nowMs = SystemClock.elapsedRealtime()
    if (!startupMapTrace.recordPhase(phase, nowMs, failureClass)) return
    mark("Home.map.phase.${phase.name.lowercase(Locale.US)}")
    if (phase == StartupMapPhase.INFLATE_START) startStartupMapSampler(context.applicationContext)
    rescheduleStartupMapSampler(context.applicationContext, nowMs)
}

internal fun cancelStartupMapTrace() {
    startupMapTrace.cancel(SystemClock.elapsedRealtime())
    stopStartupMapSampler()
}

internal fun startupMapTraceLines(): List<String> =
    StartupMapTraceReport.lines(startupMapTrace.snapshot())
```

The sampler reads `Runtime`, `Debug.getNativeHeapAllocatedSize`, ART GC count and frame counters on its background thread. Read `Debug.getPss()` only when `trace.shouldReadPss(nowMs)` is true. After each sample call `advanceTime`, then schedule exactly one next run using `nextDelayMs`; do not use fixed-delay scheduling because cadence changes at `MAP_LOADED`.

In `recordFrame`, pass `startupMapTrace.snapshot().isCapturing` to the policy. Increment startup-specific over-33 and over-100 counters even when manual sessions are inactive; retain existing manual counters and `FrameMetricsLogger` behavior.

- [ ] **Step 4: Run policy tests and compile the Android adapter**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.core.diagnostics.performance.PerformanceReportPolicyTest compileDebugKotlin --console=plain`

Expected: `BUILD SUCCESSFUL`.

- [ ] **Step 5: Commit the adapter**

```bash
git add app/src/main/java/com/ruben/launcherruby/core/diagnostics/performance/PerfProbe.kt app/src/main/java/com/ruben/launcherruby/core/diagnostics/performance/PerformanceReportPolicy.kt app/src/test/java/com/ruben/launcherruby/core/diagnostics/performance/PerformanceReportPolicyTest.kt
git commit -m "feat: capture startup map allocations automatically"
```

### Task 3: Publish Exact Home and Maps Boundaries

**Files:**
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/features/maps/MapManager.kt`
- Create: `app/src/main/java/com/ruben/launcherruby/features/maps/MapStartupPhaseEmitter.kt`
- Test: `app/src/test/java/com/ruben/launcherruby/features/maps/MapStartupPhaseEmitterTest.kt`

**Interfaces:**
- Consumes: typed phases and `PerfProbe.mapPhase` from Tasks 1-2.
- Produces: `MapStartupPhaseEmitter.emit`, a once-only callback boundary used by `MapManager`.

- [ ] **Step 1: Write failing once-only emitter tests**

```kotlin
class MapStartupPhaseEmitterTest {
    @Test fun `duplicate phase is emitted once and release silences callbacks`() {
        val seen = mutableListOf<StartupMapPhase>()
        val emitter = MapStartupPhaseEmitter { phase, _ -> seen += phase }
        emitter.emit(StartupMapPhase.MAP_READY_START)
        emitter.emit(StartupMapPhase.MAP_READY_START)
        emitter.release()
        emitter.emit(StartupMapPhase.MAP_LOADED)
        assertEquals(listOf(StartupMapPhase.MAP_READY_START), seen)
    }

    @Test fun `failure keeps sanitized exception class`() {
        var failure: String? = null
        val emitter = MapStartupPhaseEmitter { _, value -> failure = value }
        emitter.fail(IllegalStateException("private details"))
        assertEquals("IllegalStateException", failure)
    }
}
```

- [ ] **Step 2: Run the emitter test and verify RED**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.features.maps.MapStartupPhaseEmitterTest --console=plain`

Expected: compilation fails because `MapStartupPhaseEmitter` does not exist.

- [ ] **Step 3: Implement the emitter and instrument MapManager**

```kotlin
internal class MapStartupPhaseEmitter(
    private val callback: (StartupMapPhase, String?) -> Unit = { _, _ -> }
) {
    private val emitted = EnumSet.noneOf(StartupMapPhase::class.java)
    private var released = false

    fun emit(phase: StartupMapPhase) {
        if (!released && emitted.add(phase)) callback(phase, null)
    }

    fun fail(error: Throwable) {
        if (!released && emitted.add(StartupMapPhase.FAILED)) {
            callback(StartupMapPhase.FAILED, error.javaClass.simpleName)
        }
    }

    fun release() { released = true }
}
```

Add `onStartupPhase: (StartupMapPhase, String?) -> Unit = { _, _ -> }` to the `MapManager` constructor and own an emitter. Emit immediately before and after `mapView.onCreate`, immediately before and after `getMapAsync`, at entry to `onMapReady`, after synchronous configuration and callback registration, and inside `setOnMapLoadedCallback`. Call `fail(error)` from the existing initialization failure branch and `release()` from `liberar()`.

- [ ] **Step 4: Publish Home-owned phases**

At scheduling, inflation, unavailable and destruction boundaries call:

```kotlin
PerfProbe.mapPhase(this, StartupMapPhase.DEFERRED)
PerfProbe.mapPhase(this, StartupMapPhase.INFLATE_START)
PerfProbe.mapPhase(this, StartupMapPhase.INFLATE_END)
PerfProbe.mapPhase(this, StartupMapPhase.UNAVAILABLE)
PerfProbe.cancelStartupMapTrace()
```

Pass the callback into `MapManager`:

```kotlin
onStartupPhase = { phase, failureClass ->
    PerfProbe.mapPhase(applicationContext, phase, failureClass)
}
```

The existing `onMapLoaded` lambda keeps the shield behavior and free-form mark. No timing, animation or map lifecycle call is moved.

- [ ] **Step 5: Run emitter tests and compile integration**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.features.maps.MapStartupPhaseEmitterTest compileDebugKotlin --console=plain`

Expected: `BUILD SUCCESSFUL`.

- [ ] **Step 6: Commit exact phase publication**

```bash
git add app/src/main/java/com/ruben/launcherruby/features/maps/MapStartupPhaseEmitter.kt app/src/main/java/com/ruben/launcherruby/features/maps/MapManager.kt app/src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt app/src/test/java/com/ruben/launcherruby/features/maps/MapStartupPhaseEmitterTest.kt
git commit -m "feat: trace deferred map startup phases"
```

### Task 4: Diagnostic Export and Full Verification

**Files:**
- Modify: `app/src/main/java/com/ruben/launcherruby/core/diagnostics/LauncherDiagnostics.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/core/diagnostics/performance/PerfProbe.kt`
- Test: `app/src/test/java/com/ruben/launcherruby/core/diagnostics/performance/StartupMapTraceReportTest.kt`

**Interfaces:**
- Consumes: immutable startup trace lines from Tasks 1-3.
- Produces: `[startup_map_trace]` in general diagnostics and `STARTUP MAP TRACE` in manual performance exports.

- [ ] **Step 1: Extend report tests with stable section boundaries**

```kotlin
@Test fun `report section is bounded and contains no thermal sysfs field`() {
    val lines = StartupMapTraceReport.lines(traceWith128Samples().snapshot())
    assertTrue(lines.size <= 160)
    assertFalse(lines.any { it.contains("thermal", ignoreCase = true) })
    assertFalse(lines.any { it.contains("/sys/") })
}
```

- [ ] **Step 2: Run the report test and verify RED**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.core.diagnostics.performance.StartupMapTraceReportTest --console=plain`

Expected: test fails until report summary/sample limits satisfy the contract.

- [ ] **Step 3: Add both export sections**

In `LauncherDiagnostics.buildReport`, after `[maps]`:

```kotlin
appendLine("[startup_map_trace]")
PerfProbe.startupMapTraceLines().forEach(::appendLine)
appendLine()
```

In `PerfProbe.buildReport`, before legacy startup/navigation marks:

```kotlin
appendLine()
appendLine("=== STARTUP MAP TRACE ===")
StartupMapTraceReport.lines(snapshot.startupMapTrace).forEach(::appendLine)
```

Add `startupMapTrace: StartupMapTraceSnapshot` to the immutable manual-session snapshot so a later session cannot mutate exported startup evidence.

- [ ] **Step 4: Run focused diagnostics tests**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.core.diagnostics.performance.StartupMapTrace*' --tests com.ruben.launcherruby.core.diagnostics.performance.PerformanceReportPolicyTest --tests com.ruben.launcherruby.features.maps.MapStartupPhaseEmitterTest --console=plain`

Expected: `BUILD SUCCESSFUL`.

- [ ] **Step 5: Run the full unit and compilation gates**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest compileDebugKotlin --console=plain`

Expected: `BUILD SUCCESSFUL`.

- [ ] **Step 6: Run project guards without building an APK**

Run: `./scripts/check-concurrency-patterns.sh`

Expected: exit code 0.

Run: `./scripts/audit-code.sh quick`

Expected: exit code 0, with warnings allowed by the script's mixed policy.

Run: `git diff --check`

Expected: no output and exit code 0.

- [ ] **Step 7: Commit the diagnostic export**

```bash
git add app/src/main/java/com/ruben/launcherruby/core/diagnostics/LauncherDiagnostics.kt app/src/main/java/com/ruben/launcherruby/core/diagnostics/performance/PerfProbe.kt app/src/test/java/com/ruben/launcherruby/core/diagnostics/performance/StartupMapTraceReportTest.kt
git commit -m "feat: export startup map trace diagnostics"
```

## Runtime Follow-up Gate

After Tasks 1-4, install and launch the APK manually, wait at least 20 seconds,
and export the diagnostic snapshot without starting CAN, FPS or manual
performance recording. The `[startup_map_trace]` evidence determines a separate
source-specific fix: select only the phase with the largest frame, allocation or
GC delta, write a failing regression test for that repeated work, apply one fix,
and compare a second trace under the same profile and dashboard.

The instrumentation plan is complete only when the trace reaches a deterministic
terminal state and can identify whether the dominant cost is launcher-owned or
inside Google Play services. The wider objective remains open until the measured
source-level fix also satisfies the runtime targets from the design.
