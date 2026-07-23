# Home Startup, Map, and HMI Polish Design

## Objective

Improve the perceived startup speed, degraded map presentation, maintainability,
and glance readability of Home without changing its navigation, dashboard
identity, profile behavior, or visual structure.

Classic is the primary dashboard because it is the default and the user's most
frequent Home experience. Card and Performance only receive shared fixes that
are safe and do not alter their individual layouts.

## Constraints

- Keep Android 9 compatibility and the existing XML/ViewBinding UI.
- Preserve PAPA and RUBEN profile-scoped preferences.
- Preserve Classic, Card, and Performance dashboard selection.
- Do not add a loading screen or block first draw waiting for map, wallpaper, or
  external clients.
- Do not add continuous diagnostic polling.
- Do not add real-time blur, large shadows, stacked translucent overlays, or
  looping decorative animation.
- Keep touch targets at least 48dp; prefer 64dp for frequent driving controls.
- Keep active text at least 14sp and important driving information at least
  20sp.
- Do not generate an APK as part of this work.

## 1. Startup Health Summary

The existing `PerfProbe` startup timeline remains the single source of truth.
A pure policy converts its milestone snapshot into one of three user-facing
states:

- `CORRECTO`: first frame, essentials, and map initialization are complete and
  remain below conservative provisional thresholds.
- `LENTO`: the required milestones are complete but first frame, essentials, or
  map initialization exceeds its threshold.
- `INCOMPLETO`: a required milestone has not been recorded.

The summary is displayed in Advanced > Status as one static row bound when the
screen refreshes. It does not start a timer, sampler, or background worker.
Detailed stage marks and frame metrics remain available in the exported report.

Initial thresholds are intentionally conservative because the target head unit
is not available:

- first frame: 1,500 ms;
- essentials ready: 2,500 ms;
- map initialized: 5,000 ms.

These thresholds classify observations; they do not fail startup or tests.

## 2. Stable Home First Frame

The first frame must use the selected profile, dashboard, theme, day/night mode,
speed visibility, and static performance state before drawing. Decorative
motion, album-derived presentation, needle sweep, LEDs, and uncached wallpaper
decoding remain deferred.

If the active wallpaper is already present in the process cache, Home may apply
it synchronously during shell presentation because this performs no disk IO or
decode. If it is not cached, the deterministic theme background remains visible
until the existing asynchronous decorative wallpaper render completes.

The shell path must not launch coroutines, read image files, initialize Google
Maps, or start external clients.

## 3. Calm Map Degraded States

Home uses three driver-facing states:

- Ready: no overlay.
- Network warning: keep the last map surface visible and show the compact
  `SIN RED` banner.
- Fatal unavailable: cover the unusable map with `MAPA NO DISPONIBLE` and a
  short actionable category, never the compact technical diagnostic string.

Fatal categories are limited to missing configuration, unavailable Google Play
services, and startup failure. Full technical causes remain in Advanced >
Diagnostics.

The fallback view uses an opaque or near-opaque static background, no blur, no
large shadow, and no animation. It is not clickable while driving. Map startup
continues after first frame and retains the existing lifecycle guarantees.

## 4. HomeActivity Responsibility Extraction

Extraction is behavior-preserving and responsibility-based:

- `HomeMapPresentationController` owns map fallback view binding and rendering.
- `HomeStartupOperations` owns composition of Essentials, Secondary,
  Permissions, Decorative, and resume operation lists.
- `HomeShellPresentationController` owns static first-frame presentation and
  optional cached-wallpaper application.

`HomeActivity` remains the lifecycle owner and supplies narrow callbacks for
Android-specific actions. Controllers must not retain the Activity beyond its
lifecycle and must not create independent scopes.

The target is approximately 1,900 lines, but cohesion and behavior preservation
take precedence over an exact line count.

## 5. Conservative Classic HMI Polish

Classic keeps its current layout and component identity. The review targets:

- primary music actions at least 64dp where layout space permits;
- all other interactive Home targets at least 48dp;
- active labels and metadata at least 14sp;
- speed and other primary driving values at least 20sp;
- readable Light and dark-theme contrast;
- removal of avoidable elevation or translucent stacking in static overlays.

Shared map fallback changes apply to Card when it inflates the shared map
content. Performance receives no layout change unless a shared minimum touch or
text rule is violated.

## Verification

- Test policies before implementation and observe the expected failures.
- Run focused tests after each behavior change.
- Run `testDebugUnitTest`, `compileDebugKotlin`, Android Lint, and the existing
  concurrency guard at completion.
- Do not run `assembleDebug`.
- Without the target radio, visual acceptance is limited to static XML review,
  theme-resource review, and available emulator/local rendering. Real startup
  thresholds remain provisional until vehicle measurement.
