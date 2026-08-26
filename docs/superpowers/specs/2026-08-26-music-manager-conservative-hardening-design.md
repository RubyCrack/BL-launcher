# MusicManager Conservative Hardening

## Objective

Harden the music runtime used by Home against lifecycle races, duplicate asynchronous work,
stale publications and incomplete cleanup on Android 9 head units. Preserve current product
behavior exactly.

## Scope

- Audit every job, callback, delayed task and collector owned directly or indirectly by
  `MusicManager`.
- Make start and release idempotent, including failed or partial session registration.
- Reject asynchronous results produced by an obsolete lifecycle generation.
- Deduplicate equivalent in-flight PackageManager label lookups and other demonstrably
  redundant work that does not carry user-visible semantics.
- Add focused regression tests before each production fix.

## Behavior That Must Not Change

- Active-session selection and preferred-package persistence.
- Auto-resume windows, retry intervals and retry count.
- Play/pause, next, previous, shuffle, repeat and seek behavior.
- Metadata, artwork, next-track and native-radio presentation.
- Existing OEM radio and Bluetooth continuity behavior.
- Android 9 compatibility and the current visual design.

## Architecture

`MusicManager` remains the public facade. Existing focused collaborators continue to own
session plumbing, state publication, artwork processing and OEM-source observation. New
abstractions are allowed only when a failing test demonstrates that ownership cannot be made
safe locally; this phase is not a broad file-size refactor.

Lifecycle validity is represented by the existing generation counter. Every delayed or
off-main operation that can publish or mutate retained state must either be cancelled during
release or prove that its captured generation is still current before committing a result.
Cleanup remains best-effort so one faulty OEM callback cannot prevent the remaining resources
from being released.

## Verification

- Focused unit or contract test for every confirmed defect, observed failing before the fix.
- Complete `testDebugUnitTest` suite.
- Android `lintDebug` and repository quick audit.
- No APK generation.

## Follow-Up Phase

After this hardening is integrated, produce a separate phase-2 proposal for structural
decomposition. It will use the audit findings to decide whether auto-resume, package metadata,
session orchestration or state resolution should be extracted next. No phase-2 refactor is
included in this change.
