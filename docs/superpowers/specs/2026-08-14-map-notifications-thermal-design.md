# Map, Notifications, and Thermal Reliability Design

## Purpose

Improve driving stability on Android 9-12 MediaTek AC8257 head units without applying unverified audit recommendations literally. The work addresses confirmed camera feedback races, unsafe inferred-speed spikes, notification cold-start gaps, optimizer/listener races, and delayed thermal protection.

## Global Constraints

- Android 9 / API 28 is the primary target; Android 10-12 must remain compatible.
- Driving information and map continuity take priority over decorative animation.
- No root, shell commands, hidden APIs, or new runtime dependencies.
- Each subsystem is implemented and committed independently with pure JVM policy tests where possible.
- Existing optimizer protection for active-notification packages must not regress.

## 1. Map Camera Stability

### Confirmed Problems

`MapManager` calls `markerMotionController.update()` and immediately checks whether a camera frame ran. A new `ValueAnimator` cannot have rendered synchronously, so a profile transition can trigger `FORCE_CAMERA_UPDATE`, jump to the destination, and then animate backward from the origin.

`MapPositionController` accepts unbounded distance-over-time inference and chooses it over GPS speed. Short sample intervals can therefore produce physically impossible zoom and look-ahead profiles.

Look-ahead reaches 60-150 metres and begins at 5 km/h. The geometry creates a large lateral pivot during curves. The current 0.5 m/s heading threshold also accepts noisy GNSS bearings during slow manoeuvres.

### Rejected Literal Changes

- Do not remove every forced profile update. A profile change still needs a fallback when no marker animation or camera frame will occur.
- Do not place a cadence-dependent EMA inside `MapCameraPolicy.resolve()`; that method is a pure target policy and is called from different paths.
- Do not clamp inferred acceleration only against GPS speed; GPS speed can be missing or delayed.
- Do not cap all motorway look-ahead at 15-20 metres. Preserve useful forward context while reducing the extreme pivot.
- Bearing values outside `[0, 360)` are not the root cause of a full turn because Google Maps normalizes them, but normalized output prevents redundant comparisons.

### Design

Add explicit motion scheduling evidence to the marker update result. `MapManager` treats a scheduled camera-follow animation as handling the profile transition even before its first frame. Forced refresh remains only when no camera frame is pending.

`MapPositionController` bounds inferred speed by a physically plausible per-sample envelope. The envelope uses the best previous effective speed plus a maximum acceleration and a small uncertainty allowance. Invalid or extremely short intervals do not override a valid GPS speed. The policy remains pure and deterministic.

`MapCameraPolicy` keeps continuous interpolation but reduces forward distance to a conservative curve: 0 m at 0-10 km/h, approximately 15 m at 20 km/h, 35 m at 50 km/h, 60 m at 90 km/h, and 80 m at 120 km/h. Zoom quantization is retained initially because it stabilizes profile changes; the camera-frame interpolation already makes target transitions visual rather than instantaneous after the race fix.

Reliable heading uses hysteresis: enter directional heading at 2.5 m/s and retain it down to 1.5 m/s. Below the exit threshold, the last reliable heading remains frozen. Marker frame bearings are normalized with circular angular comparisons.

## 2. Notification Listener Reliability

### Confirmed Problems

`onListenerConnected()` does not process notifications already active before the launcher connected. The dashboard can remain empty until the next navigation update.

The optimizer separately reads `isConnected()` and `getInstance()`, allowing disconnection between calls. Exposing a service instance also couples memory cleanup to service lifecycle details.

Only Google Maps is recognized. Applying the Maps parser to arbitrary configured applications would create false navigation states.

### Design

Replace public service-instance access with an immutable `NotificationListenerSnapshot` held in an atomic reference. It contains `connected` and the active package set. The service remains the single writer. On connection it reads `activeNotifications`, publishes the snapshot, and processes existing supported navigation notifications immediately. Posts and removals update the snapshot by notification key.

The optimizer reads one atomic snapshot. If notification access is required and the snapshot is disconnected, it fails closed. It never assumes an empty package set because of a lifecycle race.

Navigation routing is separated from extraction. Google Maps continues using the existing parser. Waze receives a dedicated parser/adapter with its own tested field mapping. A user-configured package is accepted only when it matches a supported adapter; arbitrary ongoing notifications are ignored.

`onListenerDisconnected()` clears navigation state and publishes a disconnected snapshot, then requests `NotificationListenerService.requestRebind()` using the exact component on API 24+. Rebind is best-effort and must not loop or crash on restrictive OEM firmware.

The exact component grant check is centralized through `NotificationAccessPolicy`, and the obsolete ProGuard rule for the old receiver package is replaced.

## 3. Thermal Protection

### Confirmed Problems

The current defaults are 80/85/78 C and three readings at roughly 30-second intervals, delaying HOT protection for about one minute. Thermal-zone selection returns the first CPU/SoC-like zone instead of the hottest relevant one. The phone-card animated background is not included in HOT suppression.

Most of Gemini's render-budget proposal already exists: normal 30 FPS, warm 20 FPS, HOT pause for radio wave/vinyl/glow/ripple, and a calm map cadence. The normal animated gradient is already substantially below 60 FPS.

### Design

Set WARM/HOT/RECOVER defaults to 70/75/68 C and preserve three consecutive readings. Change the periodic health sample to 10 seconds so sustained HOT activates after about 20 seconds while one-off spikes remain filtered.

Read every valid thermal zone, prefer CPU/SoC/MTK SoC types, and choose the maximum among relevant zones. Only fall back to the maximum valid generic zone when no relevant type exists.

Keep the existing `ThermalRenderBudget` and map calm behavior. HOT suppression additionally pauses the phone animated background and prevents `HomePhoneCardController` from restarting it while HOT. Recovery continues through the existing preference-restoration path.

## Testing and Verification

- Map policy tests cover scheduled-frame gating, acceleration bounds, reduced look-ahead, heading hysteresis, and normalized circular bearing.
- Notification tests cover cold-start synchronization policy, atomic snapshots, post/removal bookkeeping, supported providers, disconnected fail-closed behavior, and rebind lifecycle contracts.
- Thermal tests cover exact thresholds, persistence, hottest relevant zone selection, 10-second scheduling contract, and phone-background HOT suppression.
- Required build evidence: `compileDebugKotlin`, `compileDebugUnitTestKotlin`, and `assembleDebug`.
- Unit test execution is attempted with Android Studio JBR. If the repository-wide Gradle worker bootstrap defect persists before tests start, report it separately and do not treat compilation as a passing test run.
