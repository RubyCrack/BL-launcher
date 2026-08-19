# Package Structure

BL-LAUNCHER uses feature packages for product behavior and hardware packages for OEM boundaries.
Folders and Kotlin package declarations must remain aligned. Unit tests mirror the production
package whenever practical.

## Music

- `features.music`: public orchestration facade and state construction.
- `features.music.policy`: pure decisions, estimators, throttles, and continuity rules.
- `features.music.session`: MediaSession/source selection and native-radio session recovery.
- `features.music.artwork`: album-art processing and caches.

Policies must not depend on Activities, Views, Binder clients, or Android Context. Session code may
consume policy types, while hardware access remains outside the feature package.

## Home UI

- `ui.home`: shared Home state, ViewModel, view registry, preferences, and generic controllers.
- `ui.home.music`: music widget, artwork, progress, radio-wave, and vinyl controllers.
- `ui.home.map`: map startup, map fusion, and location presentation.
- `ui.home.telemetry`: vehicle formatting and HMI/thermal policies.
- `ui.home.startup`: startup permissions, health checks, and auto-launch coordination.

`HomeActivity` owns lifecycle wiring only. New domain behavior should live in the corresponding
controller package rather than increasing the Activity.

## Hardware

- `hardware.canbus`: vehicle telemetry orchestration and CAN-box configuration.
- `hardware.canbus.client`: OEM CAN/MCU Binder clients.
- `hardware.canbus.diagnostics`: CAN capture, export, and autosave data.
- `hardware.canbus.policy`: pure CAN health, connection, and telemetry decisions.
- `hardware.jancar.radio`: Jancar `IRadio` Binder integration.
- `hardware.jancar.bluetooth`: Jancar Bluetooth Binder integration.
- `hardware.jancar.media`: Jancar active-media Binder integration.
- `hardware.apps`: installed-app discovery and OEM app catalog.

Do not place a Jancar service in `hardware.canbus` unless it actually transports or decodes CAN
data. Feature code may consume hardware snapshots, but hardware clients must not depend on UI.

## Maps

- `features.maps`: map orchestration, rendering state, and public diagnostics.
- `features.maps.location`: GNSS quality, location fusion, GPS presentation policy, and daylight.
- `features.maps.navigation`: parsed navigation notifications and route state.

Location policies remain independent from Activities. Home-specific map presentation belongs in
`ui.home.map`, not in the map domain package.

## Core

- `core.prefs`: preference keys, profiles, and defensive preference extensions.
- `core.storage`: generic local file operations.
- `core.startup`: process and boot-session decisions.
- `core.notifications`: Android notification receivers.
- `core.theme`: launcher backgrounds and wallpaper geometry.
- `core.diagnostics`: diagnostic facades shared by the application.
- `core.diagnostics.performance`: frame, ANR, and performance measurement.
- `core.diagnostics.recording`: recording cadence, counters, and heartbeat policies.
- `core.diagnostics.crash`: crash and leak persistence.

Android presentation helpers belong in `ui.common`; image decoding helpers live in
`ui.common.image`. Avoid recreating a catch-all `core.common` package.

## Settings UI

- `ui.settings`: section controllers and navigation shared across Settings.
- `ui.settings.tweaks`: Android performance guide, global progress, and protected-settings intents.

The tweaks assistant may read public system state and open Android Settings, but it must not write
protected settings, execute shell commands, or imply that a manually reviewed value was changed.

## Refactoring Rule

Move code incrementally with compiling tests after each package boundary. A new folder is useful
only when it expresses ownership or dependency direction; do not create folders for a single class
without a stable domain reason.
