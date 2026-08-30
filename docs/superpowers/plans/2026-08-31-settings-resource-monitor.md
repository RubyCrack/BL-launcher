# Settings Resource Monitor Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add an Android 9-compatible live resource monitor to `Settings > Advanced > Diagnostics` showing system RAM, BL-LAUNCHER memory, BL-LAUNCHER CPU, and approximate render/GPU load.

**Architecture:** Pure policies format values and calculate CPU deltas, while a small Android reader gathers RAM, PSS, heap, and `/proc/self/stat` data off the main thread. `PerfProbe` feeds a bounded Settings-only frame accumulator through its existing listener. The Settings health lifecycle starts both samplers only for the visible Diagnostics page and cancels them with the tab job.

**Tech Stack:** Kotlin, Android API 28, ViewBinding/XML, coroutines and Flow, JUnit 4, existing `PerfProbe` and `FrameStatsAccumulator`.

**Spec:** `docs/superpowers/specs/2026-08-31-settings-resource-monitor-design.md`

## Global Constraints

- Minimum supported platform remains Android 9/API 28.
- Sample every 2 seconds only while the Diagnostics page is visible and the activity is `STARTED`.
- Run memory and `/proc` reads off the main thread.
- Reuse the existing `PerfProbe` frame listener; never register a second frame listener.
- Label GPU data as `GPU~`; it is frame submission/swap time, not global GPU utilization.
- Do not add permissions, dependencies, persistent history, external process ranking, process termination, shell commands, or APK generation.
- Preserve the existing Settings card language, 64dp row minimum, Montserrat labels, and light-theme contrast pass.

---

### Task 1: Pure CPU Policy and Resource Formatting

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsResourceSnapshot.kt`
- Create: `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsResourceFormatter.kt`
- Create: `app/src/main/java/com/ruben/launcherruby/core/diagnostics/performance/ProcessCpuUsagePolicy.kt`
- Test: `app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsResourceFormatterTest.kt`
- Test: `app/src/test/java/com/ruben/launcherruby/core/diagnostics/performance/ProcessCpuUsagePolicyTest.kt`

**Interfaces:**
- Produces: `SettingsResourceSnapshot`, `SettingsResourceText`, `SettingsResourceFormatter.format(snapshot, locale)`, and stateful `ProcessCpuUsagePolicy.sample(elapsedMs, processCpuMs)`.
- CPU percentage follows the existing one-core convention and is not clamped to 100.

- [ ] **Step 1: Write the failing CPU policy tests**

Cover baseline warm-up, an 80ms CPU delta over 1,000ms returning `8.0`, multicore usage returning more than 100, zero/negative wall deltas returning null, and counter rollback resetting the baseline.

```kotlin
@Test fun secondSampleCalculatesOneCorePercentage() {
    val policy = ProcessCpuUsagePolicy()
    assertNull(policy.sample(elapsedMs = 1_000L, processCpuMs = 200L))
    assertEquals(8.0, policy.sample(elapsedMs = 2_000L, processCpuMs = 280L)!!, 0.001)
}

@Test fun multicoreUsageIsNotClamped() {
    val policy = ProcessCpuUsagePolicy()
    policy.sample(1_000L, 100L)
    assertEquals(150.0, policy.sample(2_000L, 1_600L)!!, 0.001)
}
```

- [ ] **Step 2: Run the CPU tests and verify RED**

Run:

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.core.diagnostics.performance.ProcessCpuUsagePolicyTest --console=plain
```

Expected: compilation failure because `ProcessCpuUsagePolicy` does not exist.

- [ ] **Step 3: Implement the minimal stateful CPU policy**

Store the previous elapsed and process CPU counters. Return null for the first valid sample, non-positive elapsed deltas, negative CPU deltas, or invalid counters. Update the baseline after every valid pair.

```kotlin
class ProcessCpuUsagePolicy {
    private var previousElapsedMs: Long? = null
    private var previousProcessCpuMs: Long? = null

    fun sample(elapsedMs: Long, processCpuMs: Long): Double? {
        if (elapsedMs < 0L || processCpuMs < 0L) return null
        val previousElapsed = previousElapsedMs
        val previousCpu = previousProcessCpuMs
        previousElapsedMs = elapsedMs
        previousProcessCpuMs = processCpuMs
        if (previousElapsed == null || previousCpu == null) return null
        val wallDelta = elapsedMs - previousElapsed
        val cpuDelta = processCpuMs - previousCpu
        return if (wallDelta > 0L && cpuDelta >= 0L) cpuDelta * 100.0 / wallDelta else null
    }
}
```

- [ ] **Step 4: Run the CPU tests and verify GREEN**

Run the command from Step 2. Expected: PASS.

- [ ] **Step 5: Write the failing formatter tests**

Define `SettingsResourceSnapshot` with byte-based system/heap values, PSS in KiB, nullable CPU percentage, and nullable `SectionStats`. Verify Spanish compact output, `CALENTANDO`, `SIN MUESTRAS`, unavailable values, and the literal `GPU~` label contract.

```kotlin
@Test fun completeSnapshotFormatsFourCompactRows() {
    val text = SettingsResourceFormatter.format(snapshot(), Locale.forLanguageTag("es-ES"))
    assertEquals("1,3/2,0 GB · 700 MB libres", text.systemRam)
    assertEquals("PSS 182 MB · heap 74/256 MB", text.launcherMemory)
    assertEquals("8 %", text.launcherCpu)
    assertEquals("GPU~ 2,1 ms · 3 % lento", text.renderLoad)
}
```

- [ ] **Step 6: Run the formatter tests and verify RED**

Run:

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.ui.settings.SettingsResourceFormatterTest --console=plain
```

Expected: compilation failure because the formatter/model do not exist.

- [ ] **Step 7: Implement the immutable model and pure formatter**

Use `Locale`-aware one-decimal formatting for GB and milliseconds, rounded whole MB and percentages, and `--` for unavailable memory. Treat frame stats with zero frames as `SIN MUESTRAS`.

- [ ] **Step 8: Run both focused suites and commit**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.core.diagnostics.performance.ProcessCpuUsagePolicyTest --tests com.ruben.launcherruby.ui.settings.SettingsResourceFormatterTest --console=plain
git add app/src/main/java/com/ruben/launcherruby/core/diagnostics/performance/ProcessCpuUsagePolicy.kt app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsResourceSnapshot.kt app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsResourceFormatter.kt app/src/test/java/com/ruben/launcherruby/core/diagnostics/performance/ProcessCpuUsagePolicyTest.kt app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsResourceFormatterTest.kt
git commit -m "feat: add settings resource metrics model"
```

---

### Task 2: Settings Frame Load Accumulator Through PerfProbe

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/core/diagnostics/performance/SettingsFrameLoadMonitor.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/core/diagnostics/performance/PerfProbe.kt`
- Test: `app/src/test/java/com/ruben/launcherruby/core/diagnostics/performance/SettingsFrameLoadMonitorTest.kt`
- Test: `app/src/test/java/com/ruben/launcherruby/core/diagnostics/performance/PerfProbeSettingsMonitorContractTest.kt`

**Interfaces:**
- Produces: `SettingsFrameLoadMonitor.start(frameBudgetNanos)`, `stop()`, `record(totalNanos, gpuApproxNanos)`, and `snapshot(): SectionStats?`.
- Produces in `PerfProbe`: `startSettingsResourceMonitoring(refreshRateHz)`, `stopSettingsResourceMonitoring()`, and `settingsResourceFrameStats()`.

- [ ] **Step 1: Write failing monitor state tests**

Verify records are ignored while stopped, `start` resets old samples, active records calculate jank/GPU average, and `stop` freezes the snapshot.

```kotlin
@Test fun activeWindowRecordsAndStopFreezesSnapshot() {
    val monitor = SettingsFrameLoadMonitor()
    monitor.start(16_666_667L)
    monitor.record(10_000_000L, 2_000_000L)
    monitor.record(20_000_000L, 4_000_000L)
    monitor.stop()
    assertEquals(2L, monitor.snapshot()!!.frameCount)
    assertEquals(50.0, monitor.snapshot()!!.jankPercent, 0.001)
    assertEquals(3.0, monitor.snapshot()!!.avgGpuMs, 0.001)
}
```

- [ ] **Step 2: Run the monitor test and verify RED**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.core.diagnostics.performance.SettingsFrameLoadMonitorTest --console=plain
```

Expected: compilation failure because the monitor does not exist.

- [ ] **Step 3: Implement the synchronized bounded monitor**

Wrap `FrameStatsAccumulator` behind an internal lock and active flag. Replace the accumulator on `start` so each visible Diagnostics session begins cleanly. Use one fixed section name.

- [ ] **Step 4: Run the monitor tests and verify GREEN**

Run the command from Step 2. Expected: PASS.

- [ ] **Step 5: Write the failing PerfProbe contract test**

Assert source contains one `addOnFrameMetricsAvailableListener`, includes the three public monitor methods, includes the resource monitor in the `shouldCaptureFrame` gate, and forwards the same `FrameMetrics` callback to it. This guards against accidentally registering a second listener.

- [ ] **Step 6: Run the contract test and verify RED**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.core.diagnostics.performance.PerfProbeSettingsMonitorContractTest --console=plain
```

Expected: FAIL because the Settings monitor API and forwarding are absent.

- [ ] **Step 7: Integrate the monitor into the existing PerfProbe callback**

Add one `SettingsFrameLoadMonitor` field. In `recordFrame`, include its active state in the early-capture policy and forward `TOTAL_DURATION` plus `COMMAND_ISSUE_DURATION + SWAP_BUFFERS_DURATION`. Do not touch export-session or `FrameMetricsLogger` behavior.

- [ ] **Step 8: Run focused tests and commit**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.core.diagnostics.performance.SettingsFrameLoadMonitorTest --tests com.ruben.launcherruby.core.diagnostics.performance.PerfProbeSettingsMonitorContractTest --tests com.ruben.launcherruby.core.diagnostics.performance.FrameStatsAccumulatorTest --console=plain
git add app/src/main/java/com/ruben/launcherruby/core/diagnostics/performance/SettingsFrameLoadMonitor.kt app/src/main/java/com/ruben/launcherruby/core/diagnostics/performance/PerfProbe.kt app/src/test/java/com/ruben/launcherruby/core/diagnostics/performance/SettingsFrameLoadMonitorTest.kt app/src/test/java/com/ruben/launcherruby/core/diagnostics/performance/PerfProbeSettingsMonitorContractTest.kt
git commit -m "feat: expose live settings frame load"
```

---

### Task 3: Android 9 Resource Reader

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsResourceSampler.kt`
- Test: `app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsResourceSamplerTest.kt`

**Interfaces:**
- Consumes: `ProcessCpuUsagePolicy` and optional `SectionStats`.
- Produces: `SettingsResourceSampler.sample(frameStats): SettingsResourceSnapshot`.

- [ ] **Step 1: Write failing parser and composition tests**

Inject a small `SettingsResourceReader` interface returning raw RAM, PSS, heap, elapsed time, and `/proc` text. Test `/proc/self/stat` parsing with a process name containing spaces, unavailable values, and two samples producing CPU after warm-up.

```kotlin
@Test fun processStatNameWithSpacesParsesUtimeAndStime() {
    val stat = "123 (BL Launcher Worker) S " + List(10) { "0" }.joinToString(" ") + " 20 5"
    assertEquals(250L, SettingsResourceSampler.parseProcessCpuMs(stat, clockTickMs = 10L))
}
```

- [ ] **Step 2: Run sampler tests and verify RED**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.ui.settings.SettingsResourceSamplerTest --console=plain
```

Expected: compilation failure because the sampler does not exist.

- [ ] **Step 3: Implement the reader and sampler**

The production reader uses application context, `ActivityManager.MemoryInfo.totalMem/availMem`, `Debug.MemoryInfo.totalPss`, `Runtime` heap values, `SystemClock.elapsedRealtime()`, and `/proc/self/stat`. Wrap each source with `runCatching`; preserve valid sources if another fails. Parsing starts after the final `)` and reads process fields 14 and 15 at post-name indexes 11 and 12.

- [ ] **Step 4: Run sampler plus policy tests and commit**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.ui.settings.SettingsResourceSamplerTest --tests com.ruben.launcherruby.core.diagnostics.performance.ProcessCpuUsagePolicyTest --console=plain
git add app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsResourceSampler.kt app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsResourceSamplerTest.kt
git commit -m "feat: sample launcher resources on android 9"
```

---

### Task 4: Diagnostics UI and Lifecycle Integration

**Files:**
- Modify: `app/src/main/res/layout/tab_general_health.xml`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsHealthStatusController.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsSystemSectionController.kt`
- Modify: `app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsHealthIntegrationContractTest.kt`
- Modify: `app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsXmlHierarchyContractTest.kt`

**Interfaces:**
- Consumes: `SettingsResourceSampler.sample`, `SettingsResourceFormatter.format`, and the `PerfProbe` Settings monitor API.
- Produces: bindings `rowSystemMemoryValue`, `rowLauncherMemoryValue`, `rowLauncherCpuValue`, and `rowRenderLoadValue`.

- [ ] **Step 1: Write failing XML and lifecycle contract tests**

Require the four IDs, 64dp minimum row height, exact short labels, no new button, and four assignments in a resource render method. Require `monitorResources = page == AdvancedPage.DIAGNOSTICS`, a 2,000ms period, `Dispatchers.Default`, `flowWithLifecycle(... STARTED)`, and `PerfProbe.stopSettingsResourceMonitoring()` in `finally`.

- [ ] **Step 2: Run Settings contract tests and verify RED**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.ui.settings.SettingsHealthIntegrationContractTest --tests com.ruben.launcherruby.ui.settings.SettingsXmlHierarchyContractTest --console=plain
```

Expected: FAIL because the rows and monitor lifecycle are absent.

- [ ] **Step 3: Add the four resource rows**

Replace the old `Memoria` row with `RAM sistema`, `BL-LAUNCHER`, `CPU app`, and `Render GPU~`. Reuse `bg_toggle_container`, 16dp horizontal padding, 12dp vertical padding/margin, Montserrat, existing text colors, and 64dp minimum height. Keep the rows between the Diagnostics anchor and logs anchor so current range filtering includes them.

- [ ] **Step 4: Add resource collection to the existing tab job**

Add a private sampler to `SettingsHealthStatusController`. Extend `startLiveUpdates` with `monitorResources: Boolean = false`. When true, start the PerfProbe monitor using the display refresh rate, create a cold flow that samples with `withContext(Dispatchers.Default)`, emits immediately and every `RESOURCE_SAMPLE_PERIOD_MS = 2000L`, applies `flowWithLifecycle(STARTED)`, and renders on collection. Stop PerfProbe in `finally`.

Do not let the one-second health `bind` overwrite resource rows. The initial values remain `--` until the first resource emission.

- [ ] **Step 5: Enable resource monitoring only for Diagnostics**

Pass `monitorResources = page == SettingsHealthStatusController.AdvancedPage.DIAGNOSTICS` from `SettingsSystemSectionController.showAdvancedPage`. Preserve CAN-log binding for Logs and Diagnostics and return the existing parent job for tab cancellation.

- [ ] **Step 6: Run focused Settings tests and compile**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.ui.settings.SettingsHealthIntegrationContractTest --tests com.ruben.launcherruby.ui.settings.SettingsXmlHierarchyContractTest --tests com.ruben.launcherruby.ui.settings.SettingsResourceFormatterTest --tests com.ruben.launcherruby.ui.settings.SettingsResourceSamplerTest --console=plain
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew compileDebugKotlin --console=plain
```

Expected: PASS and BUILD SUCCESSFUL.

- [ ] **Step 7: Commit the UI integration**

```bash
git add app/src/main/res/layout/tab_general_health.xml app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsHealthStatusController.kt app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsSystemSectionController.kt app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsHealthIntegrationContractTest.kt app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsXmlHierarchyContractTest.kt
git commit -m "feat: show live resources in settings diagnostics"
```

---

### Task 5: Full Verification and Graph Update

**Files:**
- Update generated ignored graph files under `graphify-out/`.
- No APK output.

**Interfaces:**
- Validates all deliverables from Tasks 1-4.

- [ ] **Step 1: Run the full verification suite**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest lintDebug compileDebugKotlin --console=plain
```

Expected: BUILD SUCCESSFUL with zero test or lint failures.

- [ ] **Step 2: Check retired and forbidden behavior**

```bash
rg -n "addOnFrameMetricsAvailableListener" app/src/main/java/com/ruben/launcherruby/core/diagnostics/performance
rg -n "forceStopPackage|killBackgroundProcesses|Runtime\.getRuntime\(\)\.exec|ProcessBuilder" app/src/main/java/com/ruben/launcherruby/ui/settings
git diff --check
```

Expected: the existing single listener remains; no new process-killing or shell behavior; no whitespace errors.

- [ ] **Step 3: Update the project graph**

```bash
graphify update .
```

- [ ] **Step 4: Review branch scope**

```bash
git status --short --branch
git log --oneline --decorate master..HEAD
git diff --stat master...HEAD
```

Expected: only resource-monitor code, tests, XML, and the implementation plan are present; no APK has been generated.
