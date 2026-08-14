# Hybrid Memory Optimizer Design

## Objective

Replace the current nearly inert RAM optimizer with a conservative hybrid optimizer for Android 9-12 head units. The optimizer may request cleanup only for stale, non-critical background applications while preserving navigation, media, telephony, projection, vehicle integration, and the launcher itself.

The primary validated environment remains Android 9 / API 28 on AC8257 hardware with Jancar firmware. Android 10-12 are supported on a best-effort basis because process visibility and third-party cleanup authority vary by Android release, security patch, installation type, and OEM changes.

## User Experience

The existing Home action remains the entry point. A new global setting appears under **System > Actions** with these inactivity choices:

- 15 minutes
- 30 minutes
- 1 hour (default)
- 2 hours
- 4 hours

The first optimization attempt without Usage Access opens or directs the user to Android's Usage Access settings. Without this access, BlackBird performs only its own safe cache trim and does not guess which third-party applications are stale.

Feedback distinguishes between outcomes:

- no stale applications found;
- cleanup requested for a number of applications;
- only BlackBird caches trimmed because Usage Access is unavailable;
- third-party cleanup unsupported or unverifiable on this firmware;
- partial or complete request failure.

Available-memory change may be shown as an approximate system-wide observation. It must not be described as memory proven to have been reclaimed from a specific package.

## Candidate Model

An application is eligible only when every available safety gate passes:

1. It is enabled and has resolvable package metadata.
2. It is not in the always-protected or dynamically protected package set.
3. Its last foreground use is absent or older than the configured inactivity threshold.
4. It has no active notification visible through BlackBird's existing notification-listener access.
5. When foreign process information is visible, every observed process for the package is exclusively associated with that package and has importance at least `IMPORTANCE_CACHED`.
6. It remains eligible when protections and process state are revalidated immediately before cleanup is requested.

Declaring `<service>` components in an application manifest is not a reason for exclusion. Static service declarations do not represent active runtime services. Runtime process importance and active integrations are the relevant signals.

Applications that are installed but have no process consume no process RAM. They may appear in the stale-package fallback input, but `killBackgroundProcesses()` has no effect when no background process exists.

## Discovery Modes

### Strict Process Mode

When the firmware exposes foreign entries through `ActivityManager.runningAppProcesses`, BlackBird uses those entries as the source of candidates. Selection and revalidation require exclusively cached, non-shared processes. A package with any visible, perceptible, foreground, service, or otherwise more important process is rejected.

### Limited Compatibility Mode

Some AOSP Android 9-12 builds restrict foreign process visibility to privileged callers. In this case BlackBird derives stale user-package candidates from package metadata and `UsageStatsManager`, then removes every protected or active package before calling `killBackgroundProcesses()` as a best-effort request.

Limited mode requires both Usage Access and BlackBird's notification-listener access. If either signal is unavailable, BlackBird performs only its local cache trim. Strict process mode may continue without notification access because it independently requires every observed process to remain exclusively cached.

Limited mode never uses force-stop, shell commands, root, hidden privileged permissions, or accessibility automation. Pure system applications and updated system applications remain excluded unless a later, separately reviewed OEM allowlist explicitly proves them safe.

Android 11-12 security patches can restrict third-party cleanup to the caller's UID. BlackBird must treat the operation as unsupported or unverifiable when it cannot observe an effect; it must not report an application as definitely closed merely because the void API call did not throw.

## Protection Policy

### Always Protected

- `com.ruben.launcherruby` and Android framework packages;
- core Jancar services, CAN, Bluetooth, native radio, and telephony packages;
- pure system and updated-system applications;
- packages participating in shared processes;
- packages whose metadata or state cannot be resolved safely.

### Dynamically Protected

- active media-session package;
- configured and current music package, including Spotify and Deezer;
- configured navigation package, including Google Maps and Waze;
- configured phone and search packages;
- packages with active notifications;
- the package exposed by `JancarSystemClient.memoryAppPackage` for OEM resume;
- active or indeterminate CarPlay, Android Auto, Zlink, or CarbitLink packages;
- packages participating in the current auto-launch/return workflow.

Unknown OEM state fails closed: the affected package remains protected.

### Potentially Reclaimable

Stale user applications that pass all gates are reclaimable. OEM utilities such as gallery, browser, file manager, video, manual, and settings remain protected when installed as system or updated-system applications in this first implementation. Relaxing those exclusions requires radio evidence and a dedicated explicit allowlist, not a broad `com.jancar.*` exception.

## Runtime Flow

1. Read the global inactivity threshold.
2. Trim only safe, regenerable BlackBird caches, such as app icons and non-visible presentation layers.
3. Check Usage Access. If absent, stop third-party optimization and provide the settings action.
4. Collect always-protected and dynamic packages from preferences, media state, notification state, Jancar state, projection state, and auto-launch state.
5. Query usage history and process visibility.
6. Select candidates through strict process mode when possible; otherwise use limited compatibility mode.
7. Before each request, rebuild dynamic protections and revalidate all process information available on the device.
8. Call `killBackgroundProcesses(packageName)` in isolation so one package failure does not abort the remainder.
9. Wait briefly once after successful requests, read approximate available memory, and publish honest feedback.
10. Emit diagnostic logs with mode, candidate package, age bucket, rejection reason, request result, Android API, and security patch level. Logs must not contain location, media titles, or other personal data.

## Launcher Memory Trim

The button reuses focused trim operations instead of forcing garbage collection:

- evict the shared app-icon cache;
- cancel and release regenerable, non-visible artwork/backdrop work where existing lifecycle APIs allow it;
- preserve active album art, media control state, map resources currently visible, radar data, and disk snapshots;
- never call `System.gc()`.

ART and LMKD remain responsible for collection and system pressure handling after references are released.

## Preferences And Permissions

The inactivity threshold is a global preference because it describes device-wide memory policy, not a driver profile. The value is stored as a validated duration identifier rather than arbitrary milliseconds. Unknown or corrupted values normalize to `1h`.

The manifest declares `android.permission.PACKAGE_USAGE_STATS`; this is a special app-op and is not granted at install time. Availability is checked through `AppOpsManager`/`UsageStatsManager`, and the UI opens `Settings.ACTION_USAGE_ACCESS_SETTINGS` when needed.

Existing notification-listener access supplies active-notification package names. If notification access is unavailable, limited compatibility mode is disabled rather than assuming those packages are safe to reclaim. Strict process mode may still operate using its stronger runtime process-state gate, while configured media, navigation, phone, OEM, and projection protections continue to apply.

## Architecture

The implementation keeps Android APIs behind the existing backend boundary and moves selection rules into pure, testable policy code.

- A usage-age policy normalizes the five supported durations and decides whether a package is stale.
- A process policy decides whether all observed processes are exclusively cached.
- A protection collector combines static, preference-driven, media, notification, Jancar, projection, and auto-launch sources.
- The Android backend supplies installed-package metadata, usage timestamps, process snapshots, permission state, memory readings, and cleanup requests.
- The controller coordinates permission guidance, cache trim, optimization, and user feedback without allowing overlapping runs.

Selection and revalidation share the same pure process predicate so their safety rules cannot drift.

## Error Handling

- Missing Usage Access prevents third-party cleanup.
- Missing notification-listener access prevents limited-mode third-party cleanup.
- Missing package metadata excludes only that package.
- Missing or restricted process visibility selects limited mode rather than being reported as an empty successful scan.
- Package-specific cleanup failures are counted and isolated.
- Cancellation is propagated and produces no stale feedback.
- Dynamic state failures protect the affected package.
- Unsupported third-party cleanup produces compatibility feedback rather than a success claim.

## Testing

Development follows red-green-refactor. Unit tests cover:

- all supported thresholds and invalid-value normalization;
- stale, recent, and never-recorded usage;
- apps that declare services but have only cached runtime processes;
- service, visible, foreground, mixed-importance, and shared processes;
- every always-protected and dynamic-protection source;
- active notification, active media, navigation, Jancar resume, projection, and auto-launch protection;
- strict versus limited discovery modes;
- revalidation when a package becomes active or protected;
- missing Usage Access and settings guidance;
- partial request failures, cancellation, overlapping taps, and truthful feedback;
- safe launcher cache trim without map/media disruption.

The existing combined policy test that treats declared services as active services is replaced with focused tests for each rule.

## Radio QA

`docs/QA_ANDROID9_RADIO.md` gains an optimizer checklist. Validation on the AC8257/Jancar unit records Android API, security patch, installation path, granted app-ops, and whether foreign processes are visible.

Manual scenarios include:

1. Play Spotify or Deezer, return to BlackBird, exceed the threshold, optimize, and verify uninterrupted audio and controls.
2. Start guided navigation in Maps or Waze, return to BlackBird, optimize, and verify guidance continues.
3. Leave a non-critical user app stale, optimize, and compare PID/process state before and after.
4. Verify recent applications remain untouched.
5. Verify radio, Bluetooth, CAN, phone, and active projection remain operational.
6. Remove Usage Access and verify only local trim plus permission guidance.
7. Repeat on Android 11-12 when available and verify unsupported cleanup is reported honestly.

## Out Of Scope

- Root, ADB, shell-based process killing, accessibility automation, or privileged ROM installation.
- Force-stopping applications or clearing their data.
- Broad cleanup of system or updated-system applications.
- Automatic periodic cleanup; optimization remains explicitly user initiated.
- Removal of `largeHeap` or unrelated launcher memory refactors.
- Claiming per-package reclaimed RAM from a global `availMem` delta.
