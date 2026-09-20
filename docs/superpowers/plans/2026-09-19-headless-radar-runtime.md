# Headless Radar Runtime Implementation Plan

> **For agentic workers:** Execute with `superpowers:subagent-driven-development`. Luna/Max owns the bounded edits; Astra/root verifies every task and performs the final review.

**Goal:** Detect and present fixed radars in Classic, Performance and Card dashboards without requiring a `MapView`.

**Architecture:** `HomeActivity` owns one lifecycle-bound `RadarRuntimeController` that consumes fused location, loads cache/network data, canonicalizes it and calculates relevance. `MapManager` becomes an optional renderer of runtime records. SafeRoute receives an explicit availability state so a failed or pending lookup cannot appear as “VÍA LIBRE”.

**Tech Stack:** Kotlin, Android 9/API 28, coroutines/StateFlow already in the project, JUnit4, existing radar repository/cache/policies.

**Spec:** `../specs/2026-09-19-headless-radar-runtime-and-speedometer-design.md`

## Constraints

- Do not create or retain a hidden `MapView`.
- Keep exactly one owner of radar cache, network requests, canonical records and relevance.
- Feed the runtime immediately from the existing real/predicted fused-location path; do not add location subscriptions.
- Preserve the 10 km radius, request backoff, HTTP 429 handling, cache policy, canonicalization and privacy rules.
- Narrow the Overpass query to fixed camera nodes tagged `highway=speed_camera`; do not bundle an external database.
- No sound alerts, new dependencies, SDK changes or unrelated global validation.
- Run focused tests, compile, assemble, `git diff --check`, and `graphify update .`.

## Task 1 — Define radar runtime state as pure Kotlin

**Files:**

- Create `app/src/main/java/com/ruben/launcherruby/features/maps/radar/RadarRuntimeState.kt`
- Create `app/src/main/java/com/ruben/launcherruby/features/maps/radar/RadarRuntimeReducer.kt`
- Create `app/src/test/java/com/ruben/launcherruby/features/maps/radar/RadarRuntimeReducerTest.kt`

- [ ] Write failing reducer tests for enable, fresh cache, stale cache, successful empty network result, network failure, selection change, disable and duplicate events.
- [ ] Add these state types:

```kotlin
internal enum class RadarRuntimeStatus {
    DISABLED,
    SEARCHING,
    READY,
    STALE_CACHE,
    UNAVAILABLE,
}

internal enum class RadarRuntimeSource { NONE, CACHE, NETWORK }

internal data class RadarRuntimeSnapshot(
    val status: RadarRuntimeStatus = RadarRuntimeStatus.DISABLED,
    val source: RadarRuntimeSource = RadarRuntimeSource.NONE,
    val records: List<RadarRecord> = emptyList(),
    val selection: RadarSelection? = null,
    val lastErrorCode: String? = null,
    val updatedAtElapsedMs: Long = 0L,
)

internal sealed interface RadarRuntimeEvent {
    data class SetEnabled(val enabled: Boolean) : RadarRuntimeEvent
    data class CacheDelivered(
        val records: List<RadarRecord>,
        val stale: Boolean,
        val nowElapsedMs: Long,
    ) : RadarRuntimeEvent
    data class NetworkDelivered(
        val records: List<RadarRecord>,
        val nowElapsedMs: Long,
    ) : RadarRuntimeEvent
    data class NetworkFailed(
        val reason: String,
        val nowElapsedMs: Long,
    ) : RadarRuntimeEvent
    data class SelectionChanged(
        val selection: RadarSelection?,
        val nowElapsedMs: Long,
    ) : RadarRuntimeEvent
}
```

- [ ] Make `NetworkDelivered(emptyList())` become `READY`, while `NetworkFailed` becomes `STALE_CACHE` when usable cached records exist and `UNAVAILABLE` otherwise.
- [ ] Ensure disabling clears records, selection and error state.
- [ ] Run `RadarRuntimeReducerTest` and commit `feat: define radar runtime state`.

## Task 2 — Extract the headless runtime controller

**Files:**

- Create `app/src/main/java/com/ruben/launcherruby/features/maps/radar/RadarRuntimeSources.kt`
- Create `app/src/main/java/com/ruben/launcherruby/features/maps/radar/RadarRuntimeController.kt`
- Modify `app/src/main/java/com/ruben/launcherruby/features/maps/data/RadarRepository.kt`
- Modify `app/src/main/java/com/ruben/launcherruby/features/maps/radar/RadarCacheStore.kt`
- Modify `app/src/main/java/com/ruben/launcherruby/features/maps/radar/MapRadarDeliveryGate.kt` only if request-generation ownership needs a neutral name
- Create `app/src/test/java/com/ruben/launcherruby/features/maps/radar/RadarRuntimeControllerTest.kt`
- Modify `app/src/test/java/com/ruben/launcherruby/features/maps/data/RadarRepositoryPolicyTest.kt`
- Modify `app/src/test/java/com/ruben/launcherruby/features/maps/radar/MapRadarQueryPolicyTest.kt`

- [ ] Introduce narrow injectable boundaries:

```kotlin
internal interface RadarQuerySource {
    fun liberarSiColgado(): Boolean
    fun puedeConsultar(): Boolean
    fun consultar(
        latitude: Double,
        longitude: Double,
        onResult: (List<RadarRecord>) -> Unit,
        onError: (String) -> Unit,
    )
    fun cancelar()
}

internal interface RadarZoneStore {
    fun findNearest(latitude: Double, longitude: Double, nowWallMs: Long): RadarCacheHit?
    fun put(zone: RadarCacheZone): Boolean
}
```

- [ ] Adapt the existing repository and cache store to these interfaces without changing their retry, expiry or persistence behavior.
- [ ] Write controller tests proving: first location queries with no attached map; cache is emitted before network; a stale response after disable or a newer request is rejected; release cancels and rejects callbacks; network failure keeps stale cache; moving inside the same query anchor does not repeat the request.
- [ ] Implement the controller with injected clocks/dispatcher/main-post function:

```kotlin
internal class RadarRuntimeController(
    private val cacheStore: RadarZoneStore,
    private val repository: RadarQuerySource,
    private val canonicalizer: RadarCanonicalizer,
    private val relevancePolicy: RadarRelevancePolicy,
    private val ioDispatcher: CoroutineDispatcher = DispatcherProvider.io,
    private val postToMain: ((() -> Unit) -> Unit),
    private val wallClockMs: () -> Long,
    private val elapsedClockMs: () -> Long,
) {
    val state: StateFlow<RadarRuntimeSnapshot>
    fun setEnabled(enabled: Boolean)
    fun onLocation(location: Location, bearingDegrees: Float?, speedKmh: Float)
    fun release()
}
```

- [ ] Keep all mutable runtime ownership inside this controller and publish immutable snapshots only.
- [ ] Change the Overpass request to the smaller fixed-camera query:

```text
[out:json][timeout:10];
node["highway"="speed_camera"](around:10000,%s,%s);
out body;
```

`out body` conserva las coordenadas del nodo que exige el parser; `out tags`
solo devolvería metadatos y produciría respuestas sin posiciones utilizables.

- [ ] Add a source-level policy test that requires `node["highway"="speed_camera"]` and rejects `nwr`, `enforcement=maxspeed` and `out center`.
- [ ] Run controller/repository/query policy tests and commit `refactor: extract headless radar runtime`.

## Task 3 — Reduce the map path to optional rendering

**Files:**

- Create `app/src/main/java/com/ruben/launcherruby/features/maps/radar/MapRadarOverlayCoordinator.kt`
- Delete `app/src/main/java/com/ruben/launcherruby/features/maps/radar/MapRadarCoordinator.kt`
- Modify `app/src/main/java/com/ruben/launcherruby/features/maps/render/RadarOverlayManager.kt`
- Modify `app/src/main/java/com/ruben/launcherruby/features/maps/MapManager.kt`
- Modify `app/src/main/java/com/ruben/launcherruby/features/maps/BestEffortCleanupRunner.kt`
- Replace/update `app/src/test/java/com/ruben/launcherruby/features/maps/radar/MapRadarAttachedMapContractTest.kt`
- Modify `app/src/test/java/com/ruben/launcherruby/features/maps/MapManagerSurfaceIntegrationContractTest.kt`
- Modify `app/src/test/java/com/ruben/launcherruby/features/maps/MapReleaseCleanupTest.kt`

- [ ] Write failing tests for late map attachment, record replacement, map detachment and release.
- [ ] Give the overlay coordinator only rendering responsibilities:

```kotlin
internal class MapRadarOverlayCoordinator(
    private val overlayManager: RadarOverlayManager,
) {
    fun attachMap(map: GoogleMap)
    fun detachMap()
    fun updateRecords(records: List<RadarRecord>)
    fun animateNearby(location: Location)
    fun setDecorativeAnimations(enabled: Boolean)
    fun release()
}
```

- [ ] Retain the latest immutable record list across map detachment so a later Card-map inflation renders immediately without a second network request.
- [ ] Remove repository, cache, query and relevance ownership from `MapManager`; expose only `updateRadarRecords(records)` and `animateNearbyRadar(location)` to Home.
- [ ] Ensure map cleanup removes marker objects and animation callbacks without releasing the independent runtime.
- [ ] Run the map/radar contract tests and commit `refactor: make radar overlay optional`.

## Task 4 — Wire one runtime into Home lifecycle and fused location

**Files:**

- Create `app/src/main/java/com/ruben/launcherruby/ui/home/map/RadarMotionSampleResolver.kt`
- Modify `app/src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt`
- Modify `app/src/main/java/com/ruben/launcherruby/features/maps/MapSafetyState.kt`
- Create `app/src/test/java/com/ruben/launcherruby/ui/home/map/RadarMotionSampleResolverTest.kt`
- Create `app/src/test/java/com/ruben/launcherruby/ui/home/HomeRadarRuntimeIntegrationContractTest.kt`

- [ ] Test that valid vehicle speed wins over GPS speed; GPS speed is the fallback; bearing is absent unless finite and the GPS sample is moving above 0.5 m/s.
- [ ] Implement the pure resolver:

```kotlin
internal data class RadarMotionSample(
    val bearingDegrees: Float?,
    val speedKmh: Float,
)

internal object RadarMotionSampleResolver {
    fun resolve(location: Location, vehicleSpeedKmh: Float?): RadarMotionSample
}
```

- [ ] Create exactly one `RadarRuntimeController` after Home essentials are ready, independent of dashboard type or `MapView` presence.
- [ ] Feed both real and predicted callbacks from the existing `HomeMapFusionController` path into the runtime before optional map rendering.
- [ ] Collect runtime state only while Home is alive. Copy records/selection/status to `MapSafetyState`, and forward records/animation input to `MapManager` only when it exists.
- [ ] Apply the current `RADAR_ON` preference after profile restoration and every relevant profile change; disabling must invalidate in-flight responses.
- [ ] Release the runtime in `onDestroy`, with no new location observer, timer or service.
- [ ] Add compiled/source contracts requiring runtime construction outside `inicializarMapaPostLaunch`, fused-location forwarding without a `MapView`, profile refresh, and release.
- [ ] Run the new resolver/integration tests plus existing Home map/lifecycle/profile contracts and commit `fix: run radar detection without map`.

## Task 5 — Make SafeRoute availability honest

**Files:**

- Create `app/src/main/java/com/ruben/launcherruby/ui/home/dashboard/SafeRouteRadarPresentation.kt`
- Modify `app/src/main/java/com/ruben/launcherruby/ui/home/dashboard/HomePerformanceSafetyController.kt`
- Modify `app/src/main/java/com/ruben/launcherruby/ui/views/SafeRouteView.kt`
- Create `app/src/test/java/com/ruben/launcherruby/ui/home/dashboard/SafeRouteRadarPresentationTest.kt`
- Modify `app/src/test/java/com/ruben/launcherruby/ui/home/dashboard/HomePerformanceSafetyControllerTest.kt`
- Modify `app/src/test/java/com/ruben/launcherruby/ui/views/SafeRouteBadgeBoundsTest.kt`

- [ ] Test these presentations: `DISABLED → RADARES DESACTIVADOS`, `SEARCHING → BUSCANDO RADARES`, `UNAVAILABLE → SIN DATOS DE RADAR`, `STALE_CACHE → DATOS DE RADAR EN CACHÉ`, `READY` without selection → `SIN RADAR CERCANO`, and selected radar → current title/distance.
- [ ] Add `radarStatus` to the safety snapshot and to `SafeRouteView.setData`.
- [ ] Resolve display text outside `onDraw`; remove both hardcoded “VÍA LIBRE” branches.
- [ ] Preserve existing visual hierarchy, bounds and low-allocation drawing behavior.
- [ ] Run the focused safety/view tests and commit `fix: expose radar availability in safe route`.

## Task 6 — Focused acceptance and review

- [ ] Run the focused radar, map, Home integration and safety suites only:

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest \
  --tests 'com.ruben.launcherruby.features.maps.radar.*' \
  --tests 'com.ruben.launcherruby.features.maps.data.RadarRepositoryPolicyTest' \
  --tests 'com.ruben.launcherruby.features.maps.MapManagerSurfaceIntegrationContractTest' \
  --tests 'com.ruben.launcherruby.features.maps.MapReleaseCleanupTest' \
  --tests 'com.ruben.launcherruby.ui.home.map.RadarMotionSampleResolverTest' \
  --tests 'com.ruben.launcherruby.ui.home.HomeRadarRuntimeIntegrationContractTest' \
  --tests 'com.ruben.launcherruby.ui.home.dashboard.HomePerformanceSafetyControllerTest' \
  --tests 'com.ruben.launcherruby.ui.home.dashboard.SafeRouteRadarPresentationTest' \
  --console=plain
```

- [ ] Run `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew compileDebugKotlin assembleDebug --console=plain`.
- [ ] Run `git diff --check` and inspect the complete diff for duplicate ownership, lifecycle leaks and false-clear presentation.
- [ ] Run `graphify update .`, then query the new `HomeActivity → RadarRuntimeController → RadarRepository` and optional `MapManager` paths.
- [ ] Astra/root reruns the requested checks and obtains a fresh read-only review. Fixes require a new review.
- [ ] Record the remaining physical-car checks: Classic and Performance detection, Card late map inflation, A-62 fixed camera approach in both directions, offline cache, profile disable/re-enable and Home pause/resume.

## Stop condition

Stop when all three dashboards share the same headless runtime, SafeRoute distinguishes availability from clearance, no map is required for network/cache/relevance, focused verification passes, and the remaining uncertainty is limited to physical-road validation.
