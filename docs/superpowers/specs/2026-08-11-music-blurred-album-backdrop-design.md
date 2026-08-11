# Music Blurred Album Backdrop Design

## Goal

Add an optional blurred album-art background to the Classic and Card music widgets while
preserving glance readability and stable rendering on Android 9 head units.

## User Experience

- The profile-scoped music settings gain a `Gradiente / Carátula` selector.
- `Gradiente` is the default and keeps all current behavior.
- `Carátula` uses the current real album cover as a large, blurred, darkened widget background.
- The feature affects only Classic and Card. Performance keeps its current full-screen gradient.
- Title, artist, progress and controls remain above the background with their current layout,
  sizes and touch targets.
- The previous blurred cover stays visible while the next real cover is pending, matching the
  existing album-art handoff and preventing a music-note flash.
- Radio icons, missing artwork, processing failure and cleared artwork fall back to the current
  gradient presentation.

## Settings Contract

- Add profile key `MUSIC_BACKGROUND_STYLE` with string values `gradient` and `artwork`.
- Default to `gradient` so existing profiles do not change appearance after updating.
- The selector is available only while animated background mode is `Música`.
- Canvas and canvas-intensity controls are visually disabled for `artwork`, but their stored
  values are preserved and become active again when returning to `gradient`.
- Switching profile reloads the selected style through `HomePrefsCache`.

## View Architecture

Classic and Card each add one `ImageView` named `musicAlbumBackdrop` directly behind
`musicAnimatedBackground` and the widget content. It uses `centerCrop`, has no content
description and starts `gone`. `HomeViews` and the existing dashboard binders expose that view.

When a valid processed backdrop is ready, the backdrop becomes visible and
`musicAnimatedBackground` becomes `gone`, avoiding steady-state double overdraw. During fallback,
the backdrop is cleared and hidden before the existing gradient is restored. Performance binds no
backdrop view, making all backdrop operations a no-op there.

## Processing Architecture

`HomeMusicBackdropController` owns backdrop identity, processing job, current result and view
presentation. `HomeAlbumArtController` forwards accepted real artwork, fallback/clear events,
profile/style refresh, pause, destroy and trim-memory callbacks; it does not implement blur logic.

Processing runs once per accepted bitmap identity and generation:

1. Downscale to a small fixed working bitmap before blur.
2. Reuse the existing Android 9 RenderScript blur infrastructure under its synchronization lock.
3. Copy the shared blur output before releasing the lock so the aura and backdrop never share a
   mutable bitmap.
4. Bake modest desaturation and a dark overlay into that private result for stable text contrast.
5. Publish on Main only if the request token, style, artwork and Activity lifecycle are still current.

The displayed result is static. There is no runtime blur, per-frame bitmap work or `onDraw`
allocation. A short crossfade is allowed only when replacing one valid processed backdrop with
another and decorative motion is enabled. Pause/resume and identical state emissions reuse the
current result without restarting processing or transition.

## Palette And Motion

Palette extraction remains active in animated background mode `Música`, even for `artwork`, so
progress, radio wave, optional global tint and LEDs keep their current album-derived colors.
Music Canvas is active only for `gradient`; the static artwork background never runs the
`AnimatedGradientView` animator.

Thermal motion suppression does not remove an already-rendered static backdrop because it has no
ongoing rendering cost. It only suppresses its optional transition. Reverse, pause and Activity
background callbacks continue stopping existing animators and jobs as today.

## Memory And Failure Handling

- Keep at most the currently displayed private backdrop and one temporary transition drawable.
- Cancel stale work on a newer artwork request, fallback, profile switch, pause or destroy.
- On trim memory, cancel processing and release non-displayed cached results; never recycle a
  bitmap that may still be attached to an `ImageView`.
- If RenderScript creation or blur fails, do not show a sharp cover: restore the gradient.
- Do not persist blurred derivatives to disk; the existing album-art snapshot remains the source.

## Verification

Pure JVM tests cover style normalization, availability of Canvas controls, artwork identity
deduplication, stale-result rejection, fallback selection and pause/resume reuse. Contract tests
verify both layouts contain the correctly ordered backdrop view, Performance does not bind one,
the preference is profile-scoped and no real-time blur API is introduced.

Run focused tests, the full debug JVM suite, `compileDebugKotlin`, the concurrency guard and
`git diff --check`. Do not generate an APK; final visual validation remains for the head unit.
