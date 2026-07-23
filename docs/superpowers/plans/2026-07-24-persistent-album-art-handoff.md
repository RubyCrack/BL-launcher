# Persistent Album Art Handoff Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Keep a profile- and app-matched album cover visible while slow Android 9 head units wait for current `MediaSession` artwork, without flashing the music-note placeholder.

**Architecture:** Add a bounded disk snapshot store and pure handoff policy under `features/music/artwork`. Make `HomeAlbumArtController` the sole owner of the main artwork view, with generation tokens protecting asynchronous cache reads and the existing crossfade replacing cached artwork when the real bitmap arrives.

**Tech Stack:** Kotlin, Android API 28+, coroutines, `BitmapFactory`, JPEG snapshots, JUnit 4, existing `DispatcherProvider`.

## Global Constraints

- Android 9 (`minSdk 28`) remains the primary runtime target.
- No new dependencies.
- No bitmap decode, scale, compression, or file write on Main.
- Snapshot maximum side is 512 px in `RGB_565`; expiry is 30 days.
- Placeholder grace is 1,500 ms; artwork handoff timeout remains 8,000 ms; crossfade remains 350 ms.
- Native radio artwork behavior remains unchanged.
- Do not generate an APK.

---

### Task 1: Pure snapshot and handoff policy

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/features/music/artwork/AlbumArtSnapshotPolicy.kt`
- Test: `app/src/test/java/com/ruben/launcherruby/features/music/artwork/AlbumArtSnapshotPolicyTest.kt`

**Interfaces:**
- Produces: `AlbumArtSnapshotKey(profileId: String, packageName: String)`.
- Produces: `AlbumArtSnapshotPolicy.isFresh(lastModifiedMs: Long, nowMs: Long): Boolean`.
- Produces: `AlbumArtSnapshotPolicy.accepts(requested, active, realArtworkVersionAtRequest, currentRealArtworkVersion): Boolean`.
- Produces: `AlbumArtSnapshotPolicy.missingArtworkDelay(hasVisibleArtwork: Boolean, isPlaying: Boolean): Long?` (`null` means keep visible artwork while paused).

- [ ] **Step 1: Write failing JVM tests**

Cover normalized key equality, 30-day expiry, rejection after profile/package changes, rejection after real artwork wins, 1.5-second initial grace, 8-second handoff while playing with visible artwork, and no replacement while paused with visible artwork.

```kotlin
@Test fun realArtworkArrivingWhileDiskLoads_rejectsSnapshot() {
    assertFalse(
        AlbumArtSnapshotPolicy.accepts(
            requested = AlbumArtSnapshotKey("RUBEN", "com.spotify.music"),
            active = AlbumArtSnapshotKey("RUBEN", "com.spotify.music"),
            realArtworkVersionAtRequest = 4L,
            currentRealArtworkVersion = 5L
        )
    )
}

@Test fun coldStartWithoutVisibleArtwork_usesShortGrace() {
    assertEquals(1_500L, AlbumArtSnapshotPolicy.missingArtworkDelay(false, true))
}
```

- [ ] **Step 2: Verify RED**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.features.music.artwork.AlbumArtSnapshotPolicyTest`

Expected: compilation failure because `AlbumArtSnapshotPolicy` does not exist.

- [ ] **Step 3: Implement minimal pure policy**

```kotlin
data class AlbumArtSnapshotKey(val profileId: String, val packageName: String) {
    val normalizedProfile = profileId.trim().uppercase()
    val normalizedPackage = packageName.trim().lowercase()
    val isValid get() = normalizedProfile.isNotEmpty() && normalizedPackage.isNotEmpty()

    override fun equals(other: Any?) = other is AlbumArtSnapshotKey &&
        normalizedProfile == other.normalizedProfile &&
        normalizedPackage == other.normalizedPackage

    override fun hashCode() = 31 * normalizedProfile.hashCode() + normalizedPackage.hashCode()
}

object AlbumArtSnapshotPolicy {
    const val INITIAL_PLACEHOLDER_GRACE_MS = 1_500L
    const val HANDOFF_TIMEOUT_MS = 8_000L
    const val MAX_AGE_MS = 30L * 24L * 60L * 60L * 1_000L

    fun isFresh(lastModifiedMs: Long, nowMs: Long) =
        lastModifiedMs > 0L && nowMs >= lastModifiedMs && nowMs - lastModifiedMs <= MAX_AGE_MS

    fun accepts(
        requested: AlbumArtSnapshotKey,
        active: AlbumArtSnapshotKey?,
        realArtworkVersionAtRequest: Long,
        currentRealArtworkVersion: Long
    ) = requested.isValid && requested == active &&
        realArtworkVersionAtRequest == currentRealArtworkVersion

    fun missingArtworkDelay(hasVisibleArtwork: Boolean, isPlaying: Boolean): Long? = when {
        hasVisibleArtwork && !isPlaying -> null
        hasVisibleArtwork -> HANDOFF_TIMEOUT_MS
        else -> INITIAL_PLACEHOLDER_GRACE_MS
    }
}
```

- [ ] **Step 4: Verify GREEN and commit**

Run the focused test and commit as `feat: define album art handoff policy`.

### Task 2: Bounded persistent snapshot store

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/features/music/artwork/AlbumArtSnapshotStore.kt`
- Test: `app/src/test/java/com/ruben/launcherruby/features/music/artwork/AlbumArtSnapshotFilePolicyTest.kt`

**Interfaces:**
- Consumes: `AlbumArtSnapshotKey`, `AlbumArtSnapshotPolicy.isFresh`.
- Produces: `suspend fun read(key: AlbumArtSnapshotKey): Bitmap?`.
- Produces: `suspend fun write(key: AlbumArtSnapshotKey, bitmap: Bitmap): Boolean`.

- [ ] **Step 1: Write failing filename/expiry tests**

Use a pure `AlbumArtSnapshotFilePolicy.fileStem(key)` and verify stable, path-safe, distinct names plus expiration decisions.

```kotlin
@Test fun fileStem_isStableAndPathSafe() {
    val stem = AlbumArtSnapshotFilePolicy.fileStem(
        AlbumArtSnapshotKey("RUBEN", "com.spotify.music")
    )
    assertTrue(stem.matches(Regex("[a-z0-9_-]+")))
    assertEquals(stem, AlbumArtSnapshotFilePolicy.fileStem(
        AlbumArtSnapshotKey("ruben", "COM.SPOTIFY.MUSIC")
    ))
}
```

- [ ] **Step 2: Verify RED**

Run the focused test; expect unresolved `AlbumArtSnapshotFilePolicy`.

- [ ] **Step 3: Implement file policy and store**

Create files under `filesDir/album_art_snapshots`. Use SHA-256 of the normalized package in the filename, decode with `Bitmap.Config.RGB_565`, scale to a maximum side of 512 px, compress JPEG at quality 82 into `.tmp`, then rename to `.jpg`. Perform all public work with `withContext(DispatcherProvider.io)`. Delete invalid/corrupt/expired files and never throw to the caller.

```kotlin
class AlbumArtSnapshotStore(context: Context) {
    private val directory = File(context.applicationContext.filesDir, "album_art_snapshots")

    suspend fun read(key: AlbumArtSnapshotKey): Bitmap? = withContext(DispatcherProvider.io) {
        readBlocking(key)
    }

    suspend fun write(key: AlbumArtSnapshotKey, bitmap: Bitmap): Boolean =
        withContext(DispatcherProvider.io) { writeBlocking(key, bitmap) }
}
```

- [ ] **Step 4: Verify focused tests and compile**

Run both artwork policy test classes and `compileDebugKotlin`. Commit as `feat: persist bounded album art snapshots`.

### Task 3: Integrate race-safe handoff into Home

**Files:**
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/home/music/HomeAlbumArtController.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/ui/home/music/HomeAlbumArtHandoffStateTest.kt`

**Interfaces:**
- Consumes: `AlbumArtSnapshotStore`, `AlbumArtSnapshotPolicy`.
- Produces: `fun onMusicStateChanged(state: MusicManager.MusicState)` on `HomeAlbumArtController`.

- [ ] **Step 1: Write failing state-transition tests**

Add a pure `HomeAlbumArtHandoffState` that increments a real-artwork version, tracks the active key, and rejects stale cache results.

```kotlin
@Test fun packageChange_invalidatesPreviousSnapshotRequest() {
    val state = HomeAlbumArtHandoffState()
    val old = state.activate(AlbumArtSnapshotKey("RUBEN", "com.spotify.music"))
    state.activate(AlbumArtSnapshotKey("RUBEN", "deezer.android.app"))
    assertFalse(state.accepts(old))
}
```

- [ ] **Step 2: Verify RED and implement the pure state holder**

The request token must contain the key and real-artwork version at launch. `onRealArtwork()` increments the version. `accepts(token)` delegates to the policy against the current key/version.

- [ ] **Step 3: Wire source changes and cached loading**

In `HomeActivity.onMusicStateChanged`, call `albumArtController.onMusicStateChanged(state)` after assigning `ultimoEstado`. In the controller, derive the key from `profilePrefs.activeProfile` and `state.paqueteApp`, falling back to `Prefs.Key.MUSICA_PKG_PREF` only while the active package is blank. Cancel the previous read job, clear artwork from another package, and apply a disk result only when its token is still accepted.

- [ ] **Step 4: Wire missing-art delays and persistence**

Replace immediate placeholder application with a job delayed by `AlbumArtSnapshotPolicy.missingArtworkDelay`; a `null` delay keeps visible artwork unchanged while paused. A real bitmap cancels fallback/read jobs, marks the version, renders immediately, and persists only when `esCaratulaParaPalette`, package and profile are valid. Deduplicate writes by key plus bitmap identity/generation. Cancel read/write/fallback jobs in `onDestroy`.

- [ ] **Step 5: Verify focused tests and compile**

Run the three policy/state test classes and `compileDebugKotlin`. Commit as `feat: restore album art during slow handoff`.

### Task 4: Make artwork rendering single-owner across Home layouts

**Files:**
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/home/dashboard/HomeCruisePanelController.kt`
- Modify: `app/src/main/res/layout/activity_home.xml`
- Modify: `app/src/main/res/layout/activity_home_card.xml`
- Test: `app/src/test/java/com/ruben/launcherruby/ui/home/dashboard/HomeAlbumArtLayoutContractTest.kt`

**Interfaces:**
- Consumes: `HomeAlbumArtController` as sole writer to `HomeViews.imgAlbum`.

- [ ] **Step 1: Write failing layout contract tests**

Parse both XML files as text and assert that the `imgAlbum` elements do not contain `android:src="@drawable/ic_music_note"`. Assert that Home's artwork collector no longer invokes `cruisePanel?.onAlbumArt(bitmap)`.

- [ ] **Step 2: Verify RED**

Run `HomeAlbumArtLayoutContractTest`; expect assertions to fail on current XML/callback.

- [ ] **Step 3: Remove eager placeholders and duplicate writer**

Remove `android:src` only from the primary `imgAlbum` in Classic and Card. Keep unrelated dock/mini-player icons. Remove `HomeCruisePanelController.onAlbumArt` and its collector invocation; Performance already maps `views.imgAlbum` to `albumArtCruise`.

- [ ] **Step 4: Verify all checks**

Run:

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest compileDebugKotlin lintDebug
bash scripts/check-concurrency-patterns.sh
git diff --check
```

Expected: all successful, no APK task executed.

- [ ] **Step 5: Commit**

Commit as `fix: avoid transient music artwork placeholder`.

### Task 5: Final review and integration readiness

**Files:**
- Review all files changed by Tasks 1–4.

- [ ] **Step 1: Review against the design**

Confirm profile/package isolation, 30-day expiry, 512 px cap, initial 1.5-second grace, 8-second handoff, 350 ms existing crossfade, radio bypass, generation-token race handling, and single artwork owner.

- [ ] **Step 2: Run final verification from a clean Gradle invocation**

Run the complete unit suite, Kotlin compilation, `lintDebug`, concurrency guard, and `git diff --check`. Do not run `assembleDebug`.

- [ ] **Step 3: Report branch and commits**

Leave `codex/album-art-handoff` ready for merge into `master`, preserving all unrelated local documentation.
