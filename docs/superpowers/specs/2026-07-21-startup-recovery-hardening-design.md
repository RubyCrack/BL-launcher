# Startup Recovery Hardening Design

**Date:** 2026-07-21

## Objective

Guarantee that launcher startup always reaches a usable state when profile,
package, map, permission, Android intent or lifecycle state is degraded. The
work covers seven named recovery scenarios without changing dashboard visuals,
adding dependencies or requiring measurements from the head unit.

## Design Direction

Use small pure policies next to their owning domain and keep Android Activities
as adapters. A single global recovery coordinator is intentionally avoided:
profiles, package availability, map capability, permissions and lifecycle have
different sources of truth and should remain independently testable.

Existing defenses remain in place where they already satisfy the contract. The
implementation adds missing validation, removes unsafe modal startup recovery,
distinguishes expected degradation from errors, and expands tests to prove the
existing idempotency and lifecycle gates.

## 1. Invalid Profile Recovery

`ProfileSessionCoordinator` validates every stored active profile before using
it, not only the configured default. A stored value outside `PAPA` and `RUBEN`
is cleared atomically with the rest of the session.

After clearing an invalid session, startup launches a valid configured default
when one exists; otherwise it shows the profile selector. `activate` never saves
an invalid profile: invalid input clears the session instead. No unknown value
may reach `ProfilePrefsManager.setActiveProfile` through the startup path.

## 2. Missing External Profile App

When a profile targets an external package and PackageManager cannot provide a
launch intent, startup automatically recovers to that same profile's internal
Home dashboard. It must:

1. Preserve the active profile session.
2. Replace the missing package preference with the launcher's own package so
   the next startup does not repeat the failure.
3. Show one brief non-blocking message naming the missing package.
4. Launch Home and finish Main without opening an application-selection dialog.

The normal explicit application-selection interfaces remain available from
Settings and Home. Only automatic startup recovery loses the modal chooser.

Package target classification and missing-package recovery decisions live in a
pure `MainProfileLaunchRecoveryPolicy`; the controller performs preference and
navigation side effects.

## 3. Map Degradation

Map capability depends on the selected dashboard:

- `classic` and `card` require a map surface.
- `performance` intentionally has no map surface.
- Unknown dashboard values follow the classic fallback and require a map.

A pure `HomeMapSurfacePolicy` exposes this decision. Home skips MapView lookup
and MapManager creation when the selected dashboard does not support a map, and
records map initialization as completed without logging an error.

When a map-capable dashboard lacks its expected MapView, Home preserves the
existing fatal fallback text and diagnostic error without crashing. Network
loss continues to use `MapFallbackPolicy.Mode.NETWORK_WARNING`; it never blocks
the rest of Home startup.

## 4. Permission Rejection or Deferral

The startup permission flow publishes a typed result:

- `GRANTED`: every requested runtime permission was granted.
- `DENIED`: at least one requested permission was denied or the result is empty.
- `SKIPPED`: the user chose `AHORA NO` or cancelled the dialog.

All three outcomes continue Home with the available features. GPS, status icons
and audio visualization refresh after the result. Only `GRANTED` may continue
to the one-time notification-listener settings prompt. `DENIED` and `SKIPPED`
must not chain another system permission screen during that startup.

The initial runtime dialog remains one-shot. Missing permissions stay visible
in Settings and diagnostics, where the user can grant them later.

Grant-array classification and follow-up eligibility live in a pure
`StartupPermissionResultPolicy`; the Android controller owns dialogs and
`requestPermissions`.

## 5. Repeated HOME Intent

`HomeActivity` remains `singleTask`. A repeated HOME intent may resolve the
current session but must not reapply the startup splash, reinflate the dashboard
or reschedule first-frame work on the existing instance.

Splash eligibility is explicit: it is allowed only during the initial
`onCreate` route and never from `onNewIntent`. External-profile routing and the
profile selector remain available when the resolved action requires leaving
Home.

A pure `HomeEntryPresentationPolicy` owns the initial-versus-reused decision.

## 6. Recreation During Deferred Startup

Every runnable posted by the first-frame startup chain has a stable Activity
field reference. `onDestroy` removes the pending map, bridge and post-frame
runnables from the DecorView before releasing UI resources.

If the old Activity is destroyed before deferred work executes, its callbacks
perform no work. A recreated instance schedules its own chain and reaches the
same map/post-frame state. Existing lifecycle gates remain authoritative and
are expanded to cover stopped, finishing and destroyed recreation boundaries.

## 7. Deferred Client Idempotency

`DeferredStartupGate` remains the process-level source of truth and releases
secondary clients at most once. A concurrent unit test starts many callers at
the same time and proves exactly one successful release. Activity recreation or
repeated HOME intents therefore cannot duplicate AppRegistry, media, radio,
Bluetooth or system client initialization.

## Error Handling and Diagnostics

Recoverable states use existing non-blocking alerts and diagnostics. No recovery
path throws solely because data is stale, a package is missing, a permission is
denied or a map surface is unavailable by design. Unexpected missing map views
on map-capable dashboards remain diagnostic errors because they indicate a
layout regression.

No startup recovery performs network access. No APK is generated as part of
implementation or verification.

## Verification

Tests prove each contract directly:

- Invalid stored and activated profiles cannot launch.
- Missing packages choose internal Home while valid packages remain external.
- Dashboard map capability distinguishes Performance from Classic/Card.
- Permission grant arrays produce `GRANTED`, `DENIED` and `SKIPPED` follow-up
  behavior.
- Reused Home entries never allow splash presentation.
- Post-frame gates reject unavailable Activity states.
- Concurrent deferred-client releases have exactly one winner.

Final verification runs focused tests, the complete unit suite, Kotlin and
Android-test compilation, Android Lint, the quick code audit and
`git diff --check`. It also inspects the production call sites for all seven
contracts and confirms that no assemble task or APK generation was executed.
