# Navigation Notification Hardening Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Harden Google Maps and Waze notification parsing and continuity while preserving the current Home navigation UI and provider arbitration.

**Architecture:** Provider-specific parsers produce one typed result contract. The existing coordinator owns candidates, fallback, and one bounded malformed grace period; `NotificationReceiver` remains the Android scheduling and diagnostic adapter.

**Tech Stack:** Kotlin, Android API 28, NotificationListenerService, Handler/Looper, StateFlow, JUnit 4.

**Spec:** `docs/superpowers/specs/2026-08-23-navigation-notification-hardening-design.md`

## Global Constraints

- Android 9 is the primary target.
- Preserve the current `NavigationState` enum, Home layout, colors, dimensions, and drawables.
- Keep Google Maps and Waze provider-specific parsing.
- Never log raw notification text, streets, destinations, titles, or instructions.
- Use `SystemClock.elapsedRealtime()` for continuity and diagnostic timing.
- Add no dependency and generate no APK.

---

### Task 1: Typed Contract And Google Maps Parser

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/features/maps/navigation/NavigationParseResult.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/features/maps/navigation/NavigationNotificationParser.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/features/maps/navigation/NavigationNotificationParserTest.kt`

**Interfaces:**
- Produces: `NavigationParseResult.Success(state)`, `NotNavigation`, and `Malformed(reason, fieldShape)`.
- Produces: `NavigationFieldShape.from(title, text, sub, big)` and privacy-safe `safeSummary()`.
- Maps keep/exit to existing left/right maneuvers and merge to `STRAIGHT`.

- [ ] **Step 1: Write failing parser fixtures**

Cover ES/EN turns, keep/exit, merge, roundabout, U-turn, arrival, metric and imperial distance, clock/minute ETA, `bigText`, generic Maps, ETA-only, distance-only, and maneuver-only inputs. Assert safe shape summaries contain only bounded lengths.

- [ ] **Step 2: Run RED**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.features.maps.navigation.NavigationNotificationParserTest' --console=plain
```

Expected: compilation fails because `NavigationParseResult` is absent.

- [ ] **Step 3: Implement the typed contract and parser**

Require distance plus a usable instruction or maneuver, except explicit arrival. Return `Malformed(MISSING_DISTANCE, shape)` for maneuver evidence without distance and `Malformed(MISSING_INSTRUCTION, shape)` for distance without usable navigation instruction. Return `NotNavigation` for empty, generic, or ETA-only fields.

- [ ] **Step 4: Run GREEN and commit**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.features.maps.navigation.NavigationNotificationParserTest' compileDebugKotlin --console=plain
git add app/src/main/java/com/ruben/launcherruby/features/maps/navigation/NavigationParseResult.kt app/src/main/java/com/ruben/launcherruby/features/maps/navigation/NavigationNotificationParser.kt app/src/test/java/com/ruben/launcherruby/features/maps/navigation/NavigationNotificationParserTest.kt
git commit -m "feat: type Google Maps navigation parsing"
```

### Task 2: Typed Waze Adapter And Router

**Files:**
- Modify: `app/src/main/java/com/ruben/launcherruby/features/maps/navigation/WazeNavigationNotificationParser.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/features/maps/navigation/NavigationNotificationRouter.kt`
- Modify: `app/src/test/java/com/ruben/launcherruby/features/maps/navigation/WazeNavigationNotificationParserTest.kt`
- Modify: `app/src/test/java/com/ruben/launcherruby/features/maps/navigation/NavigationNotificationRouterTest.kt`

**Interfaces:**
- Consumes: `NavigationParseResult` from Task 1.
- Produces: `NavigationNotificationRouter.parseResult(payload): NavigationParseResult`.
- Retains the nullable `parse(payload)` adapter until Task 3 so every commit compiles.

- [ ] **Step 1: Write failing typed Waze/router tests**

Assert Waze `parseResult` returns `Success` for valid navigation, `Malformed` for maneuver-only/distance-only navigation-like fields, and `NotNavigation` for unrelated or non-ongoing notifications. Assert unsupported providers return `NotNavigation`.

- [ ] **Step 2: Run RED**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.features.maps.navigation.WazeNavigationNotificationParserTest' --tests 'com.ruben.launcherruby.features.maps.navigation.NavigationNotificationRouterTest' --console=plain
```

Expected: type assertions fail while Waze/router still return nullable state.

- [ ] **Step 3: Adapt Waze and router without sharing provider heuristics**

Keep Waze cleanup and arrival rules local. Use the shared field shape and failure reasons only; do not route Waze through the Google Maps parser. Keep nullable `parse` as a compatibility wrapper over `Success` while the existing coordinator still consumes it.

- [ ] **Step 4: Run GREEN and commit**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.features.maps.navigation.WazeNavigationNotificationParserTest' --tests 'com.ruben.launcherruby.features.maps.navigation.NavigationNotificationRouterTest' compileDebugKotlin --console=plain
git add app/src/main/java/com/ruben/launcherruby/features/maps/navigation/WazeNavigationNotificationParser.kt app/src/main/java/com/ruben/launcherruby/features/maps/navigation/NavigationNotificationRouter.kt app/src/test/java/com/ruben/launcherruby/features/maps/navigation/WazeNavigationNotificationParserTest.kt app/src/test/java/com/ruben/launcherruby/features/maps/navigation/NavigationNotificationRouterTest.kt
git commit -m "refactor: type navigation provider routing"
```

### Task 3: Candidate Fallback And Bounded Grace

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/features/maps/navigation/NavigationNotificationCoordinator.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/features/maps/navigation/NavigationNotificationRouter.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/core/notifications/NotificationReceiver.kt`
- Modify: `app/src/test/java/com/ruben/launcherruby/features/maps/navigation/NavigationNotificationCoordinatorTest.kt`
- Modify: `app/src/test/java/com/ruben/launcherruby/core/notifications/NotificationReceiverLifecycleContractTest.kt`

**Interfaces:**
- Produces: `NavigationCoordinatorDecision(update, expiresAtMs, cancelExpiry)`.
- Produces: `onNotificationUpdated(payload, nowMs)`, `onNotificationsInitialized(payloads, nowMs)`, `onNotificationRemoved(key)`, `onGraceExpired(nowMs)`, and `clear()`.
- Produces: one replaceable Main-looper expiry callback in `NotificationReceiver`.

- [ ] **Step 1: Write failing continuity tests**

Cover owner malformed with valid fallback, owner malformed without fallback, non-owner malformed, repeated malformed deadline stability, 14,999/15,000 ms expiry, valid recovery, notification removal, latest-runtime ownership, deterministic Waze cold-start priority, and reset. Extend the receiver lifecycle contract for one pending callback, monotonic scheduling, valid-update cancellation, and teardown cancellation before state reset.

- [ ] **Step 2: Run RED**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.features.maps.navigation.NavigationNotificationCoordinatorTest' --console=plain
```

Expected: compilation fails because decision/deadline APIs do not exist.

- [ ] **Step 3: Implement coordinator state machine**

Store valid candidates by key, update order, owner key, and one absolute grace deadline. Remove a malformed non-owner candidate without changing the owner. Promote another valid candidate immediately when the owner becomes malformed. Retain the owner only when no fallback exists, and never extend its first deadline. Switch the coordinator to `parseResult`, remove the nullable router adapter, and wire `NotificationReceiver` with `Handler(Looper.getMainLooper())` plus `SystemClock.elapsedRealtime()` so the bounded grace is complete in this commit.

- [ ] **Step 4: Run GREEN and commit**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.features.maps.navigation.*' --tests 'com.ruben.launcherruby.core.notifications.NotificationReceiverLifecycleContractTest' compileDebugKotlin --console=plain
git add app/src/main/java/com/ruben/launcherruby/features/maps/navigation/NavigationNotificationCoordinator.kt app/src/main/java/com/ruben/launcherruby/features/maps/navigation/NavigationNotificationRouter.kt app/src/main/java/com/ruben/launcherruby/core/notifications/NotificationReceiver.kt app/src/test/java/com/ruben/launcherruby/features/maps/navigation/NavigationNotificationCoordinatorTest.kt app/src/test/java/com/ruben/launcherruby/core/notifications/NotificationReceiverLifecycleContractTest.kt
git commit -m "feat: bound navigation notification continuity"
```

### Task 4: Privacy-Safe Diagnostics

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/features/maps/navigation/NavigationParseDiagnosticGate.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/features/maps/navigation/NavigationParseDiagnosticGateTest.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/core/notifications/NotificationReceiver.kt`
- Modify: `app/src/test/java/com/ruben/launcherruby/core/notifications/NotificationReceiverLifecycleContractTest.kt`

**Interfaces:**
- Consumes: malformed parse metadata delivered by Task 3.
- Produces: `NAV_PARSE_FAILED provider=<safe> reason=<safe> fields=<safe>`.

- [ ] **Step 1: Write failing gate and receiver lifecycle tests**

Test the 29,999/30,000 ms diagnostic boundary, signature changes, and clock rollback. Add a receiver source contract that permits only provider package, enum reason, and `safeSummary()` in `NAV_PARSE_FAILED`.

- [ ] **Step 2: Run RED**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.features.maps.navigation.NavigationParseDiagnosticGateTest' --tests 'com.ruben.launcherruby.core.notifications.NotificationReceiverLifecycleContractTest' --console=plain
```

Expected: gate type and privacy-safe receiver logging are absent.

- [ ] **Step 3: Wire the Android adapter**

Reset the gate during service teardown. Log only while `CanBusDiagnosticLogger.isAcceptingEvents` and only after the gate accepts a signature built from safe provider, reason, and field shape.

- [ ] **Step 4: Run GREEN and commit**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.features.maps.navigation.*' --tests 'com.ruben.launcherruby.core.notifications.NotificationReceiverLifecycleContractTest' compileDebugKotlin lintDebug --console=plain
git add app/src/main/java/com/ruben/launcherruby/features/maps/navigation/NavigationParseDiagnosticGate.kt app/src/test/java/com/ruben/launcherruby/features/maps/navigation/NavigationParseDiagnosticGateTest.kt app/src/main/java/com/ruben/launcherruby/core/notifications/NotificationReceiver.kt app/src/test/java/com/ruben/launcherruby/core/notifications/NotificationReceiverLifecycleContractTest.kt
git commit -m "feat: harden navigation notification delivery"
```

### Task 5: Full Review And Verification

- [ ] **Step 1: Review scope and privacy**

Confirm no Home/XML, preference, permission, route, or `NavigationState` visual enum changed; no raw notification text reaches diagnostics; no callback survives teardown.

- [ ] **Step 2: Run complete verification**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest compileDebugKotlin lintDebug --console=plain
./scripts/check-concurrency-patterns.sh
NO_COLOR=1 ./scripts/audit-code.sh quick
git diff --check master...HEAD
```

- [ ] **Step 3: Record final state**

```bash
git status --short --branch
git log --oneline --decorate master..HEAD
```

Do not generate an APK, merge, push, or delete the safety stash without explicit approval.
