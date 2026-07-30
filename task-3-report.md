# Task 3 Report: Radar Canonicalization And Directional Relevance

Status: DONE

## Scope

- Added pure `RadarCanonicalizer`, `RadarRecord`, `RadarRelevancePolicy`, and
  `RadarSelection` types.
- Canonicalization rejects invalid coordinates, deduplicates stable IDs,
  collapses records at or below 25 m with a bounded spatial index, preserves
  the lowest stable ID, prefers useful speed titles, orders deterministically,
  and caps output and retained representatives at 2,000 records.
- Directional relevance keeps the 5 km maximum, enables directional selection
  at 10 km/h, uses inclusive 50-degree cones through 50 km/h and inclusive
  35-degree cones above 50 km/h, gives strict priority to forward candidates,
  and limits non-forward fallback to 500 m.
- `MapRadarCoordinator` canonicalizes Overpass results off Main before overlay
  delivery and emits `RADAR_CANONICALIZED` diagnostics when diagnostics are
  active.
- `RadarOverlayManager` delegates scoring to the pure policy while retaining
  the existing marker, icon, batching, ripple, title, anchor, and z-index
  rendering behavior.
- `MapManager` passes effective speed from `MapPositionController` to radar
  selection.
- No cache or UI files were changed. No APK or AAB was generated.

## TDD Evidence

- RED: focused tests first failed to compile because `RadarCanonicalizer`,
  `RadarRecord`, and `RadarRelevancePolicy` did not exist.
- GREEN: 17 new pure JVM tests pass, including exact boundaries, deterministic
  ties, the 2,000 cap, and a 10,000-record dense-input guard.
- Integration RED: compilation exposed a visibility mismatch for `RadarRecord`;
  the model visibility was corrected before continuing.
- Boundary RED: the exact 500 m fixture exposed one-ULP floating-point drift;
  comparison now allows only `Math.nextUp(limit)`, not a functional distance
  margin.

## Verification

- `./gradlew testDebugUnitTest`: PASS, 829 tests, 0 failures, 0 errors, 0 skipped.
- `./gradlew compileDebugKotlin`: PASS.
- `./scripts/check-concurrency-patterns.sh`: PASS.
- `git diff --check`: PASS.

## Residual Risks

- Cone calibration cannot prove road or carriageway membership without route
  geometry. The 50/35-degree cones still require the real-drive validation
  called out by the design.
- The bounded angular penalty is 500 m. Strict forward priority prevents any
  lateral or rear candidate from outranking a forward candidate, but relative
  ordering between two forward candidates should be observed during the same
  real-drive validation.
