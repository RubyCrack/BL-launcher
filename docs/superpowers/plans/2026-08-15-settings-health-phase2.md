# Settings Health Phase 2 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Turn `SettingsHealthStatusController` into a small lifecycle-aware coordinator while preserving every visible Health value, action, page, preference, and refresh behavior.

**Architecture:** Extract deterministic text generation into a pure formatter, page ranges into a pure policy, and Android interactions into a dedicated actions controller. Keep diagnostics collection, binding assignment, collapsible-view adaptation, and both lifecycle-aware flows in the existing coordinator.

**Tech Stack:** Kotlin, Android ViewBinding, StateFlow, `flowWithLifecycle`, coroutines, JUnit 4, Android Gradle Plugin.

## Global Constraints

- Minimum platform remains Android 9 (API 28); add no higher-API requirement.
- Do not change XML, visual styling, labels, preference keys/values, routes, saved-state keys, or the 1,000 ms refresh cadence.
- Do not refactor `LauncherDiagnostics`, `SettingsCanLogController`, event producers, Music, or unrelated Settings controllers.
- Keep intent launches defensive and both live flows gated by `Lifecycle.State.STARTED`.
- Use TDD for each behavioral change. Do not generate an APK.

---

### Task 1: Extract Deterministic Health Formatting

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsHealthFormatter.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsHealthFormatterTest.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsHealthStatusController.kt`

**Interfaces:**
- Consumes: immutable startup, Health, MCU, native CAN, ICar, thermal, and app snapshots.
- Produces `internal object SettingsHealthFormatter` with no Android context, views, clocks, preferences, or singleton reads:

```kotlin
internal object SettingsHealthFormatter {
    fun startup(summary: StartupHealthSummary, locale: Locale): String
    fun telemetryLabel(status: LauncherEventBus.TelemetryStatus): String
    fun withTelemetryAge(label: String, lastAtMs: Long, nowElapsedMs: Long): String
    fun age(ageSeconds: Long): String
    fun sourceAge(timestampMs: Long, nowElapsedMs: Long): String
    fun thermal(level: ThermalLevel, tempC: Int?): String
    fun nativeCan(state: JancarCanBusClient.NativeCanState, nowElapsedMs: Long): String
    fun mcu(state: McuState): String
    fun vehicleSources(nativeCan: JancarCanBusClient.NativeCanState, icar: JancarCarServiceClient.CarServiceState): String
    fun icar(state: JancarCarServiceClient.CarServiceState, nowElapsedMs: Long): String
    fun doorMask(mask: Int): String?
    fun lightMask(mask: Int): String?
    fun gpsFix(provider: String?, accuracyM: Float?, lastFixAtMs: Long, nowElapsedMs: Long): String
    fun weather(emoji: String, tempText: String, stale: Boolean, updatedAtMs: Long, nowEpochMs: Long): String
    fun apps(appStates: List<LauncherDiagnostics.AppState>, ownPackage: String): String
}
```

- [ ] **Step 1: Write failing formatter tests**

Create table-style tests that copy current output exactly. At minimum include:

```kotlin
@Test fun elapsedAgeUsesSecondsThenMinutesAndClampsNegativeValues() {
    assertEquals("59s", SettingsHealthFormatter.age(59))
    assertEquals("1m", SettingsHealthFormatter.age(60))
    assertEquals("0s", SettingsHealthFormatter.age(-4))
}

@Test fun telemetryAgeSkipsUnknownAndMissingAppLabels() {
    assertEquals("CANBUS OK · 5s", SettingsHealthFormatter.withTelemetryAge("CANBUS OK", 5_000, 10_000))
    assertEquals("--", SettingsHealthFormatter.withTelemetryAge("--", 5_000, 10_000))
    assertEquals("NO INSTALADO", SettingsHealthFormatter.withTelemetryAge("NO INSTALADO", 5_000, 10_000))
}

@Test fun masksPreserveKnownUnknownAndFallbackLabels() {
    assertEquals("DOORS OK", SettingsHealthFormatter.doorMask(0))
    assertEquals("DRV+TRUNK", SettingsHealthFormatter.doorMask(1 or (1 shl 4)))
    assertEquals(null, SettingsHealthFormatter.doorMask(Int.MIN_VALUE))
    assertEquals("LIGHT 64", SettingsHealthFormatter.lightMask(64))
}
```

Also cover all startup/missing-milestone states, telemetry states, thermal levels, connected and disconnected CAN/ICar, MCU flags/key, combined vehicle sources, GPS, weather, and missing apps.

- [ ] **Step 2: Run the formatter test and verify RED**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.ui.settings.SettingsHealthFormatterTest' --console=plain
```

Expected: compilation fails because `SettingsHealthFormatter` does not exist.

- [ ] **Step 3: Implement the pure formatter**

Move labels verbatim. Pass `nowElapsedMs`/`nowEpochMs` into time-dependent functions, clamp negative ages, and retain `Int.MIN_VALUE` and existing mask bits.

- [ ] **Step 4: Delegate formatting from `bind`**

Capture `SystemClock.elapsedRealtime()` and `System.currentTimeMillis()` once per bind. Keep Android availability checks in the coordinator and pass only immutable values to the formatter.

- [ ] **Step 5: Verify and commit**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.ui.settings.SettingsHealthFormatterTest' --tests 'com.ruben.launcherruby.ui.settings.*' compileDebugKotlin --console=plain
git add app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsHealthFormatter.kt app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsHealthStatusController.kt app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsHealthFormatterTest.kt
git commit -m "refactor: extract settings health formatting"
```

---

### Task 2: Make Health Page Ranges Testable

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsHealthSectionPolicy.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsHealthSectionPolicyTest.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsHealthStatusController.kt`

**Interfaces:**
- Consumes: `SettingsHealthStatusController.AdvancedPage` plus resolved child indices.
- Produces:

```kotlin
internal data class SettingsHealthSectionAnchors(
    val status: Int,
    val telemetry: Int,
    val diagnostics: Int,
    val logs: Int,
    val diagnosticActions: Int,
    val childCount: Int
)

internal data class SettingsHealthIndexRange(val startInclusive: Int, val endExclusive: Int)

internal object SettingsHealthSectionPolicy {
    fun visibleRanges(
        page: SettingsHealthStatusController.AdvancedPage,
        anchors: SettingsHealthSectionAnchors
    ): List<SettingsHealthIndexRange>?
}
```

- [ ] **Step 1: Write failing range tests**

```kotlin
private val anchors = SettingsHealthSectionAnchors(1, 5, 10, 14, 18, 22)

@Test fun diagnosticsShowsServiceAndActionRanges() {
    assertEquals(
        listOf(SettingsHealthIndexRange(10, 14), SettingsHealthIndexRange(18, 22)),
        SettingsHealthSectionPolicy.visibleRanges(
            SettingsHealthStatusController.AdvancedPage.DIAGNOSTICS,
            anchors
        )
    )
}

@Test fun invalidAnchorsFailWithoutChangingViews() {
    assertEquals(null, SettingsHealthSectionPolicy.visibleRanges(
        SettingsHealthStatusController.AdvancedPage.STATUS,
        anchors.copy(telemetry = 0)
    ))
    assertEquals(null, SettingsHealthSectionPolicy.visibleRanges(
        SettingsHealthStatusController.AdvancedPage.STATUS,
        anchors.copy(childCount = 17)
    ))
}
```

Cover Status `[status, telemetry)`, Telemetry `[telemetry, diagnostics)`, Logs `[logs, diagnosticActions)`, and both Diagnostics ranges.

- [ ] **Step 2: Run the policy test and verify RED**

Run the focused `SettingsHealthSectionPolicyTest`; expect unresolved policy types.

- [ ] **Step 3: Implement validation and ranges**

Require `0 <= status <= telemetry <= diagnostics <= logs <= diagnosticActions <= childCount`, with non-empty functional ranges. Return `null` on any violation.

- [ ] **Step 4: Apply the policy before mutating views**

In `showOnlySection`, resolve the existing anchors, request ranges, and return if they are invalid. Only then hide children, preserve the current title, and show each returned half-open range.

- [ ] **Step 5: Verify and commit**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.ui.settings.SettingsHealthSectionPolicyTest' --tests 'com.ruben.launcherruby.ui.settings.*' compileDebugKotlin --console=plain
git add app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsHealthSectionPolicy.kt app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsHealthStatusController.kt app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsHealthSectionPolicyTest.kt
git commit -m "refactor: isolate settings health page ranges"
```

---

### Task 3: Specify The Existing Real-Radio Preset

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsRadioModePreset.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsRadioModePresetTest.kt`

**Interfaces:**
- Consumes: optional preferred native-radio package.
- Produces:

```kotlin
internal data class SettingsRadioModePreset(
    val radioRealMode: Boolean,
    val thermalWatchdogOn: Boolean,
    val animatedBackgroundMode: Int,
    val waveMode: String,
    val musicProgressStyle: String,
    val musicPackage: String?,
    val neonGlowOn: Boolean,
    val metalGlowOn: Boolean,
    val thermalGlowOn: Boolean
)

internal object SettingsRadioModePresetPolicy {
    fun resolve(preferredNativeRadioPackage: String?): SettingsRadioModePreset
}
```

- [ ] **Step 1: Write the failing preset test**

```kotlin
@Test fun presetPreservesEveryExistingPreferenceValue() {
    assertEquals(
        SettingsRadioModePreset(
            true, true, Prefs.BG_MODE_OFF, "simulated", "line",
            "com.jancar.radio", false, false, false
        ),
        SettingsRadioModePresetPolicy.resolve("com.jancar.radio")
    )
}
```

Add a second assertion that `musicPackage` remains `null` when no native radio exists.

- [ ] **Step 2: Run the preset test and verify RED**

Run the focused test; expect unresolved preset types.

- [ ] **Step 3: Implement the immutable preset**

Return exactly the values above. The policy must not access preferences or Android APIs.

- [ ] **Step 4: Verify and commit**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.ui.settings.SettingsRadioModePresetTest' --console=plain
git add app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsRadioModePreset.kt app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsRadioModePresetTest.kt
git commit -m "test: specify settings radio mode preset"
```

---

### Task 4: Extract Android-Dependent Health Actions

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsHealthActionsController.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsHealthActionsContractTest.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsHealthStatusController.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/activities/SettingsActivity.kt`

**Interfaces:**
- Consumes: `AppCompatActivity`, `ProfilePrefsManager`, `TabGeneralHealthBinding`, alerts, Health state, and `SettingsRadioModePresetPolicy`.
- Produces:

```kotlin
internal class SettingsHealthActionsController(
    private val activity: AppCompatActivity,
    private val profilePrefs: ProfilePrefsManager
) {
    fun bindTorque(button: TextView)
    fun bindMap(button: TextView)
    fun bindTelemetrySource(binding: TabGeneralHealthBinding)
    fun bindAlerts(button: TextView, alertDetails: List<String>)
    fun bindRadioMode(binding: TabGeneralHealthBinding)
    fun torqueState(health: LauncherEventBus.HealthState): String
}
```

- [ ] **Step 1: Write a failing actions contract**

Assert that the new controller contains all five bind methods, Maps uses a Google package intent followed by a generic geo fallback, launches remain guarded with `runCatching`, and radio mode calls `SettingsRadioModePresetPolicy.resolve`. Assert the Health coordinator no longer contains `startActivity` or direct preference writes.

- [ ] **Step 2: Run the contract and verify RED**

Run `SettingsHealthActionsContractTest`; expect failure because the controller is absent.

- [ ] **Step 3: Move actions verbatim**

Move Torque setup/state, Maps, telemetry source, alerts, and real-radio mode. Apply the preset to the exact existing keys:

```kotlin
profilePrefs.putBoolean(Prefs.Key.RADIO_REAL_MODE, preset.radioRealMode)
profilePrefs.putBoolean(Prefs.Key.THERMAL_WATCHDOG_ON, preset.thermalWatchdogOn)
profilePrefs.putInt(Prefs.Key.ANIMATED_BG_MODE, preset.animatedBackgroundMode)
profilePrefs.putString(Prefs.Key.WAVE_MODE, preset.waveMode)
profilePrefs.putString(Prefs.Key.MUSIC_PROGRESS_STYLE, preset.musicProgressStyle)
preset.musicPackage?.let { profilePrefs.putString(Prefs.Key.MUSICA_PKG_PREF, it) }
profilePrefs.putBoolean(Prefs.Key.NEON_GLOW_ON, preset.neonGlowOn)
profilePrefs.putBoolean(Prefs.Key.METAL_GLOW_ON, preset.metalGlowOn)
profilePrefs.putBoolean(Prefs.Key.THERMAL_GLOW_ON, preset.thermalGlowOn)
```

- [ ] **Step 4: Inject one actions controller from SettingsActivity**

Create a lazy `SettingsHealthActionsController(this, profilePrefs)` and pass it into `SettingsHealthStatusController`. Delegate action rendering on every bind to preserve current dynamic state.

- [ ] **Step 5: Verify and commit**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.ui.settings.SettingsRadioModePresetTest' --tests 'com.ruben.launcherruby.ui.settings.SettingsHealthActionsContractTest' --tests 'com.ruben.launcherruby.ui.settings.*' compileDebugKotlin --console=plain
git add app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsHealthActionsController.kt app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsHealthStatusController.kt app/src/main/java/com/ruben/launcherruby/ui/activities/SettingsActivity.kt app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsHealthActionsContractTest.kt
git commit -m "refactor: extract settings health actions"
```

---

### Task 5: Lock Coordinator And Lifecycle Equivalence

**Files:**
- Create: `app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsHealthIntegrationContractTest.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsHealthStatusController.kt`
- Review without modifying: `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsSystemSectionController.kt`

**Interfaces:**
- Consumes: formatter, section policy, actions controller, `LauncherEventBus.health`, and `CanBusDiagnosticLogger.state`.
- Preserves public methods `bind`, `showOnlySection`, `setupCollapsibleSections`, and `startLiveUpdates`.

- [ ] **Step 1: Write a failing integration contract**

Assert exactly one `LauncherDiagnostics.collect(` inside `bind`, formatter/action delegation, and assignment of every existing Health row. Assert `startLiveUpdates` retains:

```kotlin
.sample(HEALTH_BIND_THROTTLE_MS)
.flowWithLifecycle(activity.lifecycle, Lifecycle.State.STARTED)
```

for Health, a second STARTED-gated CAN-log flow, and `HEALTH_BIND_THROTTLE_MS = 1000L`. Assert `SettingsSystemSectionController` still performs initial bind, page filtering, conditional CAN-log bind, and returns the live-update `Job` from `onShow`.

- [ ] **Step 2: Run the contract and verify RED**

The test must fail on a new delegation/ownership assertion. If it passes unchanged, strengthen it before production edits.

- [ ] **Step 3: Remove obsolete methods and imports**

Delete formatting/action methods only after delegated replacements are green. Keep collapsible header rendering, direct-child resolution, binding assignment, Android availability reads, and flow ownership in the coordinator.

- [ ] **Step 4: Verify and commit**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.ui.settings.*' compileDebugKotlin --console=plain
git add app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsHealthStatusController.kt app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsHealthIntegrationContractTest.kt
git commit -m "refactor: narrow settings health coordinator"
```

---

### Task 6: Review And Full Verification

**Files:**
- Review: every file changed by Tasks 1-5.

- [ ] **Step 1: Review the complete branch diff**

Confirm no XML, resources, routes, visible labels, preference keys/values, or unrelated controllers changed. Target roughly 250-300 lines for `SettingsHealthStatusController`, but retain a slightly larger coordinator if clearer.

- [ ] **Step 2: Run full JVM tests, compilation, and Lint**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest compileDebugKotlin lintDebug --console=plain
```

Expected: `BUILD SUCCESSFUL`, zero test failures, and zero Lint errors.

- [ ] **Step 3: Run repository guards**

```bash
./scripts/check-concurrency-patterns.sh
NO_COLOR=1 ./scripts/audit-code.sh quick
git diff --check master...HEAD
```

Expected: concurrency guard passes, quick audit reports zero failures, and diff check prints nothing.

- [ ] **Step 4: Perform independent code review**

Review Android 9 compatibility, lifecycle ownership, output equivalence, preference writes, intent fallbacks, and missing behavioral tests. Apply confirmed findings through a new red-green cycle and repeat Steps 2-3 after production changes.

- [ ] **Step 5: Record final state**

```bash
git status --short --branch
git log --oneline --decorate master..HEAD
```

Expected: clean worktree and one documentation commit plus focused implementation commits. Do not generate an APK and do not merge or push without explicit approval.
