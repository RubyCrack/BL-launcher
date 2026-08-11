# Music Blurred Album Backdrop Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add a profile-scoped blurred album-art background option to Classic and Card music widgets without runtime blur or Android 9 rendering regressions.

**Architecture:** A pure style policy controls settings and Canvas availability. A dedicated `HomeMusicBackdropController` owns request identity, asynchronous static processing and presentation, while `HomeAlbumArtController` forwards accepted artwork and fallback/lifecycle events. Classic and Card add one background `ImageView`; Performance remains unchanged.

**Tech Stack:** Kotlin, Android XML/ViewBinding, RenderScript on API 28, coroutines, JUnit 4.

## Global Constraints

- Minimum target device behavior is Android 9 on low-end PowerVR GE8300 head units.
- Only Classic and Card receive the backdrop; Performance remains unchanged.
- `gradient` remains the default for existing and new profiles.
- Blur runs once per accepted artwork identity off Main; no runtime blur or per-frame bitmap work.
- Repeated states and pause/resume must not restart processing or transitions.
- Keep the previous backdrop while a new real cover is pending; fallback only on explicit artwork clear, radio icon, invalid style or processing failure.
- The processed bitmap must be private and must not share mutable BlurUtils output buffers.
- Keep palette-derived progress, wave, global tint and LED behavior.
- Do not generate an APK.

---

### Task 1: Profile Style And Settings Policy

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/ui/home/music/MusicBackgroundStylePolicy.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/core/prefs/Prefs.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/core/prefs/PrefsScope.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/home/HomePrefsCache.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsMusicController.kt`
- Modify: `app/src/main/res/layout/tab_features_music.xml`
- Test: `app/src/test/java/com/ruben/launcherruby/ui/home/music/MusicBackgroundStylePolicyTest.kt`
- Test: `app/src/test/java/com/ruben/launcherruby/ui/settings/MusicBackgroundSettingsContractTest.kt`

**Interfaces:**
- Produces: `MusicBackgroundStylePolicy.GRADIENT`, `ARTWORK`, `normalize(style)`,
  `isArtworkEnabled(animatedMode, style, hasBackdropView)`, and
  `areCanvasControlsEnabled(animatedMode, style, canvasEnabled)`.
- Produces: `Prefs.Key.MUSIC_BACKGROUND_STYLE` and default `gradient` in profile scope/cache.

- [ ] **Step 1: Write failing pure policy tests**

```kotlin
@Test fun unknownStyleNormalizesToGradient() {
    assertEquals("gradient", MusicBackgroundStylePolicy.normalize("legacy"))
}

@Test fun artworkRequiresMusicModeAndBackdropView() {
    assertTrue(MusicBackgroundStylePolicy.isArtworkEnabled(Prefs.BG_MODE_MUSIC, "artwork", true))
    assertFalse(MusicBackgroundStylePolicy.isArtworkEnabled(Prefs.BG_MODE_THEME, "artwork", true))
    assertFalse(MusicBackgroundStylePolicy.isArtworkEnabled(Prefs.BG_MODE_MUSIC, "artwork", false))
}

@Test fun artworkDisablesCanvasWithoutDeletingItsStoredChoice() {
    assertFalse(MusicBackgroundStylePolicy.areCanvasControlsEnabled(Prefs.BG_MODE_MUSIC, "artwork", true))
    assertTrue(MusicBackgroundStylePolicy.areCanvasControlsEnabled(Prefs.BG_MODE_MUSIC, "gradient", true))
}
```

- [ ] **Step 2: Verify RED**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest \
  --tests com.ruben.launcherruby.ui.home.music.MusicBackgroundStylePolicyTest --console=plain
```

Expected: compilation fails because the policy does not exist.

- [ ] **Step 3: Implement the policy and profile preference**

Use exact persisted values `gradient` and `artwork`. Add
`MUSIC_BACKGROUND_STYLE = "music_background_style"`, default `gradient`, include it in
`PrefsScope.PROFILE_KEYS`, and expose normalized `musicBackgroundStyle` from `HomePrefsCache`.

- [ ] **Step 4: Write the failing Settings contract**

Assert that `tab_features_music.xml` contains `rowMusicBackgroundStyle`,
`btnMusicBackgroundGradient` and `btnMusicBackgroundArtwork`, both options use the shared segment
style, and `SettingsMusicController` reads/writes `Prefs.Key.MUSIC_BACKGROUND_STYLE` through the
policy. Assert the controller does not write `MUSIC_CANVAS_BACKGROUND` when the style changes.

- [ ] **Step 5: Implement Settings wiring**

Place a `Fondo del widget` segmented row immediately after `Fondo Dinámico`. Bind it through a
`configureMusicBackgroundStyle` method. Enable the row only for `BG_MODE_MUSIC`. Update
`updateCanvasAvailability` so Canvas and intensity require the normalized `gradient` style; do
not overwrite stored Canvas values when choosing `artwork`.

- [ ] **Step 6: Run focused tests and commit**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest \
  --tests com.ruben.launcherruby.ui.home.music.MusicBackgroundStylePolicyTest \
  --tests com.ruben.launcherruby.ui.settings.MusicBackgroundSettingsContractTest --console=plain
git diff --check
git add app/src/main/java/com/ruben/launcherruby/core/prefs/Prefs.kt \
  app/src/main/java/com/ruben/launcherruby/core/prefs/PrefsScope.kt \
  app/src/main/java/com/ruben/launcherruby/ui/home/HomePrefsCache.kt \
  app/src/main/java/com/ruben/launcherruby/ui/home/music/MusicBackgroundStylePolicy.kt \
  app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsMusicController.kt \
  app/src/main/res/layout/tab_features_music.xml \
  app/src/test/java/com/ruben/launcherruby/ui/home/music/MusicBackgroundStylePolicyTest.kt \
  app/src/test/java/com/ruben/launcherruby/ui/settings/MusicBackgroundSettingsContractTest.kt
git commit -m "feat: add music backdrop style preference"
```

### Task 2: Classic And Card Backdrop Layers

**Files:**
- Modify: `app/src/main/res/layout/activity_home.xml`
- Modify: `app/src/main/res/layout/activity_home_card.xml`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/home/HomeViews.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/home/dashboard/HomeClassicDashboardController.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/home/dashboard/HomeCardDashboardController.kt`
- Test: `app/src/test/java/com/ruben/launcherruby/ui/home/music/HomeMusicBackdropLayoutContractTest.kt`

**Interfaces:**
- Produces: nullable `HomeViews.musicAlbumBackdrop: ImageView?` bound only in Classic and Card.

- [ ] **Step 1: Write the failing layout/binding contract**

For Classic and Card, extract the music widget/card XML and assert exactly one
`@+id/musicAlbumBackdrop`, `centerCrop`, `gone`, `importantForAccessibility="no"`, and that its
opening tag appears before `musicAnimatedBackground`. Assert Performance contains no
`musicAlbumBackdrop`. Assert both dashboard controllers bind it and the Performance branch sets
`views.musicAlbumBackdrop = null`.

- [ ] **Step 2: Verify RED**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest \
  --tests com.ruben.launcherruby.ui.home.music.HomeMusicBackdropLayoutContractTest --console=plain
```

Expected: assertions fail because no backdrop view exists.

- [ ] **Step 3: Add the two static layers and bindings**

Add a match-parent `ImageView` immediately before each local `musicAnimatedBackground`, with no
source drawable. Add the nullable holder property, bind generated ViewBinding fields in Classic
and Card, and explicitly clear it in Performance initialization.

- [ ] **Step 4: Verify GREEN, compile resources and commit**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest \
  --tests com.ruben.launcherruby.ui.home.music.HomeMusicBackdropLayoutContractTest \
  compileDebugKotlin --console=plain
git diff --check
git add app/src/main/res/layout/activity_home.xml app/src/main/res/layout/activity_home_card.xml \
  app/src/main/java/com/ruben/launcherruby/ui/home/HomeViews.kt \
  app/src/main/java/com/ruben/launcherruby/ui/home/dashboard/HomeClassicDashboardController.kt \
  app/src/main/java/com/ruben/launcherruby/ui/home/dashboard/HomeCardDashboardController.kt \
  app/src/test/java/com/ruben/launcherruby/ui/home/music/HomeMusicBackdropLayoutContractTest.kt
git commit -m "feat: add music backdrop layers"
```

### Task 3: Static Backdrop Processing And State

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/ui/home/music/HomeMusicBackdropState.kt`
- Create: `app/src/main/java/com/ruben/launcherruby/ui/home/music/HomeMusicBackdropController.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/views/BlurUtils.kt`
- Test: `app/src/test/java/com/ruben/launcherruby/ui/home/music/HomeMusicBackdropStateTest.kt`
- Test: `app/src/test/java/com/ruben/launcherruby/ui/home/music/HomeMusicBackdropProcessingContractTest.kt`

**Interfaces:**
- `ArtworkIdentity(bitmapIdentity: Int, generationId: Int)`.
- `HomeMusicBackdropState.begin(identity): RequestToken?`, `complete(token): Boolean`,
  `cancelPending()`, `clear()`, `hasCurrent(identity)`, and `isShowing`.
- `HomeMusicBackdropController.onArtwork(bitmap)`, `onFallback()`, `onStyleOrProfileChanged(bitmap?)`,
  `reapplyPresentation()`, `onPause()`, `onDestroy()`, and `onTrimMemory()`.
- `BlurUtils.createMusicBackdrop(context, original): Bitmap?` returns a private immutable result.

- [ ] **Step 1: Write failing state tests**

```kotlin
@Test fun repeatedCurrentArtworkDoesNotCreateAnotherRequest() {
    val state = HomeMusicBackdropState()
    val token = state.begin(ArtworkIdentity(1, 2))!!
    assertTrue(state.complete(token))
    assertNull(state.begin(ArtworkIdentity(1, 2)))
}

@Test fun staleCompletionIsRejected() {
    val state = HomeMusicBackdropState()
    val old = state.begin(ArtworkIdentity(1, 1))!!
    state.begin(ArtworkIdentity(2, 1))!!
    assertFalse(state.complete(old))
}

@Test fun pauseCancelsPendingButKeepsDisplayedIdentity() {
    val state = HomeMusicBackdropState()
    val shown = state.begin(ArtworkIdentity(1, 1))!!
    state.complete(shown)
    state.begin(ArtworkIdentity(2, 1))!!
    state.cancelPending()
    assertTrue(state.hasCurrent(ArtworkIdentity(1, 1)))
    assertTrue(state.isShowing)
}
```

- [ ] **Step 2: Verify RED, implement minimal state, verify GREEN**

Run the focused state test before and after implementation. The state uses monotonically
increasing request ids and never compares bitmap pixels.

- [ ] **Step 3: Write processing contract tests**

Assert source contracts that processing uses `DispatcherProvider.default`, calls
`BlurUtils.createMusicBackdrop`, publishes with `DispatcherProvider.mainImmediate`, checks the
request token and lifecycle before rendering, and contains no `RenderEffect`, `setRenderEffect`,
or blur call from `onDraw`. Assert `BlurUtils.createMusicBackdrop` copies its output while inside
`synchronized(lock)` and bakes both desaturation and a dark overlay.

- [ ] **Step 4: Implement private static processing**

Refactor the existing synchronized RenderScript path into a private shared helper. Keep
`createGlassmorphismAura` behavior unchanged. `createMusicBackdrop` must create a separate 64x64
ARGB bitmap, draw the blurred shared output through a `ColorMatrixColorFilter` with saturation
`0.72f`, then draw `0x8F000000` over it and return the private bitmap. Return null on failure so
the controller restores the gradient rather than showing a sharp cover.

The controller keeps one job and one displayed result, uses `TransitionDrawable` for a 220 ms
crossfade only when motion is allowed and a previous backdrop exists, and otherwise updates
immediately. Steady state is backdrop visible/gradient gone; fallback is backdrop cleared/gone and
gradient visible unless animated mode is off.

- [ ] **Step 5: Run focused tests, compile and commit**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest \
  --tests com.ruben.launcherruby.ui.home.music.HomeMusicBackdropStateTest \
  --tests com.ruben.launcherruby.ui.home.music.HomeMusicBackdropProcessingContractTest \
  compileDebugKotlin --console=plain
git diff --check
git add app/src/main/java/com/ruben/launcherruby/ui/home/music/HomeMusicBackdropState.kt \
  app/src/main/java/com/ruben/launcherruby/ui/home/music/HomeMusicBackdropController.kt \
  app/src/main/java/com/ruben/launcherruby/ui/views/BlurUtils.kt \
  app/src/test/java/com/ruben/launcherruby/ui/home/music/HomeMusicBackdropStateTest.kt \
  app/src/test/java/com/ruben/launcherruby/ui/home/music/HomeMusicBackdropProcessingContractTest.kt
git commit -m "feat: process static music backdrops"
```

### Task 4: Album Art Lifecycle Integration

**Files:**
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/home/music/HomeAlbumArtController.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt`
- Test: `app/src/test/java/com/ruben/launcherruby/ui/home/music/HomeMusicBackdropIntegrationContractTest.kt`

**Interfaces:**
- Consumes the controller and style/cache/view interfaces from Tasks 1-3.
- Produces one backdrop update for accepted real artwork and explicit fallback for radio/clear.

- [ ] **Step 1: Write the failing integration contract**

Assert `HomeAlbumArtController` owns a `HomeMusicBackdropController`, calls `onArtwork(bitmap)`
only from accepted artwork processing, and calls `onFallback()` from radio icon, placeholder and
visible-art clear paths. Assert pause/destroy/trim/profile callbacks delegate. Assert
`isMusicCanvasActivo` requires normalized `gradient`. Assert palette completion calls
`reapplyPresentation()` after setting colors, preventing the asynchronous palette result from
showing the gradient over a ready backdrop.

- [ ] **Step 2: Verify RED**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest \
  --tests com.ruben.launcherruby.ui.home.music.HomeMusicBackdropIntegrationContractTest --console=plain
```

Expected: integration assertions fail.

- [ ] **Step 3: Wire lifecycle and presentation**

Construct the backdrop controller inside `HomeAlbumArtController` with the existing scope,
`HomeViews`, normalized cached style, animated mode, Activity liveness and decorative-motion
providers. Forward real artwork after handoff acceptance; do not trigger it from repeated replay
publications. Keep the current backdrop while a replacement publication has no real artwork.
Explicit fallback paths clear it. On profile/style refresh, process the current real artwork or
fall back. Reapply presentation after theme and palette visibility writes.

Update `HomeActivity.isMusicCanvasActivo` indirectly through the album controller only; add no new
Activity-owned bitmap/job state.

- [ ] **Step 4: Run music tests and full non-APK verification**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest \
  --tests 'com.ruben.launcherruby.ui.home.music.*' compileDebugKotlin --console=plain
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --console=plain
./scripts/check-concurrency-patterns.sh
git diff --check
```

Expected: focused and full JVM suites pass, Kotlin compiles, guard passes and diff check is empty.

- [ ] **Step 5: Commit the integration**

```bash
git add app/src/main/java/com/ruben/launcherruby/ui/home/music/HomeAlbumArtController.kt \
  app/src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt \
  app/src/test/java/com/ruben/launcherruby/ui/home/music/HomeMusicBackdropIntegrationContractTest.kt
git commit -m "feat: integrate blurred music backdrop"
```
