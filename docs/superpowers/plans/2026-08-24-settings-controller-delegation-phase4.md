# Settings Controller Delegation Phase 4 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Split the remaining large Settings Music, Display, and styling responsibilities into focused delegates while preserving the current Android 9 behavior and presentation.

**Architecture:** Keep `SettingsMusicController`, `SettingsDisplayController`, and `SettingsUiStyler` as compatibility facades. Extract one behavior domain at a time behind those facades, characterize every moved preference/action first, and remove Activity forwarding helpers only after an existing facade owns them.

**Tech Stack:** Kotlin, Android API 28, ViewBinding, AppCompat dialogs, SharedPreferences through `ProfilePrefsManager`, JUnit 4, Android Lint.

**Spec:** `docs/superpowers/specs/2026-08-24-settings-controller-delegation-phase4-design.md`

## Global Constraints

- Preserve Android 9 (API 28) compatibility.
- Preserve all Settings XML, visible text, typography, spacing, colors, drawables, animations, routes, cache keys, permissions, preference keys, preference values, defaults, dialogs, and intent behavior.
- Keep `SettingsMusicController`, `SettingsDisplayController`, and `SettingsUiStyler` public entry points compatible.
- Add no dependency, permission, worker, timer, receiver, collector, or background job.
- Initial binding renders stored values without persisting them.
- Every dialog, weak binding, and callback has one explicit owner and teardown path.
- Do not modify Home, playback, maps, CAN, Wi-Fi, Health, diagnostics producers, or Settings XML.
- Do not generate an APK.

---

### Task 1: Extract Music Background And Canvas

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsMusicBackgroundController.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsMusicController.kt`
- Modify: `app/src/test/java/com/ruben/launcherruby/ui/settings/MusicBackgroundSettingsContractTest.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsMusicDelegationContractTest.kt`

**Interfaces:**
- Consumes: `AppCompatActivity`, `ProfilePrefsManager`, `(TextView?, Boolean) -> Unit`, and `TabFeaturesMusicBinding`.
- Produces:

```kotlin
internal class SettingsMusicBackgroundController(
    private val activity: AppCompatActivity,
    private val profilePrefs: ProfilePrefsManager,
    private val updateButtonState: (TextView?, Boolean) -> Unit
) {
    fun bind(binding: TabFeaturesMusicBinding)
    fun dismissDialogs()
}
```

- `SettingsMusicController.bind(binding)` delegates once to `backgroundController.bind(binding)`.
- `SettingsMusicController.dismissDialogs()` delegates to `backgroundController.dismissDialogs()`.

- [ ] **Step 1: Write failing ownership and independence contracts**

Extend `MusicBackgroundSettingsContractTest` so it reads the new controller and verifies:

```kotlin
@Test
fun backgroundDelegateOwnsOnlyItsProfiledKeys() {
    val source = File(
        "src/main/java/com/ruben/launcherruby/ui/settings/SettingsMusicBackgroundController.kt"
    ).readText()
    listOf(
        "Prefs.Key.ANIMATED_BG_MODE",
        "Prefs.Key.MUSIC_BACKGROUND_STYLE",
        "Prefs.Key.MUSIC_CANVAS_BACKGROUND",
        "Prefs.Key.MUSIC_CANVAS_INTENSITY"
    ).forEach { key -> assertTrue(source.contains(key)) }
    assertFalse(source.contains("Prefs.Key.WAVE_MODE"))
    assertFalse(source.contains("Prefs.Key.MUSIC_PROGRESS_STYLE"))
}
```

Add source contracts that require `SettingsMusicController` to call
`backgroundController.bind(binding)` and `backgroundController.dismissDialogs()`, and reject
the four background keys from the facade after extraction. Preserve the existing tests proving
that mode/style changes do not write `MUSIC_CANVAS_BACKGROUND`.

- [ ] **Step 2: Run RED**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.ui.settings.MusicBackgroundSettingsContractTest' --tests 'com.ruben.launcherruby.ui.settings.SettingsMusicDelegationContractTest' --console=plain
```

Expected: compilation or source-contract failure because
`SettingsMusicBackgroundController` and facade delegation do not exist.

- [ ] **Step 3: Extract background behavior without changing writes**

Move the existing dynamic background, widget style, Canvas enablement, Canvas intensity,
recursive enablement, normalization, presentation refresh, and dynamic/Canvas warning-dialog
methods into `SettingsMusicBackgroundController`.

The bind order is:

```kotlin
fun bind(binding: TabFeaturesMusicBinding) {
    configureDynamicAlbumBackground(binding)
    configureMusicBackgroundStyle(binding)
    configureCanvasBackground(binding)
    configureCanvasIntensity(binding)
}
```

Keep `MusicBackgroundStylePolicy.normalize` and
`MusicBackgroundStylePolicy.areCanvasControlsEnabled` as the only shared background-style
policy. Track one `AlertDialog?` in this delegate; every dialog replaces/dismisses the previous
one and clears itself from `setOnDismissListener`.

- [ ] **Step 4: Wire the facade**

Instantiate the delegate in `SettingsMusicController`, replace the four configure calls with one
`backgroundController.bind(binding)`, and call its teardown method. Do not alter the public
constructor or public methods.

- [ ] **Step 5: Run GREEN and commit**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.ui.settings.MusicBackgroundSettingsContractTest' --tests 'com.ruben.launcherruby.ui.settings.SettingsMusicDelegationContractTest' --tests 'com.ruben.launcherruby.ui.home.music.MusicBackgroundStylePolicyTest' compileDebugKotlin --console=plain
git add app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsMusicBackgroundController.kt app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsMusicController.kt app/src/test/java/com/ruben/launcherruby/ui/settings/MusicBackgroundSettingsContractTest.kt app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsMusicDelegationContractTest.kt
git commit -m "refactor: extract settings music background"
```

---

### Task 2: Extract Music Presentation And Wave Ownership

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsMusicPresentationController.kt`
- Create: `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsMusicWaveController.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsMusicController.kt`
- Modify: `app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsMusicDelegationContractTest.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsMusicWaveLifecycleContractTest.kt`

**Interfaces:**
- Produces:

```kotlin
internal class SettingsMusicPresentationController(
    private val activity: AppCompatActivity,
    private val profilePrefs: ProfilePrefsManager,
    private val updateButtonState: (TextView?, Boolean) -> Unit,
    private val showInfo: (String, String) -> Unit
) {
    fun bind(binding: TabFeaturesMusicBinding)
}

internal class SettingsMusicWaveController(
    private val activity: AppCompatActivity,
    private val profilePrefs: ProfilePrefsManager,
    private val updateButtonState: (TextView?, Boolean) -> Unit
) {
    fun bind(binding: TabFeaturesMusicBinding)
    fun onRecordAudioPermissionGranted()
    fun dismissDialogs()
}
```

- The facade retains `REQ_RECORD_AUDIO` as its public compatibility constant.

- [ ] **Step 1: Write failing delegate and lifecycle contracts**

Require the facade bind order:

```kotlin
backgroundController.bind(binding)
presentationController.bind(binding)
waveController.bind(binding)
```

Require `onRecordAudioPermissionGranted()` and `dismissDialogs()` to delegate to the wave
owner. Verify the wave source uses `WeakReference<TabFeaturesMusicBinding>`, checks
`root.isAttachedToWindow`, clears the weak reference during teardown, and owns only
`Prefs.Key.WAVE_MODE`.

Verify the presentation source owns exactly these preferences/actions:

```kotlin
Prefs.Key.AUTO_RESUME
Prefs.Key.SHOW_MUSIC_WIDGET
Prefs.Key.VINYL_EFFECT
Prefs.Key.MUSIC_PROGRESS_STYLE
Intent.ACTION_VIEW
```

- [ ] **Step 2: Run RED**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.ui.settings.SettingsMusicDelegationContractTest' --tests 'com.ruben.launcherruby.ui.settings.SettingsMusicWaveLifecycleContractTest' --console=plain
```

Expected: failure because both delegates and ownership calls are absent.

- [ ] **Step 3: Extract presentation behavior**

Move generic boolean toggle binding, Auto Resume, widget visibility, vinyl, progress style, all
Music information buttons, and True Shuffle launch/error behavior to
`SettingsMusicPresentationController`. Keep current labels/messages byte-for-byte and preserve
the existing values `line`, `block`, and `ring`.

- [ ] **Step 4: Extract wave behavior and teardown**

Move wave binding, mode rendering, reactive confirmation, permission request, permission-granted
handling, attached-view guard, and reactive status feedback to
`SettingsMusicWaveController`. During `dismissDialogs()`:

```kotlin
activeDialog?.dismiss()
activeDialog = null
waveBinding?.clear()
waveBinding = null
```

Do not persist reactive mode before permission is granted.

- [ ] **Step 5: Reduce the facade and run GREEN**

`SettingsMusicController` must contain constructor wiring plus its three public methods, but no
preference key, dialog inflation, weak binding, permission API, or click listener.

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.ui.settings.*Music*Test' compileDebugKotlin --console=plain
```

- [ ] **Step 6: Commit**

```bash
git add app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsMusicController.kt app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsMusicPresentationController.kt app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsMusicWaveController.kt app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsMusicDelegationContractTest.kt app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsMusicWaveLifecycleContractTest.kt
git commit -m "refactor: delegate settings music domains"
```

---

### Task 3: Extract Theme, Motion, And Brightness

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsThemeMotionController.kt`
- Create: `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsBrightnessController.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsDisplayController.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsDisplayDelegationContractTest.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsBrightnessPolicyTest.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/core/theme/MotionSettingsManagerTest.kt`

**Interfaces:**
- Produces:

```kotlin
internal class SettingsThemeMotionController(
    private val activity: AppCompatActivity,
    private val profilePrefs: ProfilePrefsManager,
    private val updateButtonState: (TextView?, Boolean) -> Unit,
    private val applyMotionSettings: () -> Unit,
    private val showInfo: (String, String) -> Unit
) {
    fun bind(binding: TabDisplayDarkmodeBinding)
}

internal class SettingsBrightnessController(
    private val profilePrefs: ProfilePrefsManager,
    private val updateButtonState: (TextView?, Boolean) -> Unit,
    private val applyBrightness: (Float) -> Unit
) {
    fun bind(binding: TabDisplayBrightnessBinding)
    fun applyStoredBrightness()
}

internal object SettingsBrightnessPolicy {
    fun normalizedLevel(value: Int): Int = value.coerceIn(10, 100)
    fun seekProgress(level: Int): Int = normalizedLevel(level) - 10
    fun levelFromSeek(progress: Int): Int = (progress + 10).coerceIn(10, 100)
    fun windowBrightness(value: Int): Float = normalizedLevel(value) / 100f
}
```

- `SettingsDisplayController` adds public `applyStoredBrightness()` for
  `SettingsActivity.onResume()`.

- [ ] **Step 1: Write failing brightness policy and delegation tests**

Cover brightness boundaries:

```kotlin
@Test fun brightnessClampsToAndroidNineSafeRange() {
    assertEquals(10, SettingsBrightnessPolicy.normalizedLevel(-1))
    assertEquals(55, SettingsBrightnessPolicy.normalizedLevel(55))
    assertEquals(100, SettingsBrightnessPolicy.normalizedLevel(120))
    assertEquals(0, SettingsBrightnessPolicy.seekProgress(10))
    assertEquals(90, SettingsBrightnessPolicy.seekProgress(100))
    assertEquals(10, SettingsBrightnessPolicy.levelFromSeek(0))
    assertEquals(100, SettingsBrightnessPolicy.levelFromSeek(90))
    assertEquals(0.1f, SettingsBrightnessPolicy.windowBrightness(0), 0.0001f)
    assertEquals(1.0f, SettingsBrightnessPolicy.windowBrightness(100), 0.0001f)
}
```

The source contract requires `bindDarkMode` to call only
`themeMotionController.bind(binding)`, `bindBrightness` to call only
`brightnessController.bind(binding)`, and the facade to contain none of the theme, motion,
keep-screen, or brightness preference keys after extraction.

- [ ] **Step 2: Run RED**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.ui.settings.SettingsDisplayDelegationContractTest' --tests 'com.ruben.launcherruby.ui.settings.SettingsBrightnessPolicyTest' --console=plain
```

- [ ] **Step 3: Extract theme/motion behavior**

Move dark-mode buttons, keep-screen flag handling, preset/custom motion selection, switch seeding,
render suppression, reduce-motion-while-driving, and existing information messages. Preserve
`MotionSettingsManager.normalize/config` as the single motion policy and preserve the current
callback invocation cadence.

Add `MotionSettingsManagerTest` characterization for legacy `reduced`/`normal` aliases,
unknown-mode fallback to `medium`, and the exact OFF/LOW/MEDIUM/HIGH preset configurations.

- [ ] **Step 4: Extract brightness behavior**

Move manual/auto mode selection, slider listener, text rendering, persistence, and brightness
application. Initial bind may apply the stored brightness but must not write either brightness
preference. `applyStoredBrightness()` applies only when mode is `manual`.

- [ ] **Step 5: Run GREEN and commit**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.ui.settings.SettingsDisplayDelegationContractTest' --tests 'com.ruben.launcherruby.ui.settings.SettingsBrightnessPolicyTest' --tests 'com.ruben.launcherruby.core.theme.MotionSettingsManagerTest' compileDebugKotlin --console=plain
git add app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsThemeMotionController.kt app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsBrightnessController.kt app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsDisplayController.kt app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsDisplayDelegationContractTest.kt app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsBrightnessPolicyTest.kt app/src/test/java/com/ruben/launcherruby/core/theme/MotionSettingsManagerTest.kt
git commit -m "refactor: extract settings display motion and brightness"
```

---

### Task 4: Extract Night Mode And LED

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsNightModeController.kt`
- Create: `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsLedController.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsDisplayController.kt`
- Modify: `app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsDisplayDelegationContractTest.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsDisplayModePolicyTest.kt`

**Interfaces:**
- Produces:

```kotlin
internal class SettingsNightModeController(
    private val profilePrefs: ProfilePrefsManager,
    private val updateButtonState: (TextView?, Boolean) -> Unit
) {
    fun bind(binding: TabDisplayNocheBinding)
}

internal class SettingsLedController(
    private val activity: AppCompatActivity,
    private val profilePrefs: ProfilePrefsManager,
    private val updateButtonState: (TextView?, Boolean) -> Unit
) {
    fun bind(binding: TabDisplayLedBinding)
}

internal object SettingsDisplayModePolicy {
    fun selectedNightMode(value: String): String?
    fun isDynamicLedMode(value: String): Boolean
}
```

- [ ] **Step 1: Write failing normalization and ownership tests**

Assert `selectedNightMode` returns `auto`, `gps`, `on`, or `off` unchanged and returns
`null` for an unknown stored value, preserving the current no-selection/hidden-hours fallback.
Assert `isDynamicLedMode` is true only for `dynamic`; `static` and unknown values retain the
current static-control presentation.
Require `SettingsDisplayController.bindNoche` and `bindLed` to be one-line delegate calls and
reject night/LED keys, `SeekBar`, `Color`, and preset creation from the facade.

- [ ] **Step 2: Run RED**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.ui.settings.SettingsDisplayDelegationContractTest' --tests 'com.ruben.launcherruby.ui.settings.SettingsDisplayModePolicyTest' --console=plain
```

- [ ] **Step 3: Extract night mode**

Move night selection and hour slider binding, preserving `TIME_FORMAT = "%02d:00"`, current
preference values, initial rendering, and write-on-user-action behavior.

- [ ] **Step 4: Extract LED behavior**

Move dynamic/static selection, RGB sliders, preview, stored ARGB value, OEM synchronization, and
programmatic preset chips. Preserve preset colors, dimensions, listener order, and the existing
single synchronization call per completed user change.

- [ ] **Step 5: Reduce the facade, run GREEN, and commit**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.ui.settings.SettingsDisplay*Test' compileDebugKotlin lintDebug --console=plain
git add app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsDisplayController.kt app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsNightModeController.kt app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsLedController.kt app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsDisplayDelegationContractTest.kt app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsDisplayModePolicyTest.kt
git commit -m "refactor: delegate settings display domains"
```

---

### Task 5: Split Settings Styling Behind Its Facade

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsControlStyler.kt`
- Create: `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsHierarchyStyler.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsUiStyler.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsStylingDelegationContractTest.kt`
- Modify: `app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsPalettePolicyTest.kt`

**Interfaces:**
- Produces:

```kotlin
internal class SettingsControlStyler(
    private val context: Context,
    private val profilePrefs: ProfilePrefsManager
) {
    fun applySettingsChrome(
        animatedBackground: AnimatedGradientView,
        sidebarContainer: MaterialCardView,
        sidebar: View,
        sidebarSelection: View,
        backButton: TextView
    )
    fun applySegmentOptionState(option: TextView, selected: Boolean, styleBackground: Boolean)
    fun applySectionTabState(tab: TextView, active: Boolean)
    fun createThemeBackground(active: Boolean, lightTheme: Boolean): GradientDrawable
    fun themeChipTextColor(active: Boolean, lightTheme: Boolean): Int
    fun updateThemeChip(chip: TextView, theme: String, lightTheme: Boolean)
    fun sectionTabTextColor(active: Boolean): Int
    fun featureTabBackgroundColor(active: Boolean): Int
    internal fun styleMaterialButton(button: MaterialButton)
    internal fun styleInlineTextControl(textView: TextView)
    internal fun styleSettingsSurface(view: View)
}

internal class SettingsHierarchyStyler(
    private val context: Context,
    private val profilePrefs: ProfilePrefsManager,
    private val controls: SettingsControlStyler
) {
    fun applyCommonTabStyle(root: View)
    fun applyLightThemeContrast(root: View)
}
```

- `SettingsUiStyler` retains every current public method and adds
  `applySectionTabState(tab: TextView, active: Boolean)`.

- [ ] **Step 1: Write failing facade/delegate contracts**

Require the facade to contain only delegate construction, `dp`, theme-state lookup, and public
forwarding methods. Require recursive traversal methods only in `SettingsHierarchyStyler`,
control/drawable methods only in `SettingsControlStyler`, and
`SettingsPalettePolicy.forTheme` as the palette source in both paths.

Add palette regression assertions for current Light selected/control/text/stroke colors and dark
fallback behavior before moving constants.

- [ ] **Step 2: Run RED**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.ui.settings.SettingsStylingDelegationContractTest' --tests 'com.ruben.launcherruby.ui.settings.SettingsPalettePolicyTest' --console=plain
```

- [ ] **Step 3: Extract control styling**

Move Settings chrome, chips, segment options, section tabs, Material buttons, inline controls,
surface reconstruction, rounded drawables, and related constants to `SettingsControlStyler`.
`applySectionTabState` must preserve selected, alpha, fake-bold, text color, background tint,
and invalidation behavior currently implemented by `SettingsActivity.actualizarTabDisplay`.

- [ ] **Step 4: Extract hierarchy traversal**

Move direct-block normalization, recursive minimum touch target logic, recursive Light/Dark
contrast traversal, text correction, managed-color detection, divider correction, background
inspection, and hierarchy tags to `SettingsHierarchyStyler`. Delegate styling of recognized
controls/surfaces to `SettingsControlStyler`.

- [ ] **Step 5: Rebuild the facade and run GREEN**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.ui.settings.SettingsStylingDelegationContractTest' --tests 'com.ruben.launcherruby.ui.settings.SettingsPalettePolicyTest' --tests 'com.ruben.launcherruby.ui.settings.SettingsXmlHierarchyContractTest' compileDebugKotlin lintDebug --console=plain
```

- [ ] **Step 6: Commit**

```bash
git add app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsUiStyler.kt app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsControlStyler.kt app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsHierarchyStyler.kt app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsStylingDelegationContractTest.kt app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsPalettePolicyTest.kt
git commit -m "refactor: split settings styling responsibilities"
```

---

### Task 6: Clarify SettingsActivity Composition

**Files:**
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/activities/SettingsActivity.kt`
- Modify: `app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsShellIntegrationContractTest.kt`
- Modify: `app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsTeardownCoordinatorTest.kt`

**Interfaces:**
- Consumes: `SettingsDisplayController.applyStoredBrightness()`,
  `SettingsUiStyler.applySectionTabState(TextView, Boolean)`,
  `SettingsUiStyler.dp(Int)`, and `SettingsImageController` public methods.
- Produces: an Activity that remains the framework owner while delegating domain presentation.

- [ ] **Step 1: Write failing Activity composition contracts**

Require:

```kotlin
settingsDisplayController.applyStoredBrightness()
settingsUiStyler::applySectionTabState
settingsUiStyler::dp
settingsImageController::loadImageAsync
```

Reject `actualizarTabDisplay`, `dpSettings`, `cargarImagenAsync`,
`nombreImagenPerfil`, `procesarImagenSeleccionada`, and
`aplicarBrilloGuardado` declarations from the Activity. Keep tests requiring Activity Result
launchers, route restoration, permission callbacks, and
`SettingsTeardownCoordinator.run` before `super.onDestroy()`.

- [ ] **Step 2: Run RED**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.ui.settings.SettingsShellIntegrationContractTest' --tests 'com.ruben.launcherruby.ui.settings.SettingsTeardownCoordinatorTest' --console=plain
```

- [ ] **Step 3: Remove forwarding helpers**

Pass method references directly to section/user controllers. Inline profile image naming and
selected-image processing in the two Activity Result callbacks through
`SettingsImageController`. Replace the onResume brightness preference logic with the Display
facade call. Keep `aplicarBrillo(Float)` as the framework window callback and keep global info,
thermal, reboot, reset, diagnostics, route, and permission operations in the Activity.

- [ ] **Step 4: Verify lifecycle ownership**

Ensure `SettingsMusicController.dismissDialogs()` remains guarded by lazy initialization in
`onDestroy`, and no newly extracted controller is initialized only for teardown. Preserve
Connections/Wi-Fi/sidebar cleanup order and `super.onDestroy()` last.

- [ ] **Step 5: Run GREEN and commit**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.ui.settings.*' compileDebugKotlin lintDebug --console=plain
git add app/src/main/java/com/ruben/launcherruby/ui/activities/SettingsActivity.kt app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsShellIntegrationContractTest.kt app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsTeardownCoordinatorTest.kt
git commit -m "refactor: clarify settings activity composition"
```

---

### Task 7: Full Review And Verification

- [ ] **Step 1: Audit requirement coverage**

Confirm the diff contains no file under `app/src/main/res`, no Home/Maps/CAN/Wi-Fi/Health
production file, no Gradle or manifest change, and no preference key/value/default change.

- [ ] **Step 2: Audit facade and lifecycle compatibility**

Confirm every original public Music, Display, and UiStyler entry point remains callable; every
Music dialog and weak binding is released through the facade; Display and styling delegates retain
no binding or queued work; and teardown does not initialize a lazy controller.

- [ ] **Step 3: Run complete verification**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest compileDebugKotlin lintDebug --console=plain
./scripts/check-concurrency-patterns.sh
NO_COLOR=1 ./scripts/audit-code.sh quick
git diff --check master...HEAD
```

- [ ] **Step 4: Record final state**

```bash
git status --short --branch
git log --oneline --decorate master..HEAD
git diff --stat master...HEAD
```

Do not generate an APK, merge, push, remove the worktree, delete the branch, or alter the existing
safety stash without explicit approval.
