# Settings External App Memory Design

## Goal

Extend the lightweight resource monitor in
`Settings > Advanced > Diagnostics` with a best-effort ranking of the three
external applications consuming the most visible PSS memory on the target
Android 9 head unit.

The feature must remain observational. It reports what Android exposes without
claiming complete process visibility and does not stop, force-stop, or optimize
applications.

## Chosen Approach

Use `ActivityManager.runningAppProcesses` to discover visible foreign process
IDs and `ActivityManager.getProcessMemoryInfo` to read their PSS in one bounded
batch. Aggregate multiple unambiguous processes belonging to the same package,
resolve the application label through `PackageManager`, sort by descending PSS,
and retain the first three results.

Two alternatives were rejected:

- `UsageStatsManager` can rank recent usage but does not report current RAM, so
  it cannot answer which application is consuming the most memory.
- OEM, root, shell, or privileged process APIs could expose more data on some
  radios but would make the feature unsafe and non-portable.

## User Interface

Keep the existing Diagnostics page and Settings card language. Rename the two
current memory labels to make their scope explicit:

- `RAM total del sistema`
- `RAM de BL-LAUNCHER`

Add one compact `Aplicaciones visibles` card below the launcher CPU row. Its
value contains up to three lines, for example:

```text
Spotify · 214 MB
Google Maps · 176 MB
Torque Pro · 83 MB
```

A short status below the ranking communicates confidence:

- `DATOS PARCIALES` when Android exposes at least one measurable external app;
- `SIN PROCESOS VISIBLES` when the firmware exposes none;
- `NO DISPONIBLE` when discovery or memory reading fails.

The status is text, not color-only. Empty positions are omitted rather than
filled with zeroes. Existing `CPU app` and `Render GPU~` values continue to
describe BL-LAUNCHER only; phase 2 does not imply per-app CPU or global GPU
usage.

The card uses the existing background, Montserrat typography, padding, and
contrast behavior. It has no chart, animation, icon loading, or new action.

## Architecture

### Pure ranking policy

Introduce immutable process-memory inputs and ranked-app outputs plus a pure
ranking policy. The policy:

- rejects invalid PIDs and non-positive PSS values;
- excludes BL-LAUNCHER;
- identifies a package from the process name when it matches `pkgList`, or from
  a single-package `pkgList` fallback;
- ignores ambiguous shared processes instead of assigning their memory twice;
- aggregates PSS for multiple processes of the same package;
- sorts by descending PSS with package name as a stable tie-breaker;
- returns at most three applications.

This policy contains no Android dependencies and is covered through TDD.

### Android reader

Extend the Settings resource reader with a dedicated external-process reader.
It takes a bounded snapshot of at most 24 foreign processes and performs one
`getProcessMemoryInfo` call for their PIDs. Exceeding the bound keeps the first
24 visible processes and preserves the `DATOS PARCIALES` status.

Application labels are cached for the lifetime of the Diagnostics session.
Missing labels fall back to the package name. Security exceptions, null process
lists, mismatched memory results, and OEM-specific failures return an explicit
unavailable or empty-visible result instead of crashing Settings.

### Sampling and lifecycle

Reuse the phase-1 Diagnostics lifecycle and background dispatcher. System,
launcher, CPU, and frame values continue updating every 2 seconds. External
process PSS is refreshed every 6 seconds and cached between refreshes to avoid
repeated process scans on slower Android 9 radios.

Opening Diagnostics starts a fresh external-app session. Leaving the page or
the activity cancels all sampling and releases the session cache. No work runs
from Home, other Settings pages, or the background.

## Data Honesty and Failure Handling

Android's process list is not guaranteed to contain every running application,
even on API 28, and OEM firmware can restrict it further. Therefore any
successful ranking is labeled `DATOS PARCIALES`; it must never be presented as
a complete system task list.

If a process disappears between discovery and PSS reading, its missing or zero
sample is ignored. If all visible samples disappear, the UI reports
`SIN PROCESOS VISIBLES`. A reader failure reports `NO DISPONIBLE` while the
phase-1 metrics continue updating normally.

No new permission, preference, notification, file write, shell command, process
termination, or network operation is introduced.

## Tests and Verification

Use TDD for the ranking policy and formatter. Cover launcher exclusion,
multi-process aggregation, ambiguous process rejection, invalid samples,
deterministic ordering, the three-item limit, empty visibility, and unavailable
data.

Add contract coverage for the new binding, renamed labels, bounded PID batch,
6-second refresh gate, and Diagnostics-only lifecycle. Verify with:

- focused phase-2 unit tests;
- full `testDebugUnitTest`;
- `lintDebug` and `compileDebugKotlin`;
- `graphify update .`;
- no APK generation.

Final validation on the Android 9 radio remains necessary to confirm how many
foreign processes the OEM firmware exposes and whether their PSS values are
representative.

## Explicit Non-Goals

- Closing or force-stopping applications.
- Ranking by recent use, CPU, battery, network, or GPU.
- Displaying system or vendor processes without a clear application package.
- Persistent history, charts, alerts, or background monitoring.
- Root, ADB, OEM-private services, or privileged permissions.
