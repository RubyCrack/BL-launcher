# Home Memory Optimizer Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Replace the unused Home dock action with a safe one-tap background-process optimizer and rocket icon for Android 9 head units.

**Architecture:** A pure policy selects eligible user packages from normalized process snapshots. A small Android adapter performs process inspection, memory measurement, and cleanup, while a lifecycle-aware Home controller provides single-flight execution and compact feedback.

**Tech Stack:** Kotlin, Android Views/XML, `ActivityManager`, coroutines, JUnit 4.

## Global Constraints

- Minimum target device is Android 9/API 28.
- Never send the Jancar `request_close_all_app` broadcast.
- Never target BlackBird, active music, configured navigation, phone, search, system, updated-system, Android, Jancar/OEM, shared-process, or service-declaring packages.
- Do not clear visible Home caches or force garbage collection.
- Keep all three dashboards on the shared dock layout.
- Add no dependencies and generate no APK.

---

### Task 1: Pure Package Selection Policy

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/ui/home/memory/HomeMemoryOptimizationPolicy.kt`
- Test: `app/src/test/java/com/ruben/launcherruby/ui/home/memory/HomeMemoryOptimizationPolicyTest.kt`

**Interfaces:**
- Consumes: normalized `ProcessSnapshot(packageNames, importance)` and `ApplicationSnapshot(packageName, isSystemApp, enabled)`.
- Produces: `HomeMemoryOptimizationPolicy.selectCandidates(...): Set<String>`.

- [ ] **Step 1: Write failing policy tests**

Cover cached user apps, foreground/service processes, protected packages,
system and updated-system apps, disabled apps, blanks, and duplicates.

- [ ] **Step 2: Verify the tests fail**

Run:

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.ui.home.memory.HomeMemoryOptimizationPolicyTest
```

Expected: compilation failure because the policy does not exist.

- [ ] **Step 3: Implement the minimum pure policy**

Use an importance threshold supplied by the Android adapter, filter normalized
package names, and return a deterministic insertion-ordered set.

- [ ] **Step 4: Verify the policy tests pass**

Run the command from Step 2. Expected: all policy tests pass.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/ruben/launcherruby/ui/home/memory/HomeMemoryOptimizationPolicy.kt app/src/test/java/com/ruben/launcherruby/ui/home/memory/HomeMemoryOptimizationPolicyTest.kt
git commit -m "feat: select safe memory optimization candidates"
```

### Task 2: Android Optimizer Adapter

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/ui/home/memory/HomeMemoryOptimizer.kt`
- Modify: `app/src/main/AndroidManifest.xml`
- Test: `app/src/test/java/com/ruben/launcherruby/ui/home/memory/HomeMemoryOptimizerContractTest.kt`

**Interfaces:**
- Consumes: `Context`, `ActivityManager`, protected package set.
- Produces: `suspend fun optimize(protectedPackages: Set<String>): HomeMemoryOptimizationResult`.

- [ ] **Step 1: Write failing adapter contract tests**

Require `KILL_BACKGROUND_PROCESSES`, policy delegation, immediate cached-state
revalidation, per-package exception isolation, accepted-request counting, and
positive-only memory deltas.

- [ ] **Step 2: Verify the tests fail**

Run:

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.ui.home.memory.HomeMemoryOptimizerContractTest
```

Expected: failure because the adapter and permission are absent.

- [ ] **Step 3: Implement the Android adapter and permission**

Map `RunningAppProcessInfo.pkgList`, classify packages with
`PackageManager.getPackageInfo(GET_SERVICES)`, reject shared processes and
service-declaring APKs, revalidate cached importance, call
`killBackgroundProcesses` once per remaining candidate, delay briefly, then
return the accepted-request count and non-negative byte delta.

- [ ] **Step 4: Verify adapter tests and compilation**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.ui.home.memory.*' compileDebugKotlin
```

Expected: all memory optimizer tests pass and Kotlin compilation succeeds.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/AndroidManifest.xml app/src/main/java/com/ruben/launcherruby/ui/home/memory/HomeMemoryOptimizer.kt app/src/test/java/com/ruben/launcherruby/ui/home/memory/HomeMemoryOptimizerContractTest.kt
git commit -m "feat: add Android memory optimizer"
```

### Task 3: Home Controller And Dock Integration

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/ui/home/memory/HomeMemoryOptimizerController.kt`
- Create: `app/src/main/res/drawable/ic_rocket.xml`
- Modify: `app/src/main/res/layout/layout_bottom_dock.xml`
- Modify: `app/src/main/res/values/strings.xml`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt`
- Modify: `app/src/test/java/com/ruben/launcherruby/ui/home/HomeLifecycleContractTest.kt`
- Test: `app/src/test/java/com/ruben/launcherruby/ui/home/memory/HomeMemoryOptimizerControllerTest.kt`

**Interfaces:**
- Consumes: optimizer, lifecycle scope, package providers, and feedback sink.
- Produces: `fun optimize()` with single-flight behavior and compact Spanish feedback.

- [ ] **Step 1: Write failing controller and Home contract tests**

Require dynamic protection of self/music/navigation/phone/search, rejection of
overlapping runs, Home click delegation, rocket drawable, 48 dp target, and
accessible description.

- [ ] **Step 2: Verify the tests fail**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.ui.home.memory.*' --tests com.ruben.launcherruby.ui.home.HomeLifecycleContractTest
```

Expected: failures for the missing controller and dock integration.

- [ ] **Step 3: Implement controller, icon, resources, and delegation**

Use `lifecycleScope.launch(DispatcherProvider.io)`, an atomic/single-main-thread
running guard, and `AlertUtils.show`. Replace the old `btnHome` search cleanup
lambda with `memoryOptimizerController.optimize()`.

- [ ] **Step 4: Verify focused behavior**

Run the command from Step 2. Expected: all focused tests pass.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/ruben/launcherruby/ui/home/memory app/src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt app/src/main/res/drawable/ic_rocket.xml app/src/main/res/layout/layout_bottom_dock.xml app/src/main/res/values/strings.xml app/src/test/java/com/ruben/launcherruby/ui/home
git commit -m "feat: add Home memory optimization action"
```

### Task 4: Full Verification

**Files:**
- Modify only if verification exposes a defect, with a failing regression test first.

**Interfaces:**
- Consumes: completed optimizer implementation.
- Produces: verified branch ready for review and integration.

- [ ] **Step 1: Run the full unit suite and compilation**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests '*' compileDebugKotlin compileDebugUnitTestKotlin --rerun-tasks
```

- [ ] **Step 2: Run Android Lint**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew lintDebug --rerun-tasks
```

- [ ] **Step 3: Run repository guards**

```bash
./scripts/check-concurrency-patterns.sh
NO_COLOR=1 ./scripts/audit-code.sh quick
git diff --check 9a5e829..HEAD
```

- [ ] **Step 4: Request independent code review**

Review safety boundaries, Android 9 behavior, lifecycle cancellation, process
classification, feedback accuracy, and all visual resource changes.

- [ ] **Step 5: Confirm no APK was generated**

Do not invoke any assemble, package, install, or bundle task.
