# Preventive Staged Startup Design

**Date:** 2026-07-23

## Objective

Reduce preventable cold-start contention on the Android 9 head unit without
changing dashboard visuals, profile routing, telemetry safety, map behavior or
auto-launch semantics. Startup must be organized so the shell reaches its first
frame before non-critical work, later work is released in bounded stages rather
than a single main-thread burst, and one future head-unit diagnostic is enough
to verify the result.

Runtime performance cannot be proven without the car. This change therefore
optimizes only risks established by source inspection and adds exact evidence
for the later field run. It does not claim a hardware frametime improvement in
advance.

## Current Evidence

`HomeActivity.onCreate()` already defers `MapView` inflation until after
`doOnPreDraw`. However, lifecycle callbacks run before that first frame:

- `onStart()` registers telemetry immediately.
- the initial `onResume()` refreshes preferences, initializes music, GPS, map
  fusion and phone state, reapplies several visual controllers and writes
  diagnostics;
- after the first frame, map submission is followed almost immediately by view
  bindings, eight Flow collectors, permission handling, weather, auto-launch
  scheduling, health scheduling, a decorative needle sweep, app catalog
  registration and four OEM service bindings.

Most individual calls are asynchronous or bounded, but their setup, Binder
requests, initial StateFlow deliveries and UI updates are concentrated into a
small main-thread window. On the target MediaTek AC8257 and slow OEM services,
that concentration can move jank from the first frame into the frames directly
after it.

## Chosen Direction

Use two coordinated, independently testable startup sequences:

1. An Activity-scoped Home sequence protects the first frame, separates
   essential state from secondary work, and is cancelled or resumed with the
   lifecycle.
2. A process-scoped Application sequence releases deferred clients one at a
   time after Home authorizes secondary startup.

The Home sequence is map-aware but bounded. Secondary work requires both the
Essentials stage to be complete and Maps to reach `MAP_READY_CONFIGURED`, report
`UNAVAILABLE` or `FAILED`, or hit a 900 ms deadline after map submission. The
first map/deadline event is retained until Essentials completes. Maps can
therefore avoid normal competition without delaying the rest of Home
indefinitely on broken or offline Google Play services.

Stages are chained from the completion of the previous stage. They are not
posted as several independent absolute timers: if the main thread stalls, the
sequence must not "catch up" by running every overdue task in one burst.

## Home Startup Stages

### 1. Shell

The existing synchronous `onCreate()` path remains responsible for profile
routing, dashboard selection, layout inflation, essential view resolution,
theme/night presentation and scheduling the first-frame callback.

Cold `onStart()` and `onResume()` perform only lifecycle bookkeeping that is
required before drawing. Telemetry registration, music synchronization, GPS,
map fusion, phone state and non-essential visual refreshes remain pending.

Warm resumes after startup has settled retain the existing immediate behavior.
Returning from Spotify, Radio or Settings must not acquire the cold-start
delays.

### 2. Map Submission

After the first shell frame, Home inflates and submits the map exactly as it
does now. Existing map lifecycle, fallback and startup-allocation tracing remain
unchanged.

Performance dashboard reports `UNAVAILABLE` by design and opens the secondary
gate immediately. Classic and Card notify the gate from the existing typed map
phase callback.

### 3. Essentials

On the animation frame after map submission, while Home is `RESUMED`,
Home performs:

- deferred view bindings and button listeners;
- Flow observer installation;
- telemetry registration;
- clock startup;
- music foreground synchronization and current presentation refresh;
- GPS and status icon startup;
- auto-launch and delayed health-check scheduling.

This stage contains functionality needed for an interactive dashboard. It is
idempotent and may resume after a stop/restart, but it runs at most once for an
Activity instance.

### 4. Secondary Release

When Essentials is complete and the map-aware gate opens, Home:

- requests weather refresh on its existing IO scope;
- starts map-fusion and phone-card observation, which only enrich visible
  secondary content;
- starts the process-level deferred-client sequence;
- records the gate reason and elapsed time.

The gate has first-release-wins semantics. A late map callback after the timeout
does not restart the stage, and an early `UNAVAILABLE` event cannot start
secondary work before Essentials.

### 5. Permission Flow

Three hundred milliseconds after secondary release, on a fresh animation
frame, Home starts the existing one-shot runtime permission flow. Notification
and audio follow-up rules remain unchanged. A permission dialog is never
launched while Home is stopped, finishing or destroyed; a pending stage may
resume when Home returns.

### 6. Decorative Settling

Three hundred milliseconds after permission dispatch, Home starts the optional
needle sweep and reapplies non-essential decorative state. This stage is
skipped when the performance safety widget already disables the sweep.

Completion records `POST_FRAME_WORK_READY`. Normal lifecycle callbacks then use
the existing warm-resume path.

## Deferred Application Clients

`BlackBirdApplication` owns a process-lifetime controller guarded by the
existing `DeferredStartupGate`. Once released, it starts these steps in order:

1. App registry prewarm.
2. Jancar media source.
3. Jancar radio.
4. Jancar Bluetooth.
5. Jancar system.

Each step is scheduled 150 ms after the previous step completes. The heavy app
catalog scan remains on its existing IO scope; Binder setup remains on the main
thread for OEM firmware compatibility. Failure of one client is recorded and
does not prevent later clients. Concurrent or repeated release requests still
produce one process-wide sequence.

`DEFERRED_CLIENTS_READY` is recorded only after the final step has been
attempted, preserving its existing semantic meaning.

## Components

`HomeInitialResumePolicy` is a pure policy distinguishing initial pending
startup from a settled warm resume.

`HomeSecondaryStartupGate` is a pure first-release-wins state machine. It
accepts map configured, unavailable, failed and timeout events and returns the
single release reason only after Essentials is complete.

`HomeStagedStartupController` is the Activity adapter. It owns stable Runnable
references, chained delays, lifecycle checks and callbacks into
`HomeActivity`. It never retains a View or Activity beyond the owning
Activity's lifecycle.

`DeferredClientStartupSequence` defines the ordered client steps and
first-release-wins progression. `BlackBirdApplication` adapts those steps to
the existing singleton clients.

The controller APIs receive behavior as callbacks so pure ordering and
lifecycle rules can be tested without Android framework objects.

## Lifecycle and Recovery

- `onPause()` and `onStop()` cancel pending Activity callbacks but preserve
  incomplete stage state. `onStart()`/`onResume()` re-arm only the next pending
  stage and preserve any remaining chained delay.
- `onDestroy()` permanently cancels the Activity sequence and removes every
  callback from the DecorView.
- Activity recreation creates a fresh Home sequence. The Application client
  gate prevents duplicate process clients.
- A repeated HOME intent does not restart a settled sequence.
- Map timeout, unavailable and failed paths all release Home; no map condition
  can starve permissions, weather, media or controls.
- A stage exception is logged with its typed stage, later safe stages continue,
  and `POST_FRAME_WORK_READY` is still reached after all stages are attempted.
- Safety-critical CAN/MCU clients currently started by `BlackBirdApplication`
  remain before the first frame and are outside this refactor.

## Diagnostics for the Single Head-Unit Run

The existing startup timeline gains typed milestones for:

- `HOME_ESSENTIALS_READY`;
- `SECONDARY_STARTUP_RELEASED`;
- `PERMISSION_FLOW_READY`;
- `DECORATIVE_STARTUP_READY`.

The existing `POST_FRAME_WORK_READY`, `DEFERRED_CLIENTS_READY` and
`OPERATIONAL` milestones remain. Secondary release includes a bounded reason:
`map_configured`, `map_unavailable`, `map_failed` or `timeout`.

Each deferred client records start/end marks. `PerfProbe` exposes immutable
startup-timeline and bounded startup-mark report lines, and
`LauncherDiagnostics` includes them as `[startup_timeline]` and
`[startup_stage_marks]`.

The existing Home `FrameMetrics` listener also keeps a dedicated bounded
startup counter from the first Home frame until both `POST_FRAME_WORK_READY`
and `DEFERRED_CLIENTS_READY` have been recorded, independent of manual
Performance/FPS sessions. It records total frames, frames over 16/33/100 ms and
the worst frame, then stops after the next delivered frame so final-stage work
is included. `LauncherDiagnostics` exports it as `[startup_frame_summary]`.
`[startup_map_trace]` remains authoritative for map-phase correlation. No extra
file IO, thread enumeration or unbounded storage is added.

The later car procedure is:

1. Install the current APK and reboot or force-stop for a cold process.
2. Open the configured default profile and avoid touching the screen for at
   least 20 seconds.
3. Export diagnostics once.
4. Inspect the startup timeline, stage marks, `[startup_map_trace]`, worst frame,
   `[startup_frame_summary]`, frames over 33/100 ms, GC deltas and terminal map
   classification.

This one report must show whether the remaining dominant cost belongs to the
shell, map, Home stages or an OEM client.

## Testing

Test-driven implementation covers:

- cold lifecycle callbacks defer work until the first frame while settled warm
  resumes run immediately;
- each map terminal event releases secondary startup;
- timeout releases exactly once and late map events are ignored;
- stop/resume re-arms only the next pending stage;
- destroy prevents every pending callback;
- stage exceptions do not duplicate or stop later safe stages;
- deferred clients run in the declared order and only once under concurrent
  release attempts;
- milestone reporting is first-write-wins and lists missing stages explicitly.

Focused tests are followed by the complete unit suite,
`compileDebugKotlin`, Android-test compilation, Android Lint, the concurrency
guard, the quick code audit and `git diff --check`. No assemble task or APK
generation is run.

## Acceptance Criteria

- No non-critical Home startup operation runs before the first frame.
- Initial Home work is distributed through the bounded staged sequence rather
  than released in one post-frame block.
- Secondary Home work cannot wait indefinitely for Maps.
- Deferred OEM clients start in order, one time per process, without changing
  their Binder thread assumptions.
- Warm resume behavior, profile routing, auto-launch, permission semantics,
  map lifecycle/fallback and critical telemetry remain functionally unchanged.
- Diagnostics contain enough typed timing evidence for one later car capture.
- All specified non-APK verification gates pass.
