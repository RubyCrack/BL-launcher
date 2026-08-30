# Settings Resource Monitor Design

## Goal

Add the first phase of a lightweight task-manager-style view to
`Settings > Advanced > Diagnostics`, focused on metrics that BL-LAUNCHER can
report honestly and consistently on the target Android 9 head unit.

The screen must answer four questions at a glance:

- How much physical RAM does the radio have and how much is available?
- How much memory is BL-LAUNCHER using?
- How much CPU is BL-LAUNCHER consuming?
- Is BL-LAUNCHER rendering smoothly, and what approximate GPU submission cost is visible?

This phase does not list or stop external applications. The three heaviest
external applications remain phase 2 because Android and OEM process visibility
is incomplete and must be represented separately.

## User Interface

Extend the existing Diagnostics page in `tab_general_health.xml`; do not add a
new top-level Settings section. Keep the current Settings card language,
Montserrat labels, 64dp minimum row height, existing light-theme contrast pass,
and current page filtering.

Replace the ambiguous single `Memoria` presentation with four rows:

1. `RAM sistema`: `1,3/2,0 GB · 700 MB libres`.
2. `BL-LAUNCHER`: `PSS 182 MB · heap 74/256 MB`.
3. `CPU app`: `8 %` after a warm-up sample, otherwise `CALENTANDO`.
4. `Render GPU~`: `2,1 ms · 3 % lento`, otherwise `SIN MUESTRAS`.

`GPU~` explicitly means the API 28 approximation based on command issue and
buffer swap duration. It must never be presented as global GPU utilization.
Jank is the percentage of sampled frames that exceed the current display frame
budget. Values use short labels and no continuous animation.

## Architecture

### Pure resource model and formatter

Introduce an immutable resource snapshot containing:

- total and available system RAM;
- launcher PSS;
- Java heap used and maximum;
- optional launcher process CPU percentage;
- optional frame count, jank percentage, and approximate GPU milliseconds.

A pure formatter converts the snapshot into the four UI strings. Byte and
percentage formatting, unavailable values, and warm-up states are unit tested
without Android dependencies.

### Resource sampler

Introduce a small stateful sampler owned by the Settings health controller. It
reads system RAM from `ActivityManager.MemoryInfo`, launcher memory from
`Debug.MemoryInfo`, and launcher CPU time from `/proc/self/stat` over an elapsed
time interval. The first CPU read establishes the baseline and returns no
percentage. Subsequent samples report process CPU as a percentage of one core,
matching the existing diagnostic convention; values may exceed 100 percent on
multicore hardware and must not be falsely clamped.

All sampling runs off the main thread. Read failures produce unavailable values
instead of crashing the page.

### Frame and GPU approximation

Extend `PerfProbe` with a bounded, Settings-only live accumulator. It reuses the
existing `Window.OnFrameMetricsAvailableListener`; no second frame listener is
registered. While resource monitoring is active, the existing frame callback
records total duration plus `COMMAND_ISSUE_DURATION + SWAP_BUFFERS_DURATION`.

Starting a monitor resets only this live accumulator. Stopping it disables new
samples and releases the active flag; it does not start an export session,
write files, show alerts, or modify CAN/FPS diagnostic logging. Snapshot access
returns immutable aggregate values.

### Lifecycle and update flow

The monitor starts only when the Diagnostics page is shown and the activity is
at least `STARTED`. It samples every 2 seconds on a background dispatcher and
updates the four text views on the main dispatcher. The job is cancelled by the
existing tab-host lifecycle when the user changes page or leaves Settings, and
the `PerfProbe` live accumulator is disabled in `finally`.

Normal health-state updates continue using the current one-second coalescing.
They must not recreate the resource sampler, reset its CPU baseline, or perform
`/proc` reads on the main thread.

## Failure Handling

- Missing `ActivityManager`, unreadable `/proc`, or unavailable memory details
  produce `--` for the affected value while other rows continue updating.
- A first CPU sample shows `CALENTANDO` until a valid interval exists.
- No captured frames show `SIN MUESTRAS`; this is not treated as an error.
- Counter rollback, zero elapsed time, and negative memory values are rejected
  by the pure sampling policy.
- The monitor performs no application termination, shell commands, privileged
  API calls, polling outside the visible page, or preference writes.

## Tests and Verification

Use TDD for the pure CPU delta policy and resource formatter. Add integration
contract coverage for the four bindings, Diagnostics-only startup, cancellation,
and reuse of `PerfProbe` rather than a second frame listener.

Verification:

- focused resource-monitor unit tests;
- Settings integration and XML hierarchy tests;
- full `testDebugUnitTest`;
- `lintDebug` and `compileDebugKotlin`;
- `graphify update .`;
- no APK generation;
- final visual validation on the Android 9 radio remains required for clipping,
  real PSS availability, `/proc` readability, and representative frame samples.

## Explicit Non-Goals

- Ranking the three heaviest external applications.
- Global or per-application GPU utilization percentages.
- Closing, force-stopping, or optimizing external applications.
- Persistent history, graphs, notifications, or background monitoring.
- New permissions or OEM/private APIs.
