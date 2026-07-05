# Optimistic Play/Pause — Design

**Date:** 2026-07-05
**Status:** Approved (user picked approach A)

## Problem

The music card's play/pause icon only flips after the tap round-trips through the
MediaSession/OEM Binder on the AC8257. That visible lag reads as "the button didn't
work" and invites double-taps (the reason `ActionThrottleGate` exists). v3.6.8 made the
state truthful; this makes the control *feel* instant without lying for more than a
bounded window.

## Approach (chosen: A)

Pure expectation policy in the state pipeline. Rejected: UI-layer icon flip (state in
the view layer, breaks on card rebinds); faster session polling (doesn't remove Binder
latency, costs CPU/thermals).

## Design

**New: `features/music/OptimisticPlayPausePolicy.kt`** (pure, no Android deps)

- `onToggleRequested(displayedPlaying, nowMs)` — records `expected = !displayedPlaying`
  with deadline `nowMs + WINDOW_MS` (1500 ms).
- `resolveDisplayedPlaying(realPlaying, nowMs): Boolean` —
  - no expectation → `realPlaying`
  - `realPlaying == expected` → confirmed: clear, return real
  - `nowMs >= deadline` → rollback: clear, return real (silent revert)
  - else → pending: return `expected`
- `reset()` — clears (called from `MusicManager.liberar()`).

Passing the *displayed* value to `onToggleRequested` makes a double-tap cancel the
pending expectation naturally (expected becomes the real value → instant confirm).

**Integration (`MusicManager`, all under `publicationLock`):**

- `conOptimismoPlayPause(state)` helper: stores `reproduciendoReal = state.reproduciendo`,
  overlays `resolveDisplayedPlaying`. Applied at the three real emission sites
  (`publicarEstadoControlador` result, both `publicarEstadoSinControlador` emissions).
- `togglePlayPause()`: record expectation → send transport command → immediately re-emit
  overlaid state → schedule a rollback re-emission at `WINDOW_MS + 50 ms` (guarded by
  `lifecycleGeneration`) so an unconfirmed expectation visibly reverts even if no
  session callback arrives.
- Every consumer (icon, vinyl spin, wave panel) sees the same optimistic `reproduciendo`;
  no UI changes.

## Testing

Unit tests (JUnit 4, injected clock): instant flip on tap, confirmation clears,
timeout rollback, double-tap cancel, reset. Existing music tests must stay green.

## Out of scope

Prev/next optimistic feedback, toasts on rollback, any animation changes (thermal budget).
