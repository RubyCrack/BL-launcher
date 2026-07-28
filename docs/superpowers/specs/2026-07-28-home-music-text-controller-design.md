# Home Music Text Controller Design

## Goal

Move Home title/subtitle state, animation decisions, and view animation
ownership out of `HomeActivity` without changing the 3.7.1 visual result.

## Boundary

`HomeActivity` keeps the Performance cruise-panel update and passes the
displayed title, subtitle, current motion allowance, and current playback state
to `HomeMusicTextController`.

The controller owns only two nullable `TextView` references. It does not depend
on `HomeViews`, `MusicManager`, album art, radio, controls, progress, typography,
or the cruise panel.

## State And Rendering

A pure `HomeMusicTextState` owns the independent title/subtitle caches and a
generation for each field. Each update produces `UNCHANGED`, `IMMEDIATE`, or
`ANIMATED` for each field by reusing `MusicTextAnimationPolicy`.

The controller preserves the existing animation exactly:

- outgoing translation: `-50f`
- outgoing duration: `150 ms`
- incoming starting translation: `+50f`
- incoming duration: `200 ms`

Each end callback verifies its field generation before changing text. A newer
update, `onStop`, or `clear` invalidates older callbacks.

`onStop` cancels both animators, restores `alpha = 1f` and
`translationX = 0f`, and displays the latest target text. `clear` additionally
releases both view references. Empty subtitles remain `GONE`.

## Binding And Lifecycle

The controller binds its two views in `finishDeferredViewBindings`, before Home
observers are installed. Performance continues binding both as `null`.

`HomeActivity.onStop` delegates to `controller.onStop()` before `super.onStop`.
`onDestroy` delegates to `controller.clear()` before `super.onDestroy`.

## Constraints

- Android 9 / API 28 remains the minimum.
- No dependency, XML, copy, timing, distance, color, or layout change.
- No APK generation.
- The local 3.7.1 version bump and unrelated documentation remain untouched.

## Verification

JVM tests cover first render, independent fields, repeated metadata, paused
updates, motion-disabled updates, rapid replacement, and lifecycle invalidation.
Compiled Home contracts prove binding, rendering delegation, and lifecycle
cleanup. Full tests, Kotlin compilation, Lint, concurrency guard, and quick
audit must pass.
