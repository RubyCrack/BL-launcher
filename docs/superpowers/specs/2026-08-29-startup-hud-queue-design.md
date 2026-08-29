# Startup HUD Queue Design

## Goal

Show startup health warnings, including `Torque no instalado`, using the launcher HUD when Home becomes visible instead of immediately falling back to an Android Toast.

## Scope

Only startup-health warnings opt into this behavior. Existing generic `AlertUtils.show` calls from services, export workers, CAN logging, or background callbacks retain their native Toast fallback when no Activity is visible.

## Behavior

`HomeStartupHealthController` uses a new explicit startup-alert entry point rather than the generic fallback path. If a resumed Activity is available, the alert appears immediately through `InAppAlertManager`. Otherwise the manager stores one pending startup alert and delivers it on the next `onActivityResumed`.

The pending alert expires after a short bounded interval. A newer startup alert replaces an older one according to existing priority rules. If no Activity resumes before expiry, it is silently dropped: startup telemetry health is non-critical and remains available in `Avanzado > Estado`; it must not surface late as a system Toast.

No `Activity` or `View` is retained. The pending state contains only immutable message, icon, priority, and an expiration runnable. It is cleared on delivery, expiry, and application lifecycle replacement.

## Testing

Unit contracts verify that startup health calls the startup HUD entry point, ordinary alerts keep the native Toast fallback, pending startup alerts are delivered from `onActivityResumed`, and expiry clears pending state without a Toast. Run targeted tests, full unit tests, Lint, and Kotlin compilation without generating an APK.

