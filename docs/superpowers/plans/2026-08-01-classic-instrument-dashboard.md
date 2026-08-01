# Classic Instrument Dashboard Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Replace the existing map-based Classic dashboard with the approved dark instrument dashboard while preserving Card, Performance, profiles, music, calls, weather and OEM telemetry behavior.

**Architecture:** Keep the persisted dashboard key `classic`, but move Classic-only binding and rendering into `HomeClassicDashboardController`. Add focused, testable units for speed presentation, media volume and connectivity; `HomeActivity` only forwards lifecycle and existing normalized state. `HomeMapSurfacePolicy` will initialize Google Maps only for Card.

**Tech Stack:** Kotlin, Android Views/XML, ViewBinding, Material Components, coroutines/StateFlow, `AudioManager`, `WifiManager`, `LocationManager`, JUnit 4, Android API 28 minimum.

## Global Constraints

- Preserve Android 9 / API 28 compatibility and do not add dependencies.
- Support 1024x600 and 1280x720 landscape displays.
- Keep touch targets at least 48dp; dock and frequent controls target 56dp or more.
- Use a fixed dark base; selected themes affect accents and the music gradient only.
- Do not add blur, continuous shadows, per-frame allocations or map initialization to Classic.
- Do not change Card, Performance or Settings behavior.
- Keep the mute gesture and music queue out of scope.
- Preserve existing PAPA/RUBEN profile preference isolation.

---

### Task 1: Make Classic a Map-Free Surface

**Files:**
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/home/map/HomeMapSurfacePolicy.kt`
- Modify: `app/src/test/java/com/ruben/launcherruby/ui/home/map/HomeMapSurfacePolicyTest.kt`

**Interfaces:**
- Consumes: dashboard preference values `classic`, `card`, `performance`, unknown and null.
- Produces: `HomeMapSurfacePolicy.requiresMap(dashboardType: String?): Boolean`, true only for `card`.

- [ ] **Step 1: Replace the map policy test with the approved contract**

```kotlin
@Test
fun onlyCardRequiresMap() {
    assertFalse(HomeMapSurfacePolicy.requiresMap("classic"))
    assertTrue(HomeMapSurfacePolicy.requiresMap("card"))
    assertFalse(HomeMapSurfacePolicy.requiresMap("performance"))
    assertFalse(HomeMapSurfacePolicy.requiresMap("unknown"))
    assertFalse(HomeMapSurfacePolicy.requiresMap(null))
}
```

- [ ] **Step 2: Run the focused test and verify it fails on Classic**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.ui.home.map.HomeMapSurfacePolicyTest`

Expected: FAIL because the current policy returns true for every value except `performance`.

- [ ] **Step 3: Restrict map initialization to Card**

```kotlin
internal object HomeMapSurfacePolicy {
    fun requiresMap(dashboardType: String?): Boolean = dashboardType == "card"
}
```

- [ ] **Step 4: Re-run the focused test**

Expected: PASS.

- [ ] **Step 5: Commit the policy change**

```bash
git add app/src/main/java/com/ruben/launcherruby/ui/home/map/HomeMapSurfacePolicy.kt app/src/test/java/com/ruben/launcherruby/ui/home/map/HomeMapSurfacePolicyTest.kt
git commit -m "feat: skip map startup for classic dashboard"
```

---

### Task 2: Add Pure Classic Presentation Models

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/ui/home/dashboard/ClassicSpeedometerState.kt`
- Create: `app/src/main/java/com/ruben/launcherruby/ui/home/dashboard/ClassicConnectivityState.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/ui/home/dashboard/ClassicSpeedometerStateTest.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/ui/home/dashboard/ClassicConnectivityStateTest.kt`

**Interfaces:**
- Produces: `ClassicSpeedometerState.from(speedKmh: Int?): ClassicSpeedometerState` with `displayText`, `needleSpeedKmh` and `needleFraction`.
- Produces: `ClassicSignalLevel`, `ClassicConnectionRow`, `ClassicConnectivityState`, and pure Wi-Fi/GPS classification helpers.

- [ ] **Step 1: Write failing speedometer tests**

```kotlin
@Test fun missingSpeedUsesNeutralState() {
    assertEquals(ClassicSpeedometerState("--", 0, 0f), ClassicSpeedometerState.from(null))
}

@Test fun analogNeedleClampsButDigitalValueDoesNot() {
    val state = ClassicSpeedometerState.from(214)
    assertEquals("214", state.displayText)
    assertEquals(180, state.needleSpeedKmh)
    assertEquals(1f, state.needleFraction)
}
```

- [ ] **Step 2: Write failing connectivity classification tests**

```kotlin
@Test fun wifiRssiMapsToGlanceableLevels() {
    assertEquals(ClassicSignalLevel.EXCELLENT, ClassicConnectivityState.wifiLevel(-48))
    assertEquals(ClassicSignalLevel.GOOD, ClassicConnectivityState.wifiLevel(-62))
    assertEquals(ClassicSignalLevel.WEAK, ClassicConnectivityState.wifiLevel(-78))
    assertEquals(ClassicSignalLevel.NONE, ClassicConnectivityState.wifiLevel(null))
}

@Test fun gpsQualityIncludesFixAndAccuracy() {
    assertEquals("Sin fix", ClassicConnectivityState.gpsLabel(null, null))
    assertEquals("Debil", ClassicConnectivityState.gpsLabel(GnssFixQuality.WEAK, 42f))
    assertEquals("Buena", ClassicConnectivityState.gpsLabel(GnssFixQuality.LOCKED, 24f))
    assertEquals("Excelente", ClassicConnectivityState.gpsLabel(GnssFixQuality.LOCKED, 6f))
}
```

- [ ] **Step 3: Run both tests and verify missing types fail compilation**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.ui.home.dashboard.Classic*StateTest'`

Expected: FAIL with unresolved Classic presentation types.

- [ ] **Step 4: Implement immutable states and classifiers**

Use `0..180` for the analog range. Wi-Fi thresholds are `>= -55` excellent, `>= -67` good, otherwise weak when connected. GPS is `Sin fix` for null/searching, `Debil` for weak, and locked is `Excelente` at accuracy <=10m or `Buena` otherwise. Every row carries primary text, secondary text and signal level so rendering never depends on color alone.

```kotlin
data class ClassicSpeedometerState(
    val displayText: String,
    val needleSpeedKmh: Int,
    val needleFraction: Float
) {
    companion object {
        fun from(speedKmh: Int?): ClassicSpeedometerState {
            if (speedKmh == null || speedKmh < 0) return ClassicSpeedometerState("--", 0, 0f)
            val needle = speedKmh.coerceAtMost(180)
            return ClassicSpeedometerState(speedKmh.toString(), needle, needle / 180f)
        }
    }
}

enum class ClassicSignalLevel { NONE, WEAK, GOOD, EXCELLENT }

data class ClassicConnectionRow(
    val title: String,
    val detail: String,
    val level: ClassicSignalLevel
)

data class ClassicConnectivityState(
    val bluetooth: ClassicConnectionRow,
    val wifi: ClassicConnectionRow,
    val gps: ClassicConnectionRow
) {
    companion object {
        fun wifiLevel(rssi: Int?): ClassicSignalLevel = when {
            rssi == null -> ClassicSignalLevel.NONE
            rssi >= -55 -> ClassicSignalLevel.EXCELLENT
            rssi >= -67 -> ClassicSignalLevel.GOOD
            else -> ClassicSignalLevel.WEAK
        }

        fun gpsLabel(quality: GnssFixQuality?, accuracyM: Float?): String = when (quality) {
            null, GnssFixQuality.SEARCHING -> "Sin fix"
            GnssFixQuality.WEAK -> "Debil"
            GnssFixQuality.LOCKED -> if (accuracyM != null && accuracyM <= 10f) "Excelente" else "Buena"
        }
    }
}
```

- [ ] **Step 5: Re-run both tests**

Expected: PASS.

- [ ] **Step 6: Commit the pure models**

```bash
git add app/src/main/java/com/ruben/launcherruby/ui/home/dashboard/ClassicSpeedometerState.kt app/src/main/java/com/ruben/launcherruby/ui/home/dashboard/ClassicConnectivityState.kt app/src/test/java/com/ruben/launcherruby/ui/home/dashboard/ClassicSpeedometerStateTest.kt app/src/test/java/com/ruben/launcherruby/ui/home/dashboard/ClassicConnectivityStateTest.kt
git commit -m "feat: model classic instrument states"
```

---

### Task 3: Add the Low-Allocation Speedometer View

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/ui/views/ClassicSpeedometerView.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/ui/home/dashboard/ClassicSpeedometerViewContractTest.kt`

**Interfaces:**
- Consumes: `ClassicSpeedometerState` through `setSpeed(speedKmh: Int?)`.
- Produces: a custom View that draws the 0-180 arc, ticks, needle, digital value and `km/h` label.

- [ ] **Step 1: Write a source contract test for the hot path**

The test reads `ClassicSpeedometerView.kt`, asserts the class exists, asserts `setSpeed(speedKmh: Int?)`, and rejects `Paint(`, `Path(`, `RectF(` or `String.format(` inside the `onDraw` body. It also checks the view exposes no looping animator.

```kotlin
class ClassicSpeedometerViewContractTest {
    private val source = File(
        "src/main/java/com/ruben/launcherruby/ui/views/ClassicSpeedometerView.kt"
    ).readText()

    @Test fun drawPathReusesAllocatedObjects() {
        val onDraw = source.substringAfter("override fun onDraw")
            .substringBefore("override fun onSizeChanged")
        listOf("Paint(", "Path(", "RectF(", "String.format(").forEach {
            assertFalse("onDraw allocates $it", onDraw.contains(it))
        }
        assertTrue(source.contains("fun setSpeed(speedKmh: Int?)"))
        assertFalse(source.contains("ValueAnimator.INFINITE"))
    }
}
```

- [ ] **Step 2: Run the contract test and verify the missing file fails**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.ui.home.dashboard.ClassicSpeedometerViewContractTest`

Expected: FAIL because the view does not exist.

- [ ] **Step 3: Implement `ClassicSpeedometerView`**

Create all `Paint`, `Path` and `RectF` instances as fields. Recompute geometry in `onSizeChanged`; draw a 180-degree lower arc matching the reference, major labels at 0/90/180, minor ticks, a theme-accent needle and centered digital text. Cache the last `ClassicSpeedometerState` and call `invalidate()` only when it changes. Respect `isInEditMode` with speed 56 for XML preview.

```kotlin
class ClassicSpeedometerView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {
    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val needlePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val arcBounds = RectF()
    private val needlePath = Path()
    private var state = ClassicSpeedometerState.from(null)

    fun setSpeed(speedKmh: Int?) {
        val next = ClassicSpeedometerState.from(speedKmh)
        if (next == state) return
        state = next
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        // Cache center, radius, arc bounds and text baselines here.
    }

    override fun onDraw(canvas: Canvas) {
        // Draw cached arc/ticks, rotate to state.needleFraction, then draw cached text.
    }
}
```

- [ ] **Step 4: Run the contract and compile Kotlin**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.ui.home.dashboard.ClassicSpeedometerViewContractTest compileDebugKotlin`

Expected: PASS.

- [ ] **Step 5: Commit the view**

```bash
git add app/src/main/java/com/ruben/launcherruby/ui/views/ClassicSpeedometerView.kt app/src/test/java/com/ruben/launcherruby/ui/home/dashboard/ClassicSpeedometerViewContractTest.kt
git commit -m "feat: add classic speedometer view"
```

---

### Task 4: Implement Media Volume Synchronization

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/ui/home/dashboard/MediaVolumeState.kt`
- Create: `app/src/main/java/com/ruben/launcherruby/ui/home/dashboard/HomeMediaVolumeController.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/ui/home/dashboard/MediaVolumeStateTest.kt`

**Interfaces:**
- Produces: `MediaVolumeState.normalize(current: Int, maximum: Int): MediaVolumeState`.
- Produces: `HomeMediaVolumeController.start()`, `refresh()`, `stop()`, `release()`.
- Consumes: a `SeekBar`, decrease button, increase button and `AudioManager.STREAM_MUSIC`.

- [ ] **Step 1: Write failing boundary tests**

```kotlin
@Test fun normalizesInvalidAndOutOfRangeValues() {
    assertEquals(MediaVolumeState(0, 1, 0), MediaVolumeState.normalize(-2, 0))
    assertEquals(MediaVolumeState(15, 15, 100), MediaVolumeState.normalize(99, 15))
}

@Test fun percentageRoundsWithinZeroToOneHundred() {
    assertEquals(47, MediaVolumeState.normalize(7, 15).percent)
}
```

- [ ] **Step 2: Run the test and verify it fails**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.ui.home.dashboard.MediaVolumeStateTest`

Expected: FAIL with unresolved `MediaVolumeState`.

- [ ] **Step 3: Implement the pure state and Android controller**

The controller reads the stream maximum/current values, configures the `SeekBar` with the real maximum, and only calls `setStreamVolume()` for user-originated progress changes. Buttons call `adjustStreamVolume(ADJUST_LOWER/ADJUST_RAISE, 0)`. Register a receiver for `android.media.VOLUME_CHANGED_ACTION` while started and always call `refresh()` from `start()` and Home `onResume`; unregister defensively in `stop()`/`release()`. Do not implement mute.

```kotlin
data class MediaVolumeState(val current: Int, val maximum: Int, val percent: Int) {
    companion object {
        fun normalize(current: Int, maximum: Int): MediaVolumeState {
            val safeMax = maximum.coerceAtLeast(1)
            val safeCurrent = current.coerceIn(0, safeMax)
            return MediaVolumeState(safeCurrent, safeMax, (safeCurrent * 100f / safeMax).roundToInt())
        }
    }
}

class HomeMediaVolumeController(
    context: Context,
    private val seekBar: SeekBar,
    private val decrease: View,
    private val increase: View
) {
    fun start()
    fun refresh()
    fun stop()
    fun release()
}
```

- [ ] **Step 4: Run the state test and compile Kotlin**

Expected: PASS with no Android 9 API errors.

- [ ] **Step 5: Commit volume support**

```bash
git add app/src/main/java/com/ruben/launcherruby/ui/home/dashboard/MediaVolumeState.kt app/src/main/java/com/ruben/launcherruby/ui/home/dashboard/HomeMediaVolumeController.kt app/src/test/java/com/ruben/launcherruby/ui/home/dashboard/MediaVolumeStateTest.kt
git commit -m "feat: control classic media volume"
```

---

### Task 5: Publish and Render Connectivity Snapshots

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/features/maps/location/GnssSignalSnapshot.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/home/map/HomeLocationStatusController.kt`
- Create: `app/src/main/java/com/ruben/launcherruby/ui/home/dashboard/HomeClassicConnectivityController.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/ui/home/map/HomeLocationStatusControllerContractTest.kt`

**Interfaces:**
- Produces: `GnssSignalSnapshot(quality, satellitesUsedInFix, maxCn0DbHz)`.
- Extends `HomeLocationStatusController` with `updateGnssSignal: (GnssSignalSnapshot) -> Unit` while preserving `updateGnssQuality` for map fusion.
- Produces: `HomeClassicConnectivityController.start()`, `onGnssSignal(snapshot)`, `refresh()`, `stop()`.

- [ ] **Step 1: Write the GNSS callback contract test**

Assert the location controller publishes satellites and maximum C/N0 through `GnssSignalSnapshot`, clears it in `stopGps()`, and still invokes `updateGnssQuality` so map fusion behavior remains intact.

```kotlin
@Test fun controllerPublishesTypedGnssSignalWithoutReplacingFusionCallback() {
    val source = File(
        "src/main/java/com/ruben/launcherruby/ui/home/map/HomeLocationStatusController.kt"
    ).readText()
    assertTrue(source.contains("updateGnssSignal: (GnssSignalSnapshot) -> Unit"))
    assertTrue(source.contains("GnssSignalSnapshot(nuevaCalidad, usados, cn0Max)"))
    assertTrue(source.contains("updateGnssQuality(nuevaCalidad)"))
    assertTrue(source.contains("updateGnssSignal(GnssSignalSnapshot())"))
}
```

- [ ] **Step 2: Run the contract and verify it fails**

Expected: FAIL because the snapshot callback does not exist.

- [ ] **Step 3: Publish typed GNSS signal data**

In `SafeGnssStatusCallback`, build one snapshot after the existing single satellite loop. Deliver it only when changed, then call both callbacks. On stop, publish `GnssSignalSnapshot()` and quality null.

```kotlin
data class GnssSignalSnapshot(
    val quality: GnssFixQuality? = null,
    val satellitesUsedInFix: Int = 0,
    val maxCn0DbHz: Float = 0f
)

// HomeLocationStatusController constructor addition:
private val updateGnssSignal: (GnssSignalSnapshot) -> Unit = {}

// SafeGnssStatusCallback after its existing satellite loop:
val snapshot = GnssSignalSnapshot(nuevaCalidad, usados, cn0Max)
controller.updateGnssQuality(nuevaCalidad)
controller.updateGnssSignal(snapshot)
```

- [ ] **Step 4: Implement `HomeClassicConnectivityController`**

Sample Android connectivity off the draw path at start and every 3 seconds while visible. Use `WifiManager.connectionInfo` for SSID/RSSI, Bluetooth adapter/profile state plus `JancarBluetoothClient.snapshot` for the linked device label when available, and `LauncherEventBus.health.lastGpsAccuracyM` plus the latest GNSS snapshot for GPS detail. Convert raw values through `ClassicConnectivityState`; update TextViews/ImageViews only when each row changes. Catch permission and OEM failures and render a neutral state.

- [ ] **Step 5: Run focused connectivity tests and compile Kotlin**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.ui.home.dashboard.ClassicConnectivityStateTest' --tests com.ruben.launcherruby.ui.home.map.HomeLocationStatusControllerContractTest compileDebugKotlin`

Expected: PASS.

- [ ] **Step 6: Commit connectivity support**

```bash
git add app/src/main/java/com/ruben/launcherruby/features/maps/location/GnssSignalSnapshot.kt app/src/main/java/com/ruben/launcherruby/ui/home/map/HomeLocationStatusController.kt app/src/main/java/com/ruben/launcherruby/ui/home/dashboard/HomeClassicConnectivityController.kt app/src/test/java/com/ruben/launcherruby/ui/home/map/HomeLocationStatusControllerContractTest.kt
git commit -m "feat: expose classic connectivity quality"
```

---

### Task 6: Replace the Classic XML Surface

**Files:**
- Replace: `app/src/main/res/layout/activity_home.xml`
- Create: `app/src/main/res/layout/layout_classic_vertical_dock.xml`
- Create: `app/src/main/res/drawable/bg_classic_main_surface.xml`
- Create: `app/src/main/res/drawable/bg_classic_dock_rail.xml`
- Create: `app/src/main/res/drawable/bg_classic_card.xml`
- Create: `app/src/main/res/drawable/bg_classic_dock_button.xml`
- Create: `app/src/main/res/drawable/bg_classic_volume_track.xml`
- Modify: `app/src/main/res/values/colors.xml`
- Modify: `app/src/main/res/values/dimens.xml`
- Modify: `app/src/test/java/com/ruben/launcherruby/ui/home/dashboard/HomeClassicLayoutContractTest.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/ui/home/dashboard/HomeClassicBindingContractTest.kt`

**Interfaces:**
- Produces: `ActivityHomeBinding` with common music/call/dock IDs plus Classic speed, volume, weather and connectivity IDs.
- Consumes: `ClassicSpeedometerView`, `AnimatedGradientView`, existing music progress views and existing icons.

- [ ] **Step 1: Rewrite XML contracts before the layout**

Assert `activity_home.xml` contains `classicMainSurface`, `classicMusicCard`, `classicSpeedometer`, `classicVolumeSeek`, `classicWeatherCard`, `classicConnectivityCard`, all three connection rows, `musicAnimatedBackground`, common music/call IDs and an included `classicVerticalDock`. Assert it contains neither `ViewStub`, `MapView`, `stub_map_content`, map zoom/search IDs nor map overlays. Check all dock/music/volume controls are at least 48dp and active text at least 14sp.

```kotlin
@Test fun classicUsesInstrumentGridWithoutMapSurface() {
    val layout = File("src/main/res/layout/activity_home.xml").readText()
    listOf(
        "classicMainSurface", "classicMusicCard", "classicSpeedometer",
        "classicVolumeSeek", "classicWeatherCard", "classicConnectivityCard",
        "rowBluetooth", "rowWifi", "rowGps", "musicAnimatedBackground"
    ).forEach { assertTrue("Missing $it", layout.contains("@+id/$it")) }
    listOf("ViewStub", "MapView", "stub_map_content", "btnZoomIn", "btnBuscar")
        .forEach { assertFalse("Classic still contains $it", layout.contains(it)) }
}

@Test fun classicKeepsCommonMusicAndPhoneBindingIds() {
    val layout = File("src/main/res/layout/activity_home.xml").readText()
    listOf(
        "imgAlbum", "txtSongName", "txtArtistAndAlbum", "imgAppActual",
        "btnPrev", "btnPlayPause", "btnNext", "btnShuffle", "btnRepeat",
        "musicProgress", "musicProgressBlock", "musicProgressRing",
        "musicProgressTouch", "phoneWidget", "phoneAnimatedBackground"
    ).forEach { assertTrue("Missing common binding $it", layout.contains("@+id/$it")) }
}
```

- [ ] **Step 2: Run both Classic layout contracts and verify they fail**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.ui.home.dashboard.HomeClassic*ContractTest'`

Expected: FAIL against the old map layout.

- [ ] **Step 3: Build the vertical dock include**

Use the existing IDs `btnNav`, `btnMusic`, `btnPhone`, `btnWeb`, `btnSettings`, `btnHome`, `btnApps` in the approved order. Keep the rocket icon/content description for `btnHome`. Use 56dp circular buttons and reduce only vertical gaps for 1024x600.

- [ ] **Step 4: Replace `activity_home.xml` with a shallow ConstraintLayout**

Use a black root; left dock rail; rounded charcoal main surface; clock header; 50/50 top row; full-width volume strip; 50/50 bottom row. Reuse common IDs expected by `HomeViews` and `HomeMusicUiController`: album, title/artist, source icon, progress line/block/ring/touch, previous/play/next/shuffle/repeat, phone card and thermal warning. Add `tools:` preview data matching the reference. The music gradient is clipped by the card without real-time blur.

- [ ] **Step 5: Add tokenized dark surfaces and dimensions**

Create colors `classic_root`, `classic_surface`, `classic_card`,
`classic_card_alt`, `classic_text_primary`, `classic_text_secondary` and
`classic_track_inactive`. Create dimensions `classic_dock_width` (88dp),
`classic_dock_button` (56dp), `classic_surface_radius` (28dp),
`classic_card_radius` (22dp), `classic_gap` (12dp) and
`classic_screen_margin` (12dp). Do not change existing theme tokens used by
Card or Performance.

- [ ] **Step 6: Run layout contracts and compile resources**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.ui.home.dashboard.HomeClassic*ContractTest' assembleDebug`

Expected: PASS and ViewBinding generation succeeds.

- [ ] **Step 7: Commit the visual surface**

```bash
git add app/src/main/res/layout/activity_home.xml app/src/main/res/layout/layout_classic_vertical_dock.xml app/src/main/res/drawable/bg_classic_main_surface.xml app/src/main/res/drawable/bg_classic_dock_rail.xml app/src/main/res/drawable/bg_classic_card.xml app/src/main/res/drawable/bg_classic_dock_button.xml app/src/main/res/drawable/bg_classic_volume_track.xml app/src/main/res/values/colors.xml app/src/main/res/values/dimens.xml app/src/test/java/com/ruben/launcherruby/ui/home/dashboard/HomeClassicLayoutContractTest.kt app/src/test/java/com/ruben/launcherruby/ui/home/dashboard/HomeClassicBindingContractTest.kt
git commit -m "feat: replace classic with instrument dashboard"
```

---

### Task 7: Bind Classic Through a Dedicated Controller

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/ui/home/dashboard/HomeClassicDashboardController.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/home/HomeViews.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/ui/home/dashboard/HomeClassicDashboardControllerContractTest.kt`

**Interfaces:**
- Produces: `bindShell()`, `renderSpeed(speedKmh: Int?)`, `renderWeather(state: WeatherUiState)`, `start()`, `resume()`, `pause()`, `destroy()`.
- Consumes: `ActivityHomeBinding`, `HomeViews`, `HomeMediaVolumeController` and `HomeClassicConnectivityController`.

- [ ] **Step 1: Write the Activity/controller ownership contract**

Assert the Classic branch constructs `HomeClassicDashboardController(...).also { it.bindShell() }`; map IDs are absent; Classic speed/weather writes call the controller; lifecycle methods delegate start/resume/pause/destroy; direct `classicUi?.txtRpm` and `cardRpmMap` writes no longer exist.

```kotlin
@Test fun activityDelegatesClassicOwnership() {
    val source = File(
        "src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt"
    ).readText()
    assertTrue(source.contains("HomeClassicDashboardController("))
    assertTrue(source.contains("classicDashboard?.renderSpeed("))
    assertTrue(source.contains("classicDashboard?.renderWeather("))
    listOf("start()", "resume()", "pause()", "destroy()").forEach {
        assertTrue(source.contains("classicDashboard?.$it"))
    }
    assertFalse(source.contains("classicUi?.txtRpm"))
    assertFalse(source.contains("classicUi?.cardRpmMap"))
}
```

- [ ] **Step 2: Run the ownership contract and verify it fails**

Expected: FAIL because Classic binding is still inline in `HomeActivity`.

- [ ] **Step 3: Implement `HomeClassicDashboardController.bindShell()`**

Populate every common `HomeViews` reference required by music, album art, phone card, thermal state and dock. Bind volume and connectivity views internally. Set weather-card click to request a forced refresh through a constructor callback. Keep `backgroundGradient` null because the dashboard base is fixed dark; expose `musicAnimatedBackground` as `views.animatedBackground`.

```kotlin
class HomeClassicDashboardController(
    private val binding: ActivityHomeBinding,
    private val views: HomeViews,
    private val volumeController: HomeMediaVolumeController,
    private val connectivityController: HomeClassicConnectivityController,
    private val onWeatherRefresh: () -> Unit
) {
    fun bindShell()
    fun renderSpeed(speedKmh: Int?) = binding.classicSpeedometer.setSpeed(speedKmh)
    fun renderWeather(state: WeatherUiState)
    fun onGnssSignal(snapshot: GnssSignalSnapshot) = connectivityController.onGnssSignal(snapshot)
    fun start()
    fun resume()
    fun pause()
    fun destroy()
}
```

- [ ] **Step 4: Route speed and weather through the controller**

The existing GPS text callback calls `classicDashboard?.renderSpeed(speedText.toIntOrNull())` and still updates Card/Performance text where applicable. Telemetry speed uses the same normalized `TelemetryUiState.speed`; GPS remains fallback when CAN/OBD is unavailable. `onWeatherUiStateChanged` delegates Classic rendering without creating another weather source.

- [ ] **Step 5: Wire lifecycle and GNSS signal delivery**

Start/resume volume and connectivity after views bind; pause/stop callbacks before `super.onPause()` teardown; release in `onDestroy()`. Extend the existing `HomeLocationStatusController` construction with `updateGnssSignal = { classicDashboard?.onGnssSignal(it) }`. Do not change map fusion delivery.

- [ ] **Step 6: Preserve music and call behavior**

Map shuffle/repeat/source/time/progress IDs into `HomeViews`, ensure `HomePhoneCardController` receives the Classic phone views, and keep existing theme/album-art animation gating. Remove only map-only Classic listeners from `configurarBotones()`.

- [ ] **Step 7: Run controller contracts and focused regressions**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.ui.home.dashboard.HomeClassic*' --tests com.ruben.launcherruby.ui.home.HomeLifecycleContractTest --tests com.ruben.launcherruby.ui.home.dashboard.HomeAlbumArtLayoutContractTest compileDebugKotlin`

Expected: PASS.

- [ ] **Step 8: Commit integration**

```bash
git add app/src/main/java/com/ruben/launcherruby/ui/home/dashboard/HomeClassicDashboardController.kt app/src/main/java/com/ruben/launcherruby/ui/home/HomeViews.kt app/src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt app/src/test/java/com/ruben/launcherruby/ui/home/dashboard/HomeClassicDashboardControllerContractTest.kt
git commit -m "feat: integrate classic instrument controller"
```

---

### Task 8: Full Verification and Visual QA

**Files:**
- Verify: all files changed by Tasks 1-7.

**Interfaces:**
- Consumes: the complete Classic implementation.
- Produces: passing unit/build evidence and visual evidence for both target resolutions.

- [ ] **Step 1: Run static hygiene checks**

Run: `git diff --check`

Expected: no output.

- [ ] **Step 2: Run the full unit suite and debug build**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest assembleDebug`

Expected: BUILD SUCCESSFUL.

- [ ] **Step 3: Inspect generated APK and map policy evidence**

Confirm `activity_home.xml` has no map surface, `HomeMapSurfacePolicy` only returns true for Card, and no Classic code references `stubMapView`, zoom, search or map controls.

- [ ] **Step 4: Capture visual evidence when an emulator/device is available**

Install the debug APK, select Classic for both PAPA and RUBEN, and capture 1024x600 and 1280x720 where available. Check dock order, no clipping, speed readability, volume min/mid/max, music playing/paused gradient behavior, call-card substitution, weather API/CAN states, and Bluetooth/Wi-Fi/GPS connected/disconnected states.

- [ ] **Step 5: Verify Card and Performance smoke paths**

Switch to Card and Performance, return Home, and confirm bindings, map policy, music controls and telemetry still initialize without crash.

- [ ] **Step 6: Confirm the worktree contains no accidental generated files**

Run: `git status --short`

Expected: only the user's pre-existing unrelated changes and intentional files
from Tasks 1-7 are listed; `app/build/`, screenshots and APK outputs remain
untracked by Git ignores. If verification exposed a defect, return to the task
that owns that file, repeat its focused red/green cycle, and use that task's
explicit commit command.
