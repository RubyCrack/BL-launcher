# Home Music Text Animation Design

## Goal

Prevent unchanged Home music metadata from replaying its slide animation when
playback pauses, resumes, or republishes the same state.

## Scope

- Treat title and subtitle as independent values.
- Animate only the field whose displayed text changed.
- Require playback to be active and startup motion to be allowed.
- Apply the first value without animation.
- Cancel and normalize an existing view animation before applying a
  non-animated update.
- Preserve the current slide distances, durations, visibility behavior, visual
  design, album-art flow, and cruise-panel flow.
- Keep Android 9 compatibility and add no dependencies.

## Design

`MusicTextAnimationPolicy` is a pure Kotlin policy that receives the previous
text, next text, motion permission, and playback state. It returns `true` only
for a real text change after an initial value while motion is allowed and music
is playing.

`HomeActivity` stores title and subtitle separately. Each field consults the
policy and either uses the existing slide animation or performs a normalized
immediate update. Identical publications return without touching either view.

## Verification

Unit tests cover first render, identical metadata after pause/resume, real title
and subtitle changes, stopped playback, and disabled motion. The full unit
suite, Kotlin compilation, Android Lint, concurrency guard, and quick audit must
pass. No APK is generated.
