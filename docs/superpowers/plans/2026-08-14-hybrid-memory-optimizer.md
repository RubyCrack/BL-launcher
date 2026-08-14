# Hybrid Memory Optimizer Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build a configurable hybrid RAM optimizer that reclaims stale non-critical background apps on Android 9-12 without interrupting navigation, media, telephony, projection, CAN, or Jancar resume behavior.

**Architecture:** Pure policy objects decide inactivity and process eligibility. An Android backend supplies package, usage, notification, process, permission, and cleanup signals; Home supplies dynamic OEM/application protections and safe local cache trim. Settings stores a global validated threshold and exposes Usage Access.

**Tech Stack:** Kotlin, Android SDK API 28-35, ActivityManager, UsageStatsManager, AppOpsManager, NotificationListenerService, SharedPreferences, coroutines, ViewBinding, JUnit 4.

## Global Constraints

- Android 9 / API 28 is the minimum and primary validated target; Android 10-12 are best effort across OEM/security-patch differences.
- Default inactivity is exactly `1h`; valid options are exactly `15m`, `30m`, `1h`, `2h`, and `4h`.
- Never use root, shell, force-stop, accessibility automation, hidden privileged permissions, or `System.gc()`.
- Never clear application data or claim that a void cleanup request proves a package was closed.
- Pure system and updated-system applications remain excluded in this implementation.
- Missing or indeterminate safety signals fail closed.
- Strict mode requires exclusively cached, non-shared visible processes; limited mode requires Usage Access and notification-listener access.
- Active/configured media, navigation, phone, radio, Bluetooth, CAN, projection, auto-launch, and Jancar resume packages remain protected.
- Tests follow red-green-refactor and must show RED and GREEN evidence.

---

### Task 1: Global Inactivity Setting Policy

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/ui/home/memory/HomeMemoryInactivityPolicy.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/ui/home/memory/HomeMemoryInactivityPolicyTest.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/core/prefs/Prefs.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/core/prefs/PrefsScope.kt`
- Modify: `app/src/test/java/com/ruben/launcherruby/core/prefs/PrefsScopeTest.kt`

**Interfaces:**
- Produces `HomeMemoryInactivityPolicy.DEFAULT_ID: String`, `options: List<Option>`, `normalize(String?): String`, `durationMs(String?): Long`, and `isStale(lastUsedEpochMs: Long?, nowEpochMs: Long, optionId: String?): Boolean`.
- Produces global preference key `Prefs.Key.MEMORY_INACTIVITY` with default `Prefs.Default.MEMORY_INACTIVITY = "1h"`.

- [ ] **Step 1: Write failing policy and preference-scope tests**

```kotlin
@Test fun supportedDurationsAreExact() {
    assertEquals(listOf("15m", "30m", "1h", "2h", "4h"),
        HomeMemoryInactivityPolicy.options.map { it.id })
    assertEquals(3_600_000L, HomeMemoryInactivityPolicy.durationMs("1h"))
}

@Test fun invalidValueFallsBackToOneHour() {
    assertEquals("1h", HomeMemoryInactivityPolicy.normalize("broken"))
}

@Test fun recentUsageIsNotStaleAndMissingUsageIsStale() {
    assertFalse(HomeMemoryInactivityPolicy.isStale(9_500L, 10_000L, "15m"))
    assertTrue(HomeMemoryInactivityPolicy.isStale(null, 10_000L, "15m"))
}
```

Add `Prefs.Key.MEMORY_INACTIVITY` to the global set expected by `PrefsScopeTest`.

- [ ] **Step 2: Run focused tests and verify RED**

Run:
`./gradlew :app:testDebugUnitTest --tests "*HomeMemoryInactivityPolicyTest" --tests "*PrefsScopeTest" --no-daemon --max-workers=1`

Expected: compilation failure because `HomeMemoryInactivityPolicy` and `MEMORY_INACTIVITY` do not exist.

- [ ] **Step 3: Implement the minimal policy**

```kotlin
internal object HomeMemoryInactivityPolicy {
    data class Option(val id: String, val label: String, val durationMs: Long)
    val options = listOf(
        Option("15m", "15 minutos", 15L * 60_000L),
        Option("30m", "30 minutos", 30L * 60_000L),
        Option("1h", "1 hora", 60L * 60_000L),
        Option("2h", "2 horas", 2L * 60L * 60_000L),
        Option("4h", "4 horas", 4L * 60L * 60_000L)
    )
    const val DEFAULT_ID = "1h"
    fun normalize(raw: String?): String = raw?.takeIf { id -> options.any { it.id == id } } ?: DEFAULT_ID
    fun durationMs(raw: String?): Long = options.first { it.id == normalize(raw) }.durationMs
    fun isStale(lastUsedEpochMs: Long?, nowEpochMs: Long, optionId: String?): Boolean =
        lastUsedEpochMs == null || nowEpochMs - lastUsedEpochMs >= durationMs(optionId)
}
```

Classify the new preference as global and add the exact default.

- [ ] **Step 4: Run focused tests and verify GREEN**

Run the Step 2 command. Expected: all selected tests pass with zero failures.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/ruben/launcherruby/ui/home/memory/HomeMemoryInactivityPolicy.kt app/src/test/java/com/ruben/launcherruby/ui/home/memory/HomeMemoryInactivityPolicyTest.kt app/src/main/java/com/ruben/launcherruby/core/prefs/Prefs.kt app/src/main/java/com/ruben/launcherruby/core/prefs/PrefsScope.kt app/src/test/java/com/ruben/launcherruby/core/prefs/PrefsScopeTest.kt
git commit -m "feat: add memory inactivity policy"
```

### Task 2: Hybrid Candidate Engine And Android Backend

**Files:**
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/home/memory/HomeMemoryOptimizationPolicy.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/home/memory/HomeMemoryOptimizer.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/home/memory/HomeMemoryOptimizerController.kt`
- Modify: `app/src/test/java/com/ruben/launcherruby/ui/home/memory/HomeMemoryOptimizationPolicyTest.kt`
- Modify: `app/src/test/java/com/ruben/launcherruby/ui/home/memory/HomeMemoryOptimizerTest.kt`
- Modify: `app/src/test/java/com/ruben/launcherruby/ui/home/memory/HomeMemoryOptimizerControllerTest.kt`
- Modify: `app/src/main/AndroidManifest.xml`

**Interfaces:**
- Consumes `HomeMemoryInactivityPolicy.durationMs()` and `isStale()` from Task 1.
- Produces `MemoryDiscoveryMode.STRICT_PROCESS` and `LIMITED_COMPATIBILITY`.
- Produces `HomeMemoryOptimizationStatus.COMPLETED`, `USAGE_ACCESS_REQUIRED`, `NOTIFICATION_ACCESS_REQUIRED`, and `UNSUPPORTED`.
- Extends the backend with `installedApplications()`, `lastUsedByPackage(startMs, endMs)`, `hasUsageAccess()`, `hasNotificationAccess()`, `activeNotificationPackages()`, `nowEpochMs()`, and `securityPatch()`.
- `HomeMemoryOptimizer.optimize(protectedPackages: () -> Set<String>, inactivityOptionId: String)` re-reads protections before every request.

- [ ] **Step 1: Write failing policy tests**

Cover these literal behaviors:

```kotlin
@Test fun staleCachedUserAppIsSelectedInStrictMode() {
    val result = HomeMemoryOptimizationPolicy.selectCandidates(
        processes = listOf(ProcessSnapshot(listOf("com.example.old"), 400)),
        applications = mapOf("com.example.old" to application("com.example.old")),
        lastUsedByPackage = mapOf("com.example.old" to 1_000L),
        protectedPackages = emptySet(),
        activeNotificationPackages = emptySet(),
        cachedImportanceThreshold = 400,
        nowEpochMs = 4_000_000L,
        inactivityThresholdMs = 900_000L,
        mode = MemoryDiscoveryMode.STRICT_PROCESS
    )
    assertEquals(linkedSetOf("com.example.old"), result)
}

@Test fun serviceImportanceIsRejected() {
    val result = selectSingleUserPackage(importance = 300, lastUsedEpochMs = 1_000L)
    assertEquals(emptySet<String>(), result)
}

@Test fun recentCachedAppIsRejected() {
    val result = selectSingleUserPackage(importance = 400, lastUsedEpochMs = 3_999_500L)
    assertEquals(emptySet<String>(), result)
}
```

```kotlin
@Test fun missingLastUseIsStale() {
    assertEquals(linkedSetOf("com.example.never"), selectSingleUserPackage(400, null))
}

@Test fun sharedProcessIsRejected() {
    assertEquals(
        emptySet<String>(),
        selectPackages(ProcessSnapshot(listOf("com.example.shared", "com.example.host"), 400))
    )
}

@Test fun protectedAndNotifyingPackagesAreRejected() {
    assertEquals(emptySet<String>(), selectSingleUserPackage(400, 1_000L, protected = true))
    assertEquals(emptySet<String>(), selectSingleUserPackage(400, 1_000L, notifying = true))
}

@Test fun systemAndUpdatedSystemPackagesAreRejected() {
    assertEquals(emptySet<String>(), selectSingleUserPackage(400, 1_000L, system = true))
    assertEquals(emptySet<String>(), selectSingleUserPackage(400, 1_000L, updatedSystem = true))
}
```

Remove `hasDeclaredServices` from `ApplicationSnapshot`; service declarations must not influence selection.

- [ ] **Step 2: Run policy tests and verify RED**

Run:
`./gradlew :app:testDebugUnitTest --tests "*HomeMemoryOptimizationPolicyTest" --no-daemon --max-workers=1`

Expected: new signatures/statuses are missing and the old service-declaration expectation fails.

- [ ] **Step 3: Implement pure hybrid selection**

Use one shared predicate for initial selection and strict revalidation:

```kotlin
internal fun isExclusivelyCached(
    packageName: String,
    processes: List<ProcessSnapshot>,
    threshold: Int
): Boolean
```

Strict candidates come only from visible process packages. Limited candidates come from installed user apps. Both apply metadata, staleness, protected-package, and active-notification filters. Unknown metadata fails closed.

- [ ] **Step 4: Write failing optimizer/controller tests**

```kotlin
@Test fun missingUsageAccessStopsBeforeThirdPartyRequests() = runBlocking {
    val backend = FakeMemoryOptimizationBackend(hasUsageAccess = false)
    val result = HomeMemoryOptimizer(backend).optimize({ emptySet() }, "1h")
    assertEquals(HomeMemoryOptimizationStatus.USAGE_ACCESS_REQUIRED, result.status)
    assertEquals(emptyList<String>(), backend.requestedPackages)
}

@Test fun dynamicProtectionIsReadBeforeEveryRequest() = runBlocking {
    val backend = staleLimitedBackend("com.example.first", "com.example.second")
    var protected = emptySet<String>()
    backend.afterRequest = { protected = setOf("com.example.second") }
    HomeMemoryOptimizer(backend).optimize({ protected }, "1h")
    assertEquals(listOf("com.example.first"), backend.requestedPackages)
}
```

```kotlin
@Test fun restrictedVisibilityUsesLimitedMode() = runBlocking {
    val backend = staleLimitedBackend("com.example.old")
    val result = HomeMemoryOptimizer(backend).optimize({ emptySet() }, "1h")
    assertEquals(MemoryDiscoveryMode.LIMITED_COMPATIBILITY, result.mode)
    assertEquals(listOf("com.example.old"), backend.requestedPackages)
}

@Test fun missingNotificationAccessStopsLimitedMode() = runBlocking {
    val backend = staleLimitedBackend("com.example.old", hasNotificationAccess = false)
    val result = HomeMemoryOptimizer(backend).optimize({ emptySet() }, "1h")
    assertEquals(HomeMemoryOptimizationStatus.NOTIFICATION_ACCESS_REQUIRED, result.status)
    assertEquals(emptyList<String>(), backend.requestedPackages)
}

@Test fun strictRevalidationSkipsPackageThatBecomesService() = runBlocking {
    val backend = strictBackend(initialImportance = 400, revalidatedImportance = 300)
    HomeMemoryOptimizer(backend).optimize({ emptySet() }, "1h")
    assertEquals(emptyList<String>(), backend.requestedPackages)
}

@Test fun feedbackNeverClaimsConfirmedClosure() {
    val message = HomeMemoryOptimizationFeedback.message(
        HomeMemoryOptimizationResult(1, 0L, 0, HomeMemoryOptimizationStatus.COMPLETED)
    )
    assertTrue(message.contains("solicitada"))
    assertFalse(message.contains("cerrada"))
}

@Test fun cancellationProducesNoFeedback() {
    val feedback = mutableListOf<String>()
    val controller = controller(optimize = { throw CancellationException() }, feedback = feedback::add)
    controller.optimize()
    assertEquals(emptyList<String>(), feedback)
}
```

- [ ] **Step 5: Run optimizer/controller tests and verify RED**

Run:
`./gradlew :app:testDebugUnitTest --tests "*HomeMemoryOptimizerTest" --tests "*HomeMemoryOptimizerControllerTest" --no-daemon --max-workers=1`

Expected: tests fail because the backend and optimizer do not expose hybrid inputs/statuses.

- [ ] **Step 6: Implement Android backend and orchestration**

- Declare `android.permission.PACKAGE_USAGE_STATS` in the manifest.
- Use `AppOpsManager` to check usage access and `UsageStatsManager.queryUsageStats()` to build last-use timestamps.
- Use `PackageManager.getInstalledApplications()` for limited-mode user packages.
- Use `NotificationReceiver.getInstance()?.activeNotifications` only when notification access is available; catch OEM/runtime failures and fail closed.
- Detect strict mode only when at least one foreign package is visible in `runningAppProcesses`; otherwise choose limited mode.
- Log mode, age bucket, rejection/request reason, API, and `Build.VERSION.SECURITY_PATCH` without personal content.
- Count successful void calls as requests, never confirmed closures.

- [ ] **Step 7: Run all memory tests and verify GREEN**

Run:
`./gradlew :app:testDebugUnitTest --tests "com.ruben.launcherruby.ui.home.memory.*" --no-daemon --max-workers=1`

Expected: all memory tests pass with zero failures.

- [ ] **Step 8: Commit**

```bash
git add app/src/main/AndroidManifest.xml app/src/main/java/com/ruben/launcherruby/ui/home/memory app/src/test/java/com/ruben/launcherruby/ui/home/memory
git commit -m "feat: implement hybrid memory optimizer"
```

### Task 3: Driving-Safe Dynamic Protections And Local Trim

**Files:**
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/hardware/apps/JancarAppCatalog.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/home/memory/HomeMemoryOptimizerController.kt`
- Modify: `app/src/test/java/com/ruben/launcherruby/ui/home/memory/HomeMemoryOptimizerControllerTest.kt`
- Modify: `app/src/test/java/com/ruben/launcherruby/ui/home/HomeLifecycleContractTest.kt`

**Interfaces:**
- Consumes optimizer API from Task 2 and `Prefs.Key.MEMORY_INACTIVITY` from Task 1.
- Produces a dynamic protected set containing configured/current media, navigation, phone, search, auto-launch packages, Jancar resume package, and critical/projection OEM packages.
- Produces local trim action `AppIconCache.trim()` before third-party optimization.

- [ ] **Step 1: Write failing protection tests**

Extend the collector test with literal packages for active media, Maps/Waze, auto-launch slots, `JancarSystemClient.memoryAppPackage`, CAN, radio, Bluetooth, and projection. Add a lifecycle contract proving the Home action still delegates once and local trim occurs before optimizer invocation.

- [ ] **Step 2: Run focused tests and verify RED**

Run:
`./gradlew :app:testDebugUnitTest --tests "*HomeMemoryOptimizerControllerTest" --tests "*HomeLifecycleContractTest" --no-daemon --max-workers=1`

Expected: missing Jancar resume/auto-launch protection and trim ordering assertions fail.

- [ ] **Step 3: Implement Home integration**

- Read the global inactivity option from `prefs`, not profile preferences.
- Include `AUTO_LAUNCH_APP_1`, `AUTO_LAUNCH_APP_2`, and `JancarSystemClient.memoryAppPackage.value` in dynamic protection.
- Keep projection packages protected when state is unknown.
- Replace the catalog-derived broad frequent-app protection with an explicit critical set while retaining source compatibility for callers.
- Invoke `AppIconCache.trim()` before optimizer work; do not call map low-memory hooks, media release, or `System.gc()`.

- [ ] **Step 4: Run focused tests and verify GREEN**

Run the Step 2 command. Expected: all selected tests pass.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt app/src/main/java/com/ruben/launcherruby/hardware/apps/JancarAppCatalog.kt app/src/main/java/com/ruben/launcherruby/ui/home/memory/HomeMemoryOptimizerController.kt app/src/test/java/com/ruben/launcherruby/ui/home/memory/HomeMemoryOptimizerControllerTest.kt app/src/test/java/com/ruben/launcherruby/ui/home/HomeLifecycleContractTest.kt
git commit -m "feat: protect active driving apps during memory cleanup"
```

### Task 4: Settings UI And Usage Access

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsMemoryOptimizerController.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsMemoryOptimizerStateTest.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/activities/SettingsActivity.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsSystemSectionController.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsPermissionsController.kt`
- Modify: `app/src/main/res/layout/tab_general_exit.xml`
- Modify: `app/src/main/res/layout/tab_general_permisos.xml`

**Interfaces:**
- Consumes Task 1 option IDs/labels and global preference.
- Produces pure `SettingsMemoryOptimizerState(current: () -> String?, persist: (String) -> Unit)` with `currentOption()` and `select(optionId)`; `SettingsMemoryOptimizerController.bind(TabGeneralExitBinding)` consumes this state. Also produces Usage Access permission-row handling.

- [ ] **Step 1: Write failing state tests**

Test observable preference behavior without Android framework mocks:

```kotlin
@Test fun invalidStoredValueRendersOneHour() {
    val state = SettingsMemoryOptimizerState(current = { "broken" }, persist = {})
    assertEquals("1h", state.currentOption().id)
    assertEquals("1 hora", state.currentOption().label)
}

@Test fun selectingOptionPersistsNormalizedId() {
    var stored: String? = null
    val state = SettingsMemoryOptimizerState(current = { stored }, persist = { stored = it })
    assertEquals("2h", state.select("2h").id)
    assertEquals("2h", stored)
}
```

- [ ] **Step 2: Run focused settings tests and verify RED**

Run:
`./gradlew :app:testDebugUnitTest --tests "*SettingsMemoryOptimizerStateTest" --tests "*SettingsPermissionCoordinatorTest" --no-daemon --max-workers=1`

Expected: controller and binding rows do not exist.

- [ ] **Step 3: Implement UI**

- Add an un-nested settings section to System > Actions showing the current inactivity label and a menu/dialog with exactly five options.
- Implement `SettingsMemoryOptimizerState` using `HomeMemoryInactivityPolicy`; persist the selected global option in `Prefs.FILE`.
- Add a Usage Access row to Permissions with granted/missing state and an action opening `Settings.ACTION_USAGE_ACCESS_SETTINGS`.
- Refresh permission state each time the Permissions tab is shown.
- Follow existing card radius, typography, and control patterns; no explanatory feature prose inside the app.

- [ ] **Step 4: Run focused settings tests and verify GREEN**

Run the Step 2 command. Expected: all selected tests pass.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsMemoryOptimizerController.kt app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsMemoryOptimizerStateTest.kt app/src/main/java/com/ruben/launcherruby/ui/activities/SettingsActivity.kt app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsSystemSectionController.kt app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsPermissionsController.kt app/src/main/res/layout/tab_general_exit.xml app/src/main/res/layout/tab_general_permisos.xml
git commit -m "feat: configure memory inactivity in settings"
```

### Task 5: Integration Verification And Radio QA

**Files:**
- Modify: `docs/QA_ANDROID9_RADIO.md`
- Modify: relevant tests only if integration verification exposes a real uncovered regression.

**Interfaces:**
- Consumes all prior tasks.
- Produces documented AC8257/Jancar validation steps and a verified debug build.

- [ ] **Step 1: Add the approved optimizer QA matrix**

Document API/security patch, `pm path`, Usage Access, notification access, process visibility, Spotify/Deezer continuity, Maps/Waze guidance, stale app PID before/after, recent app preservation, radio/Bluetooth/CAN/projection continuity, and Android 11-12 unsupported behavior.

- [ ] **Step 2: Run the full unit suite**

Run:
`./gradlew :app:testDebugUnitTest --no-daemon --max-workers=1`

Expected: zero failed tests. If Gradle worker startup fails before tests execute, record the infrastructure failure and continue with compile/lint/build verification; do not misreport it as a test failure.

- [ ] **Step 3: Run compile, lint, and APK build**

Run:

```bash
./gradlew :app:compileDebugKotlin --no-daemon
./gradlew :app:lintDebug --no-daemon
./gradlew :app:assembleDebug --no-daemon
```

Expected: all commands exit 0.

- [ ] **Step 4: Review final diff against the design**

Verify every Global Constraint and inspect for `System.gc`, force-stop/shell calls, broad system-app cleanup, personal data in logs, or success wording that claims confirmed closure.

- [ ] **Step 5: Commit**

```bash
git add docs/QA_ANDROID9_RADIO.md
git commit -m "docs: add Android radio memory optimizer QA"
```
