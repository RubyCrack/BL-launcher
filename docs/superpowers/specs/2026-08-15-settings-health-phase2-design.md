# Settings Health Refactor Phase 2

## Objective

Refactor the Health area of Settings without changing its visible design, labels, routes,
preferences, actions, or refresh cadence. The phase reduces the responsibilities held by
`SettingsHealthStatusController` and adds behavioral coverage for diagnostic presentation that is
currently difficult to verify without the Android radio.

## Scope

This phase covers:

- Pure formatting of startup, telemetry, source age, CAN light, door, and vehicle-source values.
- Testable selection of the visible Health page ranges for Status, Telemetry, Logs, and Diagnostics.
- Extraction of Health actions that launch Torque or Maps, select a telemetry source, display
  diagnostic alerts, and apply the existing real-radio profile.
- Preservation of the current lifecycle-aware live Health and CAN-log updates.
- Integration contracts proving that the Health coordinator still binds every existing row and
  delegates each extracted responsibility.

This phase does not cover:

- XML, typography, spacing, colors, header appearance, or any other visual redesign.
- Changes to Settings routes, tab names, page organization, or saved-state keys.
- New diagnostics, new settings, new permissions, or changes to preference values.
- Refactoring `LauncherDiagnostics`, `SettingsCanLogController`, or the event producers.
- Refactoring `SettingsMusicController` or other large Settings controllers.
- APK generation or physical-radio validation.

## Architecture

### SettingsHealthStatusController

The existing controller remains the Android-facing coordinator. It owns the initial `bind`, reads
`LauncherDiagnostics` once per refresh, applies text to `TabGeneralHealthBinding`, and starts the
two lifecycle-aware flows. It delegates formatting, page visibility, and user actions rather than
implementing those policies itself.

The controller must not introduce a second refresh loop or collect a flow outside
`Lifecycle.State.STARTED`. Health updates remain sampled at 1,000 ms and the returned parent `Job`
remains owned by `SettingsTabHostController` through the existing section integration.

### SettingsHealthFormatter

`SettingsHealthFormatter` is a pure Kotlin component. It receives primitive values or immutable
snapshots and returns the exact strings currently displayed. It has no `Activity`, `Context`,
`View`, `PackageManager`, `SharedPreferences`, clock API, or direct singleton dependency.

It covers:

- startup health labels and missing-milestone text;
- telemetry labels and age suffixes;
- native CAN and ICar values after the coordinator supplies their snapshots;
- door and light masks;
- MCU and combined vehicle-source summaries;
- thermal labels;
- weather and cached-data age labels after availability data is supplied;
- missing-app and diagnostic-alert presentation.

Elapsed and wall-clock timestamps are passed to formatting functions explicitly. This preserves
the current distinction between `SystemClock.elapsedRealtime()` data and epoch-based weather data
while making boundary cases deterministic in JVM tests.

### SettingsHealthSectionPolicy

The section policy contains no Android views. Given the ordered anchor indices and selected
`AdvancedPage`, it returns one or more half-open index ranges to display. Invalid, missing, or
unordered anchors return no change so a future XML mismatch fails safely instead of hiding the
whole page.

The existing view adapter code remains responsible for resolving direct-child indices, updating
the title, and applying `VISIBLE` or `GONE`. Collapsible headers retain their current labels,
symbols, dimensions, colors, and initially collapsed state.

### SettingsHealthActionsController

The actions controller owns Android-dependent interactions:

- Torque availability and launch;
- Maps inspection and geo-intent fallback;
- telemetry-source button state and preference writes;
- diagnostic-alert button state and message display;
- application of the existing real-radio preference bundle.

It receives the current binding or the specific controls needed by each action. Intent launches
remain guarded by availability checks and `runCatching`. Preference keys and values are copied
without modification. This controller does not collect flows or retain dialogs.

## Data Flow

One Health refresh follows this sequence:

1. `SettingsHealthStatusController` receives `LauncherEventBus.HealthState`.
2. It collects one `LauncherDiagnostics.Snapshot` and reads the required Android/OEM snapshots.
3. It captures elapsed or wall-clock time once for that refresh.
4. It passes immutable values to `SettingsHealthFormatter`.
5. It assigns the returned strings to the existing binding rows.
6. It delegates button rendering and click listeners to `SettingsHealthActionsController`.

Capturing time once prevents different rows in the same frame from displaying ages calculated
across different seconds. No new cache is added because Health refreshes only while visible and is
already throttled.

## Lifecycle And Error Handling

- The initial bind remains immediate when a Health page is shown.
- Subsequent Health updates remain sampled to one bind per second.
- Health and CAN-log flows remain gated by `flowWithLifecycle(STARTED)`.
- The tab job owner continues cancelling collection when another tab or section is shown.
- Missing permissions, services, adapters, packages, providers, or intent handlers retain their
  current fallback labels and do not crash Settings.
- Invalid section anchors leave the existing view state unchanged.
- The actions controller does not retain an `Activity` beyond the existing controller lifetime and
  does not create background workers.

## Testing

Pure JVM tests cover:

- startup states and missing milestones;
- age formatting below and above one minute, including negative-age clamping;
- telemetry labels and excluded age suffixes;
- known, unknown, and fallback door/light masks;
- MCU, native CAN, ICar, and combined vehicle-source summaries;
- thermal and weather presentation;
- valid ranges for all four Health pages and fail-safe invalid anchors;
- the exact real-radio preference bundle through a pure action policy.

Integration contracts cover:

- one `LauncherDiagnostics.collect` call per bind;
- delegation to formatter, section policy, and actions controller;
- the 1,000 ms sampling interval;
- both flows remaining lifecycle-aware at `STARTED`;
- the existing `SettingsSystemSectionController` initial bind, page filtering, and live-update job.

The full `testDebugUnitTest`, `compileDebugKotlin`, `lintDebug`, concurrency guard, quick audit, and
`git diff --check` must pass. No APK is generated.

## Success Criteria

- Health looks and behaves exactly as it does before the refactor.
- Every existing Health row, button, page, and preference action remains connected.
- No Health flow or callback survives its tab lifecycle.
- Formatting and page-selection behavior are covered by deterministic JVM tests.
- `SettingsHealthStatusController` becomes an understandable coordinator, targeting roughly
  250-300 lines without forcing an artificial limit that would reduce clarity.
- The implementation introduces no API requirement above Android 9.
