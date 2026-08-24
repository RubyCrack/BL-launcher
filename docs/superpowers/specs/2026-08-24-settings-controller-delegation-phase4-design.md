# Settings Controller Delegation Phase 4 Design

## Objective

Complete the fourth Settings refactor phase by splitting the remaining large
Music, Display, and styling responsibilities into focused Android-facing
components. Keep the current Settings appearance, routes, preferences, dialogs,
permission behavior, and Android 9 compatibility unchanged.

This is a conservative structural phase. It prepares Settings for later visual
work without mixing visual redesign into controller extraction.

## Current Problems

- `SettingsMusicController` owns unrelated preference binding, background and
  Canvas dependencies, wave permission flow, progress/vinyl controls, info
  dialogs, warning dialogs, and an external web action.
- `SettingsDisplayController` owns theme and motion configuration, brightness,
  night mode, LED mode/color/presets, and several inline rendering policies.
- `SettingsUiStyler` mixes public Settings style APIs with recursive hierarchy
  traversal, contrast correction, surface reconstruction, and control styling.
- `SettingsActivity` remains the composition root but also contains small
  presentation and action helpers whose ownership is not explicit.
- Existing coverage is strongest around navigation, lifecycle, Health, XML, and
  selected Music background behavior. The remaining controller contracts are
  not protected well enough for safe extraction.

## Scope

Phase 4 covers:

- Characterization tests for every preference key, default, user action,
  dialog, permission callback, and controller entry point touched by extraction.
- Music delegation by behavior domain.
- Display delegation by behavior domain.
- Internal decomposition of Settings styling while preserving its public API.
- Removal of Activity glue only when a new or existing component becomes its
  unambiguous owner.
- Lifecycle and integration contracts proving that dialogs, bindings, and
  callbacks do not outlive their Settings owner.

Phase 4 does not cover:

- XML hierarchy, labels, typography, spacing, colors, drawables, animations, or
  other visual changes.
- New Settings, new routes, search, quick settings, preference migration, or
  removal of compatibility keys.
- Changes to Home, music playback, map behavior, CAN, Wi-Fi, Health, or
  diagnostics producers.
- A dependency injection framework or a rewrite of the Settings shell.
- APK generation or physical-radio validation.

## Architecture

### Compatibility Facades

`SettingsMusicController`, `SettingsDisplayController`, and
`SettingsUiStyler` remain the types consumed by the existing section
controllers and `SettingsActivity`. Their public entry points stay stable
during this phase. Each becomes a small facade or coordinator over focused
delegates.

This keeps the extraction incremental and ensures every commit compiles.

### Music Domain

`SettingsMusicController` remains responsible for:

- binding the full Music tab once;
- coordinating delegates in deterministic order;
- forwarding the RECORD_AUDIO permission result;
- dismissing any Music-owned dialog during teardown.

It delegates to:

#### SettingsMusicBackgroundController

Owns dynamic album background mode, widget background style, Canvas enablement,
Canvas intensity, their dependency rules, enabled/alpha presentation, and the
two background warning dialogs.

The current preference independence is binding:

- changing widget background style never overwrites Canvas enablement;
- changing dynamic background mode never overwrites Canvas enablement;
- stored Canvas selection is not rewritten while binding;
- Canvas remains available only for Music dynamic background plus Gradient
  widget style;
- Canvas intensity remains enabled only when Canvas itself is available and
  enabled.

#### SettingsMusicPresentationController

Owns the generic Auto Resume and widget visibility toggles, vinyl effect,
progress style, all Music information buttons, and the True Shuffle web action.
It has no permission callback and retains no binding after setup.

#### SettingsMusicWaveController

Owns wave mode selection, the reactive-mode confirmation dialog, RECORD_AUDIO
permission request/result, and the weak reference needed to update only the
currently attached Music tab.

The controller must never update a detached binding. Teardown clears its weak
reference and dismisses its active dialog. Permission denial preserves the
previous stored mode and selection.

### Display Domain

`SettingsDisplayController` remains the facade consumed by
`SettingsAppearanceSectionController`. Its existing methods
`bindDarkMode`, `bindBrightness`, `bindNoche`, and `bindLed` remain
stable and delegate to:

#### SettingsThemeMotionController

Owns Light/Dark/Auto theme selection, keep-screen-on selection, motion mode,
custom motion switches, and related information actions. It invokes the
existing Activity callbacks rather than applying window or theme behavior
directly.

#### SettingsBrightnessController

Owns manual/automatic brightness selection, slider rendering and persistence,
and calls the injected brightness applicator. It preserves existing defaults
and does not write a value during initial binding.

#### SettingsNightModeController

Owns the existing night-mode options and their preference values. It preserves
the current mode normalization and button-state behavior.

#### SettingsLedController

Owns LED mode, RGB sliders, preview, persistence, OEM synchronization, and
existing color presets. It introduces no worker, timer, or additional hardware
write.

### Styling Domain

`SettingsUiStyler` remains the public facade used throughout Settings. It
delegates internal work to:

#### SettingsHierarchyStyler

Owns recursive view traversal, direct-block normalization, minimum touch target
enforcement, surface recognition, and divider handling. It receives resolved
style values and does not read preferences.

#### SettingsControlStyler

Owns Material button styling, inline text controls, segment options, theme
chips, section-tab colors, Settings chrome, and rounded drawable creation.

#### Existing SettingsPalettePolicy

Remains the pure source of Light/Dark palette decisions. The extraction must
not duplicate palette constants or add a second theme decision system.

The facade continues to provide `dp`, `applyCommonTabStyle`,
`applyLightThemeContrast`, `applySettingsChrome`,
`applySegmentOptionState`, and the current theme/section helper methods.

## SettingsActivity Boundary

`SettingsActivity` remains the Android framework composition root and owns:

- ViewBinding and Activity lifecycle;
- Activity Result launchers and permission callbacks;
- top-level route restoration and section coordination;
- creation and wiring of Settings controllers;
- framework-only operations that cannot move without widening dependencies.

Phase 4 may remove forwarding helpers only when direct delegation remains
readable and testable. It must not introduce a service locator, global
controller registry, reflection, or a new lifecycle owner.

Line-count reduction is an outcome, not a target. The Activity is considered
improved when its remaining code is framework coordination rather than when it
crosses an arbitrary size threshold.

## Lifecycle And Ownership

- Every dialog has exactly one owner and one teardown path.
- The Music facade dismisses all Music delegate dialogs and clears the active
  wave binding before Activity teardown completes.
- Display delegates retain no ViewBinding, View, dialog, callback queue, or
  background worker after binding.
- Styling delegates are stateless apart from Context/profile dependencies
  already owned for the Activity lifetime.
- Existing `SettingsTeardownCoordinator` order remains binding: transient
  resources are released before `super.onDestroy()`.
- Rebinding a cached Music or Display tab replaces listeners and presentation
  state without adding duplicate collectors, receivers, or jobs.

## Data Flow

One Settings tab bind follows this sequence:

1. The section controller requests a layout from `SettingsTabHostController`.
2. The compatibility facade receives the generated ViewBinding.
3. Each delegate reads the existing profile preference values.
4. Delegates render the current selection without persisting during initial
   bind.
5. Click listeners persist only their own key and refresh only dependent rows.
6. Android actions are invoked through the existing injected Activity
   callbacks.

No delegate may read or write a preference owned by another domain except for
the explicit background dependency calculation, which reads the dynamic
background, widget style, and Canvas keys without implicitly rewriting them.

## Error Handling

- Missing RECORD_AUDIO permission uses the existing platform request and leaves
  the previous mode intact until permission is granted.
- Failed external web launch retains the current user-facing error.
- Dialog callbacks are ignored after their owner has been dismissed or the
  Activity is finishing.
- Unsupported or failed LED synchronization keeps the stored UI choice and
  follows the existing defensive hardware path.
- Unknown stored modes preserve their current domain-specific fallback:
  Motion/Canvas normalize to their existing defaults, an unknown night mode
  renders no selected option with hour controls hidden, and any non-dynamic LED
  mode renders the existing static controls.

## Testing

Pure JVM policies and source/integration contracts must cover:

- all Music preference keys, defaults, and independence rules;
- Music delegate ownership and facade delegation;
- reactive wave permission granted, denied, detached-binding, and teardown
  behavior;
- valid and unknown progress, Canvas intensity, night, motion, and LED modes;
- brightness initial bind versus user persistence;
- one owner for every Music and Display click target;
- preservation of public facade methods and section-controller call sites;
- Settings styling facade delegation and no duplicated palette decision path;
- teardown ordering and absence of retained binding/dialog state;
- no changes to Settings XML, routes, labels, permissions, or preference keys.

The final verification is:

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest compileDebugKotlin lintDebug --console=plain
./scripts/check-concurrency-patterns.sh
NO_COLOR=1 ./scripts/audit-code.sh quick
git diff --check master...HEAD
```

No APK is generated.

## Success Criteria

- Music, Display, and styling responsibilities are represented by focused,
  independently understandable components.
- Existing facades and Settings routes remain compatible throughout the phase.
- No visual, preference, permission, or runtime behavior changes.
- Dialog, binding, and permission-result ownership is explicit and teardown
  safe.
- Existing and new Settings tests plus the complete project verification pass.
- The implementation remains optimized for Android 9 head units and adds no
  dependency.
