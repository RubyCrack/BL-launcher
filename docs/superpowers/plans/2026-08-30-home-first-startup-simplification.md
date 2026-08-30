# Home-first Startup Simplification Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Remove custom splash support from the launch hot path and Settings, then harden profile launch validation without changing valid profile, wallpaper, or auto-launch behavior.

**Architecture:** Keep launch presentation limited to a static theme color and let both Activities reach their first content frame without user-image decoding. Collapse Appearance > Backgrounds to the existing wallpaper controller, remove dead splash preferences, and place profile validation in the pure `MainProfileLaunchPolicy` boundary before any preference mutation.

**Tech Stack:** Kotlin, Android 9 APIs, XML resources, AndroidX Activity Result APIs, JUnit 4 source-contract and pure JVM tests, Gradle Android plugin.

**Spec:** `docs/superpowers/specs/2026-08-30-home-first-startup-simplification-design.md`

## Global Constraints

- Android 9 head units remain the primary target.
- Wallpaper selection, preparation, rendering, and cache behavior must remain unchanged.
- Valid `PAPA` and `RUBEN` routing, default profile behavior, boot-session behavior, and music auto-launch timing must remain unchanged.
- Legacy splash preferences and files are ignored; no startup migration or automatic deletion is added.
- Map startup timing and staged-startup delays remain unchanged.
- Do not generate an APK.

---

## File Structure

- Delete `app/src/main/java/com/ruben/launcherruby/ui/home/startup/HomeEntryPresentationPolicy.kt`: its only responsibility is splash gating.
- Delete `app/src/test/java/com/ruben/launcherruby/ui/home/startup/HomeEntryPresentationPolicyTest.kt`: replaced by the launch source contract.
- Create `app/src/test/java/com/ruben/launcherruby/ui/home/startup/HomeSplashRetirementContractTest.kt`: guards against reintroducing synchronous splash work.
- Modify `app/src/main/java/com/ruben/launcherruby/ui/activities/MainActivity.kt`: remove custom splash decode and fall back to selector for invalid requested profiles.
- Modify `app/src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt`: remove custom splash decode and policy dependency.
- Modify `app/src/main/java/com/ruben/launcherruby/core/theme/LauncherBackgrounds.kt`: retain wallpaper-only responsibilities.
- Modify `app/src/main/AndroidManifest.xml` and `app/src/main/res/values/themes.xml`: use a static launch color for Main.
- Delete `app/src/main/res/drawable/splash_background.xml`: the icon splash is no longer part of launch presentation.
- Modify `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsImageController.kt`: expose wallpaper-specific processing.
- Modify `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsThemeController.kt`: remove splash binding and picker dependency.
- Modify `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsAppearanceSectionController.kt`: render wallpaper directly for Backgrounds.
- Modify `app/src/main/java/com/ruben/launcherruby/ui/activities/SettingsActivity.kt`: keep one image picker for wallpaper.
- Delete `app/src/main/res/layout/tab_appearance_backgrounds.xml` and `app/src/main/res/layout/tab_features_splash.xml`: remove obsolete nested splash UI.
- Modify `app/src/main/res/layout/section_tabs.xml`: remove the dormant splash tab identifier.
- Modify `app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsShellIntegrationContractTest.kt`: enforce wallpaper-only composition.
- Modify `app/src/main/java/com/ruben/launcherruby/core/prefs/Prefs.kt` and `PrefsScope.kt`: remove splash declarations and classification.
- Modify `app/src/main/java/com/ruben/launcherruby/ui/main/profile/MainProfileLaunchPolicy.kt`: validate profile identifiers in a pure boundary.
- Modify `app/src/main/java/com/ruben/launcherruby/ui/main/profile/MainProfileLaunchController.kt`: reject invalid profiles before mutation.
- Modify `app/src/test/java/com/ruben/launcherruby/ui/main/profile/MainProfileLaunchPolicyTest.kt`: cover valid and invalid profiles.
- Create `app/src/test/java/com/ruben/launcherruby/ui/main/profile/MainProfileLaunchControllerContractTest.kt`: verify validation precedes persistence.
- Modify `app/src/test/java/com/ruben/launcherruby/ui/home/startup/HomeStagedStartupControllerTest.kt`: guard completed startup across lifecycle re-entry.

---

### Task 1: Remove Custom Splash From Activity Startup

**Files:**
- Create: `app/src/test/java/com/ruben/launcherruby/ui/home/startup/HomeSplashRetirementContractTest.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/activities/MainActivity.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/core/theme/LauncherBackgrounds.kt`
- Modify: `app/src/main/AndroidManifest.xml`
- Modify: `app/src/main/res/values/themes.xml`
- Delete: `app/src/main/java/com/ruben/launcherruby/ui/home/startup/HomeEntryPresentationPolicy.kt`
- Delete: `app/src/test/java/com/ruben/launcherruby/ui/home/startup/HomeEntryPresentationPolicyTest.kt`
- Delete: `app/src/main/res/drawable/splash_background.xml`

**Interfaces:**
- Consumes: `Theme.LauncherRuby.Home` static `@color/home_launch_bg` behavior.
- Produces: `Theme.LauncherRuby.Launch`, a static Main launch theme with no bitmap; no `applyCustomSplash` runtime API.

- [ ] **Step 1: Write the failing launch contract**

Create a source-contract test that reads Main, Home, `LauncherBackgrounds`, manifest, and themes:

```kotlin
class HomeSplashRetirementContractTest {
    private val main = File("src/main/java/com/ruben/launcherruby/ui/activities/MainActivity.kt").readText()
    private val home = File("src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt").readText()
    private val backgrounds = File("src/main/java/com/ruben/launcherruby/core/theme/LauncherBackgrounds.kt").readText()
    private val manifest = File("src/main/AndroidManifest.xml").readText()
    private val themes = File("src/main/res/values/themes.xml").readText()

    @Test fun startupDoesNotDecodeCustomSplash() {
        assertFalse(main.contains("applyCustomSplash"))
        assertFalse(home.contains("applyCustomSplash"))
        assertFalse(backgrounds.contains("fun applyCustomSplash"))
        assertFalse(backgrounds.contains("SPLASH_PATH"))
    }

    @Test fun mainUsesStaticLaunchTheme() {
        assertTrue(manifest.contains("android:theme=\"@style/Theme.LauncherRuby.Launch\""))
        assertTrue(themes.contains("name=\"Theme.LauncherRuby.Launch\""))
        assertTrue(themes.contains("<item name=\"android:windowBackground\">@color/home_launch_bg</item>"))
        assertFalse(themes.contains("Theme.LauncherRuby.Splash"))
    }
}
```

- [ ] **Step 2: Run the contract and verify it fails**

Run:

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.ui.home.startup.HomeSplashRetirementContractTest --console=plain
```

Expected: FAIL because the Activities still call `applyCustomSplash` and Main still references `Theme.LauncherRuby.Splash`.

- [ ] **Step 3: Remove splash runtime behavior**

Implement these exact changes:

```kotlin
// MainActivity.onCreate: remove LauncherBackgrounds.applyCustomSplash(...).
// MainActivity.inflarUI: after setContentView(binding.root):
window.setBackgroundDrawable(null)
```

```kotlin
// HomeActivity.routeSystemEntry: keep profile setup, remove only this block:
if (HomeEntryPresentationPolicy.shouldApplySplash(initialCreate)) {
    LauncherBackgrounds.applyCustomSplash(this, window, profilePrefs)
}
```

Delete `LauncherBackgrounds.applyCustomSplash`, its `Window` and `BitmapDrawable` imports, and splash-specific comments. Do not alter `renderWallpaper`, `prepareForFramebuffer`, or wallpaper cache code. Delete `HomeEntryPresentationPolicy` and its old test.

Change Main's manifest theme and theme resource:

```xml
android:theme="@style/Theme.LauncherRuby.Launch"
```

```xml
<style name="Theme.LauncherRuby.Launch" parent="Theme.LauncherRuby">
    <item name="android:windowBackground">@color/home_launch_bg</item>
</style>
```

Delete `splash_background.xml`. Remove `setTheme(R.style.Theme_LauncherRuby)` from `MainActivity.onCreate` so the manifest launch theme remains effective until the selector content is ready.

- [ ] **Step 4: Run targeted launch and lifecycle tests**

Run:

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.ui.home.startup.HomeSplashRetirementContractTest --tests com.ruben.launcherruby.core.startup.ProfileSessionCoordinatorTest --console=plain
```

Expected: PASS.

- [ ] **Step 5: Commit the runtime removal**

```bash
git add app/src/main/AndroidManifest.xml app/src/main/res/values/themes.xml app/src/main/java/com/ruben/launcherruby/ui/activities/MainActivity.kt app/src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt app/src/main/java/com/ruben/launcherruby/core/theme/LauncherBackgrounds.kt app/src/main/java/com/ruben/launcherruby/ui/home/startup/HomeEntryPresentationPolicy.kt app/src/test/java/com/ruben/launcherruby/ui/home/startup/HomeEntryPresentationPolicyTest.kt app/src/test/java/com/ruben/launcherruby/ui/home/startup/HomeSplashRetirementContractTest.kt app/src/main/res/drawable/splash_background.xml
git commit -m "perf: remove custom splash from startup"
```

---

### Task 2: Collapse Background Settings To Wallpaper Only

**Files:**
- Modify: `app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsShellIntegrationContractTest.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/activities/SettingsActivity.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsImageController.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsThemeController.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsAppearanceSectionController.kt`
- Modify: `app/src/main/res/layout/section_tabs.xml`
- Delete: `app/src/main/res/layout/tab_appearance_backgrounds.xml`
- Delete: `app/src/main/res/layout/tab_features_splash.xml`

**Interfaces:**
- Consumes: `SettingsImageController.profileImageName(String)` and wallpaper preparation APIs.
- Produces: `SettingsImageController.processSelectedWallpaper(Uri, String)`; Backgrounds renders the existing wallpaper page directly.

- [ ] **Step 1: Change the Settings contract to wallpaper-only expectations**

Replace the two-picker test with assertions equivalent to:

```kotlin
@Test fun imageResultUsesWallpaperSpecificProcessing() {
    val wallpaper = KotlinSourceContract.rawLambdaBodyAfter(
        activity,
        "private val pickWallpaper = registerForActivityResult"
    )
    StylingSourceContractAssertions.assertTokensOnce(
        wallpaper,
        "settingsImageController.processSelectedWallpaper(" +
            "it, settingsImageController.profileImageName(\"wallpaper_custom.jpg\"))"
    )
    assertFalse(activity.contains("pickSplash"))
    assertFalse(activity.contains("Prefs.Key.SPLASH_PATH"))
}
```

Update the launcher count from `2` to `1`, and add source files for the appearance, theme, and image controllers to assert none contains `Splash`, `splash`, or `isWallpaper`.

- [ ] **Step 2: Run the Settings contract and verify it fails**

Run:

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.ui.settings.SettingsShellIntegrationContractTest --console=plain
```

Expected: FAIL because both wallpaper and splash paths still exist.

- [ ] **Step 3: Narrow image processing to wallpaper**

Replace the generic method with:

```kotlin
fun processSelectedWallpaper(uri: Uri, name: String) {
    lifecycleScope.launch {
        val path = FileUtils.guardarImagenLocal(context, uri, name) ?: return@launch
        profilePrefs.remove(Prefs.Key.WALLPAPER_PREPARED_PATH)
        profilePrefs.putString(Prefs.Key.WALLPAPER_PATH, path)
        LauncherBackgrounds.invalidateWallpaperCache()
        val prepared = withContext(ioDispatcher) {
            LauncherBackgrounds.prepareForFramebuffer(context, path)
        }
        if (prepared != null) profilePrefs.putString(Prefs.Key.WALLPAPER_PREPARED_PATH, prepared)
        applyWallpaper(path)
        AlertUtils.show(context, "Imagen guardada ✓")
        onWallpaperSaved()
    }
}
```

Remove `onSplashSaved` from the constructor. Preserve `loadImageAsync`, `applyWallpaper`, and bitmap sampling behavior.

- [ ] **Step 4: Remove splash composition from Settings**

In `SettingsActivity`, remove `pickSplash`, its callback, and constructor parameters passed to `SettingsImageController` and `SettingsThemeController`. Call:

```kotlin
settingsImageController.processSelectedWallpaper(
    it,
    settingsImageController.profileImageName("wallpaper_custom.jpg")
)
```

In `SettingsThemeController`, remove `TabFeaturesSplashBinding`, `pickSplash`, and `bindSplash`.

In `SettingsAppearanceSectionController`, remove `backgroundSubtab`, `onSplashSaved`, `showSplash`, and `TabAppearanceBackgroundsBinding`. Implement:

```kotlin
private fun showBackgrounds(container: FrameLayout) {
    showWallpaper(container)
}
```

Return `null` from `currentNestedTab()` for Backgrounds and ignore obsolete nested values during restore. Delete the two splash/background-group layouts and remove `tabSplash` from the unused legacy `section_tabs.xml` without changing its remaining views.

- [ ] **Step 5: Run Settings and navigation tests**

Run:

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.ui.settings.*' --console=plain
```

Expected: PASS, including saved-state and nested-navigation contracts.

- [ ] **Step 6: Commit the Settings simplification**

```bash
git add app/src/main/java/com/ruben/launcherruby/ui/activities/SettingsActivity.kt app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsImageController.kt app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsThemeController.kt app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsAppearanceSectionController.kt app/src/main/res/layout/section_tabs.xml app/src/main/res/layout/tab_appearance_backgrounds.xml app/src/main/res/layout/tab_features_splash.xml app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsShellIntegrationContractTest.kt
git commit -m "refactor: remove splash settings"
```

---

### Task 3: Remove Dead Splash Preferences

**Files:**
- Modify: `app/src/main/java/com/ruben/launcherruby/core/prefs/Prefs.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/core/prefs/PrefsScope.kt`
- Test: `app/src/test/java/com/ruben/launcherruby/core/prefs/PrefsScopeTest.kt`

**Interfaces:**
- Consumes: the reflection contract that every declared key belongs to exactly one scope.
- Produces: no active `SPLASH_PATH` or `SPLASH_PREPARED_PATH` declaration.

- [ ] **Step 1: Add a retirement assertion**

Add to `PrefsScopeTest`:

```kotlin
@Test fun splashKeys_areRetired() {
    assertTrue(clavesDeclaradas().none { it == "splash_path" || it == "splash_prepared_path" })
    assertTrue(PrefsScope.ALL.none { it == "splash_path" || it == "splash_prepared_path" })
}
```

- [ ] **Step 2: Run the preference test and verify it fails**

Run:

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.core.prefs.PrefsScopeTest --console=plain
```

Expected: FAIL because both keys are still declared and profiled.

- [ ] **Step 3: Remove splash keys and defaults**

Delete `SPLASH_PATH` and `SPLASH_PREPARED_PATH` from `Prefs.Key`, `Prefs.Default`, and `PrefsScope.PROFILED`. Do not alter wallpaper keys.

- [ ] **Step 4: Verify no active splash symbols remain**

Run:

```bash
rg -n "SPLASH_|applyCustomSplash|pickSplash|bindSplash|tabSplash|theme_spl|tab_features_splash" app/src/main
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.core.prefs.PrefsScopeTest --console=plain
```

Expected: `rg` returns no matches and the test passes.

- [ ] **Step 5: Commit preference cleanup**

```bash
git add app/src/main/java/com/ruben/launcherruby/core/prefs/Prefs.kt app/src/main/java/com/ruben/launcherruby/core/prefs/PrefsScope.kt app/src/test/java/com/ruben/launcherruby/core/prefs/PrefsScopeTest.kt
git commit -m "refactor: retire splash preferences"
```

---

### Task 4: Reject Invalid Profiles Before Persistence

**Files:**
- Modify: `app/src/test/java/com/ruben/launcherruby/ui/main/profile/MainProfileLaunchPolicyTest.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/ui/main/profile/MainProfileLaunchControllerContractTest.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/main/profile/MainProfileLaunchPolicy.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/main/profile/MainProfileLaunchController.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/activities/MainActivity.kt`

**Interfaces:**
- Produces: `MainProfileLaunchPolicy.isSupportedProfile(String): Boolean` and `MainProfileLaunchController.launchProfile(...): Boolean` where `false` means the request was rejected before side effects.
- Consumes: `ProfilePrefsManager.PROFILES`, existing target resolution, and `MainActivity.inflarUI()`.

- [ ] **Step 1: Write failing policy and ordering tests**

Add pure tests:

```kotlin
@Test fun knownProfilesAreSupported() {
    assertTrue(MainProfileLaunchPolicy.isSupportedProfile("PAPA"))
    assertTrue(MainProfileLaunchPolicy.isSupportedProfile("RUBEN"))
}

@Test fun unknownProfileIsRejected() {
    assertFalse(MainProfileLaunchPolicy.isSupportedProfile("UNKNOWN"))
}
```

Create a self-contained source contract that verifies ordering:

```kotlin
class MainProfileLaunchControllerContractTest {
    private val controller = File(
        "src/main/java/com/ruben/launcherruby/ui/main/profile/MainProfileLaunchController.kt"
    ).readText()
    private val main = File(
        "src/main/java/com/ruben/launcherruby/ui/activities/MainActivity.kt"
    ).readText()

    @Test fun validationPrecedesProfileMutation() {
        val guard = controller.indexOf(
            "if (!MainProfileLaunchPolicy.isSupportedProfile(profile)) return false"
        )
        val mutation = controller.indexOf("profilePrefs.setActiveProfile(profile)")
        assertTrue(guard >= 0)
        assertTrue(mutation > guard)
    }

    @Test fun invalidRequestedProfileReturnsToSelector() {
        assertTrue(
            main.contains(
                "if (!profileLaunchController.launchProfile(requestedProfile)) inflarUI()"
            )
        )
    }
}
```

Also assert Main handles a false result with `inflarUI()`.

- [ ] **Step 2: Run targeted tests and verify they fail**

Run:

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.ui.main.profile.*' --console=plain
```

Expected: FAIL because no validation API or Boolean result exists.

- [ ] **Step 3: Implement validation before mutation**

Add:

```kotlin
fun isSupportedProfile(profile: String): Boolean = profile in ProfilePrefsManager.PROFILES
```

Change `MainProfileLaunchController.launchProfile` to return `Boolean`, guard first, and return `true` after dispatching the valid target:

```kotlin
if (!MainProfileLaunchPolicy.isSupportedProfile(profile)) return false
profilePrefs.setActiveProfile(profile)
// existing valid launch behavior
return true
```

Change only the requested-extra branch in Main:

```kotlin
requestedProfile != null -> {
    if (!profileLaunchController.launchProfile(requestedProfile)) inflarUI()
}
```

Existing valid call sites may ignore the Boolean result.

- [ ] **Step 4: Run profile and release-candidate tests**

Run:

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.ui.main.profile.*' --tests com.ruben.launcherruby.core.startup.ProfileSessionCoordinatorTest --tests com.ruben.launcherruby.ui.home.HomeReleaseCandidateScenarioTest --console=plain
```

Expected: PASS.

- [ ] **Step 5: Commit profile hardening**

```bash
git add app/src/main/java/com/ruben/launcherruby/ui/main/profile/MainProfileLaunchPolicy.kt app/src/main/java/com/ruben/launcherruby/ui/main/profile/MainProfileLaunchController.kt app/src/main/java/com/ruben/launcherruby/ui/activities/MainActivity.kt app/src/test/java/com/ruben/launcherruby/ui/main/profile/MainProfileLaunchPolicyTest.kt app/src/test/java/com/ruben/launcherruby/ui/main/profile/MainProfileLaunchControllerContractTest.kt
git commit -m "fix: reject invalid startup profiles"
```

---

### Task 5: Lock Completed Startup Against Lifecycle Re-entry

**Files:**
- Modify: `app/src/test/java/com/ruben/launcherruby/ui/home/startup/HomeStagedStartupControllerTest.kt`

**Interfaces:**
- Consumes: existing `HomeStagedStartupController.onPaused`, `onResumed`, `isSettled`, and fake scheduler.
- Produces: a regression test proving no completed cold stage is replayed.

- [ ] **Step 1: Add the completed lifecycle regression**

Using the existing `controller(events, scheduler)` fixture, add:

```kotlin
@Test fun `completed startup remains settled after repeated lifecycle re-entry`() {
    val events = mutableListOf<String>()
    val scheduler = FakeHomeStartupScheduler()
    val controller = controller(events, scheduler)

    controller.onStarted()
    controller.onMapSubmitted()
    controller.onMapSignal(HomeSecondaryReleaseReason.MAP_CONFIGURED)
    scheduler.runAll()
    val completedEvents = events.toList()

    controller.onPaused()
    controller.onResumed()
    controller.onPaused()
    controller.onResumed()
    scheduler.runAll()

    assertTrue(controller.isSettled)
    assertEquals(completedEvents, events)
}
```

- [ ] **Step 2: Run the staged startup suite**

Run:

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.ui.home.startup.HomeStagedStartupControllerTest --console=plain
```

Expected: PASS with no production timing changes. If it fails, fix only lifecycle replay behavior; do not change `MAP_TIMEOUT_MS` or `STAGE_DELAY_MS`.

- [ ] **Step 3: Commit the lifecycle guard**

```bash
git add app/src/test/java/com/ruben/launcherruby/ui/home/startup/HomeStagedStartupControllerTest.kt
git commit -m "test: guard completed home startup lifecycle"
```

---

### Task 6: Full Verification And Graph Refresh

**Files:**
- Modify: `graphify-out/*` through the project update command; generated graph files remain governed by repository ignore rules.

**Interfaces:**
- Consumes: all prior tasks.
- Produces: a clean branch ready for review and local integration.

- [ ] **Step 1: Search for retired runtime symbols**

Run:

```bash
rg -n "SPLASH_|applyCustomSplash|pickSplash|bindSplash|tabSplash|theme_spl|tab_features_splash|Theme.LauncherRuby.Splash" app/src/main
```

Expected: no matches.

- [ ] **Step 2: Run the complete verification suite**

Run:

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest lintDebug compileDebugKotlin --console=plain
```

Expected: BUILD SUCCESSFUL. No `assembleDebug` task is run.

- [ ] **Step 3: Refresh the knowledge graph**

Run:

```bash
graphify update .
```

Expected: the AST graph no longer exposes splash runtime or Settings nodes.

- [ ] **Step 4: Verify repository integrity**

Run:

```bash
git diff master...HEAD --check
git status --short
```

Expected: no whitespace errors and no uncommitted source changes.

- [ ] **Step 5: Review the final diff**

Confirm that wallpaper methods and keys remain present, profile and auto-launch defaults are unchanged, no startup timing constants changed, and no APK exists because of this plan.
