# Startup HUD Queue Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Deliver startup health warnings through the in-app HUD after an Activity resumes, without changing the fallback policy of generic background alerts.

**Architecture:** `InAppAlertManager` owns one immutable pending startup alert and expires it from the main handler. `HomeStartupHealthController` opts into the new API; `AlertUtils` continues to use native Toast fallback for all generic calls.

**Tech Stack:** Kotlin, Android Application activity lifecycle callbacks, JUnit 4, Gradle Android lint.

**Spec:** `docs/superpowers/specs/2026-08-29-startup-hud-queue-design.md`

## Global Constraints

- Android 9 compatible; no dependency or APK generation.
- Queue only startup-health messages; never retain an Activity or View.
- A pending startup warning expires silently; generic AlertUtils still falls back to Toast.
- Keep one bounded pending message, replacing it only with equal/higher priority.

---

### Task 1: Add startup-alert queue policy and contracts

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/ui/common/StartupAlertQueuePolicy.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/ui/common/StartupAlertQueuePolicyTest.kt`

**Interfaces:**
- Produces: `StartupAlertQueuePolicy.shouldReplace(pending, incoming): Boolean`.
- Consumes: existing `InAppAlertPriority`.

- [ ] **Step 1: Write failing policy tests**

```kotlin
@Test fun equalOrHigherPriorityReplacesPendingStartupAlert() {
    assertTrue(StartupAlertQueuePolicy.shouldReplace(InAppAlertPriority.WARNING, InAppAlertPriority.WARNING))
    assertTrue(StartupAlertQueuePolicy.shouldReplace(InAppAlertPriority.INFO, InAppAlertPriority.WARNING))
}

@Test fun lowerPriorityDoesNotReplacePendingStartupAlert() {
    assertFalse(StartupAlertQueuePolicy.shouldReplace(InAppAlertPriority.ERROR, InAppAlertPriority.INFO))
}
```

- [ ] **Step 2: Verify RED**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.ui.common.StartupAlertQueuePolicyTest`

Expected: FAIL because the policy does not exist.

- [ ] **Step 3: Implement pure priority policy**

```kotlin
internal object StartupAlertQueuePolicy {
    fun shouldReplace(pending: InAppAlertPriority?, incoming: InAppAlertPriority): Boolean =
        pending == null || incoming.ordinal >= pending.ordinal
}
```

- [ ] **Step 4: Verify GREEN and commit**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.ui.common.StartupAlertQueuePolicyTest`

```bash
git add app/src/main/java/com/ruben/launcherruby/ui/common/StartupAlertQueuePolicy.kt app/src/test/java/com/ruben/launcherruby/ui/common/StartupAlertQueuePolicyTest.kt
git commit -m "feat: queue startup hud alerts"
```

### Task 2: Deliver the queued warning on resume

**Files:**
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/common/InAppAlertManager.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/home/startup/HomeStartupHealthController.kt`
- Modify: `app/src/test/java/com/ruben/launcherruby/ui/common/AlertUtilsContractTest.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/ui/common/InAppAlertManagerStartupContractTest.kt`

**Interfaces:**
- Produces: `InAppAlertManager.showStartup(message, iconRes, priority)`.
- Consumes: existing lifecycle callbacks and HUD `show` behavior.

- [ ] **Step 1: Write failing source contracts**

```kotlin
@Test fun startupWarningsUseTheQueuedHudEntryPoint() {
    assertTrue(startupHealthSource.contains("InAppAlertManager.showStartup("))
    assertFalse(startupHealthSource.contains("AlertUtils.show("))
}

@Test fun managerDeliversPendingStartupAlertOnResumeAndExpiresIt() {
    assertTrue(managerSource.contains("fun showStartup("))
    assertTrue(managerSource.contains("override fun onActivityResumed(activity: Activity)"))
    assertTrue(managerSource.contains("expirePendingStartupAlert"))
    assertFalse(managerSource.substringAfter("fun showStartup").contains("Toast.makeText"))
}
```

- [ ] **Step 2: Verify RED**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.ui.common.InAppAlertManagerStartupContractTest`

Expected: FAIL because the queue API is absent.

- [ ] **Step 3: Implement bounded main-thread queue**

Add an immutable private pending record containing message, icon, and priority. `showStartup` calls existing `show` immediately if a resumed Activity exists; otherwise stores/replaces the pending record and schedules expiry. `onActivityResumed` assigns the weak activity reference, takes and clears the pending record, then calls existing `show`. The expiry runnable and pending record are cleared on delivery and expiry. No generic AlertUtils path changes.

Change the startup health controller import and call from `AlertUtils.show(...)` to `InAppAlertManager.showStartup(...)`.

- [ ] **Step 4: Verify GREEN and commit**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.ui.common.StartupAlertQueuePolicyTest --tests com.ruben.launcherruby.ui.common.InAppAlertManagerStartupContractTest --tests com.ruben.launcherruby.ui.common.AlertUtilsContractTest`

```bash
git add app/src/main/java/com/ruben/launcherruby/ui/common/InAppAlertManager.kt app/src/main/java/com/ruben/launcherruby/ui/home/startup/HomeStartupHealthController.kt app/src/test/java/com/ruben/launcherruby/ui/common/AlertUtilsContractTest.kt app/src/test/java/com/ruben/launcherruby/ui/common/InAppAlertManagerStartupContractTest.kt
git commit -m "fix: show startup health alerts in app"
```

### Task 3: Verify and update graph

- [ ] **Step 1: Run full verification without APK**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest lintDebug compileDebugKotlin`

Expected: PASS.

- [ ] **Step 2: Update graph and inspect the final tree**

Run: `graphify update . && git diff master...HEAD --check && git status --short`

Expected: no unexpected changes.
