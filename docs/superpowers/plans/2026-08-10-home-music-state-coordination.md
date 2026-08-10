# Home Music State Coordination Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Delegate Home's ordered music-state dispatch to a tested coordinator without changing playback, presentation or lifecycle behavior.

**Architecture:** Add a main-thread `HomeMusicStateCoordinator` that owns the latest state/timestamp and dispatches existing effects through a function-based `Output` contract. Keep Android views, jobs, animators, caches and lifecycle ownership in their current controllers and in `HomeActivity`.

**Tech Stack:** Kotlin, Android lifecycle, JUnit 4, Gradle Android unit tests.

## Global Constraints

- Preserve Android 9 compatibility and introduce no dependency or XML change.
- Preserve the exact current effect order for every `MusicState` emission.
- Do not deduplicate repeated or paused states.
- Do not route `MusicUiState`, music text, next-track state, album art, dynamic palette or theme work through the coordinator.
- Keep app-icon loading, cache state and job cancellation implemented by `HomeActivity`.
- Do not generate an APK.

---

### Task 1: Ordered Music State Coordinator

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/ui/home/music/HomeMusicStateCoordinator.kt`
- Test: `app/src/test/java/com/ruben/launcherruby/ui/home/music/HomeMusicStateCoordinatorTest.kt`

**Interfaces:**
- Consumes: `MusicManager.MusicState`, `timestampMs: Long`, and `allowRadioWave: Boolean`.
- Produces: `Output`, `currentState`, `lastTimestampMs`, and `onMusicStateChanged`.

- [ ] **Step 1: Write the failing coordinator tests**

Create a real `Output` whose lambdas record the exact labels `controls`, `nativeRadio`, `wave`,
`icon`, `progress`, `background`, `modes`, `glow`, `vinyl`, `cruise`, `diagnostic`.

```kotlin
@Test
fun stateIsPublishedBeforeCallbacksRunInLegacyOrder() {
    val events = mutableListOf<String>()
    lateinit var coordinator: HomeMusicStateCoordinator
    coordinator = HomeMusicStateCoordinator(output(events) {
        assertSame(state, coordinator.currentState)
        assertEquals(42L, coordinator.lastTimestampMs)
    })
    coordinator.onMusicStateChanged(state, 42L, allowRadioWave = true)
    assertEquals(
        listOf("controls", "nativeRadio", "wave", "icon", "progress", "background",
            "modes", "glow", "vinyl", "cruise", "diagnostic"), events
    )
}

@Test
fun deniedRadioWaveBudgetHidesInsteadOfManaging() {
    val events = mutableListOf<String>()
    HomeMusicStateCoordinator(output(events))
        .onMusicStateChanged(state, 7L, allowRadioWave = false)
    assertEquals("waveHidden", events[2])
}

@Test
fun repeatedPausedStatesAreDeliveredWithoutDeduplication() {
    val events = mutableListOf<String>()
    val coordinator = HomeMusicStateCoordinator(output(events))
    val paused = state.copy(reproduciendo = false)
    coordinator.onMusicStateChanged(paused, 10L, allowRadioWave = true)
    coordinator.onMusicStateChanged(paused, 11L, allowRadioWave = true)
    assertEquals(22, events.size)
    assertSame(paused, coordinator.currentState)
    assertEquals(11L, coordinator.lastTimestampMs)
}
```

- [ ] **Step 2: Run the focused test and verify RED**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest \
  --tests com.ruben.launcherruby.ui.home.music.HomeMusicStateCoordinatorTest --console=plain
```

Expected: compilation fails because `HomeMusicStateCoordinator` does not exist.

- [ ] **Step 3: Implement the minimal coordinator**

Create `internal class HomeMusicStateCoordinator` with:

```kotlin
data class Output(
    val updateControls: (MusicState) -> Unit,
    val updateNativeRadio: (MusicState) -> Unit,
    val manageRadioWave: (MusicState) -> Unit,
    val hideRadioWave: () -> Unit,
    val updateAppIcon: (MusicState) -> Unit,
    val updateProgress: (MusicState) -> Unit,
    val updateAnimatedBackground: () -> Unit,
    val updateModes: (MusicState) -> Unit,
    val updateGlow: (MusicState) -> Unit,
    val updateVinyl: (MusicState) -> Unit,
    val updateCruisePanel: (MusicState) -> Unit,
    val recordControlsLayout: (MusicState) -> Unit
)
```

Publish state and timestamp first, then call outputs in the tested order. Branch only between
`manageRadioWave(state)` and `hideRadioWave()` and add no equality guard.

- [ ] **Step 4: Run the focused test and verify GREEN**

Run Step 2 again. Expected: all coordinator tests pass.

- [ ] **Step 5: Commit the coordinator**

```bash
git add app/src/main/java/com/ruben/launcherruby/ui/home/music/HomeMusicStateCoordinator.kt \
  app/src/test/java/com/ruben/launcherruby/ui/home/music/HomeMusicStateCoordinatorTest.kt
git commit -m "refactor: coordinate home music state"
```

### Task 2: Home Activity Integration

**Files:**
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/ui/home/music/HomeMusicStateCoordinationContractTest.kt`

**Interfaces:**
- Consumes: `HomeMusicStateCoordinator` and the existing Home music controllers.
- Produces: one delegated state entry point and coordinator-backed state providers.

- [ ] **Step 1: Write the failing integration contract**

```kotlin
class HomeMusicStateCoordinationContractTest {
    private val activity = File(
        "src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt"
    ).readText()

    @Test
    fun activityDelegatesMusicStateAndReadsCoordinatorSnapshot() {
        assertTrue(activity.contains("private val musicStateCoordinator by lazy"))
        assertTrue(activity.contains("musicStateCoordinator.onMusicStateChanged("))
        assertTrue(activity.contains("musicStateCoordinator.currentState"))
        assertTrue(activity.contains("musicStateCoordinator.lastTimestampMs"))
        assertFalse(activity.contains("private var ultimoEstado:"))
        assertFalse(activity.contains("private var ultimoTimestamp"))
    }

    @Test
    fun textAndArtworkRemainOutsideTheCoordinatorContract() {
        val coordinator = File(
            "src/main/java/com/ruben/launcherruby/ui/home/music/HomeMusicStateCoordinator.kt"
        ).readText()
        assertFalse(coordinator.contains("MusicUiState"))
        assertFalse(coordinator.contains("AlbumArt"))
        assertFalse(coordinator.contains("MusicText"))
    }
}
```

- [ ] **Step 2: Run the contract test and verify RED**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest \
  --tests com.ruben.launcherruby.ui.home.music.HomeMusicStateCoordinationContractTest --console=plain
```

Expected: the Activity delegation assertion fails.

- [ ] **Step 3: Integrate without moving renderers**

Import the coordinator and create it lazily with callbacks to existing methods/controllers.
Keep `updateAppIcon = ::actualizarIconoApp`. Replace every `ultimoEstado` and `ultimoTimestamp`
provider/read with `musicStateCoordinator.currentState` and `lastTimestampMs`, including progress,
vinyl, preference refresh and `onResume`. Remove the old fields. Delegate the collector entry point:

```kotlin
musicStateCoordinator.onMusicStateChanged(
    state = state,
    timestampMs = SystemClock.elapsedRealtime(),
    allowRadioWave = isStartupMotionAllowed() &&
        thermalBudgetController.level != ThermalLevel.HOT &&
        !thermalBudgetController.motionSuppressedBySpeed
)
```

- [ ] **Step 4: Run focused tests and compile**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest \
  --tests 'com.ruben.launcherruby.ui.home.music.*' compileDebugKotlin --console=plain
```

Expected: all Home music tests pass and Kotlin compilation succeeds.

- [ ] **Step 5: Run final non-APK verification**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --console=plain
./scripts/check-concurrency-patterns.sh
git diff --check
```

Expected: full JVM suite and guard pass; diff check is empty.

- [ ] **Step 6: Commit the integration**

```bash
git add app/src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt \
  app/src/test/java/com/ruben/launcherruby/ui/home/music/HomeMusicStateCoordinationContractTest.kt
git commit -m "refactor: delegate home music state flow"
```
