# Startup Timeline Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add a typed, bounded startup timeline that measures the launcher from process creation to an exact operational Home state.

**Architecture:** A pure `StartupTimeline` owns first-write-wins milestone timestamps and derives the operational milestone when all exact prerequisites exist. `PerfProbe` adapts Android callbacks into that timeline and snapshots it into the existing performance report, while Application and Home publish the semantic phase boundaries.

**Tech Stack:** Kotlin, Android Views, `FrameMetrics`, monotonic `SystemClock`, JUnit 4, Gradle.

## Global Constraints

- Collection is always-on, bounded by a fixed enum, RAM-only and performs no file I/O during startup.
- Existing free-form PerfProbe marks and performance export behavior remain compatible.
- Exact first-frame evidence comes from `Window.OnFrameMetricsAvailableListener`; `preDraw` is explicitly estimated fallback evidence.
- `OPERATIONAL` requires dashboard, exact first frame, map initialization, post-frame Home work and deferred clients.
- Missing evidence is reported as missing or `n/a`; no duration is invented.
- No new dependency, UI control, persistent startup file, Macrobenchmark or APK generation is included.

---

### Task 1: Pure Startup Timeline

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/core/diagnostics/performance/StartupTimeline.kt`
- Test: `app/src/test/java/com/ruben/launcherruby/core/diagnostics/performance/StartupTimelineTest.kt`

**Interfaces:**
- Consumes: monotonic timestamps supplied by callers as `Long` nanoseconds.
- Produces: `StartupMilestone`, `StartupTimeline.record(StartupMilestone, Long): Boolean`, and `StartupTimeline.snapshot(): StartupTimelineSnapshot`.

- [ ] **Step 1: Write failing tests for first-write-wins and elapsed durations**

```kotlin
class StartupTimelineTest {
    @Test fun `first milestone timestamp wins`() {
        val timeline = StartupTimeline()
        assertTrue(timeline.record(StartupMilestone.PROCESS_STARTED, 1_000_000L))
        assertFalse(timeline.record(StartupMilestone.PROCESS_STARTED, 9_000_000L))
        assertEquals(1_000_000L, timeline.snapshot().timestampNanos(StartupMilestone.PROCESS_STARTED))
    }

    @Test fun `elapsed time uses process start even when callbacks arrive out of order`() {
        val timeline = StartupTimeline()
        timeline.record(StartupMilestone.HOME_STARTED, 8_000_000L)
        timeline.record(StartupMilestone.PROCESS_STARTED, 3_000_000L)
        assertEquals(5.0, timeline.snapshot().elapsedMillis(StartupMilestone.HOME_STARTED)!!, 0.001)
    }

    @Test fun `elapsed time is absent without process origin`() {
        val timeline = StartupTimeline()
        timeline.record(StartupMilestone.HOME_STARTED, 8_000_000L)
        assertNull(timeline.snapshot().elapsedMillis(StartupMilestone.HOME_STARTED))
    }
}
```

- [ ] **Step 2: Run the focused test and verify RED**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.core.diagnostics.performance.StartupTimelineTest --console=plain`

Expected: compilation fails because `StartupTimeline` and `StartupMilestone` do not exist.

- [ ] **Step 3: Implement the typed bounded timeline**

```kotlin
internal enum class StartupMilestone {
    PROCESS_STARTED,
    HOME_STARTED,
    DASHBOARD_READY,
    FIRST_FRAME_PRESENTED,
    FIRST_FRAME_PRESENTED_ESTIMATED,
    MAP_INITIALIZED,
    POST_FRAME_WORK_READY,
    DEFERRED_CLIENTS_READY,
    OPERATIONAL
}

internal data class StartupTimelineSnapshot(
    private val timestamps: Map<StartupMilestone, Long>
) {
    fun timestampNanos(milestone: StartupMilestone): Long? = timestamps[milestone]

    fun elapsedMillis(milestone: StartupMilestone): Double? {
        val origin = timestamps[StartupMilestone.PROCESS_STARTED] ?: return null
        val value = timestamps[milestone] ?: return null
        return (value - origin).coerceAtLeast(0L) / 1_000_000.0
    }
}

internal class StartupTimeline {
    private val timestamps = java.util.EnumMap<StartupMilestone, Long>(StartupMilestone::class.java)

    @Synchronized
    fun record(milestone: StartupMilestone, timestampNanos: Long): Boolean {
        if (milestone == StartupMilestone.OPERATIONAL || timestamps.containsKey(milestone)) return false
        timestamps[milestone] = timestampNanos
        deriveOperational()
        return true
    }

    @Synchronized
    fun snapshot(): StartupTimelineSnapshot = StartupTimelineSnapshot(timestamps.toMap())

    private fun deriveOperational() {
        val required = OPERATIONAL_REQUIREMENTS.map { timestamps[it] ?: return }
        timestamps[StartupMilestone.OPERATIONAL] = required.maxOrNull() ?: return
    }

    private companion object {
        val OPERATIONAL_REQUIREMENTS = listOf(
            StartupMilestone.DASHBOARD_READY,
            StartupMilestone.FIRST_FRAME_PRESENTED,
            StartupMilestone.MAP_INITIALIZED,
            StartupMilestone.POST_FRAME_WORK_READY,
            StartupMilestone.DEFERRED_CLIENTS_READY
        )
    }
}
```

- [ ] **Step 4: Add failing tests for operational convergence and estimated evidence**

```kotlin
@Test fun `operational is timestamped by final exact prerequisite`() {
    val timeline = StartupTimeline()
    timeline.record(StartupMilestone.PROCESS_STARTED, 1_000_000L)
    timeline.record(StartupMilestone.DEFERRED_CLIENTS_READY, 8_000_000L)
    timeline.record(StartupMilestone.DASHBOARD_READY, 3_000_000L)
    timeline.record(StartupMilestone.MAP_INITIALIZED, 6_000_000L)
    timeline.record(StartupMilestone.POST_FRAME_WORK_READY, 7_000_000L)
    timeline.record(StartupMilestone.FIRST_FRAME_PRESENTED, 5_000_000L)
    assertEquals(8_000_000L, timeline.snapshot().timestampNanos(StartupMilestone.OPERATIONAL))
}

@Test fun `estimated first frame does not make startup operational`() {
    val timeline = completeExceptForFirstFrame()
    timeline.record(StartupMilestone.FIRST_FRAME_PRESENTED_ESTIMATED, 5_000_000L)
    assertNull(timeline.snapshot().timestampNanos(StartupMilestone.OPERATIONAL))
}

private fun completeExceptForFirstFrame() = StartupTimeline().apply {
    record(StartupMilestone.PROCESS_STARTED, 1_000_000L)
    record(StartupMilestone.DASHBOARD_READY, 3_000_000L)
    record(StartupMilestone.MAP_INITIALIZED, 6_000_000L)
    record(StartupMilestone.POST_FRAME_WORK_READY, 7_000_000L)
    record(StartupMilestone.DEFERRED_CLIENTS_READY, 8_000_000L)
}
```

- [ ] **Step 5: Run focused tests and verify GREEN**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.core.diagnostics.performance.StartupTimelineTest --console=plain`

Expected: `BUILD SUCCESSFUL`.

- [ ] **Step 6: Commit the pure timeline**

```bash
git add app/src/main/java/com/ruben/launcherruby/core/diagnostics/performance/StartupTimeline.kt app/src/test/java/com/ruben/launcherruby/core/diagnostics/performance/StartupTimelineTest.kt
git commit -m "feat: add typed startup timeline"
```

### Task 2: Publish Real Android Startup Milestones

**Files:**
- Modify: `app/src/main/java/com/ruben/launcherruby/core/diagnostics/performance/PerfProbe.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/BlackBirdApplication.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt`
- Test: `app/src/test/java/com/ruben/launcherruby/core/diagnostics/performance/StartupTimelineTest.kt`

**Interfaces:**
- Consumes: `StartupTimeline.record` and lifecycle callbacks already owned by `PerfProbe`, Application and Home.
- Produces: `PerfProbe.startupMilestone(StartupMilestone)` and exact/fallback first-frame publication.

- [ ] **Step 1: Add a failing test for the public milestone adapter contract**

Add `StartupMilestoneNamesTest` proving every milestone has the stable report name expected by call sites:

```kotlin
@Test fun `milestone report names are stable`() {
    assertEquals("process_started", StartupMilestone.PROCESS_STARTED.reportName)
    assertEquals("first_frame_presented", StartupMilestone.FIRST_FRAME_PRESENTED.reportName)
    assertEquals("operational", StartupMilestone.OPERATIONAL.reportName)
}
```

- [ ] **Step 2: Run the focused test and verify RED**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.core.diagnostics.performance.StartupMilestoneNamesTest --console=plain`

Expected: compilation fails because `reportName` is missing.

- [ ] **Step 3: Add stable names and the PerfProbe adapter**

Give each enum value a lowercase `reportName`. In `PerfProbe`, own one timeline and record a legacy mark only when a typed milestone is newly accepted:

```kotlin
private val startupTimeline = StartupTimeline()

internal fun startupMilestone(milestone: StartupMilestone) {
    if (!ENABLED) return
    val now = SystemClock.elapsedRealtimeNanos()
    if (startupTimeline.record(milestone, now)) mark("startup.${milestone.reportName}")
}
```

Refactor `attachFrames` so the Home listener records exact evidence on its first callback with an `AtomicBoolean`. When API is below 24 or listener attachment throws, install a one-shot `doOnPreDraw` callback that records `FIRST_FRAME_PRESENTED_ESTIMATED`. Other activities retain their existing frame and lifecycle behavior.

- [ ] **Step 4: Wire semantic milestones at the authoritative boundaries**

Add calls at these exact points:

```kotlin
// BlackBirdApplication.onCreate, before the legacy App.onCreate.start mark
PerfProbe.startupMilestone(StartupMilestone.PROCESS_STARTED)

// BlackBirdApplication.startDeferredClientsAfterHomeFrame, after all start calls
PerfProbe.startupMilestone(StartupMilestone.DEFERRED_CLIENTS_READY)

// HomeActivity.onCreate, immediately after super
PerfProbe.startupMilestone(StartupMilestone.HOME_STARTED)

// HomeActivity, after initial shell configuration and before shell.ready legacy mark
PerfProbe.startupMilestone(StartupMilestone.DASHBOARD_READY)

// HomeActivity.initializePendingMapIfSafe, after map init/fallback completes
PerfProbe.startupMilestone(StartupMilestone.MAP_INITIALIZED)

// HomeActivity.runPostFirstFrameStartupIfSafe, after all deferred calls return
PerfProbe.startupMilestone(StartupMilestone.POST_FRAME_WORK_READY)
```

Move Home's `attachFrames` call before binding inflation after successful system-entry routing, so the listener is attached before the first Home frame. Remove the old later call.

- [ ] **Step 5: Run timeline tests and compile production code**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.core.diagnostics.performance.Startup*' compileDebugKotlin --console=plain`

Expected: `BUILD SUCCESSFUL`.

- [ ] **Step 6: Commit Android milestone publication**

```bash
git add app/src/main/java/com/ruben/launcherruby/core/diagnostics/performance/StartupTimeline.kt app/src/main/java/com/ruben/launcherruby/core/diagnostics/performance/PerfProbe.kt app/src/main/java/com/ruben/launcherruby/BlackBirdApplication.kt app/src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt app/src/test/java/com/ruben/launcherruby/core/diagnostics/performance/StartupMilestoneNamesTest.kt
git commit -m "feat: record structured startup milestones"
```

### Task 3: Structured Startup Report and Full Verification

**Files:**
- Modify: `app/src/main/java/com/ruben/launcherruby/core/diagnostics/performance/StartupTimeline.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/core/diagnostics/performance/PerfProbe.kt`
- Test: `app/src/test/java/com/ruben/launcherruby/core/diagnostics/performance/StartupTimelineReportTest.kt`

**Interfaces:**
- Consumes: immutable `StartupTimelineSnapshot` from Task 1.
- Produces: `StartupTimelineReport.lines(snapshot): List<String>` and a `STARTUP TIMELINE` report section.

- [ ] **Step 1: Write failing stable-format tests**

```kotlin
class StartupTimelineReportTest {
    @Test fun `complete report identifies exact frame and operational duration`() {
        val snapshot = completeTimeline().snapshot()
        val lines = StartupTimelineReport.lines(snapshot)
        assertTrue(lines.contains("firstFrameSource=exact"))
        assertTrue(lines.contains("operationalMs=7.0"))
        assertTrue(lines.contains("home_started=2.0ms"))
    }

    @Test fun `incomplete report exposes estimated frame and missing operational time`() {
        val timeline = StartupTimeline()
        timeline.record(StartupMilestone.PROCESS_STARTED, 1_000_000L)
        timeline.record(StartupMilestone.FIRST_FRAME_PRESENTED_ESTIMATED, 4_000_000L)
        val lines = StartupTimelineReport.lines(timeline.snapshot())
        assertTrue(lines.contains("firstFrameSource=estimated"))
        assertTrue(lines.contains("operationalMs=incomplete"))
        assertTrue(lines.contains("home_started=missing"))
    }

    private fun completeTimeline() = StartupTimeline().apply {
        record(StartupMilestone.PROCESS_STARTED, 1_000_000L)
        record(StartupMilestone.HOME_STARTED, 3_000_000L)
        record(StartupMilestone.DASHBOARD_READY, 4_000_000L)
        record(StartupMilestone.FIRST_FRAME_PRESENTED, 5_000_000L)
        record(StartupMilestone.MAP_INITIALIZED, 6_000_000L)
        record(StartupMilestone.POST_FRAME_WORK_READY, 7_000_000L)
        record(StartupMilestone.DEFERRED_CLIENTS_READY, 8_000_000L)
    }
}
```

- [ ] **Step 2: Run report tests and verify RED**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.core.diagnostics.performance.StartupTimelineReportTest --console=plain`

Expected: compilation fails because `StartupTimelineReport` does not exist.

- [ ] **Step 3: Implement deterministic report rows**

```kotlin
internal object StartupTimelineReport {
    fun lines(snapshot: StartupTimelineSnapshot): List<String> {
        val exact = snapshot.timestampNanos(StartupMilestone.FIRST_FRAME_PRESENTED) != null
        val estimated = snapshot.timestampNanos(StartupMilestone.FIRST_FRAME_PRESENTED_ESTIMATED) != null
        val source = when { exact -> "exact"; estimated -> "estimated"; else -> "missing" }
        val rows = StartupMilestone.entries
            .filterNot { it == StartupMilestone.OPERATIONAL }
            .map { milestone ->
                val elapsed = snapshot.elapsedMillis(milestone)
                "${milestone.reportName}=" + when {
                    snapshot.timestampNanos(milestone) == null -> "missing"
                    elapsed == null -> "n/a"
                    else -> String.format(java.util.Locale.US, "%.1fms", elapsed)
                }
            }
        val operational = snapshot.elapsedMillis(StartupMilestone.OPERATIONAL)
            ?.let { String.format(java.util.Locale.US, "%.1f", it) } ?: "incomplete"
        return listOf("firstFrameSource=$source", "operationalMs=$operational") + rows
    }
}
```

- [ ] **Step 4: Snapshot and append the structured section in PerfProbe**

Add `startupTimeline: StartupTimelineSnapshot` to `PerfProbe.Snapshot`, capture it in `stop`, and prepend:

```kotlin
private fun StringBuilder.appendStartupTimeline(snapshot: StartupTimelineSnapshot) {
    appendLine()
    appendLine("=== STARTUP TIMELINE ===")
    StartupTimelineReport.lines(snapshot).forEach(::appendLine)
}
```

Call `appendStartupTimeline(s.startupTimeline)` immediately before the legacy `appendStartup(s)` call.

- [ ] **Step 5: Verify focused and full behavior**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.core.diagnostics.performance.Startup*' --console=plain`

Expected: focused startup tests pass.

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest compileDebugKotlin --console=plain`

Expected: full unit suite and production compilation pass.

Run: `NO_COLOR=1 ./scripts/audit-code.sh quick`

Expected: no blocking findings.

Run: `git diff --check`

Expected: no output.

- [ ] **Step 6: Commit report integration**

```bash
git add app/src/main/java/com/ruben/launcherruby/core/diagnostics/performance/StartupTimeline.kt app/src/main/java/com/ruben/launcherruby/core/diagnostics/performance/PerfProbe.kt app/src/test/java/com/ruben/launcherruby/core/diagnostics/performance/StartupTimelineReportTest.kt
git commit -m "feat: report structured startup timeline"
```

- [ ] **Step 7: Completion audit**

Confirm the branch is clean, inspect `master..HEAD`, verify every milestone has exactly one authoritative production call site (except first-frame exact/fallback owned by `PerfProbe`), and confirm no `assemble` task or APK generation was run.
