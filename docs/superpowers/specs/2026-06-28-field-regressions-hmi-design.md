# Field regressions and HMI fixes

## Scope

Correct the regressions confirmed by the 2026-06-28 field logs without changing
the established dashboard design or forcing a display refresh rate.

## Time and display diagnostics

- Keep the process timezone override at `Europe/Madrid` because the head unit
  firmware remains one hour behind during daylight-saving time.
- Classify the timezone preference as a global device setting.
- Record the active display refresh rate and supported display modes in
  performance reports. This is diagnostic only: BL-LAUNCHER must not force 30 Hz.

## Map network state

- A missing network connection must not classify an already initialized map as
  unavailable or cover it with a full-size fallback.
- Show `SIN RED` as a compact, high-contrast banner at the top of the map.
- Keep fatal map errors (missing API key, unavailable Play Services, failed map
  initialization) visually distinct from the non-blocking network warning.

## Native radio

- Every native-radio launch from Home must arm the continuity mechanism.
- Native-radio previous/next controls must remain outside the drawing area of
  `RadioWaveView` in both Classic and Card dashboards.
- Speed-adaptive HMI remains authoritative above its threshold; music state
  updates must not briefly reveal controls while reduced HMI is active.
- Interpret Jancar FM values such as `87500` and `100300` as 87.5 and 100.3 MHz
  in diagnostics while preserving the raw value for Binder calls.

## CAN health

- Binder connectivity alone is not CAN health.
- If AutoAI connects but produces no useful callbacks after a grace period,
  request a fresh snapshot and re-register its listener with bounded retries.
- Do not treat sentinel-only ICar samples as useful vehicle data.
- Log health checks and recovery attempts so another field log can prove whether
  recovery occurred.

## Verification

- Add unit tests for timezone scope, FM conversion, radio launch arming, map
  fallback policy, speed-HMI visibility policy, and bounded CAN recovery policy.
- Run the complete debug unit-test suite and assemble the debug APK.
- Inspect both music layouts to confirm the wave and controls cannot overlap.
