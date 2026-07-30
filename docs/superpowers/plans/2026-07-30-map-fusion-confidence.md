# Map Fusion Confidence Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Make Home map fusion react safely to GNSS quality and stale speed data without adding heavy estimation code or Android dependencies to the fusion engine.

**Architecture:** Extend the pure `LocationFusionEngine` with explicit fusion state, GNSS confidence, and timestamped speed samples. Keep Android concerns in `LocationFusionAdapter`; publish GNSS quality from `HomeLocationStatusController` to `HomeMapFusionController` on Main and log only state transitions.

**Tech Stack:** Kotlin, Android API 28 compatibility, JUnit 4 JVM tests, Gradle.

## Global Constraints

- Minimum supported platform remains Android 9 / API 28.
- Add no runtime dependency and no Kalman/EKF implementation.
- GPS remains authoritative; CAN data is optional and must be fresh.
- Use `SystemClock.elapsedRealtime()` for every freshness decision.
- Generate no APK.
- Preserve the existing visual layout and disabled-by-default preference.

---

### Task 1: Timestamped Speed And Fusion State

**Files:**
- Modify: `app/src/main/java/com/ruben/launcherruby/features/maps/location/LocationFusionEngine.kt`
- Test: `app/src/test/java/com/ruben/launcherruby/features/maps/location/LocationFusionEngineTest.kt`

**Interfaces:**
- Produces: `SpeedSource`, `SpeedSample`, `FusionState`, and `Fix.state`.
- Produces: `predict(speedSample: SpeedSample?, steeringAngleDeg: Float?, steeringSampleAgeMs: Long, reverse: Boolean, nowMs: Long): Fix?`.
- Preserves: the existing `predict(Float?, ...)` overload for focused legacy geometry tests.

- [ ] **Step 1: Write failing freshness tests**

Add tests proving that a GPS `SpeedSample` at `1_000L` predicts before
`3_000L`, becomes `HOLD/NO_POSITION` after its 2,000 ms lifetime, while a
fresh CAN sample reports `PREDICTING`.

- [ ] **Step 2: Verify RED**

Run:

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest \
  --tests com.ruben.launcherruby.features.maps.location.LocationFusionEngineTest \
  --console=plain
```

Expected: compilation fails because `SpeedSample`, `SpeedSource`, and
`FusionState` do not exist.

- [ ] **Step 3: Implement the minimal pure model**

Add:

```kotlin
enum class SpeedSource { CAN, GPS }
data class SpeedSample(
    val speedMps: Float,
    val source: SpeedSource,
    val sampledAtMs: Long
)
enum class FusionState { GPS_RELIABLE, GPS_WEAK, PREDICTING, NO_POSITION }
```

Add `canSpeedMaxAgeMs = 1_500L` and `gpsSpeedMaxAgeMs = 2_000L` to `Config`.
Reject negative, future-dated, and expired samples before prediction. Attach
the resolved state to every `Fix`.

- [ ] **Step 4: Verify GREEN and existing geometry**

Run the focused test class and confirm all existing T1-T16 tests still pass.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/ruben/launcherruby/features/maps/location/LocationFusionEngine.kt \
  app/src/test/java/com/ruben/launcherruby/features/maps/location/LocationFusionEngineTest.kt
git commit -m "feat: expire stale map fusion speed"
```

### Task 2: GNSS Confidence And Safe Recovery

**Files:**
- Modify: `app/src/main/java/com/ruben/launcherruby/features/maps/location/LocationFusionEngine.kt`
- Test: `app/src/test/java/com/ruben/launcherruby/features/maps/location/LocationFusionEngineTest.kt`

**Interfaces:**
- Consumes: `GnssFixQuality?` from the existing pure enum.
- Produces: optional `quality: GnssFixQuality?` parameter on `onGpsFix`.
- Produces: `lastReliableGpsMs` semantics independent from merely receiving a location callback.

- [ ] **Step 1: Write failing confidence tests**

Add separate tests proving:

```kotlin
// WEAK correction is smaller than LOCKED for the same plausible displacement.
// SEARCHING does not extend the reliable prediction window.
// accuracy > 50 m neither moves state nor refreshes the prediction window.
// recovery from a large disagreement moves toward GPS without snapping to it.
```

- [ ] **Step 2: Verify RED**

Run the focused test class. Expected failures must show that quality currently
does not affect trust and inaccurate fixes currently refresh `lastGoodGpsMs`.

- [ ] **Step 3: Implement confidence weighting**

Map confidence to correction caps:

```kotlin
LOCKED -> 0.90f
WEAK -> 0.25f
SEARCHING -> 0.10f
null -> 0.90f
```

Reject subsequent fixes above `accuracyTrustCeilM` without changing fused
coordinates. Refresh `lastReliableGpsMs` only for `LOCKED` or unknown quality.
Report accepted weak/searching fixes as `GPS_WEAK`; preserve the physical jump
veto and complementary recovery.

- [ ] **Step 4: Verify GREEN**

Run the focused test class and `git diff --check`.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/ruben/launcherruby/features/maps/location/LocationFusionEngine.kt \
  app/src/test/java/com/ruben/launcherruby/features/maps/location/LocationFusionEngineTest.kt
git commit -m "feat: make map fusion GNSS aware"
```

### Task 3: Android Quality And Speed Wiring

**Files:**
- Modify: `app/src/main/java/com/ruben/launcherruby/features/maps/location/LocationFusionAdapter.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/home/map/HomeMapFusionController.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/home/map/HomeLocationStatusController.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt`
- Test: `app/src/test/java/com/ruben/launcherruby/features/maps/location/LocationFusionSpeedResolverTest.kt`

**Interfaces:**
- Produces: pure `LocationFusionSpeedResolver.resolve(canSample, gpsSample, nowMs)`.
- Produces: `LocationFusionAdapter.updateGnssQuality(GnssFixQuality?)`.
- Produces: `HomeMapFusionController.onGnssQualityChanged(GnssFixQuality?)`.
- Produces: `HomeLocationStatusController` constructor callback
  `updateGnssQuality: (GnssFixQuality?) -> Unit`.

- [ ] **Step 1: Write failing resolver tests**

Cover CAN preference, positive-value validation, GPS fallback, GPS expiry, and
future timestamps in a pure JVM test.

- [ ] **Step 2: Verify RED**

Run the resolver test. Expected: compilation failure because the resolver does
not exist.

- [ ] **Step 3: Implement the resolver and adapter**

Create the resolver beside the adapter as a pure internal object. Store the
last real GPS speed using `Location.elapsedRealtimeNanos`, and carry the real
CAN/OBD drive timestamp from `CarTelemetryManager`. Resolve a sample on every
`fuse()` and `predict()` call without refreshing stored timestamps, then pass
the sample and latest GNSS quality to the engine.

- [ ] **Step 4: Wire GNSS quality on Main**

Notify `updateGnssQuality` only when satellite-derived quality changes and send
`null` during `stopGps()`. Connect that callback through `HomeActivity` to the
map fusion controller. Do not add a Flow, coroutine, or background worker.

- [ ] **Step 5: Verify GREEN and compile**

Run:

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew \
  testDebugUnitTest --tests 'com.ruben.launcherruby.features.maps.location.*' \
  compileDebugKotlin --console=plain
```

- [ ] **Step 6: Commit**

```bash
git add app/src/main/java/com/ruben/launcherruby/features/maps/location \
  app/src/main/java/com/ruben/launcherruby/ui/home/map \
  app/src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt \
  app/src/test/java/com/ruben/launcherruby/features/maps/location
git commit -m "feat: connect GNSS confidence to map fusion"
```

### Task 4: Transition Diagnostics And Final Verification

**Files:**
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/home/map/HomeMapFusionController.kt`
- Test: `app/src/test/java/com/ruben/launcherruby/features/maps/location/LocationFusionEngineTest.kt`

**Interfaces:**
- Consumes: `Fix.state` and `Fix.source`.
- Produces: one `MAP_FUSION_STATE` diagnostic event per stable state transition while diagnostic recording is active.

- [ ] **Step 1: Add final transition coverage**

Add an end-to-end pure sequence test:
`GPS_RELIABLE -> GPS_WEAK -> PREDICTING -> NO_POSITION -> GPS_RELIABLE`.

- [ ] **Step 2: Verify RED**

Run the sequence test and confirm it fails at the first missing transition.

- [ ] **Step 3: Expose adapter status and log transitions**

Expose the latest engine state/source from the adapter without changing
`Location` callbacks. In `HomeMapFusionController`, compare against the last
logged state and call:

```kotlin
CanBusDiagnosticLogger.log(
    "MAP_FUSION_STATE state=$state source=$source"
)
```

only when diagnostics are active and the state changes. Require `PREDICTING`
and `NO_POSITION` to persist for 1,500 ms before reporting.

- [ ] **Step 4: Run final verification**

Run:

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew \
  testDebugUnitTest compileDebugKotlin --console=plain
./scripts/check-concurrency.sh
git diff --check master...HEAD
```

Confirm no APK task is invoked.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/ruben/launcherruby/ui/home/map/HomeMapFusionController.kt \
  app/src/main/java/com/ruben/launcherruby/features/maps/location/LocationFusionAdapter.kt \
  app/src/test/java/com/ruben/launcherruby/features/maps/location/LocationFusionEngineTest.kt
git commit -m "chore: diagnose map fusion transitions"
```
