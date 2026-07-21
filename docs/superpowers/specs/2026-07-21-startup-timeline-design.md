# Startup Timeline Design

**Date:** 2026-07-21

## Objective

Convert the existing free-form startup marks into a small, typed timeline that
reports reliable durations for the launcher startup path on the Android 9 head
unit. Collection must remain always-on, bounded in memory, and free of file I/O
during startup.

## Scope

The timeline records the first occurrence of these milestones:

1. `PROCESS_STARTED`: `BlackBirdApplication.onCreate` begins.
2. `HOME_STARTED`: `HomeActivity.onCreate` begins, before routing or inflation.
3. `DASHBOARD_READY`: the selected dashboard is bound and its initial shell is
   configured.
4. `FIRST_FRAME_PRESENTED`: the first completed Home frame is reported by
   `Window.OnFrameMetricsAvailableListener`.
5. `FIRST_FRAME_PRESENTED_ESTIMATED`: one-shot `preDraw` fallback evidence when
   exact FrameMetrics collection is unavailable; it never replaces the exact
   milestone.
6. `MAP_INITIALIZED`: `MapView` and `MapManager` initialization has completed,
   including the supported no-map fallback path.
7. `POST_FRAME_WORK_READY`: Home's deferred bindings, observers, permissions,
   clock, weather, auto-launch and health scheduling have completed.
8. `DEFERRED_CLIENTS_READY`: the application's non-critical clients have been
   started after Home's first frame.
9. `OPERATIONAL`: all milestones required for a useful Home session have been
   observed: dashboard ready, first frame presented, map initialized,
   post-frame work ready and deferred clients ready.

The existing free-form marks remain available for compatibility and detailed
navigation analysis. This change does not add Logcat output, persistent startup
files, Macrobenchmark, UI controls or APK generation.

## Architecture

`StartupTimeline` is a pure Kotlin component. It accepts a milestone and a
monotonic nanosecond timestamp, stores only the first value for each milestone,
and returns immutable snapshots. It derives `OPERATIONAL` automatically when all
required milestones exist, using the timestamp of the final prerequisite.

The component does not assume callback order. A late callback with an earlier
timestamp remains valid, duplicate callbacks cannot overwrite evidence, and
durations are calculated from `PROCESS_STARTED` when available. If the process
origin is missing, the snapshot reports milestones without inventing elapsed
times.

`PerfProbe` owns one process-lifetime `StartupTimeline`. Its public milestone API
records both the typed event and the existing bounded free-form mark. The
performance report receives an immutable timeline snapshot and prints a
`STARTUP TIMELINE` section before the legacy mark list.

## First Frame Semantics

On API 24 and newer, `attachFrames` marks Home's first presented frame from the
first `FrameMetrics` callback for the Home window. This callback occurs after a
frame has completed and is stronger evidence than `doOnPreDraw`.

`doOnPreDraw` remains a one-shot fallback. It records
`FIRST_FRAME_PRESENTED_ESTIMATED` only when FrameMetrics is unavailable or its
listener could not be attached. Estimated evidence is shown in the report but
does not satisfy the exact `FIRST_FRAME_PRESENTED` prerequisite for
`OPERATIONAL`; the report therefore makes degraded measurements explicit.

## Integration

- `BlackBirdApplication` records `PROCESS_STARTED` before other startup work and
  `DEFERRED_CLIENTS_READY` after all deferred client start calls return.
- `HomeActivity` records `HOME_STARTED` immediately after `super.onCreate`,
  `DASHBOARD_READY` after the initial shell is configured,
  `MAP_INITIALIZED` after map initialization completes or a supported fallback
  is established, and `POST_FRAME_WORK_READY` at the end of deferred Home work.
- `PerfProbe.attachFrames` owns exact/fallback first-frame collection and keeps
  listener removal lifecycle-safe.

No milestone call performs disk access, package inspection, map work or logging.
The hot path is one synchronized lookup and, at most once per milestone, one
small immutable snapshot entry.

## Report Format

The structured section lists every known milestone with elapsed milliseconds
from process start and a source classification for the first frame. Missing
milestones are listed explicitly. It includes a final `operationalMs` value only
when exact required evidence is complete.

The legacy `STARTUP / NAVIGATION` section remains unchanged below it, preserving
existing field captures and diagnostic workflows.

## Failure Handling

- Duplicate milestones are ignored.
- Missing process start produces `elapsed=n/a` rather than a false duration.
- Missing or failed FrameMetrics attachment produces an estimated first-frame
  entry and leaves exact operational time incomplete.
- A missing map view still records `MAP_INITIALIZED` after the existing fallback
  state is established, because Home is operational without Google Maps.
- Timeline capacity is fixed by the milestone enum and cannot grow over time.

## Tests

Pure unit tests prove first-write-wins, duration calculation, out-of-order input,
automatic operational convergence, incomplete evidence, estimated first-frame
handling and stable report rows. Existing Home startup gate and PerfProbe tests
remain green. Final verification runs the focused tests, all unit tests,
`compileDebugKotlin`, the quick audit and `git diff --check`; no APK is built.
