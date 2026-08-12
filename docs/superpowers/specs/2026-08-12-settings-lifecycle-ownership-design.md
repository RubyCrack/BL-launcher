# Settings Lifecycle and Ownership Phase 1

## Objective

Harden the Settings shell before deeper controller refactors. This phase removes lifecycle
ambiguity and moves sidebar and connections ownership out of `SettingsActivity` without changing
the visible Settings design, navigation labels, preference values, or tab organization.

## Scope

This phase covers:

- Wi-Fi section activation, pause, resume, section exit, and destruction.
- Settings tab job cancellation when leaving a section or destroying the Activity.
- Dialog and controller teardown before `super.onDestroy()`.
- Sidebar click routing, selected-state rendering, and selection-pill animation.
- Extraction of the Connections section (Wi-Fi and OEM radio settings).
- Behavioral JVM tests for the new lifecycle and navigation policies.

This phase does not cover:

- Visual redesign, typography, spacing, colors, or theme changes.
- Reorganization or removal of visible Settings sections.
- Refactoring `SettingsMusicController`, `SettingsHealthStatusController`,
  `SettingsDisplayController`, or `SettingsUiStyler` internals.
- New Settings features, search, or quick settings.
- APK generation or device validation.

## Architecture

### SettingsActivity

`SettingsActivity` remains the Android framework owner for ViewBinding, Activity Result launchers,
permission callbacks, saved instance state, and top-level route restoration. It delegates sidebar
and connections behavior and coordinates lifecycle calls in an explicit order.

On destruction, Settings-owned transient resources are released before `super.onDestroy()`:

1. Active modal dialogs are dismissed.
2. Lazily initialized child controllers dismiss dialogs or stop workers.
3. The active tab job and tab cache are cleared.
4. `super.onDestroy()` is called last.

### SettingsSidebarController

The sidebar controller owns the six unique sidebar buttons, their click callbacks, active text
state, and selection-pill animation. It does not know Settings routes or inflate content. The
Activity supplies one callback per section.

The controller must:

- Process each sidebar button exactly once.
- Avoid restarting the selection animation when the same item is selected again.
- Respect the existing transitions preference. With transitions disabled, it places the pill and
  final visual state immediately.
- Cancel any active property animation during teardown.

### SettingsConnectionsSectionController

The connections controller owns `SectionConnectionsBinding`, Wi-Fi/Radio tab selection, tab
styling callbacks, and calls into `SettingsWifiController` and `SettingsGeneralController`.

It exposes:

- `show(initialTab)` to render Wi-Fi or Radio.
- `onPause()` to stop Wi-Fi delivery while Settings is not visible.
- `onResume()` to reactivate Wi-Fi only when Wi-Fi remains the selected connection tab.
- `clear()` to release section-owned state during destruction.

Switching to Radio stops Wi-Fi immediately. Returning to Wi-Fi creates one active scan generation
and one receiver, never multiple concurrent registrations.

### SettingsWifiController

`SettingsWifiController` keeps its worker thread for reuse during the Activity lifetime, but
separates section activity from final destruction:

- Pausing or leaving Wi-Fi invalidates the active generation, removes callbacks, unregisters the
  receiver, and detaches the adapter reference.
- Resuming/rebinding registers one receiver and starts a fresh generation.
- Destroying performs the same section cleanup and then quits the worker thread.
- Results from stale generations, detached views, or destroyed Activities are ignored.

No additional periodic scan loop is introduced.

### Tab Host

`SettingsTabHostController` remains the owner of the bounded six-entry LRU cache. This phase adds
testable lifecycle guarantees but does not change cache capacity or inflation behavior:

- Showing another tab cancels the previous active job.
- Explicit section cleanup cancels the active job.
- Destruction detaches cached hosts and clears all references.

Health live updates continue using `flowWithLifecycle(STARTED)` and are not manually restarted.

## State and Data Flow

Navigation remains immediate:

1. Sidebar click selects a top-level section.
2. `SettingsActivity` records `ultimaSeccion` and delegates rendering.
3. Section controllers record their active tab and ask the tab host to show content.
4. Leaving Connections invalidates Wi-Fi delivery before the next section is shown.

Saved-state keys (`seccion`, `tab`, `nested_tab`, and `permission_action`) remain unchanged.
Profile-scoped and global preference behavior remains unchanged.

## Error Handling

- Receiver unregister remains defensive because OEM Android builds may report inconsistent
  registration state.
- Wi-Fi security failures continue to produce an empty list instead of crashing Settings.
- Lifecycle methods are idempotent: repeated pause, clear, or destroy calls are safe.
- No callback may update a detached Wi-Fi RecyclerView or a destroyed Activity.

## Testing

Tests must cover behavior rather than only source text:

- Sidebar contains six unique entries and repeated selection is a no-op.
- Transition-disabled sidebar selection reaches its final state without animation policy.
- Wi-Fi pause invalidates pending delivery and unregisters section activity.
- Wi-Fi resume occurs only when the Wi-Fi tab is active.
- Switching Wi-Fi to Radio performs cleanup before radio binding.
- Re-entering Wi-Fi creates a new generation and rejects results from the previous one.
- Tab switching and clear cancel the active job exactly once.
- Teardown ordering policy releases Settings resources before framework destruction.
- Existing route, nested-route, permission coordinator, and tab-cache tests remain green.

The full `testDebugUnitTest`, `compileDebugKotlin`, concurrency guard, and `git diff --check` must
pass. No APK is generated.

## Success Criteria

- Settings appearance and route behavior are unchanged.
- No Wi-Fi receiver or callback remains active while Settings is paused or another section is open.
- Destruction releases dialogs, jobs, receivers, adapters, cached views, and animations before the
  Activity finishes framework teardown.
- `SettingsActivity` no longer contains sidebar animation/state logic or Connections tab logic.
- The branch adds no new Android 9 incompatibility and keeps the current Wi-Fi implementation
  optimized for the target head unit.
