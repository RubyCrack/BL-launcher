# Map Camera And Radar Resilience Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add speed-aware map framing, explicit auto-center pause state, and resilient locally cached radar delivery.

**Architecture:** Pure Kotlin policies calculate camera framing, pause transitions, radar canonicalization, and directional relevance. `MapManager` and `MapRadarCoordinator` remain Android adapters; a bounded JSON `RadarCacheStore` performs all disk work off Main and `RadarOverlayManager` only renders canonical records.

**Tech Stack:** Kotlin, Android Views/XML, Google Maps SDK, coroutines, JUnit 4, Android `JsonReader`/`JsonWriter`.

## Global Constraints

- Target Android 9 and low-end AC8257 / PowerVR GE8300 hardware.
- Keep camera tilt at `0f` and continue using `moveCamera`.
- Keep the existing 15-second manual interaction window.
- Add no dependency and do not generate an APK.
- Keep at most four cached 10 km zones and 2,000 canonical records per zone.
- Reject late cache/network deliveries after disable, release, or map replacement.

---

### Task 1: Speed-Aware Camera And Auto-Center State

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/features/maps/MapCameraPolicy.kt`
- Create: `app/src/main/java/com/ruben/launcherruby/features/maps/MapAutoCenterCoordinator.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/features/maps/MapManager.kt`
- Test: `app/src/test/java/com/ruben/launcherruby/features/maps/MapCameraPolicyTest.kt`
- Test: `app/src/test/java/com/ruben/launcherruby/features/maps/MapAutoCenterCoordinatorTest.kt`

**Interfaces:**
- Produces: `MapCameraPolicy.resolve(speedKmh: Float): MapCameraProfile`
- Produces: `MapCameraPolicy.project(position: GeoCoordinate, bearingDegrees: Float, distanceM: Float): GeoCoordinate`
- Produces: `MapAutoCenterCoordinator.pause(nowMs: Long)`, `resume()`, `release()`, and `isPaused(nowMs: Long)`.

- [ ] **Step 1: Write failing policy tests**

Cover exact calibration points, interpolation and 0.1 zoom quantization, invalid speed, no projection below 5 km/h, geodesic projection, longitude wrapping, repeated pauses, the 14,999/15,000 ms boundary, manual resume, and release.

- [ ] **Step 2: Run focused tests and verify missing production types fail**

Run:

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.features.maps.MapCameraPolicyTest' --tests 'com.ruben.launcherruby.features.maps.MapAutoCenterCoordinatorTest'
```

Expected: compilation fails because the policies do not exist.

- [ ] **Step 3: Implement pure policies and integrate MapManager**

Use piecewise-linear profiles `(0,17.4,0)`, `(20,17.2,25)`, `(50,16.7,60)`, `(90,16.1,110)`, `(120,15.7,150)`. `MapManager` must schedule one absolute-deadline resume callback, notify pause-state changes, project only with a reliable moving bearing, route zoom buttons through `zoomIn()`/`zoomOut()`, and remove callbacks on release.

- [ ] **Step 4: Run focused tests**

Expected: all Task 1 tests pass.

### Task 2: Auto-Center HMI

**Files:**
- Modify: `app/src/main/res/layout/stub_map_content.xml`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/home/map/HomeMapPresentationController.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt`
- Test: `app/src/test/java/com/ruben/launcherruby/ui/home/map/HomeMapPresentationContractTest.kt`

**Interfaces:**
- Consumes: `MapManager(..., onAutoCenterPausedChanged: (Boolean) -> Unit)`
- Produces: `HomeMapPresentationController.renderAutoCenterPaused(paused: Boolean)`.

- [ ] **Step 1: Write a failing source/layout contract test**

Require `mapAutoCenterPausedBanner`, the text resource `AUTOCENTRADO PAUSADO`, 48 dp height, and Home wiring through `renderAutoCenterPaused`.

- [ ] **Step 2: Run the focused test and verify failure**

- [ ] **Step 3: Add the static overlay and bind it**

Place the banner below `mapNetworkBanner`, keep 14 sp bold high-contrast text, no animation, and render only `VISIBLE`/`GONE`.

- [ ] **Step 4: Run the focused test**

Expected: pass.

### Task 3: Radar Canonicalization And Directional Relevance

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/features/maps/radar/RadarCanonicalizer.kt`
- Create: `app/src/main/java/com/ruben/launcherruby/features/maps/radar/RadarRelevancePolicy.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/features/maps/render/RadarOverlayManager.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/features/maps/radar/MapRadarCoordinator.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/features/maps/MapManager.kt`
- Test: `app/src/test/java/com/ruben/launcherruby/features/maps/radar/RadarCanonicalizerTest.kt`
- Test: `app/src/test/java/com/ruben/launcherruby/features/maps/radar/RadarRelevancePolicyTest.kt`

**Interfaces:**
- Produces: `RadarCanonicalizer.canonicalize(records): List<RadarRecord>`.
- Produces: `RadarRelevancePolicy.select(origin, bearingDegrees, speedKmh, records): RadarSelection?`.

- [ ] **Step 1: Write failing pure JVM tests**

Cover invalid coordinates, duplicate IDs, 25 m proximity collapse, speed-title preference, deterministic output, 2,000 cap, urban/highway cone boundaries, strict forward priority, 500 m fallback, missing heading, and angle wraparound.

- [ ] **Step 2: Run focused tests and verify missing types fail**

- [ ] **Step 3: Implement policies and replace overlay scoring**

Canonicalize before every overlay/cache delivery. Keep marker rendering unchanged; pass effective speed into relevant-radar selection.

- [ ] **Step 4: Run focused tests**

Expected: pass.

### Task 4: Four-Zone Offline Radar Cache

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/features/maps/radar/RadarCacheStore.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/features/maps/radar/MapRadarCoordinator.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/features/maps/MapManager.kt`
- Test: `app/src/test/java/com/ruben/launcherruby/features/maps/radar/RadarCacheStoreTest.kt`
- Modify: `app/src/test/java/com/ruben/launcherruby/features/maps/radar/MapRadarDeliveryGateTest.kt`

**Interfaces:**
- Produces: `RadarCacheStore.findNearest(latitude, longitude, nowWallMs): RadarCacheHit?`
- Produces: `RadarCacheStore.put(zone: RadarCacheZone)`.
- Consumes: canonical `RadarRecord` lists and the existing `MapRadarDeliveryGate`.

- [ ] **Step 1: Write failing cache tests**

Use temporary directories to cover nearest eligible zone within 12 km, MRU promotion, fifth-zone eviction, stale/unknown age, empty zones, malformed/oversized input, record cap, and temporary-file recovery.

- [ ] **Step 2: Run focused tests and verify failure**

- [ ] **Step 3: Implement bounded JSON storage and coordinator flow**

Read/write on `Dispatchers.IO`; write a complete temporary file then replace the primary. Load cache once per eligible zone without blocking network refresh. Network success supersedes cache and persists even when empty; network failure retains cached markers. Gate every delivery by lifecycle generation and map identity.

- [ ] **Step 4: Run focused radar tests**

Expected: cache and delivery tests pass.

### Task 5: Verification

**Files:**
- Modify only files required by failures attributable to this change.

- [ ] **Step 1: Run the complete JVM suite**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest
```

- [ ] **Step 2: Compile Kotlin without generating an APK**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew compileDebugKotlin
```

- [ ] **Step 3: Run repository guards**

```bash
./scripts/check-concurrency-patterns.sh
git diff --check
```

- [ ] **Step 4: Review lifecycle, Android 9 compatibility, and hot-path allocations**

Confirm no callbacks survive release, no disk operation runs on Main, no per-frame banner work exists, and the camera path adds no animator.
