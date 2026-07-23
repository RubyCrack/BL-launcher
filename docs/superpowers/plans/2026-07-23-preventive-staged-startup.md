# Preventive Staged Startup Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Protect Home's cold first frame, release post-frame work in bounded lifecycle-safe stages, stagger process clients, and export enough timing evidence for one later head-unit run.

**Architecture:** A pure map-aware gate and an Activity-scoped controller own Home stage progression. A separate process-scoped controller starts deferred clients in order. `HomeActivity` remains an Android adapter, while `PerfProbe` and `LauncherDiagnostics` expose typed stage evidence.

**Tech Stack:** Kotlin, Android Views/ViewBinding, Android lifecycle, `Handler`/`View.postOnAnimationDelayed`, JUnit 4, Gradle.

## Global Constraints

- Preserve Android 9 compatibility and the established XML/ViewBinding UI.
- Do not change dashboard visuals, profile routing, permission semantics, map lifecycle/fallback, auto-launch behavior or safety-critical CAN/MCU startup.
- Keep OEM `bindService` calls on the main thread.
- Wait at most 900 ms after map submission before secondary Home startup can proceed.
- Chain stage delays from the previous completion; never post independent timers that can catch up in a burst.
- Use 300 ms between Home secondary, permission and decorative stages.
- Use 150 ms between process-client attempts.
- Keep every sequence idempotent and lifecycle-safe.
- Add no dependency and perform no file IO on the startup hot path.
- Do not run an assemble task or generate an APK.

---

### Task 1: Cold-Resume Policy and Map-Aware Secondary Gate

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/ui/home/startup/HomeInitialResumePolicy.kt`
- Create: `app/src/main/java/com/ruben/launcherruby/ui/home/startup/HomeSecondaryStartupGate.kt`
- Test: `app/src/test/java/com/ruben/launcherruby/ui/home/startup/HomeInitialResumePolicyTest.kt`
- Test: `app/src/test/java/com/ruben/launcherruby/ui/home/startup/HomeSecondaryStartupGateTest.kt`

**Interfaces:**
- Produces: `HomeInitialResumePolicy.shouldApplyImmediately(startupSettled: Boolean): Boolean`
- Produces: `HomeSecondaryReleaseReason`
- Produces: `HomeSecondaryStartupGate.onEssentialsReady(): HomeSecondaryReleaseReason?`
- Produces: `HomeSecondaryStartupGate.onMapSignal(reason: HomeSecondaryReleaseReason): HomeSecondaryReleaseReason?`

- [ ] **Step 1: Write failing policy tests**

```kotlin
class HomeInitialResumePolicyTest {
    @Test fun `cold resume defers work until staged startup settles`() {
        assertFalse(HomeInitialResumePolicy.shouldApplyImmediately(startupSettled = false))
    }

    @Test fun `warm resume applies work immediately after startup settles`() {
        assertTrue(HomeInitialResumePolicy.shouldApplyImmediately(startupSettled = true))
    }
}

class HomeSecondaryStartupGateTest {
    @Test fun `map signal waits for essentials`() {
        val gate = HomeSecondaryStartupGate()
        assertNull(gate.onMapSignal(HomeSecondaryReleaseReason.MAP_CONFIGURED))
        assertEquals(
            HomeSecondaryReleaseReason.MAP_CONFIGURED,
            gate.onEssentialsReady()
        )
    }

    @Test fun `essentials wait for map signal`() {
        val gate = HomeSecondaryStartupGate()
        assertNull(gate.onEssentialsReady())
        assertEquals(
            HomeSecondaryReleaseReason.TIMEOUT,
            gate.onMapSignal(HomeSecondaryReleaseReason.TIMEOUT)
        )
    }

    @Test fun `first map signal wins and release happens once`() {
        val gate = HomeSecondaryStartupGate()
        gate.onMapSignal(HomeSecondaryReleaseReason.MAP_FAILED)
        gate.onMapSignal(HomeSecondaryReleaseReason.TIMEOUT)
        assertEquals(HomeSecondaryReleaseReason.MAP_FAILED, gate.onEssentialsReady())
        assertNull(gate.onMapSignal(HomeSecondaryReleaseReason.MAP_CONFIGURED))
        assertNull(gate.onEssentialsReady())
    }
}
```

- [ ] **Step 2: Run tests and verify RED**

Run:

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest \
  --tests 'com.ruben.launcherruby.ui.home.startup.HomeInitialResumePolicyTest' \
  --tests 'com.ruben.launcherruby.ui.home.startup.HomeSecondaryStartupGateTest' \
  --console=plain
```

Expected: compilation fails because the policy and gate do not exist.

- [ ] **Step 3: Implement the pure policy and gate**

```kotlin
internal object HomeInitialResumePolicy {
    fun shouldApplyImmediately(startupSettled: Boolean): Boolean = startupSettled
}

internal enum class HomeSecondaryReleaseReason(val reportName: String) {
    MAP_CONFIGURED("map_configured"),
    MAP_UNAVAILABLE("map_unavailable"),
    MAP_FAILED("map_failed"),
    TIMEOUT("timeout")
}

internal class HomeSecondaryStartupGate {
    private var essentialsReady = false
    private var pendingReason: HomeSecondaryReleaseReason? = null
    private var released = false

    @Synchronized
    fun onEssentialsReady(): HomeSecondaryReleaseReason? {
        essentialsReady = true
        return releaseIfReady()
    }

    @Synchronized
    fun onMapSignal(reason: HomeSecondaryReleaseReason): HomeSecondaryReleaseReason? {
        if (released) return null
        if (pendingReason == null) pendingReason = reason
        return releaseIfReady()
    }

    private fun releaseIfReady(): HomeSecondaryReleaseReason? {
        if (released || !essentialsReady) return null
        val reason = pendingReason ?: return null
        released = true
        return reason
    }
}
```

- [ ] **Step 4: Run focused tests and verify GREEN**

Run the Step 2 command. Expected: all tests pass.

- [ ] **Step 5: Commit**

```bash
git add \
  app/src/main/java/com/ruben/launcherruby/ui/home/startup/HomeInitialResumePolicy.kt \
  app/src/main/java/com/ruben/launcherruby/ui/home/startup/HomeSecondaryStartupGate.kt \
  app/src/test/java/com/ruben/launcherruby/ui/home/startup/HomeInitialResumePolicyTest.kt \
  app/src/test/java/com/ruben/launcherruby/ui/home/startup/HomeSecondaryStartupGateTest.kt
git commit -m "feat: define staged home startup policies"
```

### Task 2: Lifecycle-Safe Home Stage Controller

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/ui/home/startup/HomeStagedStartupController.kt`
- Test: `app/src/test/java/com/ruben/launcherruby/ui/home/startup/HomeStagedStartupControllerTest.kt`

**Interfaces:**
- Consumes: `HomeSecondaryStartupGate`, `HomeSecondaryReleaseReason`
- Produces: `HomeStartupScheduler`
- Produces: `HomeStartupStage`
- Produces: `HomeStagedStartupController.onStarted()`, `onResumed()`, `onPaused()`, `onStopped()`, `onDestroyed()`, `onMapSubmitted()`, `onMapSignal(reason)`, `isSettled`

- [ ] **Step 1: Write a deterministic fake scheduler and failing controller tests**

```kotlin
private class FakeHomeStartupScheduler : HomeStartupScheduler {
    data class Scheduled(val runnable: Runnable, val delayMs: Long)
    val tasks = mutableListOf<Scheduled>()
    private var clockMs = 0L

    override fun postOnAnimation(runnable: Runnable, delayMs: Long) {
        tasks += Scheduled(runnable, delayMs)
    }

    override fun remove(runnable: Runnable) {
        tasks.removeAll { it.runnable === runnable }
    }

    override fun nowMs(): Long = clockMs

    fun runNext(delayMs: Long) {
        val index = tasks.indexOfFirst { it.delayMs == delayMs }
        check(index >= 0) { "No task with delay $delayMs; tasks=$tasks" }
        val task = tasks.removeAt(index)
        clockMs += task.delayMs
        task.runnable.run()
    }
}

class HomeStagedStartupControllerTest {
    @Test fun `runs stages in order with chained delays`() {
        val scheduler = FakeHomeStartupScheduler()
        val events = mutableListOf<String>()
        val controller = controller(scheduler, events)

        controller.onStarted()
        controller.onMapSubmitted()
        controller.onMapSignal(HomeSecondaryReleaseReason.MAP_CONFIGURED)
        scheduler.runNext(0)
        scheduler.runNext(0)
        scheduler.runNext(300)
        scheduler.runNext(300)

        assertEquals(
            listOf("essentials", "secondary:map_configured", "permissions", "decorative", "complete"),
            events
        )
        assertTrue(controller.isSettled)
    }

    @Test fun `timeout releases secondary once and late map callback is ignored`() {
        val scheduler = FakeHomeStartupScheduler()
        val events = mutableListOf<String>()
        val controller = controller(scheduler, events)

        controller.onStarted()
        controller.onMapSubmitted()
        scheduler.runNext(0)
        scheduler.runNext(900)
        scheduler.runNext(0)
        controller.onMapSignal(HomeSecondaryReleaseReason.MAP_CONFIGURED)

        assertEquals(1, events.count { it.startsWith("secondary:") })
        assertTrue(events.contains("secondary:timeout"))
    }

    @Test fun `stop cancels callbacks and start rearms only pending stage`() {
        val scheduler = FakeHomeStartupScheduler()
        val events = mutableListOf<String>()
        val controller = controller(scheduler, events)

        controller.onStarted()
        controller.onMapSubmitted()
        controller.onStopped()
        assertTrue(scheduler.tasks.isEmpty())

        controller.onStarted()
        scheduler.runNext(0)
        assertEquals(listOf("essentials"), events)
    }

    @Test fun `pause and resume preserve remaining chained delay`() {
        val scheduler = FakeHomeStartupScheduler()
        val events = mutableListOf<String>()
        val controller = controller(scheduler, events)

        controller.onStarted()
        controller.onResumed()
        controller.onMapSubmitted()
        controller.onMapSignal(HomeSecondaryReleaseReason.MAP_CONFIGURED)
        scheduler.runNext(0)
        scheduler.runNext(0)
        controller.onPaused()
        assertTrue(scheduler.tasks.isEmpty())

        controller.onResumed()
        assertEquals(300L, scheduler.tasks.single().delayMs)
        scheduler.runNext(300)
        assertTrue(events.contains("permissions"))
    }

    @Test fun `destroy prevents pending callbacks`() {
        val scheduler = FakeHomeStartupScheduler()
        val events = mutableListOf<String>()
        val controller = controller(scheduler, events)

        controller.onStarted()
        controller.onMapSubmitted()
        controller.onDestroyed()

        assertTrue(scheduler.tasks.isEmpty())
        assertTrue(events.isEmpty())
    }

    @Test fun `stage failure is reported and later stages continue`() {
        val scheduler = FakeHomeStartupScheduler()
        val events = mutableListOf<String>()
        val failures = mutableListOf<HomeStartupStage>()
        val controller = controller(
            scheduler,
            events,
            runEssentials = { throw IllegalStateException("test") },
            onStageFailed = { stage, _ -> failures += stage }
        )

        controller.onStarted()
        controller.onMapSubmitted()
        controller.onMapSignal(HomeSecondaryReleaseReason.MAP_UNAVAILABLE)
        scheduler.runNext(0)
        scheduler.runNext(0)

        assertEquals(listOf(HomeStartupStage.ESSENTIALS), failures)
        assertTrue(events.contains("secondary:map_unavailable"))
    }

    private fun controller(
        scheduler: FakeHomeStartupScheduler,
        events: MutableList<String>,
        runEssentials: () -> Unit = { events += "essentials" },
        onStageFailed: (HomeStartupStage, Throwable) -> Unit = { _, _ -> }
    ) = HomeStagedStartupController(
        scheduler = scheduler,
        canRun = { true },
        runEssentials = runEssentials,
        runSecondary = { events += "secondary:${it.reportName}" },
        runPermissions = { events += "permissions" },
        runDecorative = { events += "decorative" },
        onStageFailed = onStageFailed,
        onCompleted = { events += "complete" }
    )
}
```

- [ ] **Step 2: Run the focused test and verify RED**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest \
  --tests 'com.ruben.launcherruby.ui.home.startup.HomeStagedStartupControllerTest' \
  --console=plain
```

Expected: compilation fails because controller types do not exist.

- [ ] **Step 3: Implement scheduler boundary and staged controller**

```kotlin
internal interface HomeStartupScheduler {
    fun postOnAnimation(runnable: Runnable, delayMs: Long = 0L)
    fun remove(runnable: Runnable)
    fun nowMs(): Long
}

internal enum class HomeStartupStage {
    ESSENTIALS,
    SECONDARY,
    PERMISSIONS,
    DECORATIVE
}

internal class HomeStagedStartupController(
    private val scheduler: HomeStartupScheduler,
    private val canRun: () -> Boolean,
    private val runEssentials: () -> Unit,
    private val runSecondary: (HomeSecondaryReleaseReason) -> Unit,
    private val runPermissions: () -> Unit,
    private val runDecorative: () -> Unit,
    private val onStageFailed: (HomeStartupStage, Throwable) -> Unit,
    private val onCompleted: () -> Unit
) {
    private enum class Pending { NONE, ESSENTIALS, WAITING_MAP, SECONDARY, PERMISSIONS, DECORATIVE, COMPLETE }

    private val gate = HomeSecondaryStartupGate()
    private var pending = Pending.NONE
    private var active = false
    private var destroyed = false
    private var releaseReason: HomeSecondaryReleaseReason? = null
    private var stagePosted = false
    private var stageNotBeforeMs = 0L
    private var timeoutPosted = false
    private var mapDeadlineMs: Long? = null
    private var mapSignalReceived = false

    val isSettled: Boolean get() = pending == Pending.COMPLETE

    private val timeoutRunnable = Runnable {
        timeoutPosted = false
        onMapSignal(HomeSecondaryReleaseReason.TIMEOUT)
    }
    private val essentialsRunnable = Runnable {
        stagePosted = false
        stageNotBeforeMs = 0L
        if (!canExecute()) return@Runnable
        runStage(HomeStartupStage.ESSENTIALS, runEssentials)
        val reason = gate.onEssentialsReady()
        if (reason == null) {
            pending = Pending.WAITING_MAP
        } else {
            releaseReason = reason
            pending = Pending.SECONDARY
            schedulePending()
        }
    }
    private val secondaryRunnable = Runnable {
        stagePosted = false
        stageNotBeforeMs = 0L
        if (!canExecute()) return@Runnable
        val reason = requireNotNull(releaseReason)
        runStage(HomeStartupStage.SECONDARY) { runSecondary(reason) }
        pending = Pending.PERMISSIONS
        schedulePending(STAGE_DELAY_MS)
    }
    private val permissionRunnable = Runnable {
        stagePosted = false
        stageNotBeforeMs = 0L
        if (!canExecute()) return@Runnable
        runStage(HomeStartupStage.PERMISSIONS, runPermissions)
        pending = Pending.DECORATIVE
        schedulePending(STAGE_DELAY_MS)
    }
    private val decorativeRunnable = Runnable {
        stagePosted = false
        stageNotBeforeMs = 0L
        if (!canExecute()) return@Runnable
        runStage(HomeStartupStage.DECORATIVE, runDecorative)
        pending = Pending.COMPLETE
        onCompleted()
    }

    fun onStarted() {
        if (destroyed) return
        active = true
        scheduleTimeoutIfNeeded()
        schedulePending()
    }

    fun onResumed() {
        if (destroyed) return
        active = true
        scheduleTimeoutIfNeeded()
        schedulePending()
    }

    fun onPaused() {
        active = false
        removeCallbacks()
    }

    fun onStopped() {
        active = false
        removeCallbacks()
    }

    fun onDestroyed() {
        destroyed = true
        active = false
        removeCallbacks()
    }

    fun onMapSubmitted() {
        if (destroyed || pending != Pending.NONE) return
        pending = Pending.ESSENTIALS
        mapDeadlineMs = scheduler.nowMs() + MAP_TIMEOUT_MS
        scheduleTimeoutIfNeeded()
        schedulePending()
    }

    fun onMapSignal(reason: HomeSecondaryReleaseReason) {
        if (destroyed || pending == Pending.COMPLETE) return
        mapSignalReceived = true
        scheduler.remove(timeoutRunnable)
        timeoutPosted = false
        val released = gate.onMapSignal(reason) ?: return
        releaseReason = released
        pending = Pending.SECONDARY
        schedulePending()
    }

    private fun scheduleTimeoutIfNeeded() {
        if (!active || destroyed || mapSignalReceived || timeoutPosted) return
        val deadline = mapDeadlineMs ?: return
        val remainingMs = (deadline - scheduler.nowMs()).coerceAtLeast(0L)
        timeoutPosted = true
        scheduler.postOnAnimation(timeoutRunnable, remainingMs)
    }

    private fun schedulePending(delayMs: Long? = null) {
        if (!active || destroyed || stagePosted) return
        if (delayMs != null) {
            stageNotBeforeMs = scheduler.nowMs() + delayMs
        }
        val runnable = when (pending) {
            Pending.ESSENTIALS -> essentialsRunnable
            Pending.SECONDARY -> secondaryRunnable
            Pending.PERMISSIONS -> permissionRunnable
            Pending.DECORATIVE -> decorativeRunnable
            else -> return
        }
        stagePosted = true
        val remainingMs = (stageNotBeforeMs - scheduler.nowMs()).coerceAtLeast(0L)
        scheduler.postOnAnimation(runnable, remainingMs)
    }

    private fun canExecute(): Boolean {
        if (active && !destroyed && canRun()) return true
        return false
    }

    private inline fun runStage(stage: HomeStartupStage, block: () -> Unit) {
        runCatching(block).onFailure { onStageFailed(stage, it) }
    }

    private fun removeCallbacks() {
        scheduler.remove(timeoutRunnable)
        scheduler.remove(essentialsRunnable)
        scheduler.remove(secondaryRunnable)
        scheduler.remove(permissionRunnable)
        scheduler.remove(decorativeRunnable)
        stagePosted = false
        timeoutPosted = false
    }

    private companion object {
        const val MAP_TIMEOUT_MS = 900L
        const val STAGE_DELAY_MS = 300L
    }
}
```

- [ ] **Step 4: Run focused tests and verify GREEN**

Run the Step 2 command. Expected: all controller tests pass.

- [ ] **Step 5: Commit**

```bash
git add \
  app/src/main/java/com/ruben/launcherruby/ui/home/startup/HomeStagedStartupController.kt \
  app/src/test/java/com/ruben/launcherruby/ui/home/startup/HomeStagedStartupControllerTest.kt
git commit -m "feat: coordinate staged home startup"
```

### Task 3: Ordered Process Client Startup

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/core/startup/DeferredClientStartupController.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/BlackBirdApplication.kt`
- Test: `app/src/test/java/com/ruben/launcherruby/core/startup/DeferredClientStartupControllerTest.kt`

**Interfaces:**
- Consumes: `DeferredStartupGate`
- Produces: `DeferredClientStep`
- Produces: `DeferredClientStartupController.start()`

- [ ] **Step 1: Write failing ordering, failure and concurrency tests**

```kotlin
class DeferredClientStartupControllerTest {
    @Test fun `clients run once in declared order with spacing`() {
        val scheduled = mutableListOf<Pair<Runnable, Long>>()
        val executed = mutableListOf<DeferredClientStep>()
        var completed = 0
        val controller = DeferredClientStartupController(
            schedule = { task, delay -> scheduled += task to delay },
            execute = executed::add,
            onMark = {},
            onCompleted = { completed++ }
        )

        assertTrue(controller.start())
        assertFalse(controller.start())
        while (scheduled.isNotEmpty()) {
            val (task, delay) = scheduled.removeAt(0)
            assertEquals(if (executed.isEmpty()) 0L else 150L, delay)
            task.run()
        }

        assertEquals(DeferredClientStep.values().toList(), executed)
        assertEquals(1, completed)
    }

    @Test fun `failed client does not prevent later clients`() {
        val scheduled = ArrayDeque<Runnable>()
        val executed = mutableListOf<DeferredClientStep>()
        val failures = mutableListOf<DeferredClientStep>()
        val controller = DeferredClientStartupController(
            schedule = { task, _ -> scheduled.add(task) },
            execute = { step ->
                executed += step
                if (step == DeferredClientStep.MEDIA_SOURCE) error("test")
            },
            onMark = { step, event ->
                if (event.startsWith("failed:")) failures += step
            },
            onCompleted = {}
        )

        controller.start()
        while (scheduled.isNotEmpty()) scheduled.removeFirst().run()

        assertEquals(DeferredClientStep.values().toList(), executed)
        assertEquals(listOf(DeferredClientStep.MEDIA_SOURCE), failures)
    }

    @Test fun `concurrent starts have one winner`() {
        val controller = DeferredClientStartupController(
            schedule = { _, _ -> },
            execute = {},
            onMark = { _, _ -> },
            onCompleted = {}
        )
        val winners = AtomicInteger()
        val pool = Executors.newFixedThreadPool(16)
        val start = CountDownLatch(1)
        val done = CountDownLatch(16)
        repeat(16) {
            pool.execute {
                start.await()
                if (controller.start()) winners.incrementAndGet()
                done.countDown()
            }
        }
        start.countDown()
        assertTrue(done.await(5, TimeUnit.SECONDS))
        pool.shutdownNow()
        assertEquals(1, winners.get())
    }
}
```

- [ ] **Step 2: Run the focused test and verify RED**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest \
  --tests 'com.ruben.launcherruby.core.startup.DeferredClientStartupControllerTest' \
  --console=plain
```

Expected: compilation fails because the controller does not exist.

- [ ] **Step 3: Implement the ordered controller**

```kotlin
enum class DeferredClientStep(val reportName: String) {
    APP_REGISTRY("app_registry"),
    MEDIA_SOURCE("media_source"),
    RADIO("radio"),
    BLUETOOTH("bluetooth"),
    SYSTEM("system")
}

class DeferredClientStartupController(
    private val gate: DeferredStartupGate = DeferredStartupGate(),
    private val schedule: (Runnable, Long) -> Unit,
    private val execute: (DeferredClientStep) -> Unit,
    private val onMark: (DeferredClientStep, String) -> Unit,
    private val onCompleted: () -> Unit
) {
    private var nextIndex = 0
    private val nextRunnable = object : Runnable {
        override fun run() {
            val step = DeferredClientStep.values().getOrNull(nextIndex) ?: return
            onMark(step, "start")
            runCatching { execute(step) }
                .onSuccess { onMark(step, "end") }
                .onFailure { onMark(step, "failed:${it.javaClass.simpleName}") }
            nextIndex++
            if (nextIndex == DeferredClientStep.values().size) {
                onCompleted()
            } else {
                schedule(this, CLIENT_DELAY_MS)
            }
        }
    }

    fun start(): Boolean {
        if (!gate.tryRelease()) return false
        schedule(nextRunnable, 0L)
        return true
    }

    private companion object {
        const val CLIENT_DELAY_MS = 150L
    }
}
```

- [ ] **Step 4: Adapt `BlackBirdApplication`**

Replace the all-at-once implementation with:

```kotlin
private val mainHandler = Handler(Looper.getMainLooper())
private val deferredClients by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
    DeferredClientStartupController(
        schedule = { task, delayMs -> mainHandler.postDelayed(task, delayMs) },
        execute = { step ->
            when (step) {
                DeferredClientStep.APP_REGISTRY -> AppRegistryManager.prewarm(this)
                DeferredClientStep.MEDIA_SOURCE -> JancarMediaSourceClient.start(this)
                DeferredClientStep.RADIO -> JancarRadioClient.start(this)
                DeferredClientStep.BLUETOOTH -> JancarBluetoothClient.start(this)
                DeferredClientStep.SYSTEM -> JancarSystemClient.start(this)
            }
        },
        onMark = { step, event ->
            PerfProbe.mark("App.deferredClient.${step.reportName}.$event")
        },
        onCompleted = {
            PerfProbe.startupMilestone(StartupMilestone.DEFERRED_CLIENTS_READY)
            PerfProbe.mark("App.deferredClients.end")
        }
    )
}

fun startDeferredClientsAfterHomeFrame() {
    if (deferredClients.start()) {
        PerfProbe.mark("App.deferredClients.start")
    }
}
```

Remove the old Application-owned `DeferredStartupGate` field and direct client
calls. Safety-critical clients in `onCreate()` remain untouched.

- [ ] **Step 5: Run focused tests and compile**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew \
  testDebugUnitTest \
  --tests 'com.ruben.launcherruby.core.startup.DeferredClientStartupControllerTest' \
  compileDebugKotlin \
  --console=plain
```

Expected: tests and compilation pass.

- [ ] **Step 6: Commit**

```bash
git add \
  app/src/main/java/com/ruben/launcherruby/core/startup/DeferredClientStartupController.kt \
  app/src/main/java/com/ruben/launcherruby/BlackBirdApplication.kt \
  app/src/test/java/com/ruben/launcherruby/core/startup/DeferredClientStartupControllerTest.kt
git commit -m "feat: stagger deferred application clients"
```

### Task 4: Exportable Stage Diagnostics

**Files:**
- Modify: `app/src/main/java/com/ruben/launcherruby/core/diagnostics/performance/StartupTimeline.kt`
- Create: `app/src/main/java/com/ruben/launcherruby/core/diagnostics/performance/StartupStageMarkReport.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/core/diagnostics/performance/PerformanceReportPolicy.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/core/diagnostics/performance/PerfProbe.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/core/diagnostics/LauncherDiagnostics.kt`
- Modify: `app/src/test/java/com/ruben/launcherruby/core/diagnostics/performance/StartupTimelineTest.kt`
- Modify: `app/src/test/java/com/ruben/launcherruby/core/diagnostics/performance/PerformanceReportPolicyTest.kt`
- Test: `app/src/test/java/com/ruben/launcherruby/core/diagnostics/performance/StartupStageMarkReportTest.kt`

**Interfaces:**
- Produces milestones `HOME_ESSENTIALS_READY`, `SECONDARY_STARTUP_RELEASED`, `PERMISSION_FLOW_READY`, `DECORATIVE_STARTUP_READY`
- Produces `PerfProbe.startupTimelineLines(): List<String>`
- Produces `PerfProbe.startupStageMarkLines(): List<String>`
- Produces `PerfProbe.startupFrameSummaryLines(): List<String>`

- [ ] **Step 1: Write failing timeline and mark-report tests**

```kotlin
@Test fun `stage milestones are reported explicitly`() {
    val timeline = StartupTimeline()
    timeline.record(StartupMilestone.PROCESS_STARTED, 1_000_000L)
    timeline.record(StartupMilestone.HOME_ESSENTIALS_READY, 4_000_000L)

    val lines = StartupTimelineReport.lines(timeline.snapshot())

    assertTrue(lines.contains("home_essentials_ready=3.0ms"))
    assertTrue(lines.contains("secondary_startup_released=missing"))
    assertTrue(lines.contains("permission_flow_ready=missing"))
    assertTrue(lines.contains("decorative_startup_ready=missing"))
}

class StartupStageMarkReportTest {
    @Test fun `keeps only startup stage marks and reports bounded frame deltas`() {
        val lines = StartupStageMarkReport.lines(
            originNanos = 1_000_000L,
            marks = listOf(
                StartupStageMark("unrelated", 2_000_000L, 0, 0),
                StartupStageMark("Home.startup.essentials.start", 3_000_000L, 1, 1),
                StartupStageMark("App.deferredClient.radio.end", 5_000_000L, 3, 2)
            )
        )

        assertEquals(2, lines.size)
        assertTrue(lines.first().contains("Home.startup.essentials.start"))
        assertTrue(lines.last().contains("framesOver33Delta=1"))
    }

    @Test fun `formats bounded automatic startup frame summary`() {
        val lines = StartupFrameSummaryReport.lines(
            StartupFrameSummary(
                total = 12,
                over16 = 4,
                over33 = 2,
                over100 = 1,
                worstNanos = 125_000_000L
            )
        )

        assertEquals(
            listOf("total=12 over16=4 over33=2 over100=1 worstMs=125.0"),
            lines
        )
    }

    @Test fun `frame capture stops only after home and clients settle`() {
        assertFalse(
            StartupFrameCapturePolicy.shouldStop(
                postFrameReady = true,
                deferredClientsReady = false
            )
        )
        assertTrue(
            StartupFrameCapturePolicy.shouldStop(
                postFrameReady = true,
                deferredClientsReady = true
            )
        )
    }
}

@Test fun `startup stage capture keeps frame listener active without manual session`() {
    assertTrue(
        PerformanceReportPolicy.shouldCaptureFrame(
            perfActive = false,
            fpsActive = false,
            startupMapActive = false,
            startupStageActive = true
        )
    )
}
```

- [ ] **Step 2: Run focused diagnostics tests and verify RED**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest \
  --tests 'com.ruben.launcherruby.core.diagnostics.performance.StartupTimelineTest' \
  --tests 'com.ruben.launcherruby.core.diagnostics.performance.StartupStageMarkReportTest' \
  --tests 'com.ruben.launcherruby.core.diagnostics.performance.PerformanceReportPolicyTest' \
  --console=plain
```

Expected: compilation fails on the new milestones and report types.

- [ ] **Step 3: Add milestones and pure mark report**

Add the milestones before `POST_FRAME_WORK_READY`:

```kotlin
HOME_ESSENTIALS_READY("home_essentials_ready"),
SECONDARY_STARTUP_RELEASED("secondary_startup_released"),
PERMISSION_FLOW_READY("permission_flow_ready"),
DECORATIVE_STARTUP_READY("decorative_startup_ready"),
```

Create:

```kotlin
internal data class StartupStageMark(
    val name: String,
    val nanos: Long,
    val frameOver16: Long,
    val frameOver33: Long
)

internal data class StartupFrameSummary(
    val total: Long,
    val over16: Long,
    val over33: Long,
    val over100: Long,
    val worstNanos: Long
)

internal object StartupStageMarkReport {
    private val prefixes = listOf("Home.startup.", "App.deferredClient.")

    fun lines(originNanos: Long?, marks: List<StartupStageMark>): List<String> {
        val filtered = marks.filter { mark -> prefixes.any(mark.name::startsWith) }
        var previous: StartupStageMark? = null
        return filtered.map { mark ->
            val elapsedMs = originNanos?.let { (mark.nanos - it).coerceAtLeast(0L) / 1_000_000.0 }
            val over16 = previous?.let { mark.frameOver16 - it.frameOver16 } ?: 0L
            val over33 = previous?.let { mark.frameOver33 - it.frameOver33 } ?: 0L
            previous = mark
            "name=${mark.name} elapsedMs=${elapsedMs?.let { String.format(Locale.US, "%.1f", it) } ?: "n/a"} " +
                "framesOver16Delta=$over16 framesOver33Delta=$over33"
        }
    }
}

internal object StartupFrameSummaryReport {
    fun lines(summary: StartupFrameSummary): List<String> = listOf(
        "total=${summary.total} over16=${summary.over16} over33=${summary.over33} " +
            "over100=${summary.over100} " +
            "worstMs=${String.format(Locale.US, "%.1f", summary.worstNanos / 1_000_000.0)}"
    )
}

internal object StartupFrameCapturePolicy {
    fun shouldStop(postFrameReady: Boolean, deferredClientsReady: Boolean): Boolean =
        postFrameReady && deferredClientsReady
}
```

- [ ] **Step 4: Capture startup-stage frames independently of manual sessions**

Extend `PerformanceReportPolicy.shouldCaptureFrame` with
`startupStageActive: Boolean = false` and include it in the OR decision.

In `PerfProbe`, add:

```kotlin
@Volatile private var startupStageFrameCaptureActive = true
@Volatile private var startupStageFrameStopRequested = false
@Volatile private var startupStageFrameTotal = 0L
@Volatile private var startupStageFrameOver16 = 0L
@Volatile private var startupStageFrameOver33 = 0L
@Volatile private var startupStageFrameOver100 = 0L
@Volatile private var startupStageFrameWorstNs = 0L
```

Pass `label == HOME_ACTIVITY_LABEL` from the frame listener to
`recordFrame(metrics, isHomeFrame)`. Capture the dedicated counters whenever
`isHomeFrame && startupStageFrameCaptureActive`, even if Performance, FPS and
map sampling are inactive:

```kotlin
private fun recordFrame(metrics: FrameMetrics, isHomeFrame: Boolean) {
    val perfActive = active
    val fpsActive = FrameMetricsLogger.isActive
    val startupMapActive = startupMapTrace.isCapturing()
    val startupStageActive = isHomeFrame && startupStageFrameCaptureActive
    if (!PerformanceReportPolicy.shouldCaptureFrame(
            perfActive,
            fpsActive,
            startupMapActive,
            startupStageActive
        )
    ) return

    val ns = metrics.getMetric(FrameMetrics.TOTAL_DURATION)
    if (startupStageActive) {
        startupStageFrameTotal++
        if (ns > 16_700_000L) startupStageFrameOver16++
        if (ns > 33_300_000L) startupStageFrameOver33++
        if (ns > 100_000_000L) startupStageFrameOver100++
        if (ns > startupStageFrameWorstNs) startupStageFrameWorstNs = ns
        if (startupStageFrameStopRequested) startupStageFrameCaptureActive = false
    }
    // Preserve existing map, Performance and FPS branches unchanged.
}
```

After every recorded startup milestone, request capture stop only when both
`POST_FRAME_WORK_READY` and `DEFERRED_CLIENTS_READY` are present:

```kotlin
private fun requestStartupFrameStopIfSettled() {
    val snapshot = startupTimeline.snapshot()
    if (StartupFrameCapturePolicy.shouldStop(
            postFrameReady =
                snapshot.timestampNanos(StartupMilestone.POST_FRAME_WORK_READY) != null,
            deferredClientsReady =
                snapshot.timestampNanos(StartupMilestone.DEFERRED_CLIENTS_READY) != null
        )
    ) {
        startupStageFrameStopRequested = true
    }
}
```

Call it from `startupMilestone()` after a successful record. The next delivered
Home frame is still counted, so both the decorative completion and final
deferred-client attempt are represented.

Extend `Mark` and `mark()` without changing the legacy manual-session fields:

```kotlin
private class Mark(
    val name: String,
    val nanos: Long,
    val over16: Long,
    val over33: Long,
    val startupOver16: Long,
    val startupOver33: Long
)

marks.add(
    Mark(
        name,
        SystemClock.elapsedRealtimeNanos(),
        frameOver16,
        frameOver33,
        startupStageFrameOver16,
        startupStageFrameOver33
    )
)
```

Use `startupOver16` and `startupOver33` when building `StartupStageMark`; keep
`appendStartup()` on `over16` and `over33` so manual reports remain compatible.

- [ ] **Step 5: Expose immutable lines from `PerfProbe` and `LauncherDiagnostics`**

Add:

```kotlin
internal fun startupTimelineLines(): List<String> =
    StartupTimelineReport.lines(startupTimeline.snapshot())

internal fun startupStageMarkLines(): List<String> {
    val origin = startupTimeline.snapshot().timestampNanos(StartupMilestone.PROCESS_STARTED)
    val snapshot = synchronized(marks) {
        marks.map {
            StartupStageMark(it.name, it.nanos, it.startupOver16, it.startupOver33)
        }
    }
    return StartupStageMarkReport.lines(origin, snapshot)
}

internal fun startupFrameSummaryLines(): List<String> =
    StartupFrameSummaryReport.lines(
        StartupFrameSummary(
            total = startupStageFrameTotal,
            over16 = startupStageFrameOver16,
            over33 = startupStageFrameOver33,
            over100 = startupStageFrameOver100,
            worstNanos = startupStageFrameWorstNs
        )
    )
```

Add to `LauncherDiagnostics` immediately before `[startup_map_trace]`:

```kotlin
appendLine("[startup_timeline]")
PerfProbe.startupTimelineLines().forEach(::appendLine)
appendLine()
appendLine("[startup_stage_marks]")
PerfProbe.startupStageMarkLines().forEach(::appendLine)
appendLine()
appendLine("[startup_frame_summary]")
PerfProbe.startupFrameSummaryLines().forEach(::appendLine)
appendLine()
```

- [ ] **Step 6: Run focused tests and compile**

Run the Step 2 command followed by:

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew compileDebugKotlin --console=plain
```

Expected: tests and compilation pass.

- [ ] **Step 7: Commit**

```bash
git add \
  app/src/main/java/com/ruben/launcherruby/core/diagnostics/performance/StartupTimeline.kt \
  app/src/main/java/com/ruben/launcherruby/core/diagnostics/performance/StartupStageMarkReport.kt \
  app/src/main/java/com/ruben/launcherruby/core/diagnostics/performance/PerformanceReportPolicy.kt \
  app/src/main/java/com/ruben/launcherruby/core/diagnostics/performance/PerfProbe.kt \
  app/src/main/java/com/ruben/launcherruby/core/diagnostics/LauncherDiagnostics.kt \
  app/src/test/java/com/ruben/launcherruby/core/diagnostics/performance/StartupTimelineTest.kt \
  app/src/test/java/com/ruben/launcherruby/core/diagnostics/performance/PerformanceReportPolicyTest.kt \
  app/src/test/java/com/ruben/launcherruby/core/diagnostics/performance/StartupStageMarkReportTest.kt
git commit -m "feat: export staged startup diagnostics"
```

### Task 5: Integrate the Staged Sequence into Home

**Files:**
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt`
- Create: `app/src/main/java/com/ruben/launcherruby/ui/home/startup/HomeStartupPhasePolicy.kt`
- Delete if unreferenced: `app/src/main/java/com/ruben/launcherruby/ui/home/startup/HomePostFrameStartupGate.kt`
- Delete if unreferenced: `app/src/test/java/com/ruben/launcherruby/ui/home/startup/HomePostFrameStartupGateTest.kt`
- Test: `app/src/test/java/com/ruben/launcherruby/ui/home/startup/HomeStartupPhasePolicyTest.kt`

**Interfaces:**
- Consumes all Task 1, Task 2 and Task 4 types.
- Produces a pure phase mapping from `StartupMapPhase` to `HomeSecondaryReleaseReason?`.

- [ ] **Step 1: Write the failing map-phase mapping test**

```kotlin
class HomeStartupPhasePolicyTest {
    @Test fun `only terminal map startup states release secondary work`() {
        assertEquals(
            HomeSecondaryReleaseReason.MAP_CONFIGURED,
            HomeStartupPhasePolicy.releaseReason(StartupMapPhase.MAP_READY_CONFIGURED)
        )
        assertEquals(
            HomeSecondaryReleaseReason.MAP_UNAVAILABLE,
            HomeStartupPhasePolicy.releaseReason(StartupMapPhase.UNAVAILABLE)
        )
        assertEquals(
            HomeSecondaryReleaseReason.MAP_FAILED,
            HomeStartupPhasePolicy.releaseReason(StartupMapPhase.FAILED)
        )
        assertNull(HomeStartupPhasePolicy.releaseReason(StartupMapPhase.INFLATE_START))
        assertNull(HomeStartupPhasePolicy.releaseReason(StartupMapPhase.MAP_LOADED))
    }
}
```

- [ ] **Step 2: Run the mapping test and verify RED**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest \
  --tests 'com.ruben.launcherruby.ui.home.startup.HomeStartupPhasePolicyTest' \
  --console=plain
```

Expected: compilation fails because the policy does not exist.

- [ ] **Step 3: Implement the phase policy**

```kotlin
internal object HomeStartupPhasePolicy {
    fun releaseReason(phase: StartupMapPhase): HomeSecondaryReleaseReason? = when (phase) {
        StartupMapPhase.MAP_READY_CONFIGURED -> HomeSecondaryReleaseReason.MAP_CONFIGURED
        StartupMapPhase.UNAVAILABLE -> HomeSecondaryReleaseReason.MAP_UNAVAILABLE
        StartupMapPhase.FAILED -> HomeSecondaryReleaseReason.MAP_FAILED
        else -> null
    }
}
```

Run the Step 2 command. Expected: PASS.

- [ ] **Step 4: Add the Activity scheduler and controller**

Create the controller as a lazy Activity field:

```kotlin
private val stagedStartupController by lazy(LazyThreadSafetyMode.NONE) {
    HomeStagedStartupController(
        scheduler = object : HomeStartupScheduler {
            override fun postOnAnimation(runnable: Runnable, delayMs: Long) {
                window.decorView.postOnAnimationDelayed(runnable, delayMs)
            }

            override fun remove(runnable: Runnable) {
                window.decorView.removeCallbacks(runnable)
            }

            override fun nowMs(): Long = SystemClock.elapsedRealtime()
        },
        canRun = {
            lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
                !isFinishing && !isDestroyed
        },
        runEssentials = ::runStartupEssentials,
        runSecondary = ::runStartupSecondary,
        runPermissions = ::runStartupPermissions,
        runDecorative = ::runStartupDecorative,
        onStageFailed = { stage, error ->
            PerfProbe.mark("Home.startup.${stage.name.lowercase()}.failed:${error.javaClass.simpleName}")
            Log.e("HomeActivity", "Startup stage $stage failed", error)
        },
        onCompleted = {
            PerfProbe.startupMilestone(StartupMilestone.POST_FRAME_WORK_READY)
            PerfProbe.mark("Home.startup.complete")
        }
    )
}
```

- [ ] **Step 5: Split initial startup callbacks from warm resume**

Move the existing post-frame work into:

```kotlin
private fun runStartupEssentials() {
    PerfProbe.mark("Home.startup.essentials.start")
    finishDeferredViewBindings()
    configurarBotones()
    iniciarRelojCoroutine()
    observarFlujosDeDatos()
    viewModel.registrarTelemetria()
    prefsCache.refresh()
    musicManager.iniciar()
    viewModel.refreshMusicPresentation()
    musicManager.onHomeForegroundChanged(true)
    iniciarGPS()
    actualizarIconosEstado()
    musicManager.onAutoResumeReady = { pkg ->
        autoLaunchController.scheduleReturnAfterAutoResume(pkg)
    }
    autoLaunchController.schedulePostStartup()
    startupHealthController.scheduleCheck()
    PerfProbe.startupMilestone(StartupMilestone.HOME_ESSENTIALS_READY)
    PerfProbe.mark("Home.startup.essentials.end")
}

private fun runStartupSecondary(reason: HomeSecondaryReleaseReason) {
    PerfProbe.mark("Home.startup.secondary.start:${reason.reportName}")
    viewModel.weatherManager.refrescarPreferencias()
    viewModel.weatherManager.pedirConPrefs()
    mapFusionController.start()
    phoneCardController.start(lifecycleScope)
    (application as BlackBirdApplication).startDeferredClientsAfterHomeFrame()
    PerfProbe.startupMilestone(StartupMilestone.SECONDARY_STARTUP_RELEASED)
    PerfProbe.mark("Home.startup.secondary.end:${reason.reportName}")
}

private fun runStartupPermissions() {
    if (!startupPermissionsController.requestIfNeeded()) {
        val followUpAllowed = startupPermissionsController.canContinueWithFollowUpPrompts()
        startupPermissionFollowUpGate.restoreFollowUpAllowed(followUpAllowed)
        if (followUpAllowed) solicitarPermisoSiNecesario()
    }
    PerfProbe.startupMilestone(StartupMilestone.PERMISSION_FLOW_READY)
}

private fun runStartupDecorative() {
    aplicarTemaSeleccionado()
    albumArtController.reaplicarFondoMusicalActual()
    aplicarWowModeEfectos()
    if (!performanceSafetyWidgetActive) needleSweepController.start()
    PerfProbe.startupMilestone(StartupMilestone.DECORATIVE_STARTUP_READY)
}
```

Extract the existing non-cold `onResume()` body into `applyWarmResumeState()`.
The initial `onResume()` performs only return cancellation, the profile-layout
consistency check and map resume. It calls `applyWarmResumeState()` only when:

```kotlin
HomeInitialResumePolicy.shouldApplyImmediately(stagedStartupController.isSettled)
```

Warm resume retains immediate telemetry, music, weather preference, GPS,
map-fusion, phone-card, map, theme, album-art, controls, reverse-state and
physical-LED updates.

```kotlin
private fun applyWarmResumeState() {
    autoLaunchController.schedulePostStartup()
    prefsCache.refresh()
    aplicarPerformanceTachoWidget()
    val showSpeed = prefsCache.velocimetroVisible &&
        !(performanceUi != null && performanceSafetyWidgetActive)
    views.txtVelocidad?.visibility = if (showSpeed) View.VISIBLE else View.GONE
    views.txtKmh?.visibility = if (showSpeed) View.VISIBLE else View.GONE
    _modoNocheForzado = profilePrefs.getString(
        Prefs.Key.MODO_NOCHE,
        Prefs.Default.MODO_NOCHE
    )
    window.ocultarBarrasSistema()
    thermalBudgetController.reaplicar()
    musicManager.iniciar()
    viewModel.refreshMusicPresentation()
    musicManager.onHomeForegroundChanged(true)
    viewModel.weatherManager.refrescarPreferencias()
    iniciarGPS()
    mapFusionController.start()
    phoneCardController.start(lifecycleScope)
    publishFrameMetricsSection()
    aplicarModoNoche()
    actualizarFallbackMapa()
    actualizarIconosEstado()
    aplicarTemaSeleccionado()
    albumArtController.reaplicarFondoMusicalActual()
    aplicarWowModeEfectos()

    val musicState = ultimoEstado ?: musicManager.state.value
    CanBusDiagnosticLogger.log(
        "MUSIC_RESUME statePkg=${musicState.paqueteApp} " +
            "[${musicManager.diagnosticoFuente()}]"
    )
    actualizarVisibilidadControles(musicState)
    musicProgressController.actualizarSeekProgreso(musicState)
    vinylController.onPreferenceChanged()
    if (ultimoReverseActive == true) aplicarEstadoMarchaAtras(true)
    views.navInfoCard?.visibility = View.GONE
    views.navProgressBar?.visibility = View.GONE
    sincronizarLedsFisicos(null)
}
```

- [ ] **Step 6: Wire lifecycle, map and timeout events**

Use this sequence:

```kotlin
private val postMapStartupRunnable = Runnable {
    stagedStartupController.onMapSubmitted()
    mapInitializationRunnable.run()
}

override fun onStart() {
    super.onStart()
    stagedStartupController.onStarted()
    val mapInitializedNow = initializePendingMapIfSafe()
    if (!mapInitializedNow) mapManager?.iniciar()
    if (stagedStartupController.isSettled) viewModel.registrarTelemetria()
}

override fun onResume() {
    super.onResume()
    stagedStartupController.onResumed()
    autoLaunchController.cancelPendingReturn()
    if (profilePrefs.getString(
            Prefs.Key.DASHBOARD_TIPO,
            Prefs.Default.DASHBOARD_TIPO
        ) != dashboardActual
    ) {
        recreate()
        return
    }
    mapManager?.reanudar()
    if (HomeInitialResumePolicy.shouldApplyImmediately(stagedStartupController.isSettled)) {
        applyWarmResumeState()
    }
}

override fun onPause() {
    stagedStartupController.onPaused()
    musicManager.onHomeForegroundChanged(false)
    super.onPause()
    views.animatedBackground?.pausarAnimador()
    FrameMetricsLogger.setSection(FrameMetricsLogger.SECTION_DASHBOARD)
    albumGlowAnimator?.cancel()
    views.albumGlowView?.alpha = 0f
    views.albumGlowView?.visibility = View.GONE
    vinylController.onPause()
    albumArtController.onPause()
    mapFusionController.stop()
    phoneCardController.stop()
    detenerGPS()
    radioWaveController.detener()
    mapManager?.pausar()
}

override fun onStop() {
    stagedStartupController.onStopped()
    musicProgressController.detener()
    viewModel.desregistrarTelemetria()
    mapManager?.detener()
    super.onStop()
}

override fun onDestroy() {
    stagedStartupController.onDestroyed()
    window.decorView.removeCallbacks(mapInitializationRunnable)
    window.decorView.removeCallbacks(postMapStartupRunnable)
    mapInitializationPending = false
    pendingMapSavedState = null
    PerfProbe.cancelStartupMapTrace()
    needleSweepController.cancel()
    super.onDestroy()
    albumGlowAnimator?.cancel()
    albumGlowAnimator = null
    vinylController.onDestroy()
    albumArtController.onDestroy()
    musicProgressController.detener()
    radioWaveController.detener()
    phoneCardController.stop()
    iconJob?.cancel()
    radioArtJob?.cancel()
    mapFusionController.stop()
    detenerGPS()
    mapManager?.liberar()
    musicAppSelectorController.dismiss()
    appFallbackController.dismissDialogs()
    startupPermissionsController.dismissDialogs()
    musicManager.onAutoResumeReady = null
    com.ruben.launcherruby.ui.views.BlurUtils.release()
    if (isFinishing) autoLaunchController.clearProfile(profilePrefs.activeProfile)
    autoLaunchController.destroy()
}
```

Centralize every map phase Home owns:

```kotlin
private fun publishStartupMapPhase(
    phase: StartupMapPhase,
    failureClass: String? = null
) {
    PerfProbe.mapPhase(applicationContext, phase, failureClass)
    HomeStartupPhasePolicy.releaseReason(phase)
        ?.let(stagedStartupController::onMapSignal)
}
```

Replace Home's direct `PerfProbe.mapPhase(...)` calls with this helper,
including the `MapManager.onStartupPhase` callback. Keep `MapManager`'s own
phase emitter unchanged.

Delete the old `postFrameStartupRunnable`, `postFrameStartupRan`,
`runPostFirstFrameStartupIfSafe()` and obsolete `HomePostFrameStartupGate` once
`rg` proves they have no callers.

- [ ] **Step 7: Run Home-focused tests and compile**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew \
  testDebugUnitTest \
  --tests 'com.ruben.launcherruby.ui.home.startup.*' \
  compileDebugKotlin \
  --console=plain
```

Expected: tests and compilation pass.

- [ ] **Step 8: Inspect cold and warm call-site invariants**

Run:

```bash
rg -n "registrarTelemetria|musicManager\\.iniciar|iniciarGPS|mapFusionController\\.start|phoneCardController\\.start|pedirConPrefs|requestIfNeeded|needleSweepController\\.start" \
  app/src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt
```

Confirm every cold call is owned by a staged method and every direct lifecycle
call is guarded by `isSettled`.

- [ ] **Step 9: Commit**

```bash
git add \
  app/src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt \
  app/src/main/java/com/ruben/launcherruby/ui/home/startup/HomeStartupPhasePolicy.kt \
  app/src/test/java/com/ruben/launcherruby/ui/home/startup/HomeStartupPhasePolicyTest.kt
git add -u \
  app/src/main/java/com/ruben/launcherruby/ui/home/startup/HomePostFrameStartupGate.kt \
  app/src/test/java/com/ruben/launcherruby/ui/home/startup/HomePostFrameStartupGateTest.kt
git commit -m "feat: stage cold home startup"
```

### Task 6: Complete Verification and Field-Run Handoff

**Files:**
- Modify only if verification exposes a defect: files from Tasks 1-5.
- Verify: `docs/superpowers/specs/2026-07-23-preventive-staged-startup-design.md`

**Interfaces:**
- Verifies the complete design contract; produces no APK.

- [ ] **Step 1: Run focused startup and diagnostics tests**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest \
  --tests 'com.ruben.launcherruby.ui.home.startup.*' \
  --tests 'com.ruben.launcherruby.core.startup.*' \
  --tests 'com.ruben.launcherruby.core.diagnostics.performance.StartupTimelineTest' \
  --tests 'com.ruben.launcherruby.core.diagnostics.performance.StartupStageMarkReportTest' \
  --console=plain
```

Expected: all focused tests pass.

- [ ] **Step 2: Run complete JVM tests and Kotlin compilations**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew \
  testDebugUnitTest \
  compileDebugKotlin \
  compileDebugAndroidTestKotlin \
  --console=plain
```

Expected: `BUILD SUCCESSFUL`.

- [ ] **Step 3: Run Android Lint**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew lintDebug --console=plain
```

Expected: `BUILD SUCCESSFUL` with no new fatal issue.

- [ ] **Step 4: Run project guards**

```bash
./scripts/check-concurrency-patterns.sh
./scripts/audit-code.sh quick
git diff --check
```

Expected: concurrency guard passes, audit has zero failures, and diff check is
clean. Existing warnings must be distinguished from new findings.

- [ ] **Step 5: Audit design requirements against production call sites**

Confirm:

```bash
rg -n "HOME_ESSENTIALS_READY|SECONDARY_STARTUP_RELEASED|PERMISSION_FLOW_READY|DECORATIVE_STARTUP_READY|POST_FRAME_WORK_READY|DEFERRED_CLIENTS_READY" \
  app/src/main/java app/src/test/java
rg -n "\\[startup_timeline\\]|\\[startup_stage_marks\\]|\\[startup_frame_summary\\]|\\[startup_map_trace\\]" \
  app/src/main/java/com/ruben/launcherruby/core/diagnostics/LauncherDiagnostics.kt
rg -n "900L|300L|150L" \
  app/src/main/java/com/ruben/launcherruby/ui/home/startup \
  app/src/main/java/com/ruben/launcherruby/core/startup
```

Expected: every milestone, diagnostic section and exact bound has a production
owner and direct test coverage.

- [ ] **Step 6: Review final diff and commit verification fixes**

If verification required fixes, repeat their focused RED/GREEN test, inspect
the exact changed paths with:

```bash
git status --short
git diff --check
```

Stage only the exact Task 1-5 paths shown by that inspection, then commit:

```bash
git add \
  app/src/main/java/com/ruben/launcherruby/BlackBirdApplication.kt \
  app/src/main/java/com/ruben/launcherruby/core/diagnostics/LauncherDiagnostics.kt \
  app/src/main/java/com/ruben/launcherruby/core/diagnostics/performance/PerformanceReportPolicy.kt \
  app/src/main/java/com/ruben/launcherruby/core/diagnostics/performance/PerfProbe.kt \
  app/src/main/java/com/ruben/launcherruby/core/diagnostics/performance/StartupStageMarkReport.kt \
  app/src/main/java/com/ruben/launcherruby/core/diagnostics/performance/StartupTimeline.kt \
  app/src/main/java/com/ruben/launcherruby/core/startup/DeferredClientStartupController.kt \
  app/src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt \
  app/src/main/java/com/ruben/launcherruby/ui/home/startup/HomeInitialResumePolicy.kt \
  app/src/main/java/com/ruben/launcherruby/ui/home/startup/HomeSecondaryStartupGate.kt \
  app/src/main/java/com/ruben/launcherruby/ui/home/startup/HomeStagedStartupController.kt \
  app/src/main/java/com/ruben/launcherruby/ui/home/startup/HomeStartupPhasePolicy.kt \
  app/src/test/java/com/ruben/launcherruby/core/diagnostics/performance/PerformanceReportPolicyTest.kt \
  app/src/test/java/com/ruben/launcherruby/core/diagnostics/performance/StartupStageMarkReportTest.kt \
  app/src/test/java/com/ruben/launcherruby/core/diagnostics/performance/StartupTimelineTest.kt \
  app/src/test/java/com/ruben/launcherruby/core/startup/DeferredClientStartupControllerTest.kt \
  app/src/test/java/com/ruben/launcherruby/ui/home/startup/HomeInitialResumePolicyTest.kt \
  app/src/test/java/com/ruben/launcherruby/ui/home/startup/HomeSecondaryStartupGateTest.kt \
  app/src/test/java/com/ruben/launcherruby/ui/home/startup/HomeStagedStartupControllerTest.kt \
  app/src/test/java/com/ruben/launcherruby/ui/home/startup/HomeStartupPhasePolicyTest.kt
git commit -m "fix: harden staged startup lifecycle"
```

Do not stage unrelated user documentation.

- [ ] **Step 7: Preserve the future single-run protocol**

The handoff must state exactly:

1. Build and install the APK manually on the head unit.
2. Force-stop or reboot, launch the configured default profile, and do not
   touch the screen for at least 20 seconds.
3. Export launcher diagnostics once.
4. Return `[startup_timeline]`, `[startup_stage_marks]`,
   `[startup_frame_summary]` and `[startup_map_trace]`.

The implementation is considered statically ready when all non-APK gates pass.
Hardware improvement remains explicitly unclaimed until that one capture.
