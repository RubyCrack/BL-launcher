# Tiered Thermal Render Budget Design

## Context

The thermal watchdog currently samples every 30 seconds. It enters thermal saving after three consecutive readings at or above 85 C and recovers after three consecutive readings at or below 78 C. Thermal saving pauses the animated background and radio wave, but it does not consistently control vinyl rotation, album glow, or the radar ripple.

Decorative effects now run at approximately 30 FPS in normal operation. Navigation must remain readable and smooth, so thermal mitigation should reduce or stop decorative work before changing map behavior.

## Goals

- Introduce explicit `NORMAL`, `WARM`, and `HOT` thermal rendering levels.
- Run continuous decorative effects at approximately 30 FPS in `NORMAL` and 20 FPS in `WARM`.
- Stop vinyl, album glow, radio wave, animated background, and radar ripple in `HOT`.
- Keep the static radar icon, map rendering, camera tracking, music controls, and playback available in every level.
- Use sustained readings and hysteresis to prevent rapid state changes.

## Thermal Policy

The watchdog continues sampling every 30 seconds.

- `NORMAL -> WARM`: three consecutive readings from 80 C through 84 C.
- `NORMAL -> HOT`: three consecutive readings at or above 85 C.
- `WARM -> HOT`: three consecutive readings at or above 85 C.
- `WARM -> NORMAL`: three consecutive readings at or below 78 C.
- `HOT -> NORMAL`: three consecutive readings at or below 78 C.
- A missing or invalid reading preserves the current level and clears pending transition counters.

`HOT` does not downgrade directly to `WARM`. It remains fully protected until the sustained recovery threshold is met. This preserves the existing 85/78 C hysteresis and avoids restarting effects while the unit is still hot.

## Render Budget

A shared thermal render policy maps levels to behavior:

| Level | Decorative interval | Continuous effects |
| --- | ---: | --- |
| `NORMAL` | 33 ms | Enabled |
| `WARM` | 50 ms | Enabled |
| `HOT` | none | Disabled |

The budget applies to:

- Vinyl rotation coroutine.
- Album glow alpha updates.
- Simulated and visualizer radio-wave updates.
- Radar ripple radius and alpha updates.

The animated gradient already runs between 10 and 20 FPS. It remains enabled in `WARM` and is paused in `HOT`.

The map, marker interpolation, camera cadence, static radar markers, and radar safety information are outside this budget and remain unchanged.

## Integration

`ThermalThrottlePolicy` will return thermal levels instead of a Boolean enable/disable decision. `HomeActivity` will own the active level and distribute the resulting render budget to the existing animation owners.

Each animation owner will expose a small idempotent thermal-budget method. Entering `HOT` cancels its active job, animator, or callback and hides only the decorative layer. Returning to `NORMAL` re-evaluates current playback, visibility, lifecycle, reverse-gear, and user motion preferences before restarting anything.

User settings retain priority:

- A disabled effect remains disabled after thermal recovery.
- `reduceMotionWhileDriving` may stop decoration independently of temperature.
- Reverse gear and Activity pause continue to stop their existing resources.

No global animation scale, display refresh-rate change, or application-wide FPS limiter will be introduced.

## UI and Diagnostics

The existing thermal status remains visible. `WARM` reports the measured temperature without an overheat warning; `HOT` shows the existing thermal warning. No additional modal notification is shown for `WARM`.

Performance diagnostics should record the current thermal level and selected decorative interval so field logs can distinguish normal, reduced, and disabled rendering.

## Testing

- Unit-test every sustained transition and counter reset in the thermal policy.
- Unit-test the mapping from thermal level to 33 ms, 50 ms, or disabled.
- Test that frame gates accept a changed interval without carrying stale timing state.
- Run focused thermal, visibility, and frame-budget tests.
- Run the complete unit-test suite and assemble the debug APK.
- Confirm `MapManager.kt` has no changes.

## Acceptance Criteria

- Three readings in the 80-84 C range select 20 FPS decoration.
- Three readings at or above 85 C stop every listed decorative effect while preserving map and static radar markers.
- Three readings at or below 78 C restore the user's configured effects at 30 FPS.
- Invalid readings never force a level transition.
- Temperature changes do not move or hide music controls.
- Unit tests and debug assembly succeed.
