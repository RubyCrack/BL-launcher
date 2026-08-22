# Settings XML Hierarchy Phase 3 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Finish Settings XML cleanup and improve hierarchy in Display, Functions, and General without changing behavior.

**Architecture:** Keep controllers and preferences unchanged. Add a JVM source contract for the XML/ViewBinding boundary, then reduce XML hierarchy locally while preserving controller-owned IDs and Android 9-safe touch targets.

**Tech Stack:** Kotlin, Android ViewBinding, XML layouts, JUnit 4, Android Lint.

**Spec:** `docs/superpowers/specs/2026-08-22-settings-xml-hierarchy-phase3-design.md`

## Global Constraints

- Preserve Android 9 compatibility, visible copy, IDs, routes, cache keys, permissions, intent behavior, preferences, themes, fonts, colors, and drawables.
- Frequent controls remain at least 48 dp in both dimensions.
- Preserve current uncommitted Settings edits. Do not modify `activity_home.xml` or generate an APK.

---

### Task 1: Normalize Function Resources And Bindings

**Files:**
- Create: `app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsXmlHierarchyContractTest.kt`
- Modify: `SettingsAppSelectorController.kt`, `SettingsFeaturesController.kt`, `SettingsFunctionsSectionController.kt`
- Rename: `tab_feautres_general.xml` to `tab_features_general.xml`
- Rename: `tab_feautres_driver.xml` to `tab_features_driver.xml`

**Interfaces:**
- Consumes: `TabFeaturesGeneralBinding`, `TabFeaturesDriverBinding`, `R.layout.tab_features_general`, `R.layout.tab_features_driver`.
- Produces: canonical Function resources and a source-level ID contract.

- [ ] **Step 1: Write the failing canonical-name test**

```kotlin
@Test fun functionsUseCanonicalFeatureLayoutNames() {
    assertTrue(File("src/main/res/layout/tab_features_general.xml").isFile)
    assertTrue(File("src/main/res/layout/tab_features_driver.xml").isFile)
    assertFalse(File("src/main/res/layout/tab_feautres_general.xml").exists())
    assertFalse(File("src/main/res/layout/tab_feautres_driver.xml").exists())
    assertTrue(functionsSource.contains("R.layout.tab_features_general"))
    assertTrue(functionsSource.contains("R.layout.tab_features_driver"))
}
```

Add `assertLayoutContains(layout, vararg ids)` using `android:id="@+id/<id>"`; cover `btnWidgetOff`, `btnWidgetOn`, `btnSeleccionarNavApp`, `btnDriverOff`, and `btnDriverOn`.

- [ ] **Step 2: Run RED**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.ui.settings.SettingsXmlHierarchyContractTest' --console=plain
```

Expected: failure until filenames, imports, generated bindings, and `R.layout` values are consistent.

- [ ] **Step 3: Apply canonical resources and imports**

Use only `TabFeaturesGeneralBinding.bind(view)`, `TabFeaturesDriverBinding.bind(view)`, `R.layout.tab_features_general`, and `R.layout.tab_features_driver`. Do not rename controller public methods unless compilation requires it.

- [ ] **Step 4: Run GREEN and commit**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.ui.settings.SettingsXmlHierarchyContractTest' compileDebugKotlin --console=plain
git add app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsXmlHierarchyContractTest.kt app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsAppSelectorController.kt app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsFeaturesController.kt app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsFunctionsSectionController.kt app/src/main/res/layout/tab_features_general.xml app/src/main/res/layout/tab_features_driver.xml
git commit -m "refactor: normalize settings feature resources"
```

---

### Task 2: Clean Display Tabs And Preserve Touch Geometry

**Files:**
- Modify: `tab_display_brightness.xml`, `tab_display_darkmode.xml`, `tab_display_led.xml`, `tab_display_noche.xml`, `tab_display_unit.xml`
- Modify: `SettingsXmlHierarchyContractTest.kt`

**Interfaces:**
- Consumes: existing `SettingsDisplayController` ViewBinding IDs.
- Produces: simpler XML with unchanged controls and safe touch geometry.

- [ ] **Step 1: Write the failing Display contract**

```kotlin
@Test fun displayControlsKeepIdsAndSafeTouchTargets() {
    assertLayoutContains("tab_display_brightness.xml", "btnBrilloManual", "btnBrilloAuto", "seekBrillo")
    assertLayoutContains("tab_display_darkmode.xml", "btnLight", "btnDark", "btnAuto")
    assertLayoutContains("tab_display_led.xml", "btnLedDynamic", "btnLedStatic", "seekLedR", "seekLedG", "seekLedB")
    assertLayoutContains("tab_display_noche.xml", "btnNocheAuto", "btnNocheGps", "btnNocheOn", "btnNocheOff")
    assertLayoutContains("tab_display_unit.xml", "btn12h", "btn24h", "btnKm", "btnMile", "btnCelsius", "btnFahrenheit")
}
```

Add `assertTouchTargetAtLeast(layout, id, 48)` resolving literal dp and `@dimen` values.

- [ ] **Step 2: Run RED, simplify, and run GREEN**

Remove only wrappers without IDs, behavior, accessibility role, background, spacing contribution, or constraint relation. Keep mode selection first, contextual sliders next, copy last, and all existing labels, styles, IDs, and 48 dp controls.

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.ui.settings.SettingsXmlHierarchyContractTest' compileDebugKotlin lintDebug --console=plain
```

- [ ] **Step 3: Commit**

```bash
git add app/src/main/res/layout/tab_display_brightness.xml app/src/main/res/layout/tab_display_darkmode.xml app/src/main/res/layout/tab_display_led.xml app/src/main/res/layout/tab_display_noche.xml app/src/main/res/layout/tab_display_unit.xml app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsXmlHierarchyContractTest.kt
git commit -m "refactor: simplify settings display tabs"
```

---

### Task 3: Finish Functions And General Hierarchy

**Files:**
- Modify: `tab_features_general.xml`, `tab_features_driver.xml`, `tab_general_about.xml`, `tab_general_exit.xml`, `tab_general_permisos.xml`, `tab_general_update.xml`
- Modify: `SettingsXmlHierarchyContractTest.kt`

**Interfaces:**
- Consumes: existing `SettingsFeaturesController`, `SettingsAppSelectorController`, `SettingsGeneralController`, and `SettingsPermissionsController` IDs.
- Produces: scan-friendly tabs with unchanged click targets and bindings.

- [ ] **Step 1: Write a failing ID inventory**

```kotlin
@Test fun functionsAndGeneralTabsKeepControllerOwnedViews() {
    assertLayoutContains("tab_features_general.xml", "imgNavApp", "txtNavAppSeleccionada", "btnSeleccionarNavApp", "imgPhoneApp", "txtPhoneAppSeleccionada", "btnSeleccionarPhoneApp", "imgSearchApp", "txtSearchAppSeleccionada", "btnSeleccionarSearchApp")
    assertLayoutContains("tab_general_exit.xml", "rowMemoryInactivity", "memoryInactivityValue", "btnAndroidSettings", "btnExit", "btnReboot", "btnReset")
    assertLayoutContains("tab_general_permisos.xml", "rowUsageAccess", "btnUsageAccess", "rowUbicacion", "btnUbicacion", "btnGrantAllPermissions", "btnOpenNativeSettings")
}
```

Add About and Update IDs to the inventory.

- [ ] **Step 2: Run RED, clean, and run GREEN**

Keep app pickers as icon, selected label, action; retain driver as a two-state control. Keep About/Update informational, individual permissions before bulk actions, and Exit risk order: memory, Android settings, exit/reboot, reset. Remove only redundant XML wrappers and attributes.

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.ui.settings.SettingsXmlHierarchyContractTest' compileDebugKotlin lintDebug --console=plain
```

- [ ] **Step 3: Commit**

```bash
git add app/src/main/res/layout/tab_features_general.xml app/src/main/res/layout/tab_features_driver.xml app/src/main/res/layout/tab_general_about.xml app/src/main/res/layout/tab_general_exit.xml app/src/main/res/layout/tab_general_permisos.xml app/src/main/res/layout/tab_general_update.xml app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsXmlHierarchyContractTest.kt
git commit -m "refactor: clarify settings functions and general tabs"
```

---

### Task 4: Review And Verify The Full Phase

- [ ] **Step 1: Review scope**

Confirm no behavior, XML text, preference key/value, route, cache key, or Android API floor changed. Confirm `activity_home.xml` is absent.

- [ ] **Step 2: Run full verification**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest compileDebugKotlin lintDebug --console=plain
./scripts/check-concurrency-patterns.sh
NO_COLOR=1 ./scripts/audit-code.sh quick
git diff --check master...HEAD
```

- [ ] **Step 3: Record state**

```bash
git status --short --branch
git log --oneline --decorate master..HEAD
```

Do not generate an APK, merge, or push without explicit approval.
