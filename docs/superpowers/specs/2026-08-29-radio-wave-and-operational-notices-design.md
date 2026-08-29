# Radio Wave And Operational Notices Design

## Goal

Make the radio visualizer visible in the Classic dashboard for simulated and reactive
radio, and turn the existing Settings diagnostic alerts into a useful operational
notice panel with explanations and safe contextual actions.

## Scope

This work has two bounded changes:

1. Classic radio wave layout correction.
2. `Avanzado > Estado` operational notices panel.

It does not create a notification history, persist arbitrary Toast/InAppAlert messages,
or redesign Settings navigation.

## Classic Radio Wave

`HomeRadioWaveController` already starts `RadioWaveView` for an active radio source in
`simulated` or `reactive` mode. The Classic layout gives that view a `1dp x 1dp` area,
while the native FM presentation later changes only its height. Consequently, simulated
radio is technically visible but cannot be seen.

The Classic music widget will reserve a full-width, non-interactive wave area sized for
the existing visualizer. It will be positioned with the metadata and controls so that it
does not overlap touch targets or change Card and Performance dashboards. Native FM may
continue to use its existing height adjustment; simulated and reactive modes will no
longer depend on it.

The visualizer remains hidden and stopped whenever radio is inactive, wave mode is off,
or the thermal budget disables it. The existing pause grace period remains unchanged so
minor radio metadata changes do not restart the animation.

## Operational Notices

The current `btnShowDiagnosticAlerts` is the entry point. It will open a modal
`Avisos y estado` panel instead of displaying the plain concatenated list through
`AlertUtils`. The panel will be generated from current diagnostic state each time it is
opened; it is not an event log.

Each active operational notice has:

- a short title and current state;
- an accessible description of why it can happen;
- an information action that opens detailed, static guidance;
- at most one contextual primary action when a safe action exists;
- a session-only dismiss action for non-fatal notices.

The compact status row and `VER AVISOS` / `SIN AVISOS` label remain the quick glance
surface. Dismissal only hides a notice until the current process ends; fatal or
configuration notices are not silently persisted away.

### First Notice Set

The first release maps explicit diagnostic conditions, rather than guessing from every
toast:

- `MAP_NET`: no active network reported by `MapDiagnostics`. The help explains that map
  tiles and online radar refresh can fail with no data, weak signal, a captive portal,
  DNS/VPN configuration, or a temporary provider issue. GPS, the local interface, and
  cached content can still work. The primary action is to open Android connectivity
  settings when available; otherwise no fake retry is offered.
- Map configuration/startup: missing key, unavailable Play Services, or the recorded
  map startup failure. The help differentiates these from `MAP_NET`; the action opens
  the existing map test/open path only when an external Maps activity is resolvable.
- Torque unavailable: the `org.prowl.torque` launch intent is absent. The help explains
  that Torque Pro must be installed and its OBD connection configured; selecting Torque
  as a telemetry source is not enough. There is no install-store dependency or automatic
  source switch. If installed, the existing `ABRIR TORQUE` action is used.
- Existing actionable diagnostics: missing location permission, notification listener
  disabled, telemetry timeout, and non-launchable configured external apps. They retain
  explicit individual mapping and only expose an action that is already safe in this
  launcher (for example, the relevant Android settings page).

The panel has an explicit healthy empty state: `Sin avisos activos` with a short
statement that the diagnostic snapshot found no current operational action.

## Architecture

Introduce a pure `SettingsOperationalNoticeResolver` in the settings package. It takes
the current `LauncherDiagnostics.Snapshot`, `LauncherEventBus.HealthState`, package
availability, and session-dismissed IDs, and emits a small immutable list of
`OperationalNotice` models. Models contain the stable ID, severity, title, summary,
detail resource/key, and optional action type. This isolates policy from dialogs and
makes map/Torque behavior unit-testable without Android view assertions.

`SettingsOperationalNoticesController` owns the dialog lifecycle and maps the model's
action type to existing safe intents/controllers. It keeps only a process-local dismissed
ID set, clears stale dialogs on lifecycle end, and never retains an Activity outside the
visible Settings screen. `SettingsHealthActionsController` delegates the alert button to
this controller instead of constructing a toast string.

The resolver reuses `LauncherDiagnostics` and `MapDiagnostics`; it does not read network
state, mutate Map diagnostics, or launch activities. The UI controller re-checks intent
resolvability before launching external settings or Torque.

## Error Handling And Safety

- A failed or absent settings intent leaves the panel open and presents a concise in-app
  alert; it does not crash or claim that connectivity was changed.
- Notices are deduplicated by stable ID. A map network condition yields one `MAP_NET`
  notice even if both the compact status and map fallback identify it.
- `MAP_NET` is informational/warning state, not a fatal map failure. Its explanation
  clearly distinguishes it from API key, Play Services, and startup errors.
- No background service owns the dialog. The dialog is reachable only from Settings and
  is dismissed when Settings is destroyed.
- No permission is newly requested by opening the panel. Existing permission buttons or
  Android Settings intents remain the only grant path.

## Visual And Interaction Rules

The dialog follows current Settings card/dialog styling, Montserrat typography, concise
labels, and the selected theme. It uses no blur, persistent animation, or continuous
refresh. Notice rows are scan-friendly; information, primary action, and dismiss targets
are at least 48dp, with only one primary action per notice. The visualizer uses the
existing `RadioWaveView` drawing path and adds no per-frame allocation or bitmap effect.

## Testing And Verification

Unit tests cover resolver mapping and deduplication for `MAP_NET`, map fatal conditions,
Torque absent/present, healthy state, session dismissal, and primary action eligibility.
An existing or new layout contract test verifies that Classic assigns a non-trivial wave
area without changing Card or Performance XML. Controller tests verify that inactive
alerts show the healthy message and that unavailable intents do not attempt a launch.

Verification runs the targeted unit tests, `testDebugUnitTest`, `lintDebug`, and
`compileDebugKotlin`. Manual radio validation on the head unit remains required for
simulated, reactive, native FM, and off modes; no APK is generated unless requested.
