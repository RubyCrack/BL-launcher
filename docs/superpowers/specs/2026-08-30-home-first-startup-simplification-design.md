# Home-first startup simplification

## Context

The launcher currently supports a per-profile custom splash image. Both `MainActivity` and
`HomeActivity` can decode that image synchronously during `onCreate`, before the first Home frame.
This is especially costly on Android 9 head units with slow eMMC and competes directly with the
primary product goal: showing an interactive Home as quickly as possible.

The splash also expands Settings and background infrastructure with a picker, preview, prepared
copy, preference keys, bindings, resources, and tests. The feature is no longer considered useful,
so preserving that complexity only to optimize its implementation is not justified.

## Decision

Remove custom splash support completely from active product behavior. Keep the lightweight opaque
window background supplied by the Android theme so cold starts remain visually stable while Home is
inflated. Wallpaper behavior is explicitly out of scope and must remain unchanged.

This phase also hardens the adjacent profile-launch boundary without changing product behavior:
invalid profile identifiers must be rejected before active-profile preferences are written.

## Runtime behavior

- `MainActivity` and `HomeActivity` will not read, decode, or apply a custom splash.
- `HomeActivity` will continue to route public HOME and LAUNCHER intents through
  `ProfileSessionCoordinator` before inflating the dashboard.
- The selected/default profile, current-boot session behavior, internal Home routing, external app
  routing, and auto-launch behavior remain unchanged.
- The theme window background remains responsible for covering the interval before the first Home
  frame; it must not decode user files or perform disk I/O.
- Existing legacy splash preference entries and image files are ignored. They are not deleted or
  migrated during startup, because cleanup must not add work or risk to the Home hot path.

## Settings simplification

The Appearance > Backgrounds destination becomes wallpaper-only:

- Remove the splash subtab, preview, image picker, prepared-image branch, and save callback.
- Open the existing wallpaper UI directly when Backgrounds is selected.
- Keep wallpaper selection, preparation, cache invalidation, preview, and system wallpaper behavior
  unchanged.
- Remove splash-only layouts and generated binding dependencies once no code references them.

`SettingsImageController` will expose wallpaper-specific image processing instead of accepting a
generic `isWallpaper` flag. This makes the remaining behavior explicit and prevents a dead splash
branch from surviving the feature removal.

## Preference and theme cleanup

- Remove active declarations and scope registration for `SPLASH_PATH` and
  `SPLASH_PREPARED_PATH` once all production references are gone.
- Remove `LauncherBackgrounds.applyCustomSplash`; the object remains the single owner of wallpaper
  preparation, caching, and rendering.
- Remove `HomeEntryPresentationPolicy` if it has no responsibility after splash removal.
- Remove the splash-only theme only if no manifest component uses it after the production calls are
  removed. Components must retain an opaque, lightweight launch background.
- Old SharedPreferences values are harmless unknown keys after upgrade and remain untouched.

## Profile boundary hardening

`MainProfileLaunchController.launchProfile` currently writes the requested profile before its input
is independently validated. The implementation will reject unknown profile identifiers before
calling `ProfilePrefsManager.setActiveProfile` or resolving a target package.

Valid `PAPA` and `RUBEN` flows keep their current semantics. An invalid internal intent extra must
return control to the profile selector through an isolated, unit-tested decision; it must never
persist an invalid active profile or launch an unrelated configured package.

No changes will be made to default-profile selection, session confirmation consumption, boot-ID
handling, or automatic music-app launch timing in this phase.

## Startup lifecycle safeguards

The staged startup timings and map release gate remain unchanged. Tests will strengthen these
contracts:

- Cold startup runs each essential operation once.
- A pause/resume before completion restores only the completed stage responsibilities.
- Warm resume uses the existing idempotent refresh path and does not restart the cold sequence.
- Invalid profile requests cannot mutate the active profile.
- Removing splash support leaves no synchronous image-decode call in either Activity startup path.

Only duplication proven unsafe by these tests may be removed. Broader startup-stage redesign and
timing changes require measurements on the head unit and are outside this phase.

## Failure handling

- The launcher always falls back to its static theme background before Home is ready.
- Missing or stale legacy splash files have no runtime effect because they are no longer read.
- Wallpaper decode and preparation retain their existing asynchronous fallback behavior.
- Invalid profile identifiers produce a safe navigation result without changing persisted profile
  state.

## Verification

- Add or update unit and source-contract tests for profile validation, startup lifecycle ordering,
  Settings wiring, preference scope, and absence of splash runtime calls.
- Run targeted tests while implementing, followed by `testDebugUnitTest`, `lintDebug`, and
  `compileDebugKotlin`.
- Do not generate an APK as part of this phase.

## Out of scope

- Measuring cold-start duration on the vehicle.
- Changing map initialization timing or startup-stage delays.
- Changing profile-selection UX, default-profile semantics, or auto-launch behavior.
- Automatically deleting legacy splash files during application startup.
- Redesigning wallpaper presentation.
