# Map Radar Coordinator Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Extraer de `MapManager` la coordinación de consultas de radares sin alterar red, backoff, renderizado ni selección de alertas.

**Architecture:** `MapRadarCoordinator` poseerá `RadarRepository` y `RadarOverlayManager`, aplicará los guards de consulta y entregará resultados en Main. Una puerta JVM pura invalidará callbacks tardíos al desactivar o liberar; `MapManager` conservará GPS, cámara, mapa y `MapSafetyState`.

**Tech Stack:** Kotlin, Android Handler/Looper, Google Maps SDK, JUnit 4, Gradle.

## Global Constraints

- No cambiar endpoint, formato ni backoff de Overpass.
- No cambiar umbrales, iconos, animaciones ni selección direccional.
- No añadir dependencias ni caché persistente.
- Ningún callback de OkHttp puede tocar Google Maps fuera de Main.
- El coordinador no puede retener `MapManager` ni `MapView`.

---

### Task 1: Puerta de entrega de radares

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/features/maps/radar/MapRadarDeliveryGate.kt`
- Test: `app/src/test/java/com/ruben/launcherruby/features/maps/radar/MapRadarDeliveryGateTest.kt`

**Interfaces:**
- Produces: `enable()`, `disable()`, `release()`, `newRequest(): Long?`, `accepts(Long): Boolean`.

- [ ] **Step 1: Write the failing test**

```kotlin
class MapRadarDeliveryGateTest {
    @Test fun disablingRejectsPendingRequest() {
        val gate = MapRadarDeliveryGate()
        gate.enable()
        val request = requireNotNull(gate.newRequest())
        gate.disable()
        assertFalse(gate.accepts(request))
    }

    @Test fun requestsInSameLifecycleRemainValid() {
        val gate = MapRadarDeliveryGate()
        gate.enable()
        val old = requireNotNull(gate.newRequest())
        val current = requireNotNull(gate.newRequest())
        assertTrue(gate.accepts(old))
        assertTrue(gate.accepts(current))
    }

    @Test fun releaseCannotBeReenabled() {
        val gate = MapRadarDeliveryGate()
        gate.release()
        gate.enable()
        assertNull(gate.newRequest())
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `./gradlew testDebugUnitTest --tests com.ruben.launcherruby.features.maps.radar.MapRadarDeliveryGateTest`
Expected: FAIL because `MapRadarDeliveryGate` does not exist.

- [ ] **Step 3: Write minimal implementation**

```kotlin
internal class MapRadarDeliveryGate {
    private var enabled = false
    private var released = false
    private var generation = 0L

    fun enable() { if (!released) enabled = true }
    fun disable() { enabled = false; generation++ }
    fun release() { released = true; disable() }
    fun newRequest(): Long? = if (enabled && !released) generation else null
    fun accepts(requestGeneration: Long): Boolean =
        enabled && !released && requestGeneration == generation
}
```

- [ ] **Step 4: Run focused test and verify PASS**

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/ruben/launcherruby/features/maps/radar/MapRadarDeliveryGate.kt app/src/test/java/com/ruben/launcherruby/features/maps/radar/MapRadarDeliveryGateTest.kt
git commit -m "test(maps): define radar delivery lifecycle"
```

### Task 2: Coordinador de consultas y renderizado

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/features/maps/radar/MapRadarCoordinator.kt`
- Test: `app/src/test/java/com/ruben/launcherruby/features/maps/radar/MapRadarQueryPolicyTest.kt`

**Interfaces:**
- Consumes: `MapRadarDeliveryGate`, `RadarRepository`, `RadarOverlayManager`.
- Produces: `initialize()`, `setEnabled(Boolean)`, `queryIfNeeded(GoogleMap?, Location, Double, Double)`, `setDecorativeAnimations(Boolean)`, `animateNearby(GoogleMap, Location)`, `relevantRadar(Location, Float?)`, `activeRadarCount()`, `release()`.

- [ ] **Step 1: Write the failing pure-policy test**

```kotlin
class MapRadarQueryPolicyTest {
    @Test fun returnsExplicitSkipReasons() {
        assertEquals(RadarQueryDecision.Disabled, decideRadarQuery(false, true, true, true))
        assertEquals(RadarQueryDecision.MapUnavailable, decideRadarQuery(true, false, true, true))
        assertEquals(RadarQueryDecision.RefreshNotNeeded, decideRadarQuery(true, true, false, true))
        assertEquals(RadarQueryDecision.RepositoryBusy, decideRadarQuery(true, true, true, false))
        assertEquals(RadarQueryDecision.Query, decideRadarQuery(true, true, true, true))
    }
}
```

- [ ] **Step 2: Run test to verify it fails for missing policy**

- [ ] **Step 3: Implement the policy and coordinator**

Implement `RadarQueryDecision` and `decideRadarQuery(...)` as a deterministic guard chain. In `queryIfNeeded`, obtain zoom from the supplied map, call `overlay.shouldRefresh`, run `repository.liberarSiColgado()` before `repository.puedeConsultar()`, create a gate token, and pass a `WeakReference<GoogleMap>` into callbacks. Post successful delivery to Main and recheck `gate.accepts(token)` plus `mapRef.get()` before `overlay.actualizar(...)`. Generate existing `RADAR_QUERY_*` diagnostics internally with the same throttling and values now used by `MapManager`.

- [ ] **Step 4: Run focused radar tests and verify PASS**

Run: `./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.features.maps.radar.*'`

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/ruben/launcherruby/features/maps/radar app/src/test/java/com/ruben/launcherruby/features/maps/radar
git commit -m "refactor(maps): coordinate radar queries"
```

### Task 3: Delegación desde MapManager

**Files:**
- Modify: `app/src/main/java/com/ruben/launcherruby/features/maps/MapManager.kt`

**Interfaces:**
- Consumes: the complete `MapRadarCoordinator` API from Task 2.

- [ ] **Step 1: Replace ownership**

Replace the `RadarRepository`, `RadarOverlayManager`, diagnostic throttle fields and `radaresActivos` fields with one `MapRadarCoordinator`. Delegate initialization, preference activation, decorative animations, query dispatch, nearby animation, relevant-radar selection and release.

- [ ] **Step 2: Remove obsolete methods and imports**

Delete `consultarRadaresSiProcede`, `entregarRadares`, the four `registrarRadarQuery*` methods and imports no longer required. Keep `registrarRadarDiagnostic` in `MapManager` because it describes publication into `MapSafetyState`, not network coordination.

- [ ] **Step 3: Compile and inspect the delegation diff**

Run: `./gradlew compileDebugKotlin`
Expected: BUILD SUCCESSFUL and no direct `RadarRepository`/`RadarOverlayManager` ownership in `MapManager`.

- [ ] **Step 4: Run complete verification**

Run: `./gradlew testDebugUnitTest`
Run: `./gradlew assembleDebug`
Run: `git diff --check`
Expected: all commands succeed.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/ruben/launcherruby/features/maps/MapManager.kt
git commit -m "refactor(maps): delegate radar coordination"
```
