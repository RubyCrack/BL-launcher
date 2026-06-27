# GPS Fix Expiry Design

## Goal

Keep the GPS status icon synchronized with the age of the latest location fix even when GNSS,
location, and vehicle telemetry all stop emitting events.

## Current Failure

`resolveGpsColor()` correctly treats fixes older than 15 seconds as stale. However, that decision
is only evaluated when another event asks the controller to repaint. If the last GNSS quality is
`LOCKED` and every source becomes silent, the icon can remain green beyond the freshness window.

## Design

`HomeLocationStatusController` will own one main-thread expiry callback.

- Every accepted `Location` immediately requests a status-icon refresh.
- The same callback cancels the previous expiry and schedules one refresh just after the
  15-second freshness boundary.
- `stopGps()` cancels the pending expiry callback before clearing GNSS state.
- Repeated fixes replace the existing callback, so there is never more than one pending timer.

The color decision will move to a small pure policy expressed in semantic states rather than
Android color integers. Unit tests will pin the fresh/stale boundary and every GNSS quality.

## Lifecycle And Failure Handling

The expiry callback uses the controller's existing main looper. It checks the activity lifecycle
through the existing `updateStatusIcons()` path. Teardown removes the callback, preventing work
after `stopGps()` or activity destruction.

## Verification

- A stale fix with a cached `LOCKED` quality resolves to waiting.
- A fix at the freshness boundary remains fresh; one millisecond later is stale.
- Fresh `LOCKED`, `WEAK`, `SEARCHING`, and unknown quality preserve their current meanings.
- JVM unit tests and `assembleDebug` pass.

## RDS Scope

RDS remains investigation-only in this change. OEM sources confirm that `IRadio.getPSText(freq)`
is a passive getter. Registering `onRdsPsChanged` requires `IRadio.open()`, which also calls
`MediaCtrl.open()` and may alter audio focus, so the launcher must not use that callback path.
