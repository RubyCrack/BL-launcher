# Settings Lifecycle Ownership Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Harden Settings lifecycle ownership and extract sidebar and Connections behavior from `SettingsActivity` without changing its visible UI or routes.

**Architecture:** Keep Android framework concerns and route restoration in `SettingsActivity`, while small controllers own sidebar presentation and Connections tab lifecycle. Add pure Kotlin state/ownership helpers so cancellation, pause/resume, selection, and teardown order can be verified with local JVM tests.

**Tech Stack:** Kotlin, Android Views/ViewBinding, coroutines `Job`, JUnit 4, Gradle Android plugin.

## Global Constraints

- Keep the current Settings design, labels, tab organization, preference values, and saved-state keys (`seccion`, `tab`, `nested_tab`, `permission_action`) unchanged.
- Preserve the six-entry LRU tab cache and existing tab inflation behavior.
- Keep Health updates managed by `flowWithLifecycle(STARTED)`; do not add manual restart logic.
- Do not introduce a periodic Wi-Fi scan loop.
- Keep Android 9 compatibility and optimize for a low-resource head unit.
- Do not refactor Music, Health, Display, or UiStyler internals in this phase.
- Do not generate an APK.

---

### Task 1: Wi-Fi Session and Tab Job Ownership

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsTabJobOwner.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsTabJobOwnerTest.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsTabHostController.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsWifiController.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsWifiUpdateGate.kt`
- Modify: `app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsWifiUpdateGateTest.kt`

**Interfaces:**
- Produces: `SettingsTabJobOwner.replace(job: Job?)` and `SettingsTabJobOwner.clear()`.
- Produces: `SettingsWifiUpdateGate.activate(): Long`, `clear()`, and `isActive(generation: Long): Boolean` with no generation accepted before activation.
- Produces: idempotent `SettingsWifiController.pauseSection()` for temporary cleanup and `destroy()` for final worker shutdown.

- [ ] **Step 1: Write failing ownership tests**

Add tests proving that replacing a tab job cancels the previous job once, clearing cancels the current job once, repeated clear is harmless, clearing Wi-Fi invalidates queued delivery, and a fresh activation after clear accepts only the new generation.

- [ ] **Step 2: Run focused tests and verify failure**

Run:

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.ui.settings.SettingsTabJobOwnerTest' --tests 'com.ruben.launcherruby.ui.settings.SettingsWifiUpdateGateTest' --console=plain
```

Expected: failure because `SettingsTabJobOwner` and the stronger inactive-state behavior do not exist.

- [ ] **Step 3: Implement minimal ownership changes**

Implement a focused owner around one nullable `Job`; `replace` cancels the prior different instance and stores the replacement, while `clear` cancels and nulls it. Make the Wi-Fi gate explicitly inactive after construction/clear, use one generation per binding session, and stop calling `activate()` for every scan result. Rename `clearSection()` to `pauseSection()`, keep it reusable, and make `destroy()` invoke it before quitting the thread.

- [ ] **Step 4: Integrate and run focused tests**

Make `SettingsTabHostController` delegate job replacement and cancellation to `SettingsTabJobOwner`. Run the focused command from Step 2 and expect all tests to pass.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsTabJobOwner.kt app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsTabHostController.kt app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsWifiController.kt app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsWifiUpdateGate.kt app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsTabJobOwnerTest.kt app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsWifiUpdateGateTest.kt
git commit -m "refactor: own settings tab and wifi lifecycle"
```

### Task 2: Connections Section Controller

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsConnectionsState.kt`
- Create: `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsConnectionsSectionController.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsConnectionsStateTest.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/activities/SettingsActivity.kt`

**Interfaces:**
- Consumes: `SettingsWifiController.bind(binding)`, `pauseSection()`, and `SettingsTabHostController.show(...)`.
- Produces: `enum class SettingsConnectionTab { WIFI, RADIO }` and `SettingsConnectionsState.select(tab)`, `onPause()`, `onResume()` returning explicit actions.
- Produces: `SettingsConnectionsSectionController.show(initialTab: String)`, `onPause()`, `onResume()`, and `clear()`.

- [ ] **Step 1: Write failing state tests**

Cover initial Wi-Fi selection, switching to Radio stopping Wi-Fi before radio bind, pause stopping active Wi-Fi, resume restarting only when Wi-Fi is selected, repeated pause/resume idempotence, and re-entry creating one fresh Wi-Fi activation.

- [ ] **Step 2: Run focused test and verify failure**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.ui.settings.SettingsConnectionsStateTest' --console=plain
```

Expected: failure because the state model does not exist.

- [ ] **Step 3: Implement state and controller**

Use a small action model whose ordered actions distinguish `STOP_WIFI`, `SHOW_WIFI`, and `SHOW_RADIO`. The state records selected tab, visibility, and paused state. The controller inflates `SectionConnectionsBinding`, styles the two existing tabs through the supplied callback, reports `onTabChanged`, shows cached tab content, and delegates Wi-Fi temporary cleanup without owning Activity routes.

- [ ] **Step 4: Delegate from SettingsActivity**

Create the controller lazily with existing root container, tab host, general and Wi-Fi controllers, and styling callbacks. Replace inline Connections inflation/tab logic with `show`, delegate Activity `onPause`/`onResume`, and delegate section exit cleanup through `clear`. Keep route strings and cache keys unchanged.

- [ ] **Step 5: Run tests and compile**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.ui.settings.SettingsConnectionsStateTest' --tests 'com.ruben.launcherruby.ui.settings.SettingsWifiUpdateGateTest' compileDebugKotlin --console=plain
```

Expected: all tasks pass.

- [ ] **Step 6: Commit**

```bash
git add app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsConnectionsState.kt app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsConnectionsSectionController.kt app/src/main/java/com/ruben/launcherruby/ui/activities/SettingsActivity.kt app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsConnectionsStateTest.kt
git commit -m "refactor: delegate settings connections section"
```

### Task 3: Sidebar Controller

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsSidebarSelectionState.kt`
- Create: `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsSidebarController.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsSidebarSelectionStateTest.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/activities/SettingsActivity.kt`

**Interfaces:**
- Produces: `SettingsSidebarSelectionState.select(section: SettingsSection): Boolean`, returning `false` for repeated selection.
- Produces: `SettingsSidebarController.bind(actions: Map<SettingsSection, () -> Unit>)`, `select(section)`, and `clear()`.

- [ ] **Step 1: Write failing selection tests**

Verify there are exactly six distinct section entries, first selection changes state, repeated selection is a no-op, and selecting another section changes state.

- [ ] **Step 2: Run focused test and verify failure**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.ui.settings.SettingsSidebarSelectionStateTest' --console=plain
```

Expected: failure because the selection state does not exist.

- [ ] **Step 3: Implement state and controller**

Map each of the six existing `ActivitySettingsBinding` buttons exactly once. Preserve current active/inactive colors, alpha values, 200 ms first reveal, 300 ms movement, and overshoot tension 0.7. Read the existing transitions preference at selection time; when disabled, cancel animation and apply final translation/alpha immediately. Skip animation and recoloring when `select` reports no change.

- [ ] **Step 4: Delegate from SettingsActivity**

Replace `configurarSidebar`, `marcarSidebarActivo`, sidebar color/cache fields, and sidebar animation constants with lazy controller construction, one bind call in `onCreate`, and section-based `select` calls. Keep each click’s current default route unchanged.

- [ ] **Step 5: Run tests and compile**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.ui.settings.SettingsSidebarSelectionStateTest' compileDebugKotlin --console=plain
```

Expected: all tasks pass.

- [ ] **Step 6: Commit**

```bash
git add app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsSidebarSelectionState.kt app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsSidebarController.kt app/src/main/java/com/ruben/launcherruby/ui/activities/SettingsActivity.kt app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsSidebarSelectionStateTest.kt
git commit -m "refactor: delegate settings sidebar"
```

### Task 4: Ordered Teardown and Integration Verification

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsTeardownCoordinator.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsTeardownCoordinatorTest.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsShellIntegrationContractTest.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/activities/SettingsActivity.kt`

**Interfaces:**
- Produces: `SettingsTeardownCoordinator.run(releaseTransientUi, releaseControllers, clearTabs)`; framework teardown remains the final Activity statement after this call.
- Consumes: sidebar `clear`, Connections `clear`, Wi-Fi `destroy`, controller dialog dismissal, and tab host `clear`.

- [ ] **Step 1: Write failing teardown and integration tests**

Verify coordinator callback order is transient UI, controllers, then tabs and that repeated execution is ignored. Add a source contract asserting `SettingsActivity` delegates sidebar/Connections lifecycle, retains all four saved-state keys, and invokes `super.onDestroy()` after Settings-owned teardown.

- [ ] **Step 2: Run focused tests and verify failure**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.ui.settings.SettingsTeardownCoordinatorTest' --tests 'com.ruben.launcherruby.ui.settings.SettingsShellIntegrationContractTest' --console=plain
```

Expected: failure because the coordinator and final integration contract do not exist.

- [ ] **Step 3: Implement ordered teardown**

Add an idempotent coordinator and call it at the start of `onDestroy()`. Dismiss `dialogoActivo`, then initialized controller dialogs/workers/animations, then clear the tab host/cache; call `super.onDestroy()` only after these operations. Do not force lazy controller initialization solely for teardown.

- [ ] **Step 4: Run Settings verification**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.ui.settings.*' compileDebugKotlin --console=plain
```

Expected: all Settings tests and compilation pass.

- [ ] **Step 5: Run repository verification without APK**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --console=plain
./scripts/check-settings-concurrency.sh
git diff --check
```

Expected: full JVM suite, concurrency guard, and whitespace validation pass; no assemble task runs.

- [ ] **Step 6: Commit**

```bash
git add app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsTeardownCoordinator.kt app/src/main/java/com/ruben/launcherruby/ui/activities/SettingsActivity.kt app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsTeardownCoordinatorTest.kt app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsShellIntegrationContractTest.kt
git commit -m "refactor: harden settings shell teardown"
```
