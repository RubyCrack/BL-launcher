# Stable Music Controls and Animation Budget Design

## Context

The speed-adaptive HMI hides the music controls when vehicle speed exceeds 80 km/h. In the Card dashboard, the progress bar is constrained above that controls container. Changing the container to `GONE` causes ConstraintLayout to recompute the vertical geometry, which explains the reported downward jump in Spotify's progress bar and controls around the threshold.

Field performance logs also show that this head unit is primarily limited by rendering and composition. The map must remain readable and smooth, so performance savings should come from decorative motion rather than navigation updates.

## Goals

- Keep music progress and controls in a stable position at every vehicle speed.
- Remove the speed-based music-control suppression and its obsolete user preference.
- Preserve thermal protection independently of vehicle speed.
- Cap continuously running decorative effects at approximately 30 FPS without changing map camera or marker behavior.
- Preserve existing lifecycle cleanup so no animation continues while Home is paused or destroyed.

## Non-goals

- Changing map interpolation, camera cadence, zoom, tilt, or Google Maps rendering.
- Forcing the physical display into a 30 Hz mode.
- Redesigning the music widget or changing its constraints.
- Changing the thermal activation thresholds in this work.
- Limiting short, finite interaction animations such as button feedback.

## Design

### Remove speed-adaptive music suppression

`HomeHmiSafetyController` will retain thermal monitoring only. Speed-based state, the 80 km/h threshold, control visibility animations, title scaling, and the suppression query will be removed. `HomeActivity` will stop passing vehicle speed to this controller and will no longer include speed suppression when resolving music-control visibility.

The `SPEED_ADAPTIVE_HMI` preference will be removed from defaults, cached preferences, preference scope, Settings binding, and health-reset behavior. Existing installations may retain the unused key in SharedPreferences; it will have no runtime effect and needs no migration.

Music-control visibility will continue to follow genuine media state and the existing music visibility policy. Thermal saving will not hide or reposition controls.

### Decorative animation budget

Continuous decorative animation will use an elapsed-time gate of 33 ms or a delayed scheduler with the same interval. The elapsed time, rather than a fixed per-frame increment, will drive visual progress so animation speed remains stable when frames are skipped.

The following effects are in scope:

- Vinyl rotation.
- Album glow pulse.
- Radar ripple.
- Radio-wave simulation scheduling, while preserving its existing 30 FPS drawing cap.

The animated gradient is already limited to 10-20 FPS and will not be changed. Map camera updates are already independently limited and will not be changed.

Each effect must stop scheduling work when hidden, paused, thermally disabled, or detached, according to its existing lifecycle contract. No global animator-duration scale or application-wide frame delay will be introduced.

### Thermal behavior

The current thermal policy remains independent and unchanged: sustained high readings activate thermal saving and hysteresis controls recovery. Thermal saving may pause decorative effects, but it must preserve map operation, music controls, playback state, and touch targets.

## Testing

- Add or update unit tests proving music-control visibility no longer has a speed-suppression input.
- Add pure timing-policy tests for a 33 ms decorative-frame gate, including first frame, early frame, eligible frame, and clock reset behavior.
- Run focused unit tests for Home music visibility, thermal policy, and the new frame gate.
- Run the complete unit-test suite and assemble the debug APK.
- Inspect the final diff for residual `SPEED_ADAPTIVE_HMI`, `HIGH_SPEED_HMI_THRESHOLD_KMH`, and speed-suppression references.

## Acceptance Criteria

- Crossing 80 km/h does not change music-control visibility, alpha, scale, constraints, or progress-bar position.
- No speed-adaptive HMI setting remains visible or active.
- Vinyl, album glow, radar ripple, and radio-wave scheduling perform no more than one visual update per approximately 33 ms during continuous operation.
- Map movement code is unchanged.
- Thermal saving still activates and recovers under the existing policy.
- Unit tests and debug assembly succeed.
