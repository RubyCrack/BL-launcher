# Music Native Source Coordinator Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Delegate OEM radio, Bluetooth and media-source observation from `MusicManager` to a lifecycle-safe coordinator without changing behavior.

**Architecture:** `MusicNativeSourceCoordinator` owns collector jobs and evaluates existing radio continuity and return gates. Its constructor receives the three OEM `StateFlow` values and source predicates with production defaults, allowing JVM tests to inject `MutableStateFlow` fixtures. It emits semantic callbacks to `MusicManager`, which keeps app preference, auto-resume policy, session selection and UI publication.

**Tech Stack:** Kotlin, coroutines Flow, Android 9 media APIs, JUnit 4.

## Global Constraints

- Preserve the continuity window of 12 hours and automatic radio-return window of 30 seconds.
- Bluetooth refreshes only while the native source is Bluetooth music.
- Radio refreshes only while the native source is radio.
- Ignore events whose generation differs from the active lifecycle generation.
- Do not change `MusicManager` public APIs or `MusicState` publication order.

---

### Task 1: Add lifecycle-safe native source coordination

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/features/music/session/MusicNativeSourceCoordinator.kt`
- Test: `app/src/test/java/com/ruben/launcherruby/features/music/session/MusicNativeSourceCoordinatorTest.kt`

**Interfaces:**
- Consumes: `JancarMediaSourceClient.source`, `JancarRadioClient.snapshot`, `JancarBluetoothClient.snapshot`, `NativeRadioAutoReturnGate` and `NativeRadioContinuityProcess`.
- Produces: `start(generation: Long)`, `stop()`, `onHomeForegroundChanged(foreground: Boolean)`, `recordNativeRadioLaunch(packageName: String, nowMs: Long)` and `armNativeRadioAutoReturn(packageName: String, nowMs: Long)`.

- [ ] **Step 1: Write the failing tests**

```kotlin
@Test fun bluetoothEvent_refreshesOnlyWhenBluetoothSourceIsActive() {
    val callback = RecordingCallbacks()
    val coordinator = coordinator(callback, source = BLUETOOTH_SOURCE)
    coordinator.onBluetoothSnapshotChanged(generation = 1L)
    assertEquals(1, callback.refreshRequests)
}

@Test fun staleGeneration_doesNotDeliverSourceCallbacks() {
    val callback = RecordingCallbacks()
    val coordinator = coordinator(callback, isCurrentGeneration = { false })
    coordinator.onMediaSourceChanged(generation = 1L, source = RADIO_SOURCE)
    assertEquals(0, callback.refreshRequests)
}
```

- [ ] **Step 2: Run the test to verify it fails**

Run: `./gradlew testDebugUnitTest --tests com.ruben.launcherruby.features.music.session.MusicNativeSourceCoordinatorTest`

Expected: FAIL because `MusicNativeSourceCoordinator` does not exist.

- [ ] **Step 3: Implement the minimal coordinator**

```kotlin
internal class MusicNativeSourceCoordinator(
    private val scope: CoroutineScope,
    private val isCurrentGeneration: (Long) -> Boolean,
    private val mediaSource: StateFlow<Int> = JancarMediaSourceClient.source,
    private val radioSnapshot: StateFlow<JancarRadioClient.RadioSnapshot> = JancarRadioClient.snapshot,
    private val bluetoothSnapshot: StateFlow<JancarBluetoothClient.BtSnapshot> = JancarBluetoothClient.snapshot,
    private val onStateRefreshRequested: () -> Unit,
    private val onNativeRadioReady: (String) -> Unit,
    private val onNativeRadioContinuityRequired: suspend (String, Int) -> Unit,
    private val onDiagnostic: (String) -> Unit
) {
    fun start(generation: Long)
    fun stop()
    internal fun onMediaSourceChanged(generation: Long, source: Int)
    internal fun onBluetoothSnapshotChanged(generation: Long)
}
```

Implement one job per source flow, cancel all jobs from `stop()`, and check the generation before every callback. Keep the direct event methods `internal` for deterministic JVM tests. Preserve diagnostics and route continuity to `JancarRadioClient.reopenForContinuity` through the callback.

- [ ] **Step 4: Run the test to verify it passes**

Run: `./gradlew testDebugUnitTest --tests com.ruben.launcherruby.features.music.session.MusicNativeSourceCoordinatorTest`

Expected: PASS.

- [ ] **Step 5: Commit the coordinator**

Run: `git add app/src/main/java/com/ruben/launcherruby/features/music/session/MusicNativeSourceCoordinator.kt app/src/test/java/com/ruben/launcherruby/features/music/session/MusicNativeSourceCoordinatorTest.kt && git commit -m "refactor: coordinate native music sources"`

### Task 2: Delegate MusicManager's native source observers

**Files:**
- Modify: `app/src/main/java/com/ruben/launcherruby/features/music/MusicManager.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/features/music/session/MusicNativeSourceCoordinator.kt`
- Test: `app/src/test/java/com/ruben/launcherruby/features/music/session/MusicNativeSourceCoordinatorTest.kt`

**Interfaces:**
- Consumes: `MusicNativeSourceCoordinator` from Task 1.
- Produces: `MusicManager` lifecycle that starts and stops its coordinator and preserves existing auto-resume behavior.

- [ ] **Step 1: Write the failing readiness test**

```kotlin
@Test fun radioReadiness_deliversPackageToAutoResumeCallback() {
    val callback = RecordingCallbacks()
    val coordinator = coordinator(callback, source = RADIO_SOURCE, frequencyKnown = true)
    coordinator.armNativeRadioAutoReturn("com.jancar.radio", nowMs = 1_000L)
    coordinator.onRadioSnapshotChanged(generation = 1L, nowMs = 1_001L)
    assertEquals(listOf("com.jancar.radio"), callback.readyPackages)
}
```

- [ ] **Step 2: Run the test to verify it fails**

Run: `./gradlew testDebugUnitTest --tests com.ruben.launcherruby.features.music.session.MusicNativeSourceCoordinatorTest`

Expected: FAIL because the return gate is not connected to the callback.

- [ ] **Step 3: Replace the observers in MusicManager**

Create the coordinator with `requestUpdate`, `onAutoResumeReady`, diagnostic logging and a continuity callback that invokes `JancarRadioClient.reopenForContinuity`. Call `start(generation)` from `iniciar()` and `stop()` from `liberar()`. Route launch and Home foreground notifications to the coordinator, then remove `observarFuenteNativa`, `observarRadioNativaLista`, `observarBluetoothNativo`, and their signal data classes.

- [ ] **Step 4: Run focused verification**

Run: `./gradlew testDebugUnitTest --tests com.ruben.launcherruby.features.music.session.MusicNativeSourceCoordinatorTest`

Expected: PASS.

- [ ] **Step 5: Run regression verification**

Run: `./gradlew testDebugUnitTest && ./gradlew assembleDebug && git diff --check`

Expected: all commands exit with code 0.

- [ ] **Step 6: Commit the delegation**

Run: `git add app/src/main/java/com/ruben/launcherruby/features/music/MusicManager.kt app/src/main/java/com/ruben/launcherruby/features/music/session/MusicNativeSourceCoordinator.kt app/src/test/java/com/ruben/launcherruby/features/music/session/MusicNativeSourceCoordinatorTest.kt && git commit -m "refactor: delegate native music source observation"`
