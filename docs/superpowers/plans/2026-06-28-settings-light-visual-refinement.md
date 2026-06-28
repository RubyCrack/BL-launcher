# Settings Light Visual Refinement Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Replace the mixed black/white Light Settings presentation with coherent light surfaces and a single-layer sidebar.

**Architecture:** Keep theme decisions in a small pure palette policy and render them through `SettingsUiStyler`. The styler recognizes only the established Settings card/control drawables, replaces them with theme-aware surfaces, and styles the Activity chrome without changing any setting behavior.

**Tech Stack:** Kotlin, Android XML/ViewBinding, MaterialCardView, JUnit 4

---

### Task 1: Define the Settings palette

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsPalettePolicy.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsPalettePolicyTest.kt`

- [ ] **Step 1: Write the failing policy tests**

Verify that `Light` returns soft-gray background, card, control, selection, and solid-sidebar colors without pure black or pure white, while dark themes return no Settings override.

- [ ] **Step 2: Run the focused test and verify it fails**

Run: `sh ./gradlew :app:testDebugUnitTest --tests '*SettingsPalettePolicyTest' --no-daemon --console=plain`

Expected: compilation failure because `SettingsPalettePolicy` does not exist.

- [ ] **Step 3: Implement the pure palette policy**

Create an immutable `SettingsPalette` value and `SettingsPalettePolicy.forTheme(themeName)` that returns the approved Light palette and `null` for dark/colored themes.

- [ ] **Step 4: Run the focused test and verify it passes**

Run the command from Step 2. Expected: `BUILD SUCCESSFUL`.

### Task 2: Apply theme-aware Settings surfaces

**Files:**
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsUiStyler.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/activities/SettingsActivity.kt`
- Modify: `app/src/main/res/drawable/bg_segment_item.xml`
- Create: `app/src/main/res/values/ids.xml`

- [ ] **Step 1: Add semantic surface recognition**

Teach `SettingsUiStyler` to recognize the existing `#201E27` card surface and `#181923` segmented-control surface, remember the kind with a keyed tag, and render a light `GradientDrawable` only when the Light palette is active.

- [ ] **Step 2: Correct text and selected states**

Derive text preservation from the rendered surface luminance. Use the palette selection color for Light section tabs/theme chips and replace the pure-white selected segment fill with a restrained neutral fill.

- [ ] **Step 3: Simplify the Activity chrome**

Add a styler entry point receiving the animated background, sidebar card, sidebar content, selection pill, and back button. In Light, use the soft-gray Settings canvas and a solid sidebar; in dark themes, retain the existing theme canvas while still using one solid sidebar layer.

- [ ] **Step 4: Wire the chrome refresh**

Call the new entry point from `onResume` and from the existing theme-applied callback so profile theme changes update cached Settings views immediately.

### Task 3: Verify behavior and visuals

**Files:**
- Verify: all files above

- [ ] **Step 1: Build and install the debug APK**

Run: `sh ./gradlew :app:assembleDebug --no-daemon --console=plain` and install with ADB.

- [ ] **Step 2: Inspect Light and dark Settings**

Capture Appearance and Driving at 1280x720, then repeat Light at 1024x600. Confirm one sidebar surface, no black content cards in Light, no pure-white active blocks, readable text, and unchanged dark-theme structure.

- [ ] **Step 3: Run the complete verification suite**

Run: `sh ./gradlew :app:lintDebug :app:testDebugUnitTest :app:assembleDebug --no-daemon --console=plain`.

Expected: `BUILD SUCCESSFUL` with zero test or lint failures.

### Task 4: Make every segmented option readable

**Files:**
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsPalettePolicy.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsUiStyler.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/activities/SettingsActivity.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsThemeController.kt`
- Modify: `app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsPalettePolicyTest.kt`

- [x] **Step 1: Add failing state-style tests**

Verify selected and inactive segmented labels use opaque, theme-appropriate text colors in Light and dark themes.

- [x] **Step 2: Implement the common option style**

Expose the state style through `SettingsUiStyler`, consume it from `actualizarEstadoBoton`, and remove the inactive `alpha = 0.5f` behavior.

- [x] **Step 3: Migrate the dashboard exception**

Use the same common state style in `SettingsThemeController.actualizarVisualOpcion` so its selected and inactive labels remain readable in Light.

- [x] **Step 4: Verify all representative controls**

Inspect Brillo Manual/Auto, theme visual choices, one three-state selector, and a dark-theme segmented control before rerunning the complete verification suite.
