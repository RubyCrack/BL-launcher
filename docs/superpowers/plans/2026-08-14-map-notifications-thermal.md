# Map, Notifications, and Thermal Reliability Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Stabilize map camera motion, notification-listener state, and thermal protection on Android 9-12 AC8257 head units.

**Architecture:** Pure policies own camera/thermal decisions and notification snapshot bookkeeping. Android lifecycle classes translate framework events into those policies. Each subsystem is independently testable and committed.

**Tech Stack:** Kotlin, Android API 28+, Google Maps SDK, NotificationListenerService, JUnit 4, Gradle.

## Global Constraints

- Android 9 / API 28 remains the primary target.
- No root, shell, hidden APIs, or new dependencies.
- Navigation continuity takes priority over decorative motion.
- The memory optimizer must continue protecting active-notification packages.
- Production edits follow RED, GREEN, refactor, then commit.

---

### Task 1: Camera Motion Safety

**Files:**
- Modify: `app/src/main/java/com/ruben/launcherruby/features/maps/MapMarkerMotionController.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/features/maps/MapManager.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/features/maps/MapPositionController.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/features/maps/MapCameraPolicy.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/features/maps/MapMarkerFrameResolver.kt`
- Modify: `app/src/test/java/com/ruben/launcherruby/features/maps/MapPositionControllerTest.kt`
- Modify: `app/src/test/java/com/ruben/launcherruby/features/maps/MapCameraPolicyTest.kt`
- Modify: `app/src/test/java/com/ruben/launcherruby/features/maps/MapMarkerFrameResolverTest.kt`
- Modify: `app/src/test/java/com/ruben/launcherruby/features/maps/MapManagerCameraIntegrationContractTest.kt`

**Interfaces:**
- `MapMarkerMotionController.update(...)` produces whether camera-follow frames are scheduled.
- `MapPositionController.resolveTick(...)` produces bounded `effectiveSpeedMps`.
- `MapCameraPolicy.resolve(speedKmh)` retains a pure target profile.
- `MapMarkerFrameResolver.resolveInto(...)` emits normalized bearings.

- [ ] **Step 1: Write failing tests for scheduled camera handling**

Add a contract/pure test proving a newly scheduled marker animation prevents the synchronous destination fallback, while a path with no pending camera frame retains fallback behavior.

- [ ] **Step 2: Verify the camera tests are RED**

Run:
`./gradlew :app:testDebugUnitTest --tests "com.ruben.launcherruby.features.maps.*" --no-daemon --max-workers=1`

Expected: new scheduled-frame API and assertions are missing.

- [ ] **Step 3: Implement explicit scheduled-frame evidence**

Return a small result from `update()` such as:

```kotlin
internal data class MarkerMotionUpdate(
    val cameraFrameHandledOrPending: Boolean
)
```

Use it in `MapManager` instead of observing `cameraMoveRevision` synchronously. Preserve `FORCE_CAMERA_UPDATE` only when neither a frame ran nor one is pending.

- [ ] **Step 4: Write failing speed, profile, and bearing tests**

Cover:

```kotlin
@Test fun tinyDeltaCannotCreateImpossibleInferredSpeed()
@Test fun motorwayLookAheadRemainsUsefulButBoundedAtEightyMetres()
@Test fun slowHeadingUsesEnterAndExitHysteresis()
@Test fun shortestPathBearingIsNormalizedToZeroUntilThreeSixty()
```

- [ ] **Step 5: Verify the policy tests are RED**

Expected: current inference returns the raw distance/delta speed, look-ahead reaches 150 m, heading has no hysteresis, and interpolation may emit 360+.

- [ ] **Step 6: Implement bounded inference and camera targets**

Bound inferred speed using previous effective speed, elapsed seconds, `MAX_ACCELERATION_MPS2 = 10f`, and `INFERENCE_UNCERTAINTY_MPS = 2f`. Ignore inference for non-positive or implausibly tiny deltas. Replace look-ahead calibration with `0, 15, 35, 60, 80 m` at `0/20/50/90/120 km/h`. Introduce a pure heading-reliability latch with enter `2.5 m/s` and exit `1.5 m/s`. Normalize marker output and use circular angular distance for update decisions.

- [ ] **Step 7: Compile and commit camera work**

Run `./gradlew :app:compileDebugKotlin :app:compileDebugUnitTestKotlin --no-daemon`.

Commit:
`git commit -m "fix: stabilize map camera motion"`

---

### Task 2: Atomic Notification Listener State

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/core/notifications/NotificationListenerSnapshot.kt`
- Create: `app/src/main/java/com/ruben/launcherruby/features/maps/navigation/WazeNavigationNotificationParser.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/core/notifications/NotificationReceiver.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/home/memory/HomeMemoryOptimizer.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsPermissionsController.kt`
- Modify: `app/proguard-rules.pro`
- Create: `app/src/test/java/com/ruben/launcherruby/core/notifications/NotificationListenerSnapshotTest.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/features/maps/navigation/WazeNavigationNotificationParserTest.kt`
- Modify: `app/src/test/java/com/ruben/launcherruby/core/notifications/NotificationReceiverLifecycleContractTest.kt`
- Modify: `app/src/test/java/com/ruben/launcherruby/ui/home/memory/HomeMemoryOptimizerTest.kt`

**Interfaces:**
- `NotificationListenerState.snapshot(): NotificationListenerSnapshot` is one atomic read.
- Snapshot contains `connected: Boolean` and `activePackages: Set<String>`.
- Receiver updates state from active notification keys on connect/post/remove.
- Optimizer consumes only the snapshot API, never the service instance.

- [ ] **Step 1: Write failing snapshot and optimizer tests**

Test connection replacement, post/removal bookkeeping, immutable package sets, and disconnected fail-closed behavior. Prove one snapshot read cannot observe connected state with a missing instance.

- [ ] **Step 2: Verify snapshot tests are RED**

Expected: snapshot API does not exist and optimizer still calls `getInstance()`.

- [ ] **Step 3: Implement atomic notification state**

Use `AtomicReference` for immutable state and synchronized/keyed bookkeeping only inside the writer API. On listener connection, ingest `activeNotifications` before publishing connected state. On disconnect/destroy, publish disconnected state and clear navigation ownership.

- [ ] **Step 4: Write failing cold-start, Waze, and rebind tests**

Test that connection processes already-active supported navigation notifications, Waze samples map to the navigation model, unsupported configured apps are ignored, and disconnection requests exact-component rebind on API 24+.

- [ ] **Step 5: Implement provider routing and lifecycle recovery**

Extract a common notification payload. Route Maps to the existing parser and Waze to its dedicated parser. Do not route arbitrary packages. Call `requestRebind(ComponentName(this, NotificationReceiver::class.java))` through `runCatching` after state cleanup.

- [ ] **Step 6: Centralize exact grant and update ProGuard**

Reuse `NotificationAccessPolicy.isComponentEnabled(...)` in settings/backend checks. Replace the obsolete keep rule with `com.ruben.launcherruby.core.notifications.NotificationReceiver`.

- [ ] **Step 7: Compile and commit notification work**

Commit:
`git commit -m "fix: make notification listener state atomic"`

---

### Task 3: Early Thermal Protection

**Files:**
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/home/telemetry/ThermalThrottlePolicy.kt`
- Create: `app/src/main/java/com/ruben/launcherruby/ui/home/telemetry/ThermalZonePolicy.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/home/telemetry/HomeHmiSafetyController.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/home/HomePhoneCardController.kt`
- Modify: `app/src/test/java/com/ruben/launcherruby/ui/home/telemetry/ThermalThrottlePolicyTest.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/ui/home/telemetry/ThermalZonePolicyTest.kt`
- Modify: `app/src/test/java/com/ruben/launcherruby/ui/home/telemetry/HomeThermalBudgetControllerTest.kt`
- Modify: `app/src/test/java/com/ruben/launcherruby/ui/home/HomeLifecycleContractTest.kt`

**Interfaces:**
- Default thermal thresholds are exactly WARM `70`, HOT `75`, RECOVER `68`, three readings.
- `ThermalZonePolicy.select(readings)` returns the hottest CPU/SoC reading, else hottest valid generic reading.
- HOT state is supplied to the phone-card controller and prevents animated background start.

- [ ] **Step 1: Write failing threshold and zone-selection tests**

Cover exact thresholds, three-sample persistence, hysteresis, multiple relevant zones, generic fallback, and invalid readings.

- [ ] **Step 2: Verify thermal tests are RED**

Expected: defaults remain 80/85/78 and first relevant zone wins.

- [ ] **Step 3: Implement thresholds and hottest-zone policy**

Keep persistence semantics. Parse all zone readings into pure value objects, select the maximum relevant CPU/SoC/MTK reading, and only then use generic fallback.

- [ ] **Step 4: Write failing cadence and phone-background tests**

Prove the Home thermal runnable uses `10_000L`, HOT pauses both normal and phone backgrounds, and phone updates cannot restart animation while HOT.

- [ ] **Step 5: Implement 10-second cadence and HOT phone guard**

Inject `isThermalHot` into `HomePhoneCardController`. Gate every background resume/start path and pause it from the central HOT action. Preserve existing recovery and user motion preference behavior.

- [ ] **Step 6: Compile and commit thermal work**

Commit:
`git commit -m "fix: engage thermal protection earlier"`

---

### Task 4: Cross-Subsystem Verification

**Files:**
- Modify only files required by verified review findings.

- [ ] **Step 1: Run focused test compilation**

Run:
`./gradlew :app:compileDebugKotlin :app:compileDebugUnitTestKotlin --no-daemon`

- [ ] **Step 2: Attempt the full unit suite with Android Studio JBR**

Run:
`./gradlew :app:testDebugUnitTest --no-daemon --max-workers=1`

If Gradle fails before executing tests with `GradleWorkerMain`, record it as an infrastructure failure; do not report tests as passing.

- [ ] **Step 3: Run lint and APK assembly**

Run:
`./gradlew :app:lintDebug :app:assembleDebug --no-daemon`

Separate pre-existing lint failures from changed-file findings.

- [ ] **Step 4: Request final review**

Review requirements against `docs/superpowers/specs/2026-08-14-map-notifications-thermal-design.md`, fix all P0/P1 findings, recompile, and commit any corrections separately.
