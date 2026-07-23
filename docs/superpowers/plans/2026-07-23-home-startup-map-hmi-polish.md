# Home Startup, Map, and HMI Polish Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Make Home feel stable sooner, present calm map failures, expose a useful startup summary, reduce `HomeActivity`, and improve Classic HMI readability without redesigning it.

**Architecture:** Existing startup milestones and staged startup remain authoritative. New pure policies classify diagnostics and map presentation, while focused controllers receive callbacks from `HomeActivity` and never own lifecycle scopes.

**Tech Stack:** Kotlin, Android Views/XML, ViewBinding, JUnit 4, Gradle.

## Global Constraints

- Android 9 remains supported.
- Classic is the primary dashboard; Card and Performance receive only safe shared behavior.
- No new continuous polling, loading screen, real-time blur, or looping animation.
- Minimum interactive target is 48dp; frequent music controls remain 64dp.
- Do not run `assembleDebug`.
- Preserve profile-scoped behavior for PAPA and RUBEN.

---

### Task 1: User-Facing Startup Health

**Files:**
- Modify: `app/src/main/java/com/ruben/launcherruby/core/diagnostics/performance/StartupTimeline.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/core/diagnostics/performance/PerfProbe.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsHealthStatusController.kt`
- Modify: `app/src/main/res/layout/tab_general_health.xml`
- Test: `app/src/test/java/com/ruben/launcherruby/core/diagnostics/performance/StartupHealthSummaryPolicyTest.kt`

**Interfaces:**
- Produces: `StartupHealthSummaryPolicy.resolve(StartupTimelineSnapshot): StartupHealthSummary`
- Produces: `PerfProbe.startupHealthSummary(): StartupHealthSummary`
- `StartupHealthSummary` contains status, first-frame milliseconds, essentials milliseconds, map milliseconds, and missing milestone names.

- [ ] **Step 1: Write failing classification tests**

Cover complete-fast, complete-slow at each threshold, and incomplete timelines.

- [ ] **Step 2: Verify RED**

Run:

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.core.diagnostics.performance.StartupHealthSummaryPolicyTest --console=plain
```

Expected: compilation failure because `StartupHealthSummaryPolicy` does not exist.

- [ ] **Step 3: Implement the pure policy**

Use thresholds `1500.0`, `2500.0`, and `5000.0` milliseconds. Missing required
milestones wins over slow classification.

- [ ] **Step 4: Expose and bind the static summary**

Add `rowStartupValue` near the existing Application/System rows. Format concise
Spanish text such as `CORRECTO · Pantalla 820 ms · Mapa 1.9 s`; incomplete
summaries name the first missing phase. Binding must perform no scheduling.

- [ ] **Step 5: Verify GREEN and commit**

Run the focused test and `compileDebugKotlin`, then commit the task.

### Task 2: Calm Map Degraded Presentation

**Files:**
- Modify: `app/src/main/java/com/ruben/launcherruby/features/maps/MapFallbackPolicy.kt`
- Create: `app/src/main/java/com/ruben/launcherruby/ui/home/map/HomeMapPresentationController.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt`
- Modify: `app/src/main/res/layout/stub_map_content.xml`
- Test: `app/src/test/java/com/ruben/launcherruby/features/maps/MapFallbackPolicyTest.kt`

**Interfaces:**
- Produces: `MapFallbackPolicy.Presentation(mode, reason)`
- Produces: fatal reasons `MISSING_CONFIGURATION`, `PLAY_SERVICES`, and `STARTUP_FAILURE`.
- `HomeMapPresentationController.bind(root)` resolves the two fallback views.
- `HomeMapPresentationController.render(state)` applies visibility and user-facing copy.

- [ ] **Step 1: Extend tests first**

Assert that missing API key, unavailable Play services, and fatal startup errors
map to distinct reasons while network loss remains non-blocking.

- [ ] **Step 2: Verify RED**

Run the focused `MapFallbackPolicyTest`; expect missing `Presentation`/reason APIs.

- [ ] **Step 3: Implement policy and controller**

Move fallback binding and rendering out of `HomeActivity`. Home copy must never
include `MapDiagnostics.compactStatus(state)`.

- [ ] **Step 4: Polish the shared fallback XML**

Use a static near-opaque surface, 18sp title, 14sp reason, and the existing 48dp
network banner. Remove avoidable elevation from the banner.

- [ ] **Step 5: Verify and commit**

Run the map policy tests and Kotlin compilation, then commit.

### Task 3: Stable Shell and Cached Wallpaper

**Files:**
- Modify: `app/src/main/java/com/ruben/launcherruby/core/theme/LauncherBackgrounds.kt`
- Create: `app/src/main/java/com/ruben/launcherruby/ui/home/startup/HomeShellPresentationController.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt`
- Test: `app/src/test/java/com/ruben/launcherruby/core/theme/LauncherBackgroundCachePolicyTest.kt`

**Interfaces:**
- Produces: `LauncherBackgrounds.renderCachedWallpaper(target, profilePrefs): Boolean`
- Produces: `HomeShellPresentationController.apply()` with synchronous callbacks only.

- [ ] **Step 1: Write cache-hit and cache-miss policy tests**

Extract an Android-free cache-key decision policy and prove that only matching,
non-recycled entries are eligible for shell rendering.

- [ ] **Step 2: Verify RED**

Run the focused test and confirm it fails because the policy is absent.

- [ ] **Step 3: Implement cached-only rendering**

The new shell API must never decode, inspect bitmap bounds, launch a coroutine,
or perform file IO beyond the existing preference/path validity lookup. Cache
miss returns `false` immediately.

- [ ] **Step 4: Extract shell presentation**

Move the ordered static presentation callbacks out of `HomeActivity`: refresh
preference snapshot, build accent targets, apply non-moving theme, apply static
profile state, and attempt cached wallpaper at the existing safe ordering point.

- [ ] **Step 5: Verify and commit**

Run theme/startup policy tests and Kotlin compilation, then commit.

### Task 4: Extract Staged Startup Operation Composition

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/ui/home/startup/HomeStartupOperations.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt`
- Test: `app/src/test/java/com/ruben/launcherruby/ui/home/startup/HomeStartupOperationsTest.kt`

**Interfaces:**
- Produces: operation-list builders for Essentials, Secondary, Permissions,
  Decorative, Restore Essentials, and Restore Secondary.
- Consumes named callbacks supplied by `HomeActivity`; it owns no Context,
  Activity, lifecycle, or coroutine scope.

- [ ] **Step 1: Write ordering tests**

Record callback names into a list and assert exact order for each stage. Verify a
throwing callback still uses existing `StartupOperationRunner` error semantics.

- [ ] **Step 2: Verify RED**

Run the focused test and expect the new type to be unresolved.

- [ ] **Step 3: Implement minimal operation composition**

Move only list construction and stage mark naming. Keep Android actions and all
state ownership in `HomeActivity`.

- [ ] **Step 4: Replace Activity list construction**

Delegate each existing `runStartup*` and restore method to the new builder.
Avoid changing release gates or lifecycle calls.

- [ ] **Step 5: Verify and commit**

Run all startup tests plus Kotlin compilation. Confirm `HomeActivity` line count
falls materially, then commit.

### Task 5: Conservative Classic HMI Audit

**Files:**
- Modify: `app/src/main/res/layout/activity_home.xml`
- Test: `app/src/test/java/com/ruben/launcherruby/ui/home/dashboard/HomeClassicLayoutContractTest.kt`

**Interfaces:**
- Produces static XML guarantees for critical Classic targets and text.

- [ ] **Step 1: Write XML contract tests**

Parse `activity_home.xml` and assert:

- `btnPlayPause`, `btnPrev`, and `btnNext` remain at least 64dp;
- map location/zoom controls are at least 48dp;
- active warning text is at least 14sp;
- primary speed text remains at least 20sp.

- [ ] **Step 2: Verify RED**

The current 40dp map controls and 11sp thermal warning must fail.

- [ ] **Step 3: Apply minimal XML corrections**

Increase only violating targets/text and adjust their enclosing map control
column so spacing remains stable. Remove the duplicate `layout_gravity`
attribute. Do not reposition dashboard panels.

- [ ] **Step 4: Verify themes statically**

Check Light and one dark theme resource path for text/surface contrast and ensure
the selected theme still owns non-status accents.

- [ ] **Step 5: Verify and commit**

Run the layout contract test and `compileDebugKotlin`, then commit.

### Task 6: Full Verification

**Files:**
- Modify only files required by verification findings.

- [ ] **Step 1: Run the full JVM suite**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --console=plain
```

- [ ] **Step 2: Compile production and test Kotlin**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew compileDebugKotlin compileDebugUnitTestKotlin --console=plain
```

- [ ] **Step 3: Run Android Lint**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew lintDebug --console=plain
```

- [ ] **Step 4: Run project guards**

Run the existing concurrency guard and quick audit script in their documented
non-APK modes.

- [ ] **Step 5: Review final diff**

Run `git diff --check`, confirm no user files entered the branch, inspect
`HomeActivity` line count, and verify that no task added periodic work.
