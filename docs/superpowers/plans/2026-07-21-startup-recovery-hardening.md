# Startup Recovery Hardening Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Make all seven degraded startup scenarios converge on a usable launcher state with deterministic, tested recovery.

**Architecture:** Small pure policies own profile validation, package recovery, map capability, permission results and entry presentation. Android controllers remain side-effect adapters, while stable posted Runnables and existing atomic/lifecycle gates provide recreation and concurrency safety.

**Tech Stack:** Kotlin, Android Views, SharedPreferences, PackageManager, JUnit 4, Gradle.

## Global Constraints

- Preserve existing dashboard visuals and profile-specific state.
- Missing external apps automatically fall back to internal Home for the same profile and persist that fallback.
- Performance intentionally has no map; Classic, Card and unknown dashboard values require one.
- Denied or skipped runtime permissions continue Home without chaining notification settings.
- Repeated HOME intents never reapply splash or reschedule first-frame work.
- Deferred Activity work is lifecycle-safe and deferred process clients start at most once.
- Add no dependency, perform no network recovery and generate no APK.

---

### Task 1: Validate Stored and Activated Profiles

**Files:**
- Modify: `app/src/main/java/com/ruben/launcherruby/core/startup/ProfileSessionCoordinator.kt`
- Modify: `app/src/test/java/com/ruben/launcherruby/core/startup/ProfileSessionCoordinatorTest.kt`

**Interfaces:**
- Consumes: `ProfilePrefsManager.PROFILES` as the only valid profile set.
- Produces: `resolveStartup(...)` actions containing only `PAPA` or `RUBEN`; `activate(profile)` clears invalid input.

- [ ] **Step 1: Add failing tests for invalid stored and activated profiles**

```kotlin
@Test fun invalidStoredProfileFallsBackToValidDefault() {
    val store = FakeProfileSessionStore("UNKNOWN", true, "boot-1")
    val coordinator = ProfileSessionCoordinator(store) { "boot-1" }

    assertEquals(
        ProfileSessionCoordinator.StartupAction.LaunchProfile("RUBEN", reuseHome = false),
        coordinator.resolveStartup(false, true, defaultProfile = "RUBEN")
    )
    assertNull(store.activeProfile)
}

@Test fun invalidStoredProfileShowsSelectorWithoutValidDefault() {
    val store = FakeProfileSessionStore("UNKNOWN", true, "boot-1")
    val coordinator = ProfileSessionCoordinator(store) { "boot-1" }

    assertEquals(
        ProfileSessionCoordinator.StartupAction.ShowSelector,
        coordinator.resolveStartup(false, true, defaultProfile = "NONE")
    )
}

@Test fun invalidActivationClearsSession() {
    val store = FakeProfileSessionStore("PAPA", true, "boot-1")
    ProfileSessionCoordinator(store) { "boot-1" }.activate("UNKNOWN")
    assertNull(store.activeProfile)
    assertEquals(false, store.confirmed)
}
```

- [ ] **Step 2: Run the focused test and verify RED**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.core.startup.ProfileSessionCoordinatorTest --console=plain`

Expected: invalid session tests fail because the stored value is launched and invalid activation is saved.

- [ ] **Step 3: Validate stored state and activation**

After boot validation, normalize the stored profile as follows:

```kotlin
val storedProfile = store.activeProfile
val profile = storedProfile?.takeIf { it in ProfilePrefsManager.PROFILES }
if (storedProfile != null && profile == null) store.clear()
```

Use `profile` for HOME and confirmed-session decisions. Guard activation:

```kotlin
fun activate(profile: String) {
    if (profile !in ProfilePrefsManager.PROFILES) {
        store.clear()
        return
    }
    store.save(profile, currentBootId())
}
```

- [ ] **Step 4: Run focused tests and verify GREEN**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.core.startup.ProfileSessionCoordinatorTest --console=plain`

Expected: `BUILD SUCCESSFUL`.

- [ ] **Step 5: Commit profile recovery**

```bash
git add app/src/main/java/com/ruben/launcherruby/core/startup/ProfileSessionCoordinator.kt app/src/test/java/com/ruben/launcherruby/core/startup/ProfileSessionCoordinatorTest.kt
git commit -m "fix: reject invalid startup profiles"
```

### Task 2: Recover Missing External Profile Apps

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/ui/main/profile/MainProfileLaunchRecoveryPolicy.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/ui/main/profile/MainProfileLaunchRecoveryPolicyTest.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/main/profile/MainProfileLaunchController.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/activities/MainActivity.kt`

**Interfaces:**
- Consumes: whether PackageManager returned an external launch Intent.
- Produces: `MainProfileLaunchRecoveryAction.LAUNCH_EXTERNAL` or `FALLBACK_INTERNAL_HOME`.

- [ ] **Step 1: Write the failing pure policy test**

```kotlin
class MainProfileLaunchRecoveryPolicyTest {
    @Test fun availablePackageLaunchesExternally() {
        assertEquals(
            MainProfileLaunchRecoveryAction.LAUNCH_EXTERNAL,
            MainProfileLaunchRecoveryPolicy.resolve(launchIntentAvailable = true)
        )
    }

    @Test fun missingPackageFallsBackToInternalHome() {
        assertEquals(
            MainProfileLaunchRecoveryAction.FALLBACK_INTERNAL_HOME,
            MainProfileLaunchRecoveryPolicy.resolve(launchIntentAvailable = false)
        )
    }
}
```

- [ ] **Step 2: Run the focused test and verify RED**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.ui.main.profile.MainProfileLaunchRecoveryPolicyTest --console=plain`

Expected: compilation fails because the policy does not exist.

- [ ] **Step 3: Implement the policy**

```kotlin
internal enum class MainProfileLaunchRecoveryAction {
    LAUNCH_EXTERNAL,
    FALLBACK_INTERNAL_HOME
}

internal object MainProfileLaunchRecoveryPolicy {
    fun resolve(launchIntentAvailable: Boolean): MainProfileLaunchRecoveryAction =
        if (launchIntentAvailable) MainProfileLaunchRecoveryAction.LAUNCH_EXTERNAL
        else MainProfileLaunchRecoveryAction.FALLBACK_INTERNAL_HOME
}
```

- [ ] **Step 4: Replace modal missing-package recovery**

In `MainProfileLaunchController.launchExternalOrRecover`, resolve the policy. On
fallback, preserve the session, persist `activity.packageName` in
`preferenceKey`, show `R.string.app_no_instalada_fallback`, then call
`launchHome()`. Remove `selectorDialog`, `showAppSelector`, `onAppSelected`,
`queryLauncherApps`, their UI/coroutine constructor dependencies and `release`.
Update MainActivity construction to pass only:

```kotlin
MainProfileLaunchController(
    activity = this,
    prefs = prefs,
    profilePrefs = profilePrefs,
    sessionCoordinator = profileSessionCoordinator
)
```

Remove the obsolete `profileLaunchController.release()` call from `onDestroy`.

- [ ] **Step 5: Run policy tests and compile Kotlin**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.ui.main.profile.MainProfileLaunch*' compileDebugKotlin --console=plain`

Expected: `BUILD SUCCESSFUL`.

- [ ] **Step 6: Commit package recovery**

```bash
git add app/src/main/java/com/ruben/launcherruby/ui/main/profile app/src/main/java/com/ruben/launcherruby/ui/activities/MainActivity.kt app/src/test/java/com/ruben/launcherruby/ui/main/profile/MainProfileLaunchRecoveryPolicyTest.kt
git commit -m "fix: fall back when profile app is missing"
```

### Task 3: Distinguish Optional and Missing Map Surfaces

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/ui/home/map/HomeMapSurfacePolicy.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/ui/home/map/HomeMapSurfacePolicyTest.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt`

**Interfaces:**
- Consumes: normalized dashboard type string.
- Produces: `HomeMapSurfacePolicy.requiresMap(dashboardType: String?): Boolean`.

- [ ] **Step 1: Write failing map capability tests**

```kotlin
class HomeMapSurfacePolicyTest {
    @Test fun performanceDoesNotRequireMap() {
        assertFalse(HomeMapSurfacePolicy.requiresMap("performance"))
    }

    @Test fun classicCardAndUnknownRequireMap() {
        assertTrue(HomeMapSurfacePolicy.requiresMap("classic"))
        assertTrue(HomeMapSurfacePolicy.requiresMap("card"))
        assertTrue(HomeMapSurfacePolicy.requiresMap("unknown"))
        assertTrue(HomeMapSurfacePolicy.requiresMap(null))
    }
}
```

- [ ] **Step 2: Run the focused test and verify RED**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.ui.home.map.HomeMapSurfacePolicyTest --console=plain`

Expected: compilation fails because `HomeMapSurfacePolicy` does not exist.

- [ ] **Step 3: Implement map capability**

```kotlin
internal object HomeMapSurfacePolicy {
    fun requiresMap(dashboardType: String?): Boolean = dashboardType != "performance"
}
```

- [ ] **Step 4: Gate map inflation and initialization in Home**

Inside `initializePendingMapIfSafe`, run stub inflation,
`inicializarMapaPostLaunch`, saved-state delivery and night-mode reapplication
only when `HomeMapSurfacePolicy.requiresMap(dashboardActual)` is true. For
Performance, clear `pendingMapSavedState`, keep `mapManager` null and continue to
publish `MAP_INITIALIZED` and `Home.map.init.end`. Expected MapView absence on
Classic/Card keeps the existing fatal diagnostic path.

- [ ] **Step 5: Run map tests and compile Kotlin**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.*map*' compileDebugKotlin --console=plain`

Expected: `BUILD SUCCESSFUL`.

- [ ] **Step 6: Commit map degradation handling**

```bash
git add app/src/main/java/com/ruben/launcherruby/ui/home/map/HomeMapSurfacePolicy.kt app/src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt app/src/test/java/com/ruben/launcherruby/ui/home/map/HomeMapSurfacePolicyTest.kt
git commit -m "fix: treat mapless dashboard as healthy"
```

### Task 4: Type Permission Outcomes and Prevent Chained Prompts

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/ui/home/startup/StartupPermissionResultPolicy.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/ui/home/startup/StartupPermissionResultPolicyTest.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/home/startup/HomeStartupPermissionsController.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt`

**Interfaces:**
- Produces: `StartupPermissionResult.GRANTED`, `DENIED`, `SKIPPED` and `allowsFollowUpPrompt(result)`.
- `HomeStartupPermissionsController.onRequestPermissionsResult(requestCode, grantResults)` consumes the Android callback.

- [ ] **Step 1: Write failing permission result tests**

```kotlin
class StartupPermissionResultPolicyTest {
    @Test fun allGrantedAllowsFollowUp() {
        val result = StartupPermissionResultPolicy.fromGrantResults(intArrayOf(0, 0))
        assertEquals(StartupPermissionResult.GRANTED, result)
        assertTrue(StartupPermissionResultPolicy.allowsFollowUpPrompt(result))
    }

    @Test fun partialOrEmptyResultIsDenied() {
        assertEquals(StartupPermissionResult.DENIED,
            StartupPermissionResultPolicy.fromGrantResults(intArrayOf(0, -1)))
        assertEquals(StartupPermissionResult.DENIED,
            StartupPermissionResultPolicy.fromGrantResults(intArrayOf()))
    }

    @Test fun deniedAndSkippedDoNotAllowFollowUp() {
        assertFalse(StartupPermissionResultPolicy.allowsFollowUpPrompt(StartupPermissionResult.DENIED))
        assertFalse(StartupPermissionResultPolicy.allowsFollowUpPrompt(StartupPermissionResult.SKIPPED))
    }
}
```

- [ ] **Step 2: Run the focused test and verify RED**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.ui.home.startup.StartupPermissionResultPolicyTest --console=plain`

Expected: compilation fails because the policy types do not exist.

- [ ] **Step 3: Implement the pure result policy**

```kotlin
internal enum class StartupPermissionResult { GRANTED, DENIED, SKIPPED }

internal object StartupPermissionResultPolicy {
    fun fromGrantResults(results: IntArray): StartupPermissionResult =
        if (results.isNotEmpty() && results.all { it == 0 }) StartupPermissionResult.GRANTED
        else StartupPermissionResult.DENIED

    fun allowsFollowUpPrompt(result: StartupPermissionResult): Boolean =
        result == StartupPermissionResult.GRANTED
}
```

- [ ] **Step 4: Publish typed controller outcomes**

Change the controller callback to `(StartupPermissionResult) -> Unit`.
Positive dialog action requests permissions without publishing yet. Negative and
cancel publish `SKIPPED`. The runtime callback publishes
`StartupPermissionResultPolicy.fromGrantResults(grantResults)` and still returns
whether it consumed the request code.

Update Home's callback to always refresh GPS/icons/audio, but call
`solicitarPermisoSiNecesario()` only when
`StartupPermissionResultPolicy.allowsFollowUpPrompt(result)` is true. Pass
`grantResults` from Home's `onRequestPermissionsResult`.

- [ ] **Step 5: Run permission tests and compile Kotlin**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.ui.home.startup.StartupPermission*' compileDebugKotlin --console=plain`

Expected: `BUILD SUCCESSFUL`.

- [ ] **Step 6: Commit permission recovery**

```bash
git add app/src/main/java/com/ruben/launcherruby/ui/home/startup app/src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt app/src/test/java/com/ruben/launcherruby/ui/home/startup/StartupPermissionResultPolicyTest.kt
git commit -m "fix: continue safely after startup permission denial"
```

### Task 5: Harden Repeated Entry, Recreation and Concurrent Release

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/ui/home/startup/HomeEntryPresentationPolicy.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/ui/home/startup/HomeEntryPresentationPolicyTest.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt`
- Modify: `app/src/test/java/com/ruben/launcherruby/ui/home/startup/HomePostFrameStartupGateTest.kt`
- Modify: `app/src/test/java/com/ruben/launcherruby/core/startup/DeferredStartupGateTest.kt`

**Interfaces:**
- Produces: `HomeEntryPresentationPolicy.shouldApplySplash(initialCreate: Boolean): Boolean`.
- Home owns stable `mapInitializationRunnable`, `postMapStartupRunnable` and `postFrameStartupRunnable` fields.

- [ ] **Step 1: Write failing entry presentation tests**

```kotlin
class HomeEntryPresentationPolicyTest {
    @Test fun initialCreateAllowsSplash() {
        assertTrue(HomeEntryPresentationPolicy.shouldApplySplash(initialCreate = true))
    }

    @Test fun reusedSingleTaskEntryRejectsSplash() {
        assertFalse(HomeEntryPresentationPolicy.shouldApplySplash(initialCreate = false))
    }
}
```

- [ ] **Step 2: Run the focused test and verify RED**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.ui.home.startup.HomeEntryPresentationPolicyTest --console=plain`

Expected: compilation fails because `HomeEntryPresentationPolicy` does not exist.

- [ ] **Step 3: Implement entry presentation and use it in routing**

```kotlin
internal object HomeEntryPresentationPolicy {
    fun shouldApplySplash(initialCreate: Boolean): Boolean = initialCreate
}
```

Change `routeSystemEntry` to accept `initialCreate: Boolean`. Call it with
`true` from `onCreate` and `false` from `onNewIntent`. Guard
`LauncherBackgrounds.applyCustomSplash` with the policy. Reused internal HOME
entries therefore keep the current view tree and never reapply splash.

- [ ] **Step 4: Replace anonymous posts with stable lifecycle-safe Runnables**

Add stable fields:

```kotlin
private val postFrameStartupRunnable = Runnable {
    if (runPostFirstFrameStartupIfSafe()) {
        (application as BlackBirdApplication).startDeferredClientsAfterHomeFrame()
    }
}
private val postMapStartupRunnable = Runnable {
    mapInitializationRunnable.run()
    window.decorView.post(postFrameStartupRunnable)
}
```

Make `runPostFirstFrameStartupIfSafe(): Boolean` return false when its gate
rejects and true after work finishes. First pre-draw posts
`postMapStartupRunnable`. `onStart` posts `postFrameStartupRunnable` when the
first frame was reached but post-frame work has not run, allowing stopped work
to resume. `onDestroy` removes all three stable Runnables before clearing state.

- [ ] **Step 5: Expand lifecycle and concurrency tests**

Add a stopped lifecycle assertion to `HomePostFrameStartupGateTest` and this
concurrent release test:

```kotlin
@Test fun concurrentCallersReleaseExactlyOnce() {
    val gate = DeferredStartupGate()
    val ready = java.util.concurrent.CountDownLatch(16)
    val start = java.util.concurrent.CountDownLatch(1)
    val pool = java.util.concurrent.Executors.newFixedThreadPool(16)
    val results = (1..16).map {
        pool.submit<Boolean> {
            ready.countDown()
            start.await()
            gate.tryRelease()
        }
    }
    ready.await()
    start.countDown()
    assertEquals(1, results.count { it.get() })
    pool.shutdownNow()
}
```

- [ ] **Step 6: Run startup tests and compile Kotlin**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.*startup*' compileDebugKotlin --console=plain`

Expected: `BUILD SUCCESSFUL`.

- [ ] **Step 7: Commit entry and lifecycle hardening**

```bash
git add app/src/main/java/com/ruben/launcherruby/ui/home/startup app/src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt app/src/test/java/com/ruben/launcherruby/ui/home/startup app/src/test/java/com/ruben/launcherruby/core/startup/DeferredStartupGateTest.kt
git commit -m "fix: harden repeated and recreated home startup"
```

### Task 6: Complete Verification and Contract Audit

**Files:**
- Verify all files changed by Tasks 1-5.

**Interfaces:**
- Consumes: all seven production contracts and their focused tests.
- Produces: a clean, integration-ready branch with no generated APK.

- [ ] **Step 1: Run all unit tests and production compilation**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest compileDebugKotlin --console=plain`

Expected: `BUILD SUCCESSFUL`.

- [ ] **Step 2: Run Android Lint and compile instrumentation tests**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew lintDebug compileDebugAndroidTestKotlin --console=plain`

Expected: `BUILD SUCCESSFUL`.

- [ ] **Step 3: Run repository audit and whitespace check**

Run: `NO_COLOR=1 ./scripts/audit-code.sh quick`

Expected: zero blocking failures.

Run: `git diff --check`

Expected: no output.

- [ ] **Step 4: Audit every named contract**

Use `rg` to confirm production call sites for profile validation, package
fallback persistence, map capability, permission outcomes, initial-only splash,
stable callback removal and the process gate. Confirm each focused test names
the corresponding degraded scenario.

- [ ] **Step 5: Confirm branch state**

Run: `git status --short` and `git log --oneline master..HEAD`.

Expected: clean worktree and the design, plan and five implementation commits.
Confirm no Gradle command containing `assemble` was executed.
