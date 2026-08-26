# MusicManager Phase 2 Design

## Objective

Reduce the structural load of `MusicManager` through two gradual extractions while preserving
all current music behavior on Android 9 head units.

## Delivery Order

### Phase 2A: Auto-Resume Ownership

Create `MusicAutoResumeController` as the owner of:

- Pending auto-resume requests and their lifecycle.
- The existing 30-second launch window.
- The existing 3-second retry interval and five-attempt limit.
- The 1-second wait loop used while a request remains pending.
- Play dispatch decisions, READY/WAIT/EXPIRED transitions and diagnostic throttling.
- Cancellation, release and the external ready callback.

`MusicManager` remains responsible for obtaining the active `MediaController`, classifying
native radio and deciding whether the profile preference enables auto-resume. It delegates a
snapshot of those facts to the controller and keeps its current public methods as facade
methods so callers do not change.

### Phase 2B: Package Metadata Ownership

Create `MusicPackageMetadataResolver` as the owner of:

- The bounded LRU app-label cache with its current 20-entry limit.
- Asynchronous `PackageManager` label and package-existence queries.
- In-flight label deduplication and latest-wins fallback resolution.
- Lifecycle invalidation of stale asynchronous results.

The resolver returns package presentation data only. It does not create `MusicState`, choose a
session, identify an OEM radio source or publish to StateFlow. Those product decisions remain
inside `MusicManager`.

## Public Contract

No external caller changes. `MusicManager` retains:

- `markAutoResumeLaunch(packageName)`
- `markStartupAutoLaunch(packageName)`
- `tryResumePackageInBackground(packageName)`
- `seleccionarApp(packageName)` and `abrirAppManualmente(packageName)`
- Existing StateFlow and artwork APIs

Internally these methods delegate to the new owners.

## Lifecycle and Threading

- Both controllers receive an owned `CoroutineScope` provider rather than create global or
  orphan scopes.
- `release()` is idempotent and invalidates pending work before clearing callbacks.
- PackageManager work stays on `DispatcherProvider.io`; state publication stays on Main.
- Delayed auto-resume work is cancelled when `MusicManager.liberar()` runs.
- A stale package result cannot publish after a profile/package change or restart.

## Behavior That Must Not Change

- Active MediaSession selection and preferred-package persistence.
- Auto-resume timing, retry count, eligibility policy and play dispatch semantics.
- Manual-open behavior, which must never arm auto-resume.
- Native-radio continuity and auto-return behavior.
- Playback controls, shuffle, repeat, seek and next-track behavior.
- Metadata, app labels, artwork, fallback state and visual presentation.
- Android 9 minimum compatibility.

## Error Handling

- PackageManager failures keep the existing package-name fallback.
- A failed play dispatch remains best-effort and does not crash Home.
- Diagnostic logging remains no-op when no CAN diagnostic session is active.
- One cleanup failure must not prevent remaining owners from being released.

## Verification

Each phase follows red-green-refactor and ends in an independent commit:

1. Pure controller tests for timing, cancellation, stale work and deduplication.
2. Contract tests proving `MusicManager` delegates without changing its public API.
3. Complete music test package.
4. Complete `testDebugUnitTest` suite and `lintDebug` after both phases.
5. Repository quick audit, `git diff --check` and `graphify update .`.
6. No APK generation.

## Expected Result

`MusicManager` loses auto-resume scheduling/diagnostics and PackageManager/cache ownership,
while remaining the orchestration facade for sessions and state. Session plumbing, artwork,
OEM source continuity and state publication are intentionally outside this phase.
