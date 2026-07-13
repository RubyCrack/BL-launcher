# Settings Activity Delegation Design

## Goal

Reduce `SettingsActivity` while preserving every current layout, preference key, route,
text and user-visible behavior on Android 9 head units.

## Architecture

- `SettingsTabCachePolicy` is a pure LRU key policy with a small fixed capacity.
- `SettingsTabHostController` owns inflated tab views, hosts, active-tab cleanup and styling.
- `SettingsPermissionCoordinator` owns exactly one typed legacy-storage action.
- `SettingsRoute` retains the canonical section/tab contract and gains optional nested state.
- Section controllers own section inflation and tab routing; the Activity remains lifecycle,
  dependency composition and top-level route dispatch.
- Existing feature controllers keep preference and binding behavior. Large controllers are
  split only along existing boundaries, never by moving all code into another god object.

## Lifecycle And Memory

- Cache at most six tab trees. Eviction detaches the host and drops both host/content refs.
- Dynamic Wi-Fi and Health tabs are invalidated when hidden.
- `onDestroy` releases only controllers that were actually initialized.
- The active reactive tab job is cancelled on tab switch, section switch and destroy.

## Permission Contract

Legacy storage permission has one pending action: stop logs, export diagnostics or capture
OEM logcat. A new request replaces no active request, and completion consumes the action once.

## Compatibility

- No XML, preference, request code, Binder, package launch or privileged operation changes.
- Legacy route migration remains supported.
- Visual styling and transition behavior remain unchanged.

## Verification

Pure JVM tests cover LRU ordering, permission consumption and route restoration. Existing
Settings tests remain green, followed by the full unit suite, concurrency guard and debug APK.
