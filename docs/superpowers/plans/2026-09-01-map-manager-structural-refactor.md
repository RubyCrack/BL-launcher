# MapManager Structural Refactor Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Reducir `MapManager` a una fachada estable de aproximadamente 250-350 lineas, extrayendo la camara y la superficie Google Maps sin cambiar comportamiento observable.

**Architecture:** `MapManager` conservara su API publica y coordinara `MapCameraController`, `MapSurfaceController` y el `MapRadarCoordinator` existente. La superficie publicara attach/detach explicitos y la camara emitira un evento inmutable por cada fix procesado; no existira `MapOperationalState` ni estado mutable compartido.

**Tech Stack:** Kotlin, Android compatible con Android 9, Google Maps SDK, JUnit 4 y Gradle.

**Spec:** `docs/superpowers/specs/2026-09-01-map-manager-structural-refactor-design.md`

## Global Constraints

- No cambiar zoom, inclinacion, look-ahead, tiempos, umbrales GPS, radares, estilos ni apariencia.
- No introducir dependencias ni requerir APIs posteriores a Android 9.
- Todo acceso a `GoogleMap`, marcadores y camara continuara en Main.
- Mantener `SystemClock.elapsedRealtime()` y la copia defensiva de `Location`.
- `attachMap` y `detachMap` comprobaran identidad para rechazar callbacks obsoletos.
- `release()` sera idempotente y eliminara referencias a vistas, mapas, marcadores y callbacks.
- No generar APK; verificar con tests, Lint y `git diff --check`.

## File Structure

- Create: `app/src/main/java/com/ruben/launcherruby/features/maps/MapCameraController.kt` - pipeline GPS, marcador, camara y autocentrado.
- Create: `app/src/main/java/com/ruben/launcherruby/features/maps/MapSurfaceController.kt` - `MapView`, `GoogleMap`, estilos, recursos y lifecycle.
- Modify: `app/src/main/java/com/ruben/launcherruby/features/maps/MapManager.kt` - fachada y coordinacion.
- Modify: `app/src/main/java/com/ruben/launcherruby/features/maps/MapMarkerMotionController.kt` - reset reutilizable al separar un mapa.
- Modify: `app/src/main/java/com/ruben/launcherruby/features/maps/radar/MapRadarCoordinator.kt` - usar el mapa adjuntado.
- Create: `app/src/test/java/com/ruben/launcherruby/features/maps/MapCameraControllerContractTest.kt`.
- Create: `app/src/test/java/com/ruben/launcherruby/features/maps/MapSurfaceControllerContractTest.kt`.
- Create: `app/src/test/java/com/ruben/launcherruby/features/maps/MapManagerSurfaceIntegrationContractTest.kt`.
- Modify: `app/src/test/java/com/ruben/launcherruby/features/maps/MapManagerCameraIntegrationContractTest.kt`.
- Modify: `app/src/test/java/com/ruben/launcherruby/features/maps/MapMarkerMotionControllerTest.kt`.
- Create: `app/src/test/java/com/ruben/launcherruby/features/maps/radar/MapRadarAttachedMapContractTest.kt`.

---

### Task 1: Extraer el runtime de camara

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/features/maps/MapCameraController.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/features/maps/MapCameraControllerContractTest.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/features/maps/MapManager.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/features/maps/MapMarkerMotionController.kt`
- Modify: `app/src/test/java/com/ruben/launcherruby/features/maps/MapManagerCameraIntegrationContractTest.kt`
- Modify: `app/src/test/java/com/ruben/launcherruby/features/maps/MapMarkerMotionControllerTest.kt`

**Interfaces:**
- Consumes: `MapPositionController`, `MapCameraPolicy`, `MapCameraProfileUpdateGate`, `MapHeadingReliabilityLatch`, `MapAutoCenterCoordinator`, `MapMarkerMotionController` y `MapGpsUpdateCoordinator`.
- Produces: `MapProcessedFix`, `attachMap`, `detachMap`, `updateLocation`, `setCarIcon`, `setCalmMode`, `centerOnCurrentLocation`, `zoomIn`, `zoomOut`, `pauseAutoCenter` y `release`.

- [ ] **Step 1: Escribir el contrato fallido**

```kotlin
class MapCameraControllerContractTest {
    private val source = File(
        "src/main/java/com/ruben/launcherruby/features/maps/MapCameraController.kt"
    )

    @Test
    fun ownsCameraRuntimeBehindExplicitOperations() {
        assertTrue(source.exists())
        val text = source.readText()
        assertTrue(text.contains("internal class MapCameraController"))
        assertTrue(text.contains("fun attachMap(map: GoogleMap, fallbackPosition: LatLng)"))
        assertTrue(text.contains("fun detachMap(map: GoogleMap)"))
        assertTrue(text.contains("fun updateLocation(location: Location)"))
        assertTrue(text.contains("fun centerOnCurrentLocation()"))
        assertTrue(text.contains("fun release()"))
        assertFalse(text.contains("ProfilePrefsManager"))
        assertFalse(text.contains("MapRadarCoordinator"))
    }
}
```

- [ ] **Step 2: Confirmar que el contrato falla**

Run:

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.features.maps.MapCameraControllerContractTest
```

Expected: FAIL porque el archivo no existe.

- [ ] **Step 3: Crear la frontera tipada**

```kotlin
internal data class MapProcessedFix(
    val location: Location,
    val latitude: Double,
    val longitude: Double,
    val bearingDegrees: Float?,
    val speedKmh: Float
)

internal class MapCameraController(
    private val onProcessedFix: (MapProcessedFix) -> Unit,
    onAutoCenterPausedChanged: (Boolean) -> Unit,
    private val uiHandler: Handler = Handler(Looper.getMainLooper())
) {
    private var attachedMap: WeakReference<GoogleMap>? = null
    private var released = false

    fun attachMap(map: GoogleMap, fallbackPosition: LatLng)
    fun detachMap(map: GoogleMap)
    fun updateLocation(location: Location)
    fun setCarIcon(icon: BitmapDescriptor?)
    fun setCalmMode(calm: Boolean)
    fun centerOnCurrentLocation()
    fun zoomIn()
    fun zoomOut()
    fun pauseAutoCenter(nowMs: Long)
    fun release()
}
```

- [ ] **Step 4: Mover el pipeline sin editar calibraciones**

Trasladar literalmente desde `MapManager`: `GpsSnapshot`, coalescing, precision, velocidad inferida, heading, diagnostico GPS, marcador, perfiles, proyeccion, camara termica, autocentrado y zoom. Cada campo migrado debe tener un solo propietario.

Anadir un reset reutilizable a `MapMarkerMotionController`: `MapMarkerHandle.remove()`, implementado con `Marker.remove()`, y `detachMap()`, que cancela la animacion, elimina el marcador y limpia `from`, `target` y coordenadas renderizadas sin destruir el animador ni olvidar el icono. Cubrir que el siguiente `update()` crea un marcador nuevo. `release()` seguira siendo la destruccion definitiva.

Emitir el evento al finalizar cada tick aceptado:

```kotlin
onProcessedFix(
    MapProcessedFix(
        location = Location(location),
        latitude = nuevoLat,
        longitude = nuevoLng,
        bearingDegrees = bearingGps.takeIf { tieneBearing },
        speedKmh = ultimaVelocidadMps * MPS_TO_KMH
    )
)
```

- [ ] **Step 5: Delegar temporalmente desde MapManager**

```kotlin
private val cameraController = MapCameraController(
    onProcessedFix = ::onProcessedFix,
    onAutoCenterPausedChanged = onAutoCenterPausedChanged
)

fun actualizarPosicion(location: Location) = cameraController.updateLocation(location)
fun setCamaraCalmada(calmada: Boolean) = cameraController.setCalmMode(calmada)
fun centrarEnMiUbicacion() = cameraController.centerOnCurrentLocation()
fun zoomIn() = cameraController.zoomIn()
fun zoomOut() = cameraController.zoomOut()
```

En esta tarea `onMapReady` permanece en la fachada y llama `attachMap(map, fallbackPosition())` y `setCarIcon`.

- [ ] **Step 6: Actualizar el contrato de integracion**

```kotlin
assertTrue(source.contains("private val cameraController = MapCameraController("))
assertTrue(source.contains("cameraController.updateLocation(location)"))
assertTrue(source.contains("cameraController.centerOnCurrentLocation()"))
assertTrue(source.contains("cameraController.release()"))
assertFalse(source.contains("private val headingReliabilityLatch"))
assertFalse(source.contains("private val markerMotionController"))
```

- [ ] **Step 7: Verificar**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.features.maps.Map*Camera*' --tests com.ruben.launcherruby.features.maps.MapPositionControllerTest --tests com.ruben.launcherruby.features.maps.MapMarkerMotionControllerTest
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew compileDebugKotlin
```

Expected: PASS y constantes numericas identicas al origen.

- [ ] **Step 8: Commit**

```bash
git add app/src/main/java/com/ruben/launcherruby/features/maps/MapCameraController.kt app/src/main/java/com/ruben/launcherruby/features/maps/MapMarkerMotionController.kt app/src/main/java/com/ruben/launcherruby/features/maps/MapManager.kt app/src/test/java/com/ruben/launcherruby/features/maps/MapCameraControllerContractTest.kt app/src/test/java/com/ruben/launcherruby/features/maps/MapMarkerMotionControllerTest.kt app/src/test/java/com/ruben/launcherruby/features/maps/MapManagerCameraIntegrationContractTest.kt
git commit -m "refactor: extract map camera controller"
```

---

### Task 2: Desacoplar radar del parametro GoogleMap

**Files:**
- Modify: `app/src/main/java/com/ruben/launcherruby/features/maps/radar/MapRadarCoordinator.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/features/maps/MapManager.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/features/maps/radar/MapRadarAttachedMapContractTest.kt`

**Interfaces:**
- Consumes: `attachMap`, `detachMap` y `MapProcessedFix`.
- Produces: `queryIfNeeded(location, latitude, longitude)` y `animateNearby(location)`.

- [ ] **Step 1: Escribir el contrato fallido**

```kotlin
@Test
fun queryAndAnimationUseAttachedMap() {
    assertTrue(source.contains("fun queryIfNeeded(\n        location: Location,"))
    assertTrue(source.contains("fun animateNearby(location: Location)"))
    assertFalse(source.contains("fun queryIfNeeded(\n        map: GoogleMap?"))
    assertFalse(source.contains("fun animateNearby(map: GoogleMap"))
}
```

- [ ] **Step 2: Ejecutar y confirmar el fallo**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.features.maps.radar.MapRadarAttachedMapContractTest
```

- [ ] **Step 3: Resolver el mapa adjunto internamente**

```kotlin
fun queryIfNeeded(location: Location, latitude: Double, longitude: Double) {
    val map = attachedMap?.get()
    // conservar decideRadarQuery, cache, repository y overlay sin cambios
}

fun animateNearby(location: Location) {
    val map = attachedMap?.get() ?: return
    if (enabled && !released) overlay.animarRadarCercano(map, location)
}
```

- [ ] **Step 4: Conectar el evento procesado**

```kotlin
private fun onProcessedFix(fix: MapProcessedFix) {
    radarCoordinator.queryIfNeeded(fix.location, fix.latitude, fix.longitude)
    val radar = radarCoordinator.relevantRadar(
        fix.location,
        fix.bearingDegrees,
        fix.speedKmh
    )
    MapSafetyState.update(fix.bearingDegrees, fix.bearingDegrees != null, radar)
    registrarRadarDiagnostic(fix.location, fix.bearingDegrees, radar)
    radarCoordinator.animateNearby(fix.location)
}
```

- [ ] **Step 5: Verificar**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.features.maps.radar.*' --tests 'com.ruben.launcherruby.features.maps.Map*'
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew compileDebugKotlin
```

Expected: PASS sin cambios en cache, deduplicacion, relevancia ni backoff.

- [ ] **Step 6: Commit**

```bash
git add app/src/main/java/com/ruben/launcherruby/features/maps/radar/MapRadarCoordinator.kt app/src/main/java/com/ruben/launcherruby/features/maps/MapManager.kt app/src/test/java/com/ruben/launcherruby/features/maps/radar/MapRadarAttachedMapContractTest.kt
git commit -m "refactor: use attached map in radar coordinator"
```

---

### Task 3: Extraer MapSurfaceController

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/features/maps/MapSurfaceController.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/features/maps/MapSurfaceControllerContractTest.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/features/maps/MapManager.kt`

**Interfaces:**
- Consumes: `MapView`, `ProfilePrefsManager`, `MapAssetLoader` y `MapStartupPhaseEmitter`.
- Produces: lifecycle completo, cambios de estilo y callbacks `onMapAttached`, `onMapDetached`, `onGesture`, `onCarIconLoaded` y `onMapLoaded`.

- [ ] **Step 1: Escribir el contrato fallido**

```kotlin
class MapSurfaceControllerContractTest {
    private val source = File(
        "src/main/java/com/ruben/launcherruby/features/maps/MapSurfaceController.kt"
    )

    @Test
    fun ownsMapViewLifecycleAndExplicitAttachment() {
        assertTrue(source.exists())
        val text = source.readText()
        assertTrue(text.contains("internal class MapSurfaceController"))
        assertTrue(text.contains("fun initialize(savedInstanceState: Bundle?)"))
        assertTrue(text.contains("fun saveState(outState: Bundle)"))
        assertTrue(text.contains("onMapAttached: (GoogleMap) -> Unit"))
        assertTrue(text.contains("onMapDetached: (GoogleMap) -> Unit"))
        assertTrue(text.contains("fun detachCurrentMap()"))
        assertTrue(text.contains("fun release()"))
        assertFalse(text.contains("MapRadarCoordinator"))
        assertFalse(text.contains("MapCameraPolicy"))
    }
}
```

- [ ] **Step 2: Ejecutar y confirmar el fallo**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.features.maps.MapSurfaceControllerContractTest
```

Expected: FAIL porque el archivo no existe.

- [ ] **Step 3: Crear el controlador con callbacks explicitos**

```kotlin
internal class MapSurfaceController(
    context: Context,
    mapView: MapView,
    private val onMapAttached: (GoogleMap) -> Unit,
    private val onMapDetached: (GoogleMap) -> Unit,
    private val onGesture: () -> Unit,
    private val onCarIconLoaded: (BitmapDescriptor) -> Unit,
    private val onMapLoaded: () -> Unit,
    onStartupPhase: (StartupMapPhase, String?) -> Unit
) : OnMapReadyCallback {
    private val context = context.applicationContext
    private var mapView: MapView? = mapView
    private var attachedMap: GoogleMap? = null
    private var released = false
}
```

- [ ] **Step 4: Mover lifecycle y configuracion conservando orden**

Trasladar `inicializar`, start/resume/pause/stop, low-memory, save-state y `onMapReady`. Conservar las fases de startup, opciones de UI, padding de 300 dp salvo dashboard `card`, `isMyLocationEnabled = false`, listener de gesto y manejo de errores.

Las operaciones expuestas seran:

```kotlin
fun initialize(savedInstanceState: Bundle?)
fun start()
fun resume()
fun pause()
fun stop()
fun onLowMemory()
fun saveState(outState: Bundle)
fun detachCurrentMap()
```

- [ ] **Step 5: Mover estilos y recursos con guards actuales**

```kotlin
assetLoader.loadStyle(resId, context) { options ->
    if (!released && attachedMap === map && resolveStyleResId() == resId) {
        applyStyleOptions(map, options)
    }
}

assetLoader.loadCarIcon(context) { _, descriptor ->
    if (!released && attachedMap === map) onCarIconLoaded(descriptor)
}
```

Mover tambien `setNightMode`, `setStylePreference` y `notifyLauncherThemeChanged` sin cambiar recursos ni reglas de seleccion.

- [ ] **Step 6: Implementar liberacion idempotente**

```kotlin
fun detachCurrentMap() {
    val map = attachedMap
    attachedMap = null
    if (map != null) onMapDetached(map)
}

fun release() {
    if (released) return
    released = true
    detachCurrentMap()
    startupPhaseEmitter.release()
    assetLoader.release()
    mapView?.onDestroy()
    mapView = null
}
```

- [ ] **Step 7: Delegar lifecycle y estilo desde la fachada**

```kotlin
private val surfaceController = MapSurfaceController(
    context = context,
    mapView = mapView,
    onMapAttached = ::attachMap,
    onMapDetached = ::detachMap,
    onGesture = { cameraController.pauseAutoCenter(SystemClock.elapsedRealtime()) },
    onCarIconLoaded = cameraController::setCarIcon,
    onMapLoaded = { onMapLoaded?.invoke() },
    onStartupPhase = onStartupPhase
)

fun inicializar(state: Bundle?) = surfaceController.initialize(state)
fun iniciar() = surfaceController.start()
fun reanudar() = surfaceController.resume()
fun pausar() = surfaceController.pause()
fun detener() = surfaceController.stop()
fun bajaMemoria() = surfaceController.onLowMemory()
fun guardarEstado(outState: Bundle) = surfaceController.saveState(outState)
```

- [ ] **Step 8: Verificar**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.features.maps.MapSurfaceControllerContractTest --tests com.ruben.launcherruby.features.maps.MapAssetLoadGateTest --tests com.ruben.launcherruby.features.maps.MapStartupPhaseEmitterTest
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew compileDebugKotlin
```

- [ ] **Step 9: Commit**

```bash
git add app/src/main/java/com/ruben/launcherruby/features/maps/MapSurfaceController.kt app/src/main/java/com/ruben/launcherruby/features/maps/MapManager.kt app/src/test/java/com/ruben/launcherruby/features/maps/MapSurfaceControllerContractTest.kt
git commit -m "refactor: extract map surface controller"
```

---

### Task 4: Reducir MapManager a fachada

**Files:**
- Modify: `app/src/main/java/com/ruben/launcherruby/features/maps/MapManager.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/features/maps/MapManagerSurfaceIntegrationContractTest.kt`
- Modify: `app/src/test/java/com/ruben/launcherruby/features/maps/MapManagerCameraIntegrationContractTest.kt`
- Modify: `app/src/test/java/com/ruben/launcherruby/ui/activities/HomeActivityMapControlsContractTest.kt`

**Interfaces:**
- Consumes: controladores de Tasks 1-3.
- Produces: API publica actual de `MapManager`, sin propiedad `googleMap`.

- [ ] **Step 1: Escribir el contrato fallido de fachada**

```kotlin
class MapManagerSurfaceIntegrationContractTest {
    private val source = File(
        "src/main/java/com/ruben/launcherruby/features/maps/MapManager.kt"
    ).readText()

    @Test
    fun facadeOwnsNoMapViewOrGoogleMapState() {
        assertTrue(source.contains("private val surfaceController = MapSurfaceController("))
        assertTrue(source.contains("private val cameraController = MapCameraController("))
        assertFalse(source.contains("private var mapView:"))
        assertFalse(source.contains("var googleMap:"))
        assertFalse(source.contains(": OnMapReadyCallback"))
    }

    @Test
    fun attachAndDetachAreSymmetric() {
        assertTrue(source.contains("cameraController.attachMap(map"))
        assertTrue(source.contains("radarCoordinator.attachMap(map)"))
        assertTrue(source.contains("cameraController.detachMap(map)"))
        assertTrue(source.contains("radarCoordinator.detachMap(map)"))
    }
}
```

- [ ] **Step 2: Ejecutar y confirmar el fallo**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.features.maps.MapManagerSurfaceIntegrationContractTest
```

- [ ] **Step 3: Implementar attach, detach y fallback**

```kotlin
private fun attachMap(map: GoogleMap) {
    cameraController.attachMap(map, fallbackPosition())
    try {
        radarCoordinator.attachMap(map)
        radarCoordinator.setEnabled(prefsManager.getBoolean(Prefs.Key.RADAR_ON, true))
        radarCoordinator.initialize()
    } catch (error: Exception) {
        radarCoordinator.detachMap(map)
        cameraController.detachMap(map)
        throw error
    }
}

private fun detachMap(map: GoogleMap) {
    cameraController.detachMap(map)
    radarCoordinator.detachMap(map)
}

private fun fallbackPosition(): LatLng = LatLng(
    prefsManager.getCoordinate(Prefs.Key.LAT_DEFAULT, Prefs.Key.LAT_DEFAULT_STR, Prefs.Default.LAT_DEFAULT),
    prefsManager.getCoordinate(Prefs.Key.LON_DEFAULT, Prefs.Key.LON_DEFAULT_STR, Prefs.Default.LON_DEFAULT)
)
```

- [ ] **Step 4: Simplificar release conservando CAS**

```kotlin
fun liberar() {
    if (!liberado.compareAndSet(false, true)) return
    instanciaActiva.compareAndSet(
        instanciaActiva.get()?.takeIf { it.get() === this },
        null
    )
    surfaceController.detachCurrentMap()
    cameraController.release()
    radarCoordinator.release()
    surfaceController.release()
}
```

El orden obligatorio es detach de camara/radar, liberacion de ambos controladores y, por ultimo, destruccion de `MapView`. `surfaceController.release()` vuelve a llamar a `detachCurrentMap()`, que ya sera un no-op idempotente.

- [ ] **Step 5: Eliminar propiedad y helpers migrados**

Retirar `OnMapReadyCallback`, `MapView`, `googleMap`, asset loader, startup emitter, estado GPS/camara/autocentrado, helpers de estilos y constantes migradas. Mantener preferencias de radar/fallback, diagnostico de radar, busqueda, navegacion, instancia activa y guard de liberacion.

- [ ] **Step 6: Actualizar contratos de Home**

```kotlin
assertTrue(source.contains("onMapZoomIn = { mapManager?.zoomIn() }"))
assertTrue(source.contains("onMapZoomOut = { mapManager?.zoomOut() }"))
assertTrue(source.contains("onMapCenter = { mapManager?.centrarEnMiUbicacion() }"))
assertFalse(source.contains("mapManager?.googleMap"))
```

- [ ] **Step 7: Verificar mapas y formato**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.features.maps.*' --tests 'com.ruben.launcherruby.features.maps.**.*' --tests com.ruben.launcherruby.ui.activities.HomeActivityMapControlsContractTest
git diff --check
wc -l app/src/main/java/com/ruben/launcherruby/features/maps/MapManager.kt
```

Expected: PASS y `MapManager` entre 250 y 350 lineas. No crear otra abstraccion solo para cumplir el numero.

- [ ] **Step 8: Commit**

```bash
git add app/src/main/java/com/ruben/launcherruby/features/maps/MapManager.kt app/src/test/java/com/ruben/launcherruby/features/maps/MapManagerSurfaceIntegrationContractTest.kt app/src/test/java/com/ruben/launcherruby/features/maps/MapManagerCameraIntegrationContractTest.kt app/src/test/java/com/ruben/launcherruby/ui/activities/HomeActivityMapControlsContractTest.kt
git commit -m "refactor: reduce MapManager to facade"
```

---

### Task 5: Verificacion integral y Graphify

**Files:**
- Verify: production and test files changed in Tasks 1-4; no additional source edit is planned.
- Modify: `graphify-out/*` only through `graphify update .`.

**Interfaces:**
- Consumes: refactor completo.
- Produces: evidencia de tests, Lint, formato y grafo actualizado.

- [ ] **Step 1: Auditar cambios conductuales accidentales**

```bash
git diff HEAD~4 -- app/src/main/java/com/ruben/launcherruby/features/maps/MapManager.kt app/src/main/java/com/ruben/launcherruby/features/maps/MapCameraController.kt app/src/main/java/com/ruben/launcherruby/features/maps/MapSurfaceController.kt app/src/main/java/com/ruben/launcherruby/features/maps/radar/MapRadarCoordinator.kt
```

Comparar constantes numericas, recursos de estilo, orden attach/detach y orden de `MapView.onDestroy` contra el commit base.

- [ ] **Step 2: Ejecutar suite completa**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest
```

Expected: BUILD SUCCESSFUL sin tests ignorados nuevos.

- [ ] **Step 3: Ejecutar Android Lint**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew lintDebug
```

Expected: BUILD SUCCESSFUL sin errores nuevos de lifecycle, leaks, Main thread o API level.

- [ ] **Step 4: Ejecutar controles finales**

```bash
git diff --check
git status --short
wc -l app/src/main/java/com/ruben/launcherruby/features/maps/MapManager.kt
```

- [ ] **Step 5: Actualizar el grafo**

```bash
graphify update .
```

Expected: relaciones `MapManager -> MapSurfaceController`, `MapManager -> MapCameraController` y `MapManager -> MapRadarCoordinator`.

- [ ] **Step 6: Commit de Graphify solo si genera cambios versionados**

```bash
git add graphify-out
git commit -m "docs: update architecture graph after map refactor"
```

Si no hay cambios versionados, omitir este commit. No incluir correcciones ajenas al refactor.
