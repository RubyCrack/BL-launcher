# Home Music State Coordination Design

## Goal

Reduce the music-state responsibilities in `HomeActivity` without changing layouts,
animations, playback behavior or compatibility with Android 9 head units.

## Scope

- Centralize the ordered handling of each `MusicManager.MusicState` emission.
- Keep controls, native-radio presentation, progress, radio wave, animated background,
  shuffle/repeat, glow, vinyl, Performance cruise panel and diagnostics in their current order.
- Move the latest music state and monotonic update timestamp behind the coordinator so progress
  and vinyl continue reading one source of truth.
- Keep icon loading, icon caching and icon-job cancellation implemented by `HomeActivity`; the
  coordinator only preserves the position of that callback in the existing sequence.
- Do not modify album-art handoff, dynamic palette, theme application, music text rendering,
  next-track rendering, collectors or XML resources.

## Architecture

`HomeMusicStateCoordinator` is a small main-thread orchestrator under `ui/home/music`. It owns
the latest state and timestamp and delegates rendering through a narrow `Output` contract. The
contract names the existing effects but does not expose Android views or lifecycle objects.

`HomeActivity` remains the composition root. It implements the output contract with callbacks to
the existing controllers and presentation methods. Existing state providers used by
`HomeMusicProgressController` and `HomeVinylController` read the coordinator's state and timestamp.

The coordinator must not become a replacement god object: it contains no view code, coroutine,
animator, cache, package-manager access or playback command. Existing specialized controllers
retain their state and lifecycle ownership.

## Data Flow

For every state emission, including identical or paused states, the coordinator performs exactly:

1. Store the state and supplied monotonic timestamp.
2. Update control visibility and play/pause presentation.
3. Update native-radio presentation.
4. Show/manage or hide the radio wave according to the supplied motion budget.
5. Request the existing app-icon presentation callback.
6. Update progress.
7. Re-evaluate the animated music background.
8. Update shuffle/repeat presentation.
9. Update glow.
10. Update vinyl.
11. Forward the state to the Performance cruise panel.
12. Record the existing control-layout diagnostic.

The coordinator performs no whole-state deduplication because repeated emissions can confirm a
seek, refresh a radio state or restart a lifecycle-bound progress loop. Individual controllers
retain their existing guards and grace periods.

## Lifecycle And Failure Behavior

- The coordinator is called only from the existing `STARTED` collector on the main thread.
- `HomeActivity` continues cancelling progress, wave, vinyl, glow and icon work in its current
  lifecycle callbacks.
- A missing optional view remains a no-op in the existing renderer/controller that owns it.
- No exception is swallowed or converted; this refactor introduces no new fallback behavior.
- Thermal and movement decisions are calculated from the same values currently used by
  `HomeActivity` and passed as one radio-wave allowance for that emission.

## Regression Protection

Pure JVM tests verify the complete callback order, state/timestamp publication before the first
callback, radio-wave manage-versus-hide selection and repeated/paused-state delivery. The output
contract deliberately has no music-text or album-art callback, proving that these paths cannot be
retriggered by the new coordinator.

Existing music policy tests and the full debug unit suite must remain green. Final verification
also runs `compileDebugKotlin`, the concurrency guard and `git diff --check`. This phase does not
generate an APK.
