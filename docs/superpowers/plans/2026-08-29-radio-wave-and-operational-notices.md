# Radio Wave And Operational Notices Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Make the Classic radio wave visible and replace transient Settings alert text with actionable, explainable operational notices.

**Architecture:** A layout-only Classic correction gives `RadioWaveView` a real viewport. A pure resolver converts current diagnostics to immutable notice models; a Settings controller shows those models in tracked dialogs and uses only safe existing intents.

**Tech Stack:** Kotlin, Android Views/ViewBinding, AlertDialog, JUnit 4, Gradle Android lint.

**Spec:** `docs/superpowers/specs/2026-08-29-radio-wave-and-operational-notices-design.md`

## Global Constraints

- Support Android 9 without a new dependency or higher API requirement.
- Leave Card and Performance layouts unchanged; do not generate an APK.
- Do not build notice history from Toast/InAppAlert messages.
- `MAP_NET` stays non-fatal and distinct from configuration, Play Services, and startup failures.
- Session dismissal is in-memory and never hides fatal/configuration notices.
- Release dialogs from `SettingsActivity.onDestroy`; retain 48dp or larger Settings controls.

---

### Task 1: Restore Classic Radio-Wave Viewport

**Files:**
- Modify: `app/src/main/res/layout/activity_home.xml`
- Create: `app/src/test/java/com/ruben/launcherruby/ui/home/ClassicRadioWaveLayoutContractTest.kt`

**Interfaces:**
- Consumes: unchanged `HomeRadioWaveController.gestionar(state)` and native-FM height adjustment.
- Produces: Classic `@id/radioWaveView` with a non-zero constrained viewport in every wave mode.

- [ ] **Step 1: Write the failing layout contract**

```kotlin
@Test fun classicRadioWaveHasARealReservedViewport() {
    val layout = File("src/main/res/layout/activity_home.xml").readText()
    val wave = layout.substringAfter("android:id=\"@+id/radioWaveView\"")
        .substringBefore("/>")
    assertTrue(wave.contains("android:layout_width=\"0dp\""))
    assertTrue(wave.contains("android:layout_height=\"52dp\""))
    assertTrue(wave.contains("app:layout_constraintEnd_toEndOf=\"parent\""))
}
```

- [ ] **Step 2: Verify RED**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.ui.home.ClassicRadioWaveLayoutContractTest`

Expected: FAIL because Classic is currently `1dp x 1dp`.

- [ ] **Step 3: Implement the smallest XML correction**

Replace Classic's `1dp x 1dp` `RadioWaveView` with `0dp x 52dp`, constrained start/end to the parent and above `controlsLayout`. Preserve `visibility="gone"`; only `HomeRadioWaveController` controls runtime visibility.

```xml
<com.ruben.launcherruby.ui.views.RadioWaveView
    android:id="@+id/radioWaveView"
    android:layout_width="0dp"
    android:layout_height="52dp"
    android:visibility="gone"
    app:layout_constraintStart_toStartOf="parent"
    app:layout_constraintEnd_toEndOf="parent"
    app:layout_constraintBottom_toTopOf="@id/controlsLayout" />
```

- [ ] **Step 4: Verify GREEN and commit**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.ui.home.ClassicRadioWaveLayoutContractTest compileDebugKotlin`

```bash
git add app/src/main/res/layout/activity_home.xml app/src/test/java/com/ruben/launcherruby/ui/home/ClassicRadioWaveLayoutContractTest.kt
git commit -m "fix: show radio wave in classic dashboard"
```

### Task 2: Create Pure Notice Policy

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsOperationalNotice.kt`
- Create: `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsOperationalNoticeResolver.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsOperationalNoticeResolverTest.kt`

**Interfaces:**
- Consumes: map state, Torque availability, permissions, listener status, configured apps, telemetry state, and dismissed IDs.
- Produces: `SettingsOperationalNoticeResolver.resolve(input): List<SettingsOperationalNotice>`.

- [ ] **Step 1: Write failing resolver tests**

```kotlin
@Test fun networkWithoutConfigurationFailureCreatesOneMapNetWarning() {
    val notices = resolver.resolve(input(map = mapState(internetLikelyOk = false)))
    assertEquals(listOf(SettingsOperationalNotice.Id.MAP_NET), notices.map { it.id })
    assertEquals(SettingsOperationalNotice.Action.OPEN_CONNECTIVITY_SETTINGS, notices.single().action)
}

@Test fun mapConfigurationFailureDoesNotMasqueradeAsMapNet() {
    val notices = resolver.resolve(input(map = mapState(apiKeyPresent = false, internetLikelyOk = false)))
    assertTrue(notices.any { it.id == SettingsOperationalNotice.Id.MAP_CONFIGURATION })
    assertTrue(notices.none { it.id == SettingsOperationalNotice.Id.MAP_NET })
}

@Test fun onlyDismissibleNoticesAreHiddenForTheSession() {
    val notices = resolver.resolve(input(dismissedIds = setOf(SettingsOperationalNotice.Id.TORQUE_UNAVAILABLE)))
    assertTrue(notices.none { it.id == SettingsOperationalNotice.Id.TORQUE_UNAVAILABLE })
}
```

Add cases for healthy state, map startup/Play Services failure, Torque, missing location permission, notification listener, telemetry timeout, and non-launchable configured app.

- [ ] **Step 2: Verify RED**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.ui.settings.SettingsOperationalNoticeResolverTest`

Expected: FAIL because model and resolver do not exist.

- [ ] **Step 3: Implement model and policy**

```kotlin
internal data class SettingsOperationalNotice(
    val id: Id,
    val severity: Severity,
    val title: String,
    val summary: String,
    val help: String,
    val action: Action? = null,
    val dismissible: Boolean
) {
    enum class Id { MAP_NET, MAP_CONFIGURATION, TORQUE_UNAVAILABLE, LOCATION_PERMISSION, NOTIFICATION_LISTENER, TELEMETRY_TIMEOUT, APP_NOT_LAUNCHABLE }
    enum class Action { OPEN_CONNECTIVITY_SETTINGS, OPEN_LOCATION_SETTINGS, OPEN_NOTIFICATION_LISTENER_SETTINGS, OPEN_TORQUE, OPEN_MAP }
    enum class Severity { WARNING, ERROR }
}
```

Prioritize configuration/startup failures over `MAP_NET`; deduplicate IDs; filter only `dismissible && id in dismissedIds`. Include `MAP_NET` help explaining connectivity causes and that GPS/cached content may still work. The resolver must not call Android APIs.

- [ ] **Step 4: Verify GREEN and commit**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.ui.settings.SettingsOperationalNoticeResolverTest --tests com.ruben.launcherruby.features.maps.MapFallbackPolicyTest`

```bash
git add app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsOperationalNotice.kt app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsOperationalNoticeResolver.kt app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsOperationalNoticeResolverTest.kt
git commit -m "feat: resolve settings operational notices"
```

### Task 3: Present Notices Safely From Health

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsOperationalNoticesController.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsHealthActionsController.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsHealthStatusController.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/activities/SettingsActivity.kt`
- Modify: `app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsHealthIntegrationContractTest.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsOperationalNoticesControllerContractTest.kt`

**Interfaces:**
- Consumes: one already-collected `LauncherDiagnostics.Snapshot` from `SettingsHealthStatusController.bind`.
- Produces: `SettingsOperationalNoticesController.bind(button, diagnostics)` and `dismissDialogs()`.

- [ ] **Step 1: Write failing integration and lifecycle contracts**

```kotlin
@Test fun healthPassesTheSingleCollectedSnapshotToNoticeActions() {
    val bind = block(healthControllerSource, "fun bind")
    assertTrue(bind.contains("actionsController.bindAlerts(binding.btnShowDiagnosticAlerts, diagnostics)"))
    assertEquals(1, "LauncherDiagnostics.collect(".countIn(bind))
}

@Test fun actionsControllerOwnsAndReleasesNoticeDialogs() {
    assertTrue(actionsSource.contains("operationalNoticesController.bind(button, diagnostics)"))
    assertTrue(actionsSource.contains("fun dismissDialogs()"))
    assertTrue(activitySource.contains("settingsHealthActionsController.dismissDialogs()"))
}
```

- [ ] **Step 2: Verify RED**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.ui.settings.SettingsHealthIntegrationContractTest --tests com.ruben.launcherruby.ui.settings.SettingsOperationalNoticesControllerContractTest`

Expected: FAIL because delegation and teardown do not exist.

- [ ] **Step 3: Implement controller, actions, and lifecycle release**

The controller builds resolver input from the snapshot and opens `Avisos y estado`. The healthy state shows `Sin avisos activos`. Selecting a notice opens its detail with `POR QUÉ`, an optional resolvable primary action, and `OCULTAR SESIÓN` only when it is dismissible. Track each dialog in `activeDialog` and clear it from `dismissDialogs()`.

```kotlin
when (notice.action) {
    SettingsOperationalNotice.Action.OPEN_CONNECTIVITY_SETTINGS -> Intent(Settings.ACTION_WIRELESS_SETTINGS)
    SettingsOperationalNotice.Action.OPEN_LOCATION_SETTINGS -> Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
    SettingsOperationalNotice.Action.OPEN_NOTIFICATION_LISTENER_SETTINGS -> Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")
    SettingsOperationalNotice.Action.OPEN_TORQUE -> activity.packageManager.getLaunchIntentForPackage(TORQUE_PACKAGE)
    SettingsOperationalNotice.Action.OPEN_MAP -> mapIntentIfResolvable()
    null -> null
}
```

Only call `startActivity` after `resolveActivity` succeeds. Change `bindAlerts` to take `LauncherDiagnostics.Snapshot`, preserve its `VER AVISOS` / `SIN AVISOS` glance text, and delegate clicks. Pass existing `diagnostics` from Health; do not collect a second snapshot. Add `SettingsHealthActionsController.dismissDialogs()` and invoke it from `SettingsActivity.onDestroy` when its lazy delegate is initialized.

- [ ] **Step 4: Verify GREEN and commit**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.ui.settings.SettingsHealthIntegrationContractTest --tests com.ruben.launcherruby.ui.settings.SettingsOperationalNoticesControllerContractTest --tests com.ruben.launcherruby.ui.settings.SettingsOperationalNoticeResolverTest`

```bash
git add app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsOperationalNoticesController.kt app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsHealthActionsController.kt app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsHealthStatusController.kt app/src/main/java/com/ruben/launcherruby/ui/activities/SettingsActivity.kt app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsHealthIntegrationContractTest.kt app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsOperationalNoticesControllerContractTest.kt
git commit -m "feat: show actionable settings notices"
```

### Task 4: Regression Verification And Graph Update

**Files:**
- Modify: `graphify-out/` only if `graphify update .` produces tracked changes.

**Interfaces:**
- Consumes: Tasks 1-3.
- Produces: verified source tree and current knowledge graph.

- [ ] **Step 1: Run focused regression tests**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.ui.home.ClassicRadioWaveLayoutContractTest --tests com.ruben.launcherruby.ui.settings.SettingsOperationalNoticeResolverTest --tests com.ruben.launcherruby.ui.settings.SettingsOperationalNoticesControllerContractTest --tests com.ruben.launcherruby.ui.settings.SettingsHealthIntegrationContractTest --tests com.ruben.launcherruby.features.maps.MapFallbackPolicyTest`

Expected: PASS.

- [ ] **Step 2: Run suite, lint, and compilation without APK generation**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest lintDebug compileDebugKotlin`

Expected: PASS; separately report any pre-existing warning.

- [ ] **Step 3: Update graph and inspect final state**

Run: `graphify update . && git diff master...HEAD --check && git status --short`

Expected: graph update completes, no whitespace errors, and no unexpected source changes.

