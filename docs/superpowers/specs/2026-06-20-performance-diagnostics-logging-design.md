# Performance diagnostics logging

## Objective

Add a passive performance logger that measures BlackBird on the real head unit
without running synthetic workloads. It follows the CAN logger interaction and
export model, while remaining independently stoppable.

The logger must answer practical questions:

- How long does profile selection and Home startup take?
- Which screens or features cause slow frames?
- Are image decoding, Maps, music effects, storage, GC or thermal throttling
  correlated with visible pauses?
- Did the app enter as the default Home launcher or as a regular launcher app?
- Did TTS initialize, route and finish successfully?

## Session model

Tapping Safe Route while both loggers are stopped starts two synchronized
sessions:

- CAN session: existing `canbus_*.txt` output.
- Performance session: new `performance_*.txt` output.

Both files receive the same session identifier and monotonic start timestamp so
events can be correlated. The loggers remain independent after startup. The user
may stop CAN, performance, or both without affecting the remaining session.

Stopping a logger flushes and closes its writer before export. A failed or
missing USB destination must never discard the internal source file. The session
is retained as pending and Settings offers an explicit retry action.

Keep at most ten completed performance sessions internally, excluding pending
exports. Pending exports are retained until exported or explicitly deleted.

## Safe Route interaction

Safe Route shows two compact states without reducing radar or compass
readability:

- `CAN REC` / `CAN OFF`
- `PERF REC` / `PERF OFF`

When both are stopped, one tap starts both immediately. When either logger is
active, tapping Safe Route opens a compact control dialog with three 64 dp
actions:

- Stop CAN
- Stop performance
- Stop both

Unavailable actions are disabled. No long-press or hidden gesture is required.
The dialog is for parked interaction; the persistent dashboard status remains
glanceable while driving.

## Settings interaction

Extend the existing Health/CAN logging area rather than creating a separate
visual language. It shows:

- Current performance session and elapsed time.
- Selected export destination.
- Start/stop performance actions.
- Pending export count and retry action.
- Last export result.

CAN and performance share the selected Storage Access Framework folder, but use
separate files. A performance-only autostart option is outside this first scope.

## Measurements

### Startup and navigation

Record monotonic timestamps for:

- Main `onCreate`.
- Profile tap.
- Selection feedback started and completed.
- `startActivity` requested.
- Home `onCreate`.
- Home content view installed.
- First pre-draw and first rendered frame.
- Map initialization requested, map ready and map loaded.
- Music and weather managers ready.

Each entry records the launch path:

- `HOME`: intent contains `CATEGORY_HOME`.
- `LAUNCHER`: regular app-drawer launch.
- `INTERNAL`: direct navigation between BlackBird activities.
- `REUSED`: existing activity received `onNewIntent`.

This distinction is required because Android may keep the default Home process
warm and deliver a new Home intent, while a regular launcher entry can create a
different task/path. Cold, warm and reused timings must not be compared as if
they were equivalent.

### Frame health

Use `FrameMetrics` on API 28 to aggregate frame durations per Activity window.
Store summaries rather than one line per frame:

- Total frames.
- Frames over 16.7 ms, 33.3 ms, 50 ms and 100 ms.
- Worst frame duration.
- Slow-frame windows around named events such as profile animation, map load,
  album-art update and Settings tab changes.

Collection must allocate minimally and must not write to disk from the frame
callback. Counters are kept in memory and periodically serialized on the logger
executor.

### Runtime health

Sample at a conservative interval (two seconds by default):

- Java heap used/max.
- Native heap allocated.
- Process PSS when available.
- GC count/time deltas when exposed by `Debug` runtime stats.
- Thermal status and known temperature.
- Active dashboard, theme and motion preset.
- Current visible Activity.
- Map state, music visualization mode and dynamic background state.

Do not attempt to infer a precise GPU percentage: Android 9 does not expose a
portable, trustworthy per-app GPU load. Frame timing is the actionable proxy.

### Expensive operations

Provide small timing hooks around existing operations instead of coupling the
logger to their implementations:

- Profile photo and album-art decode dimensions, format and duration.
- Wallpaper decode duration.
- Map creation/style/load duration.
- Radar request duration and result count.
- Weather request/cache result duration.
- Music session connection and metadata/art updates.
- TTS initialization result, selected engine/language, `speak()` return value,
  utterance start/done/error and audio route metadata.
- Diagnostic/USB export duration and result.

Hooks become no-ops while performance logging is inactive.

## Logcat policy

No root or privileged `READ_LOGS` permission is assumed. Therefore BlackBird
must not promise a complete system logcat or logs from Spotify, Maps, MCU
services or other UIDs.

The performance file contains structured BlackBird events continuously. On stop,
the exporter may append a bounded snapshot of the current process logcat using
the app PID, when permitted by the ROM. Failure to read logcat is recorded as a
capability result and must not fail the performance export.

Crash and ANR-adjacent markers emitted by BlackBird should also be written
directly to the structured logger so useful evidence does not depend on the
ROM's logcat policy or ring-buffer retention.

## Architecture

### `PerformanceDiagnosticLogger`

Process-level owner of session lifecycle, in-memory counters, writer executor,
periodic snapshots and export state. It stores only `applicationContext`.

### `PerformanceSessionState`

Immutable `StateFlow` state consumed by Home and Settings: active flag, session
identifier, filename, elapsed start time, pending count and export status.

### `PerformanceFrameMonitor`

Attaches/detaches `Window.OnFrameMetricsAvailableListener` with Activity
lifecycle callbacks. It holds no Activity after detachment and forwards only
aggregated counters to the logger.

### `PerformanceTrace`

Small optional timing API for named operations. A trace records monotonic start
time and submits one bounded event on close. Inactive logging returns a no-op
trace.

### `DiagnosticExportCoordinator`

Shared export destination and status logic for CAN and performance files. It
must preserve each source file until its individual export succeeds. Existing
CAN behavior is migrated conservatively, without changing its text format.

### `SafeRouteLogController`

Owns the synchronized start and independent stop interaction. HomeActivity only
binds state and delegates clicks; it does not coordinate writers directly.

## Performance and safety constraints

- Passive monitoring only; no synthetic CPU/GPU/storage benchmark in phase one.
- Sampling never exceeds 0.5 Hz for memory/thermal data.
- No disk writes on Main or frame callbacks.
- No raw GPS coordinates, song titles, search text or personal paths in the
  performance file.
- Event text is bounded and newline-sanitized.
- Logger failure cannot crash or block the launcher.
- Monitoring stops cleanly on manual request, but Activity transitions do not
  stop a process-level session.
- Safe Route remains readable in 1024x600 and 1280x720, Light and one dark theme.

## Error handling

- Writer creation failure publishes an inactive error state.
- Export failure leaves the internal file pending.
- Invalid persisted SAF permission is reported and can be reselected.
- Logcat unavailability is informational, not an export failure.
- FrameMetrics unsupported/unavailable degrades to startup and runtime metrics.
- Process death leaves a recoverable incomplete session marked `interrupted` on
  the next app start.

## Testing

Unit tests cover session state transitions, shared session identifiers,
retention, pending exports, bounded event serialization and launch-path
classification.

Instrumentation tests cover FrameMetrics attachment/detachment and Activity
leak prevention. Manual radio QA covers:

- Start both from Safe Route.
- Stop each logger independently.
- Stop with USB attached.
- Stop after USB removal and retry later.
- Cold Home launch, warm Home launch and regular app launch.
- TTS engine available and unavailable.
- Classic, Card and Performance dashboards.

## Out of scope

- Synthetic guided benchmark.
- Reading system-wide or other-app logcat without privileges.
- Automatic quality-setting changes based on results.
- Uploading telemetry to a server.
- Continuous screenshots or screen recording.
