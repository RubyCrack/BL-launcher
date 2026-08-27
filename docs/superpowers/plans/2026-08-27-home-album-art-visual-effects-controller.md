# Home Album Art Visual Effects Controller Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Extraer de `HomeAlbumArtController` los trabajos y la cache de aura/Palette sin modificar el aspecto ni el procesamiento nominal en Android 9.

**Architecture:** Un estado puro gestionara tickets monotonos, lifecycle y la cache Palette de una entrada. `HomeAlbumArtVisualEffectsController` sera propietario de los dos `Job` y ejecutara productores suspendidos inyectados; `HomeAlbumArtController` conservara todas las decisiones y escrituras sobre vistas.

**Tech Stack:** Kotlin, Android SDK 28+, kotlinx.coroutines, RenderScript existente, Palette existente, JUnit 4 y Gradle Android.

**Spec:** `docs/superpowers/specs/2026-08-27-home-album-art-visual-effects-controller-design.md`

## Global Constraints

- Mantener compatibilidad con Android 9, API 28.
- No cambiar `BlurUtils.createGlassmorphismAura`, `HomePaletteExtractor`, muestra `64x64`, luminancia `0.4`, dim `0.4f`, dispatchers ni preferencias.
- No cambiar layouts, drawables, colores, canvas, LEDs, crossfade, backdrop, animaciones ni tiempos visibles.
- No introducir dependencias, Robolectric ni librerias de mocking.
- El nuevo controlador no puede retener `Activity`, `View`, `HomeViews`, preferencias ni estados musicales.
- No reciclar resultados de aura: pertenecen al doble buffer compartido de `BlurUtils`.
- `HomeMusicBlurResourceOwner` sera la unica autoridad que invoque `BlurUtils.releaseAsync`, despues de cancelar productores.
- No generar APK; verificar con tests unitarios, `lintDebug`, `git diff --check` y `graphify update .`.

## File Structure

- Create: `app/src/main/java/com/ruben/launcherruby/ui/home/music/HomeAlbumArtVisualEffectsState.kt` - tickets, lifecycle y cache Palette pura.
- Create: `app/src/main/java/com/ruben/launcherruby/ui/home/music/HomeAlbumArtVisualEffectsController.kt` - Jobs y entrega validada de aura/Palette.
- Create: `app/src/test/java/com/ruben/launcherruby/ui/home/music/HomeAlbumArtVisualEffectsStateTest.kt` - reglas puras.
- Create: `app/src/test/java/com/ruben/launcherruby/ui/home/music/HomeAlbumArtVisualEffectsControllerTest.kt` - cancelacion y cache con productores JVM.
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/home/music/HomeMusicBlurResourceOwner.kt` - una delegacion tipada por evento para efectos visuales.
- Modify: `app/src/test/java/com/ruben/launcherruby/ui/home/music/HomeMusicBlurResourceOwnerTest.kt` - orden productor/release.
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/home/music/HomeAlbumArtController.kt` - delegacion conservadora y aplicacion de resultados.
- Modify: `app/src/test/java/com/ruben/launcherruby/ui/home/dashboard/HomeAlbumArtLayoutContractTest.kt` - contrato de propiedad.
- Modify: `app/src/test/java/com/ruben/launcherruby/ui/home/music/HomeMusicBackdropIntegrationContractTest.kt` - contrato actualizado del resource owner.

---

### Task 1: Estado puro de efectos visuales

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/ui/home/music/HomeAlbumArtVisualEffectsState.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/ui/home/music/HomeAlbumArtVisualEffectsStateTest.kt`

**Interfaces:**
- Consumes: `ArtworkIdentity` y `HomePaletteExtractor.Result`.
- Produces: `HomeAlbumArtVisualEffectSlot`, `HomeAlbumArtVisualEffectTicket`, `HomeAlbumArtPaletteRequest` y `HomeAlbumArtVisualEffectsState`.

- [ ] **Step 1: Escribir pruebas fallidas del estado**

Cubrir tickets independientes, cache y lifecycle:

```kotlin
class HomeAlbumArtVisualEffectsStateTest {
    @Test fun newerAuraInvalidatesPreviousTicket() {
        val state = HomeAlbumArtVisualEffectsState()
        val stale = requireNotNull(state.beginAura(ArtworkIdentity(1, 1)))
        val current = requireNotNull(state.beginAura(ArtworkIdentity(2, 1)))

        assertFalse(state.isCurrent(stale))
        assertTrue(state.isCurrent(current))
    }

    @Test fun completedPaletteIsReturnedFromSingleEntryCache() {
        val state = HomeAlbumArtVisualEffectsState()
        val identity = ArtworkIdentity(1, 1)
        val result = HomePaletteExtractor.Result(1, 2, 3)
        val start = state.beginPalette(identity) as HomeAlbumArtPaletteRequest.Start

        assertTrue(state.completePalette(start.ticket, result))

        assertEquals(
            HomeAlbumArtPaletteRequest.Cached(result),
            state.beginPalette(identity)
        )
    }

    @Test fun pauseInvalidatesWorkButPreservesPaletteCache() {
        val state = HomeAlbumArtVisualEffectsState()
        val identity = ArtworkIdentity(1, 1)
        val result = HomePaletteExtractor.Result(1, 2, null)
        val palette = state.beginPalette(identity) as HomeAlbumArtPaletteRequest.Start
        state.completePalette(palette.ticket, result)
        val aura = requireNotNull(state.beginAura(identity))

        state.onPause()
        state.onResume()

        assertFalse(state.isCurrent(aura))
        assertEquals(HomeAlbumArtPaletteRequest.Cached(result), state.beginPalette(identity))
    }

    @Test fun memoryPressureClearsCacheAndDestroyRejectsNewWork() {
        val state = HomeAlbumArtVisualEffectsState()
        val identity = ArtworkIdentity(1, 1)
        val start = state.beginPalette(identity) as HomeAlbumArtPaletteRequest.Start
        state.completePalette(start.ticket, HomePaletteExtractor.Result(1, 2, null))

        state.onMemoryPressure()
        assertTrue(state.beginPalette(identity) is HomeAlbumArtPaletteRequest.Start)

        state.onDestroy()
        assertNull(state.beginAura(identity))
        assertEquals(HomeAlbumArtPaletteRequest.Rejected, state.beginPalette(identity))
    }
}
```

- [ ] **Step 2: Ejecutar y confirmar el fallo**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.ui.home.music.HomeAlbumArtVisualEffectsStateTest
```

Expected: FAIL de compilacion porque los tipos aun no existen.

- [ ] **Step 3: Implementar la API pura minima**

Usar esta forma exacta:

```kotlin
internal enum class HomeAlbumArtVisualEffectSlot { AURA, PALETTE }

internal data class HomeAlbumArtVisualEffectTicket(
    val slot: HomeAlbumArtVisualEffectSlot,
    val generation: Long,
    val identity: ArtworkIdentity
)

internal sealed interface HomeAlbumArtPaletteRequest {
    data class Start(val ticket: HomeAlbumArtVisualEffectTicket) : HomeAlbumArtPaletteRequest
    data class Cached(val result: HomePaletteExtractor.Result) : HomeAlbumArtPaletteRequest
    data object Rejected : HomeAlbumArtPaletteRequest
}
```

`HomeAlbumArtVisualEffectsState` debe mantener generaciones separadas, `active`, `destroyed`, `cachedIdentity` y `cachedPalette`. `beginAura` y `beginPalette` solo aceptan trabajo activo. `completePalette` guarda cache unicamente si el ticket sigue vigente. `onPause` invalida ambos slots sin borrar cache; `onResume` reactiva salvo destruccion; `onMemoryPressure` invalida y borra cache; `onDestroy` destruye e invalida.

- [ ] **Step 4: Ejecutar tests del estado**

Run: comando del paso 2.

Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/ruben/launcherruby/ui/home/music/HomeAlbumArtVisualEffectsState.kt app/src/test/java/com/ruben/launcherruby/ui/home/music/HomeAlbumArtVisualEffectsStateTest.kt
git commit -m "refactor: add album art visual effects state"
```

---

### Task 2: Controlador de Jobs de aura y Palette

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/ui/home/music/HomeAlbumArtVisualEffectsController.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/ui/home/music/HomeAlbumArtVisualEffectsControllerTest.kt`

**Interfaces:**
- Consumes: `CoroutineScope`, productores suspendidos por solicitud y `HomeAlbumArtVisualEffectsState`.
- Produces: `requestAura`, `requestPalette`, `cancelAura`, `cancelPalette`, `onPause`, `onResume`, `onMemoryPressure` y `onDestroy`.

- [ ] **Step 1: Escribir pruebas fallidas del controlador**

Usar `runBlocking`, `CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)` y `CompletableDeferred` sin crear bitmaps Android:

```kotlin
@Test fun replacingAuraCancelsPreviousProducer() = runBlocking {
    val suspended = CompletableDeferred<Bitmap?>()
    var cancelled = false
    val controller = controller()

    controller.requestAura(
        identity = ArtworkIdentity(1, 1),
        produce = { try { suspended.await() } finally { cancelled = true } },
        canDeliver = { true },
        onReady = {}
    )
    controller.requestAura(
        identity = ArtworkIdentity(2, 1),
        produce = { null },
        canDeliver = { true },
        onReady = {}
    )
    yield()

    assertTrue(cancelled)
}

@Test fun paletteCacheAvoidsSecondExtraction() = runBlocking {
    var extractions = 0
    val delivered = mutableListOf<HomePaletteExtractor.Result>()
    val result = HomePaletteExtractor.Result(1, 2, 3)
    val controller = controller()

    repeat(2) {
        controller.requestPalette(
            identity = ArtworkIdentity(1, 1),
            produce = { extractions++; result },
            canDeliver = { true },
            onReady = delivered::add
        )
        yield()
    }

    assertEquals(1, extractions)
    assertEquals(listOf(result, result), delivered)
}

@Test fun pausePreservesCacheWhileMemoryPressureClearsIt() = runBlocking {
    var extractions = 0
    val controller = controller()
    val produce = { extractions++; HomePaletteExtractor.Result(1, 2, null) }

    controller.requestPalette(
        identity = ArtworkIdentity(1, 1),
        produce = produce,
        canDeliver = { true },
        onReady = {}
    )
    yield()
    controller.onPause()
    controller.onResume()
    controller.requestPalette(
        identity = ArtworkIdentity(1, 1),
        produce = produce,
        canDeliver = { true },
        onReady = {}
    )
    yield()
    assertEquals(1, extractions)

    controller.onMemoryPressure()
    controller.requestPalette(
        identity = ArtworkIdentity(1, 1),
        produce = produce,
        canDeliver = { true },
        onReady = {}
    )
    yield()
    assertEquals(2, extractions)
}

@Test fun destroyRejectsLaterPaletteRequests() = runBlocking {
    var extractions = 0
    val controller = controller()
    controller.onDestroy()

    controller.requestPalette(
        ArtworkIdentity(1, 1),
        produce = { extractions++; HomePaletteExtractor.Result(1, 2, null) },
        canDeliver = { true }
    ) {}
    yield()

    assertEquals(0, extractions)
}
```

El helper del test sera:

```kotlin
private fun controller() = HomeAlbumArtVisualEffectsController(
    scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
    workerDispatcher = Dispatchers.Unconfined,
    deliveryDispatcher = Dispatchers.Unconfined
)
```

Anadir tambien una prueba cuyo productor lance `CancellationException("cancelled")`; despues de `yield()` el callback debe seguir sin ejecutarse. Esta prueba protege que una cancelacion no se convierta en un resultado normal.

- [ ] **Step 2: Ejecutar y confirmar el fallo**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.ui.home.music.HomeAlbumArtVisualEffectsControllerTest
```

Expected: FAIL de compilacion porque falta el controlador.

- [ ] **Step 3: Implementar el controlador**

Firma publica interna:

```kotlin
internal class HomeAlbumArtVisualEffectsController(
    private val scope: CoroutineScope,
    private val workerDispatcher: CoroutineDispatcher = DispatcherProvider.default,
    private val deliveryDispatcher: CoroutineDispatcher = DispatcherProvider.mainImmediate,
    private val state: HomeAlbumArtVisualEffectsState = HomeAlbumArtVisualEffectsState()
) {
    fun requestAura(
        identity: ArtworkIdentity,
        produce: suspend () -> Bitmap?,
        canDeliver: () -> Boolean,
        onReady: (Bitmap) -> Unit
    )

    fun requestPalette(
        identity: ArtworkIdentity,
        produce: suspend () -> HomePaletteExtractor.Result?,
        canDeliver: () -> Boolean,
        onReady: (HomePaletteExtractor.Result) -> Unit
    )

    fun cancelAura()
    fun cancelPalette()
    fun onPause()
    fun onResume()
    fun onMemoryPressure()
    fun onDestroy()
}
```

Invalidar el ticket antes de `Job.cancel()`. Ejecutar `produce` en `workerDispatcher` y callbacks en `deliveryDispatcher`. Para Palette, `Cached` entrega sin lanzar trabajo si `canDeliver` sigue siendo true. Capturar fallos normales como resultado nulo y relanzar `CancellationException`.

No reciclar ningun bitmap de aura aceptado o rechazado. El doble buffer pertenece a `BlurUtils`.

- [ ] **Step 4: Ejecutar tests de estado y controlador**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.ui.home.music.HomeAlbumArtVisualEffects*'
```

Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/ruben/launcherruby/ui/home/music/HomeAlbumArtVisualEffectsController.kt app/src/test/java/com/ruben/launcherruby/ui/home/music/HomeAlbumArtVisualEffectsControllerTest.kt
git commit -m "refactor: centralize album art visual effects jobs"
```

---

### Task 3: Centralizar lifecycle y liberacion global de blur

**Files:**
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/home/music/HomeMusicBlurResourceOwner.kt`
- Modify: `app/src/test/java/com/ruben/launcherruby/ui/home/music/HomeMusicBlurResourceOwnerTest.kt`

**Interfaces:**
- Consumes: callbacks `onVisualEffectsUiHidden`, `onVisualEffectsLowMemory` y `onVisualEffectsDestroy`.
- Produces: una unica llamada de release posterior a backdrop y efectos para cada evento.

- [ ] **Step 1: Cambiar primero los tests de orden**

```kotlin
@Test fun lifecycleEventsCancelBackdropAndVisualEffectsBeforeSingleRelease() {
    listOf(
        "uiHidden" to HomeMusicBlurResourceOwner::onUiHidden,
        "lowMemory" to HomeMusicBlurResourceOwner::onLowMemory,
        "destroy" to HomeMusicBlurResourceOwner::onDestroy
    ).forEach { (event, invoke) ->
        val events = mutableListOf<String>()
        val owner = resourceOwner(events)

        invoke(owner)

        assertEquals(listOf("backdrop", event, "release"), events)
    }
}
```

El helper debe registrar callbacks distintos para cada evento visual y un solo `requestBlurRelease`.

- [ ] **Step 2: Ejecutar y confirmar el fallo**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.ui.home.music.HomeMusicBlurResourceOwnerTest
```

Expected: FAIL porque el constructor aun recibe aura/Palette por separado.

- [ ] **Step 3: Implementar callbacks tipados por evento**

Reemplazar `cancelAuraWork` y `cancelPaletteWork` por:

```kotlin
private val onVisualEffectsUiHidden: () -> Unit
private val onVisualEffectsLowMemory: () -> Unit
private val onVisualEffectsDestroy: () -> Unit
```

Cada metodo debe ejecutar `cancelBackdropWork()`, su callback visual correspondiente y exactamente un `requestBlurRelease()`, en ese orden.

- [ ] **Step 4: Ejecutar el test**

Run: comando del paso 2.

Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/ruben/launcherruby/ui/home/music/HomeMusicBlurResourceOwner.kt app/src/test/java/com/ruben/launcherruby/ui/home/music/HomeMusicBlurResourceOwnerTest.kt
git commit -m "refactor: unify visual effects resource lifecycle"
```

---

### Task 4: Integrar HomeAlbumArtController

**Files:**
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/home/music/HomeAlbumArtController.kt`
- Modify: `app/src/test/java/com/ruben/launcherruby/ui/home/dashboard/HomeAlbumArtLayoutContractTest.kt`
- Modify: `app/src/test/java/com/ruben/launcherruby/ui/home/music/HomeMusicBackdropIntegrationContractTest.kt`

**Interfaces:**
- Consumes: controlador visual de Task 2 y resource owner de Task 3.
- Produces: `HomeAlbumArtController` sin Jobs, tickets ni cache visual, pero con aplicacion visual intacta.

- [ ] **Step 1: Escribir contratos fallidos de propiedad**

Verificar:

```kotlin
@Test fun albumArtControllerDelegatesVisualEffectsOwnership() {
    val controller = controllerSource()

    assertTrue(controller.contains("HomeAlbumArtVisualEffectsController("))
    listOf(
        "blurJob",
        "paletteJob",
        "cachePaletteKey",
        "cachePaletteResult",
        "paletteSolicitadaKey"
    ).forEach { removed -> assertFalse(controller.contains(removed)) }
    assertTrue(controller.contains("visualEffectsController.requestAura("))
    assertTrue(controller.contains("visualEffectsController.requestPalette("))
    assertTrue(controller.contains("private fun aplicarPaletteResult("))
}
```

Actualizar el contrato del resource owner para las tres delegaciones de lifecycle y conservar la llamada unica a `BlurUtils::releaseAsync`.

- [ ] **Step 2: Ejecutar y confirmar el fallo**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.ui.home.dashboard.HomeAlbumArtLayoutContractTest --tests com.ruben.launcherruby.ui.home.music.HomeMusicBackdropIntegrationContractTest
```

Expected: FAIL porque el controlador aun posee los Jobs/cache.

- [ ] **Step 3: Crear y conectar el controlador visual**

```kotlin
private val visualEffectsController = HomeAlbumArtVisualEffectsController(
    scope = lifecycleScope
)
```

Eliminar `blurJob`, `paletteJob`, las tres variables de cache/solicitud y sus imports de coroutines ya innecesarios. Mantener `dynamicMusicPaletteApplied`.

Anadir un unico helper de identidad compartido por aura y Palette:

```kotlin
private fun artworkIdentity(bitmap: Bitmap) = ArtworkIdentity(
    bitmapIdentity = System.identityHashCode(bitmap),
    generationId = bitmap.generationId
)
```

- [ ] **Step 4: Delegar aura sin alterar condiciones**

`aplicarEfectoAura` debe conservar las cuatro condiciones actuales. Si se cumplen, calcular `ArtworkIdentity`, solicitar aura y usar exactamente:

```kotlin
produce = { BlurUtils.createGlassmorphismAura(appContext, bitmap) }
canDeliver = { presentationLifecycle.allowsDecorativeWork }
onReady = { blurred -> views.albumGlowView?.setImageBitmap(blurred) }
```

Si no se cumplen, llamar `visualEffectsController.cancelAura()` y limpiar `albumGlowView`.

- [ ] **Step 5: Delegar Palette y conservar su aplicacion**

`aplicarFondoDinamico` debe solicitar Palette con la misma identidad:

```kotlin
visualEffectsController.requestPalette(
    identity = artworkIdentity(bitmap),
    produce = { HomePaletteExtractor.extract(bitmap) },
    canDeliver = {
        !isActivityDestroyed() &&
            latestPublication.state.esCaratulaParaPalette &&
            presentationLifecycle.allowsDecorativeWork
    },
    onReady = ::aplicarPaletteResult
)
```

Cuando Palette no corresponda, sustituir `paletteJob?.cancel()` por `visualEffectsController.cancelPalette()`. Eliminar `paletteKey`; no modificar `aplicarPaletteResult`.

- [ ] **Step 6: Delegar lifecycle y memoria**

- `onResume`: llamar `visualEffectsController.onResume()` antes de republicar artwork.
- `onPause`: llamar `visualEffectsController.onPause()` y eliminar cancelaciones directas.
- Resource owner: conectar `onMemoryPressure` para UI hidden/low memory y `onDestroy` para destruccion.
- `onTrimMemory` y `onLowMemory`: eliminar limpieza directa de cache y conservar `dynamicMusicPaletteApplied = false` donde ya existia.
- `onDestroy`: el resource owner debe destruir efectos antes del release global; no llamar dos veces.

- [ ] **Step 7: Ejecutar pruebas especificas**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.ui.home.music.HomeAlbumArtVisualEffects*' --tests com.ruben.launcherruby.ui.home.music.HomeMusicBlurResourceOwnerTest --tests com.ruben.launcherruby.ui.home.music.HomeMusicBackdropIntegrationContractTest --tests com.ruben.launcherruby.ui.home.dashboard.HomeAlbumArtLayoutContractTest --tests com.ruben.launcherruby.ui.home.HomeLifecycleContractTest
```

Expected: PASS.

- [ ] **Step 8: Revisar ausencia de cambios visuales y buffers reciclados**

```bash
git diff -- app/src/main/res app/src/main/java/com/ruben/launcherruby/ui/home/music/HomeAlbumArtController.kt
rg -n "\.recycle\(\)" app/src/main/java/com/ruben/launcherruby/ui/home/music/HomeAlbumArtVisualEffectsController.kt
```

Expected: ningun recurso modificado; sin `recycle()` en el controlador visual; condiciones, callbacks de vistas y `aplicarPaletteResult` conservados.

- [ ] **Step 9: Commit**

```bash
git add app/src/main/java/com/ruben/launcherruby/ui/home/music/HomeAlbumArtController.kt app/src/test/java/com/ruben/launcherruby/ui/home/dashboard/HomeAlbumArtLayoutContractTest.kt app/src/test/java/com/ruben/launcherruby/ui/home/music/HomeMusicBackdropIntegrationContractTest.kt
git commit -m "refactor: delegate album art visual effects"
```

---

### Task 5: Verificacion integral y Graphify

**Files:**
- Modify: `graphify-out/*` solo si la actualizacion genera cambios rastreados.

**Interfaces:**
- Consumes: Tasks 1-4 integradas.
- Produces: evidencia final sin APK.

- [ ] **Step 1: Ejecutar suite y Lint**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest lintDebug
```

Expected: BUILD SUCCESSFUL.

- [ ] **Step 2: Verificar propiedad y ausencia de reciclado**

```bash
rg -n "blurJob|paletteJob|cachePaletteKey|cachePaletteResult|paletteSolicitadaKey" app/src/main/java/com/ruben/launcherruby/ui/home/music/HomeAlbumArtController.kt
rg -n "\.recycle\(\)" app/src/main/java/com/ruben/launcherruby/ui/home/music/HomeAlbumArtVisualEffectsController.kt
git diff --check
git status --short
```

Expected: sin coincidencias ni errores; arbol limpio antes de Graphify.

- [ ] **Step 3: Actualizar Graphify**

```bash
graphify update .
```

Expected: actualizacion incremental correcta.

- [ ] **Step 4: Confirmar cambios rastreados**

```bash
git status --short graphify-out
```

Si muestra archivos, crear un commit separado:

```bash
git add graphify-out
git commit -m "docs: update graph after visual effects refactor"
```

Si no muestra archivos, no crear commit.
