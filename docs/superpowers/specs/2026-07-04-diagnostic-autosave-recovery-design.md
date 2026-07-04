# Diagnostic autosave and recovery design

## Goal

Prevent a CAN journey from being lost after an abrupt power cut, distinguish a
verified export from a best-effort write, and avoid filling the destination with
15-minute duplicates. Performance recording must remain free of periodic I/O.

## Considered approaches

1. Keep every 15-minute snapshot. This maximizes historical checkpoints, but a
   long journey creates many nearly identical files and consumes the shared CAN
   retention quota.
2. Use WorkManager for periodic exports. Android cannot guarantee an exact
   15-minute cadence, the active writer belongs to the app process, and worker
   I/O would complicate session ownership.
3. Keep one replaceable checkpoint per active CAN session and recover unfinished
   local sessions on the next launch. This is the selected approach because it
   preserves the newest usable capture with bounded destination churn.

## Local session guarantees

- The internal app file is the source of truth while recording.
- Session startup validates directory creation and writer creation before the
  logger reports an active session.
- A local write or flush failure changes the session to an error state and stops
  accepting events instead of silently pretending that recording continues.
- Every successfully started file begins with `SESSION_START` and a stable
  session identifier. A clean stop appends `SESSION_STOP_MANUAL` and the summary.
- Old temporary checkpoint files are removed when the logger initializes.

## CAN checkpoint policy

- The first checkpoint runs after 15 minutes and subsequent checkpoints use the
  same fixed-delay cadence already used by the logger.
- Only one external checkpoint exists for a session. Its stable name is based on
  the original session name plus `_autosave.txt`; a newer successful checkpoint
  replaces it.
- The active internal file is flushed before it is copied.
- A checkpoint records the source byte count and the final export result in the
  active log. The checkpoint itself remains a coherent prefix of that session.
- A final manual stop exports the canonical `canbus_*.txt`. Once that export is
  verified, the obsolete external checkpoint is deleted when the destination API
  permits it. Failure to delete it is non-fatal.

## Destination verification and fallback

- Export APIs return a structured result containing success, destination,
  verification state, and error detail. Callers no longer infer success from a
  localized status string.
- SAF and legacy file exports verify that the destination byte count equals the
  source byte count after the stream closes.
- MediaStore verifies the stored size by querying the resulting item after
  clearing `IS_PENDING`.
- If the selected USB/SAF folder is unavailable, the export falls back to
  Downloads. The local source remains available for a later retry.
- A successfully written fallback is reported as saved locally, not as copied to
  USB. The logger records that USB synchronization is pending.
- When a later checkpoint or final stop sees the preferred folder available, it
  retries the current file there. No background storage watcher is introduced.

## Recovery after an interrupted session

- Application startup scans internal `CanBusLogs` for files that contain
  `SESSION_START` but no clean stop marker.
- Recovery runs on the logger executor before a new automatic CAN session opens.
- Each recoverable file receives a `SESSION_RECOVERED_AFTER_INTERRUPTION` marker
  when it can be safely appended, then is exported through the normal verified
  destination chain.
- Failed recovery files remain internal and are retried on a future application
  start. Successful recovery is persisted so the same file is not exported on
  every launch.
- Recovery is bounded to the retained CAN files and never blocks the main thread.

## Performance recording

- Performance keeps no 15-minute autosave because periodic file generation would
  contaminate the measurement.
- Samples remain bounded in memory as today.
- On a normal stop, the immutable snapshot is written and exported normally.
- Crash/power-loss recovery for an active Performance session is explicitly out
  of scope: its in-memory frame metrics cannot be reconstructed faithfully.

## Retention

- Canonical CAN journeys and active-session checkpoints use separate quotas.
- Checkpoints do not evict completed journey files.
- Internal incomplete files are retained until recovery succeeds or the normal
  internal CAN quota requires pruning; completed/recovered files are pruned first.

## Testing

- Pure JVM tests cover interrupted-session classification, checkpoint naming,
  replacement policy, structured export success, byte-count mismatch, fallback,
  and retry decisions.
- Android-facing destination adapters remain thin and are exercised through
  focused unit seams where practical.
- Regression verification runs the complete debug unit suite, lint, debug build,
  and `git diff --check`.
