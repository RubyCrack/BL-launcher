# Home Album Art Async Coordinator Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Extraer de `HomeAlbumArtController` la propiedad de los trabajos asincronos de snapshot, icono de radio y fallback, rechazando entregas obsoletas sin cambiar la presentacion visual.

**Architecture:** Un estado puro monotono identificara solicitudes vigentes y un `HomeAlbumArtAsyncCoordinator` sera el unico propietario de los cuatro `Job`. `HomeAlbumArtController` conservara decisiones, estado de handoff y renderizado; el coordinador recibira funciones de I/O y devolvera resultados mediante callbacks validados.

**Tech Stack:** Kotlin, Android SDK 28+, kotlinx.coroutines, JUnit 4, Gradle Android.

**Spec:** `docs/superpowers/specs/2026-08-26-home-album-art-async-coordinator-design.md`

## Global Constraints

- Mantener compatibilidad con Android 9, API 28.
- No cambiar layouts, drawables, colores, animaciones, crossfade, blur, Palette ni fondos.
- No cambiar los delays definidos por `AlbumArtSnapshotPolicy`.
- No introducir dependencias nuevas ni `kotlinx-coroutines-test`.
- El coordinador no puede retener `Activity`, `View` ni `HomeViews`.
- Usar `applicationContext` para snapshot e iconos.
- No generar APK; verificar con tests unitarios, `lintDebug` y `git diff --check`.

## File Structure

- Create: `app/src/main/java/com/ruben/launcherruby/ui/home/music/HomeAlbumArtAsyncRequestState.kt` - tickets monotonos y deduplicacion de solicitudes de radio.
- Create: `app/src/main/java/com/ruben/launcherruby/ui/home/music/HomeAlbumArtAsyncCoordinator.kt` - propiedad de Jobs, I/O y callbacks vigentes.
- Create: `app/src/test/java/com/ruben/launcherruby/ui/home/music/HomeAlbumArtAsyncRequestStateTest.kt` - reglas puras de sustitucion, cancelacion y destruccion.
- Create: `app/src/test/java/com/ruben/launcherruby/ui/home/music/HomeAlbumArtAsyncCoordinatorTest.kt` - cancelacion y ausencia de entregas tardias usando coroutines core.
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/home/music/HomeAlbumArtController.kt` - delegacion sin modificar renderizado.
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/home/music/HomeAlbumArtHandoffState.kt` - mantener los estados existentes; mover `HomeAlbumArtSnapshotWriteState` solo si queda usado exclusivamente por el coordinador.
- Modify: `app/src/test/java/com/ruben/launcherruby/ui/home/dashboard/HomeAlbumArtLayoutContractTest.kt` - verificar la nueva frontera en vez de campos privados.

---

### Task 1: Puerta tipada de solicitudes asincronas

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/ui/home/music/HomeAlbumArtAsyncRequestState.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/ui/home/music/HomeAlbumArtAsyncRequestStateTest.kt`

**Interfaces:**
- Consumes: `AlbumArtSnapshotKey` y `HomeAlbumArtHandoffState.PublicationToken`.
- Produces: `HomeAlbumArtAsyncSlot`, `HomeAlbumArtRadioRequest`, `HomeAlbumArtAsyncRequestState.begin`, `beginRadio`, `isCurrent`, `completeRadio`, `cancel`, `cancelAll` y `hasPendingRadio`.

- [ ] **Step 1: Escribir pruebas fallidas de tickets y radio**

Crear pruebas que expresen las reglas de sustitucion y deduplicacion:

```kotlin
class HomeAlbumArtAsyncRequestStateTest {
    @Test fun newerRequestInvalidatesPreviousTicket() {
        val state = HomeAlbumArtAsyncRequestState()
        val stale = state.begin(HomeAlbumArtAsyncSlot.SNAPSHOT_READ)
        val current = state.begin(HomeAlbumArtAsyncSlot.SNAPSHOT_READ)

        assertFalse(state.isCurrent(stale))
        assertTrue(state.isCurrent(current))
    }

    @Test fun equivalentPendingRadioRequestIsDeduplicated() {
        val state = HomeAlbumArtAsyncRequestState()
        val request = radioRequest(revision = 1L)

        val first = state.beginRadio(request)
        val duplicate = state.beginRadio(request)

        assertNotNull(first)
        assertNull(duplicate)
        assertTrue(state.hasPendingRadio)
    }

    @Test fun changedRadioRequestInvalidatesPreviousTicket() {
        val state = HomeAlbumArtAsyncRequestState()
        val old = requireNotNull(state.beginRadio(radioRequest(revision = 1L)))
        val current = requireNotNull(state.beginRadio(radioRequest(revision = 2L)))

        assertFalse(state.isCurrent(old))
        assertTrue(state.isCurrent(current))
    }

    @Test fun cancelAllRejectsEverySlotAndClearsPendingRadio() {
        val state = HomeAlbumArtAsyncRequestState()
        val snapshot = state.begin(HomeAlbumArtAsyncSlot.SNAPSHOT_READ)
        val fallback = state.begin(HomeAlbumArtAsyncSlot.FALLBACK)
        val radio = requireNotNull(state.beginRadio(radioRequest(revision = 1L)))

        state.cancelAll()

        assertFalse(state.isCurrent(snapshot))
        assertFalse(state.isCurrent(fallback))
        assertFalse(state.isCurrent(radio))
        assertFalse(state.hasPendingRadio)
    }
}
```

Anadir este helper al test para construir una identidad completa, sin dobles Android:

```kotlin
private fun radioRequest(revision: Long): HomeAlbumArtRadioRequest {
    val key = AlbumArtSnapshotKey("RUBEN", "com.jancar.radio")
    val source = MusicArtworkSource(
        packageName = "com.jancar.radio",
        title = "Radio",
        revision = revision
    )
    return HomeAlbumArtRadioRequest(
        packageName = source.packageName,
        key = key,
        publicationToken = HomeAlbumArtHandoffState.PublicationToken(source, key)
    )
}
```

- [ ] **Step 2: Ejecutar la prueba y confirmar el fallo esperado**

Run:

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.ui.home.music.HomeAlbumArtAsyncRequestStateTest
```

Expected: FAIL de compilacion porque `HomeAlbumArtAsyncRequestState` aun no existe.

- [ ] **Step 3: Implementar el estado monotono minimo**

Crear los tipos con esta API exacta:

```kotlin
internal enum class HomeAlbumArtAsyncSlot {
    SNAPSHOT_READ,
    RADIO_ICON,
    FALLBACK
}

internal data class HomeAlbumArtRadioRequest(
    val packageName: String,
    val key: AlbumArtSnapshotKey,
    val publicationToken: HomeAlbumArtHandoffState.PublicationToken
)

internal class HomeAlbumArtAsyncRequestState {
    class Ticket internal constructor(
        internal val slot: HomeAlbumArtAsyncSlot,
        internal val generation: Long
    )

    private val generations = LongArray(HomeAlbumArtAsyncSlot.values().size)
    private var activeRadioRequest: HomeAlbumArtRadioRequest? = null

    val hasPendingRadio: Boolean
        get() = activeRadioRequest != null

    fun begin(slot: HomeAlbumArtAsyncSlot): Ticket =
        Ticket(slot, ++generations[slot.ordinal])

    fun beginRadio(request: HomeAlbumArtRadioRequest): Ticket? {
        if (activeRadioRequest == request) return null
        activeRadioRequest = request
        return begin(HomeAlbumArtAsyncSlot.RADIO_ICON)
    }

    fun completeRadio(ticket: Ticket) {
        if (isCurrent(ticket)) activeRadioRequest = null
    }

    fun cancel(slot: HomeAlbumArtAsyncSlot) {
        generations[slot.ordinal]++
        if (slot == HomeAlbumArtAsyncSlot.RADIO_ICON) activeRadioRequest = null
    }

    fun cancelAll() {
        HomeAlbumArtAsyncSlot.values().forEach(::cancel)
    }

    fun isCurrent(ticket: Ticket): Boolean =
        generations[ticket.slot.ordinal] == ticket.generation
}
```

- [ ] **Step 4: Ejecutar las pruebas del estado**

Run: el comando del paso 2.

Expected: PASS.

- [ ] **Step 5: Commit del estado puro**

```bash
git add app/src/main/java/com/ruben/launcherruby/ui/home/music/HomeAlbumArtAsyncRequestState.kt app/src/test/java/com/ruben/launcherruby/ui/home/music/HomeAlbumArtAsyncRequestStateTest.kt
git commit -m "refactor: add album art async request state"
```

---

### Task 2: Coordinador propietario de Jobs

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/ui/home/music/HomeAlbumArtAsyncCoordinator.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/ui/home/music/HomeAlbumArtAsyncCoordinatorTest.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/home/music/HomeAlbumArtHandoffState.kt:130-164`

**Interfaces:**
- Consumes: `CoroutineScope`, funciones suspendidas de snapshot/icono, `HomeAlbumArtSnapshotWriteState` y `HomeAlbumArtAsyncRequestState`.
- Produces: `hasPendingRadioIcon`, `readSnapshot`, `cancelSnapshotRead`, `writeSnapshot`, `requestRadioIcon`, `cancelRadioIcon`, `scheduleFallback`, `cancelFallback`, `onTrimMemory` y `onDestroy`.

- [ ] **Step 1: Escribir pruebas fallidas del coordinador**

Usar `runBlocking`, `CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)` y `CompletableDeferred` para no incorporar dependencias. Cubrir al menos:

```kotlin
@Test fun replacingSnapshotReadCancelsFirstOperation() = runBlocking {
    val firstResult = CompletableDeferred<Bitmap?>()
    var reads = 0
    var firstCancelled = false
    val coordinator = coordinator(
        snapshotRead = {
            reads++
            if (reads == 1) {
                try {
                    firstResult.await()
                } finally {
                    firstCancelled = true
                }
            } else {
                null
            }
        }
    )

    coordinator.readSnapshot(key("spotify"), canDeliver = { true }) { }
    coordinator.readSnapshot(key("deezer"), canDeliver = { true }) { }
    yield()

    assertTrue(firstCancelled)
}

@Test fun duplicateRadioRequestStartsOnlyOneLoad() = runBlocking {
    val loading = CompletableDeferred<Drawable?>()
    var loads = 0
    val request = radioRequest(revision = 1L)
    val coordinator = coordinator(loadRadioIcon = { loads++; loading.await() })

    coordinator.requestRadioIcon(request, canDeliver = { true }) { }
    coordinator.requestRadioIcon(request, canDeliver = { true }) { }

    assertEquals(1, loads)
    loading.complete(null)
}

@Test fun destroyRejectsFallbackDelivery() = runBlocking {
    val delivered = mutableListOf<Unit>()
    val coordinator = coordinator()

    coordinator.scheduleFallback(60_000L, canDeliver = { true }) { delivered += Unit }
    coordinator.onDestroy()
    yield()

    assertTrue(delivered.isEmpty())
}
```

No ejecutar metodos de `Bitmap` o `Drawable` en JVM. Las pruebas del coordinador utilizaran resultados nulos y suspensiones controladas. Las reglas de escritura fallida, reserva sustituida y `onTrimMemory` permaneceran cubiertas por los tests de `HomeAlbumArtSnapshotWriteState` ya incluidos en `HomeAlbumArtHandoffStateTest`; no se anadira una libreria de mocking.

Usar helpers con firmas concretas para que cada test pueda inyectar solo la operacion que controla:

```kotlin
private fun coordinator(
    snapshotRead: suspend (AlbumArtSnapshotKey) -> Bitmap? = { null },
    snapshotWrite: suspend (AlbumArtSnapshotKey, Bitmap) -> Boolean = { _, _ -> false },
    cachedIcon: (String) -> Drawable? = { null },
    loadRadioIcon: suspend (String) -> Drawable? = { null }
) = HomeAlbumArtAsyncCoordinator(
    scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
    readSnapshotValue = snapshotRead,
    writeSnapshotValue = snapshotWrite,
    cachedRadioIcon = cachedIcon,
    loadRadioIconValue = loadRadioIcon
)

private fun key(packageName: String) =
    AlbumArtSnapshotKey("RUBEN", "com.example.$packageName")

private fun radioRequest(revision: Long): HomeAlbumArtRadioRequest {
    val key = AlbumArtSnapshotKey("RUBEN", "com.jancar.radio")
    val source = MusicArtworkSource(
        packageName = "com.jancar.radio",
        title = "Radio",
        revision = revision
    )
    return HomeAlbumArtRadioRequest(
        packageName = source.packageName,
        key = key,
        publicationToken = HomeAlbumArtHandoffState.PublicationToken(source, key)
    )
}
```

- [ ] **Step 2: Ejecutar las pruebas y confirmar el fallo esperado**

Run:

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.ui.home.music.HomeAlbumArtAsyncCoordinatorTest
```

Expected: FAIL de compilacion porque falta el coordinador.

- [ ] **Step 3: Implementar el coordinador con dependencias inyectables**

La firma principal sera:

```kotlin
internal class HomeAlbumArtAsyncCoordinator(
    private val scope: CoroutineScope,
    private val readSnapshotValue: suspend (AlbumArtSnapshotKey) -> Bitmap?,
    private val writeSnapshotValue: suspend (AlbumArtSnapshotKey, Bitmap) -> Boolean,
    private val cachedRadioIcon: (String) -> Drawable?,
    private val loadRadioIconValue: suspend (String) -> Drawable?,
    private val requests: HomeAlbumArtAsyncRequestState = HomeAlbumArtAsyncRequestState(),
    private val snapshotWrites: HomeAlbumArtSnapshotWriteState = HomeAlbumArtSnapshotWriteState()
) {
    val hasPendingRadioIcon: Boolean

    fun readSnapshot(
        key: AlbumArtSnapshotKey,
        canDeliver: () -> Boolean,
        onReady: (Bitmap) -> Unit
    )

    fun cancelSnapshotRead()

    fun writeSnapshot(write: HomeAlbumArtSnapshotWrite, bitmap: Bitmap)

    fun requestRadioIcon(
        request: HomeAlbumArtRadioRequest,
        canDeliver: () -> Boolean,
        onReady: (Drawable?) -> Unit
    )

    fun cancelRadioIcon()

    fun scheduleFallback(
        delayMs: Long,
        canDeliver: () -> Boolean,
        onFallback: () -> Unit
    )

    fun cancelFallback()
    fun onTrimMemory()
    fun onDestroy()
}
```

Implementar un `Job?` privado por operacion. Cada callback debe comprobar `requests.isCurrent(ticket)`, `canDeliver()` y que el coordinador no este destruido. La lectura obsoleta debe reciclar el bitmap solo cuando no este ya reciclado. `requestRadioIcon` debe cancelar la carga anterior al aceptar una solicitud distinta, pero devolver sin iniciar otra cuando `beginRadio` indique duplicado.

La escritura debe reservar con `snapshotWrites.begin(write)`, cancelar la escritura anterior y completar exactamente esa reserva en `finally`. `onTrimMemory` cancela lectura/escritura y llama `snapshotWrites.onTrimMemory()`. `onDestroy` marca destruccion antes de cancelar Jobs y ejecutar `requests.cancelAll()`.

Encapsular cada funcion inyectada de I/O con `runCatching`: lectura o icono fallidos producen `null`, escritura fallida produce `false`, y ninguna excepcion alcanza la actividad. No capturar ni transformar `CancellationException`; debe relanzarse para conservar la cancelacion estructurada.

- [ ] **Step 4: Anadir una fabrica Android sin Activity**

En el companion object, construir las dependencias reales solo con `applicationContext`:

```kotlin
fun create(context: Context, scope: CoroutineScope): HomeAlbumArtAsyncCoordinator {
    val appContext = context.applicationContext
    val store = AlbumArtSnapshotStore(appContext)
    return HomeAlbumArtAsyncCoordinator(
        scope = scope,
        readSnapshotValue = store::read,
        writeSnapshotValue = store::write,
        cachedRadioIcon = { AppIconCache[it] },
        loadRadioIconValue = { packageName -> AppIconCache.load(appContext, packageName) }
    )
}
```

- [ ] **Step 5: Ejecutar tests del coordinador y handoff**

Run:

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.ui.home.music.HomeAlbumArtAsync*' --tests com.ruben.launcherruby.ui.home.music.HomeAlbumArtHandoffStateTest
```

Expected: PASS.

- [ ] **Step 6: Commit del coordinador**

```bash
git add app/src/main/java/com/ruben/launcherruby/ui/home/music/HomeAlbumArtAsyncCoordinator.kt app/src/main/java/com/ruben/launcherruby/ui/home/music/HomeAlbumArtHandoffState.kt app/src/test/java/com/ruben/launcherruby/ui/home/music/HomeAlbumArtAsyncCoordinatorTest.kt
git commit -m "refactor: centralize album art async work"
```

---

### Task 3: Delegar HomeAlbumArtController sin cambiar renderizado

**Files:**
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/home/music/HomeAlbumArtController.kt:47-660`
- Modify: `app/src/test/java/com/ruben/launcherruby/ui/home/dashboard/HomeAlbumArtLayoutContractTest.kt:45-72`

**Interfaces:**
- Consumes: toda la API publica de `HomeAlbumArtAsyncCoordinator` creada en Task 2.
- Produces: `HomeAlbumArtController` sin `albumFallbackJob`, `albumSnapshotReadJob`, `albumSnapshotWriteJob`, `radioIconJob`, `pendingRadioIconKey`, `snapshotStore` ni `snapshotWriteState`.

- [ ] **Step 1: Cambiar primero los tests de contrato**

Reemplazar las aserciones sobre Jobs privados por contratos de responsabilidad:

```kotlin
@Test fun albumArtControllerDelegatesAsyncOwnership() {
    val controller = controllerSource()
    val coordinator = coordinatorSource()

    assertTrue(controller.contains("HomeAlbumArtAsyncCoordinator.create("))
    assertTrue(controller.contains("asyncCoordinator.onTrimMemory()"))
    assertTrue(controller.contains("asyncCoordinator.onDestroy()"))
    assertFalse(controller.contains("albumSnapshotReadJob"))
    assertFalse(controller.contains("radioIconJob"))
    assertTrue(coordinator.contains("AppIconCache.load(appContext"))
}

@Test fun trimMemoryDoesNotRecycleVisibleViewBitmaps() {
    val trimMemory = controllerSource()
        .substringAfter("fun onTrimMemory()")
        .substringBefore("fun onLowMemory()")

    assertTrue(trimMemory.contains("asyncCoordinator.onTrimMemory()"))
    assertFalse(trimMemory.contains(".recycle()"))
}
```

Actualizar `albumArtControllerOwnsRadioIconRendering`: el controlador debe conservar `renderRadioIcon`, mientras la carga `AppIconCache.load` debe existir solo en el coordinador.

- [ ] **Step 2: Ejecutar el contrato y confirmar el fallo esperado**

Run:

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.ui.home.dashboard.HomeAlbumArtLayoutContractTest
```

Expected: FAIL porque el controlador aun posee los Jobs.

- [ ] **Step 3: Sustituir estado y Jobs por el coordinador**

Crear una unica propiedad:

```kotlin
private val asyncCoordinator = HomeAlbumArtAsyncCoordinator.create(
    context = appContext,
    scope = lifecycleScope
)
```

Eliminar los cuatro Jobs, `pendingRadioIconKey`, `snapshotStore` y `snapshotWriteState`. Mantener `blurJob` y `paletteJob` sin cambios.

- [ ] **Step 4: Delegar transiciones y ciclo de vida**

Aplicar estas sustituciones semanticas:

- Entrada a radio: `cancelSnapshotRead()` y `cancelFallback()` antes de `requestRadioIcon`.
- Regreso a musica: leer `hasPendingRadioIcon` antes de `cancelRadioIcon()` para conservar `startsNewHandoff`.
- Caratula real: cancelar snapshot, radio y fallback antes de renderizar y escribir.
- `onPause`: `cancelFallback()`; blur, Palette y backdrop permanecen como estan.
- `onDestroy`: `asyncCoordinator.onDestroy()` antes de destruir recursos visuales.
- `onTrimMemory`: `asyncCoordinator.onTrimMemory()` sin reciclar drawables visibles.

- [ ] **Step 5: Delegar snapshot, radio, escritura y fallback**

`loadSnapshot` debe conservar el request y token de handoff en el callback:

```kotlin
private fun loadSnapshot(key: AlbumArtSnapshotKey) {
    if (!key.isValid) return
    val request = handoffState.activate(key)
    asyncCoordinator.readSnapshot(
        key = key,
        canDeliver = {
            val token = currentPublicationToken
            token != null &&
                !isActivityDestroyed() &&
                handoffState.accepts(request) &&
                handoffState.isCurrent(token)
        }
    ) { cached ->
        val token = currentPublicationToken
        if (token == null) {
            if (!cached.isRecycled) cached.recycle()
            return@readSnapshot
        }
        processArtwork(cached, latestPublication.state, key, token, isRealArtwork = false)
        programarFallbackCaratula(restartDeadline = true)
    }
}
```

`showRadioIcon` construira `HomeAlbumArtRadioRequest` y conservara la validacion de token, clave y `esRadio` dentro de `canDeliver`. `persistSnapshotIfEligible` seguira calculando elegibilidad e identidad, pero delegara `asyncCoordinator.writeSnapshot(write, bitmap)`.

`programarFallbackCaratula` seguira calculando `delayMs` con `fallbackLifecycle`; delegara el delay y mantendra en `canDeliver` las comprobaciones actuales de actividad, lifecycle y pausa.

- [ ] **Step 6: Ejecutar las pruebas especificas de Home musical**

Run:

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.ui.home.music.*' --tests com.ruben.launcherruby.ui.home.dashboard.HomeAlbumArtLayoutContractTest --tests com.ruben.launcherruby.ui.home.HomeLifecycleContractTest
```

Expected: PASS.

- [ ] **Step 7: Revisar que el diff no contiene cambios visuales**

Run:

```bash
git diff -- app/src/main/res app/src/main/java/com/ruben/launcherruby/ui/home/music/HomeAlbumArtController.kt
```

Expected: ningun archivo de recursos y ningun cambio en `TransitionDrawable`, `startTransition(350)`, `aplicarEfectoAura`, `aplicarFondoDinamico`, `aplicarPaletteResult` o `renderRadioIcon` salvo llamadas de cancelacion delegadas.

- [ ] **Step 8: Commit de la integracion**

```bash
git add app/src/main/java/com/ruben/launcherruby/ui/home/music/HomeAlbumArtController.kt app/src/test/java/com/ruben/launcherruby/ui/home/dashboard/HomeAlbumArtLayoutContractTest.kt
git commit -m "refactor: delegate home album art async lifecycle"
```

---

### Task 4: Verificacion integral y grafo

**Files:**
- Modify: `graphify-out/*` mediante actualizacion incremental.

**Interfaces:**
- Consumes: implementacion integrada de Tasks 1-3.
- Produces: evidencia de tests, lint y grafo actualizado; no produce APK.

- [ ] **Step 1: Ejecutar suite unitaria completa**

Run:

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest
```

Expected: BUILD SUCCESSFUL.

- [ ] **Step 2: Ejecutar Android Lint**

Run:

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew lintDebug
```

Expected: BUILD SUCCESSFUL, sin nuevos errores respecto a master.

- [ ] **Step 3: Comprobar integridad del diff**

Run:

```bash
git diff --check
git status --short
```

Expected: sin errores de whitespace; solo cambios previstos y posibles archivos generados de Graphify despues del paso siguiente.

- [ ] **Step 4: Actualizar el grafo del proyecto**

Run:

```bash
graphify update .
```

Expected: actualizacion incremental correcta de `graphify-out/`.

- [ ] **Step 5: Confirmar que el controlador ya no posee Jobs extraidos**

Run:

```bash
rg -n "albumFallbackJob|albumSnapshotReadJob|albumSnapshotWriteJob|radioIconJob|pendingRadioIconKey" app/src/main/java/com/ruben/launcherruby/ui/home/music/HomeAlbumArtController.kt
```

Expected: sin coincidencias.

- [ ] **Step 6: Commit final del grafo solo si contiene cambios rastreados**

```bash
git add graphify-out
git commit -m "docs: update graph after album art refactor"
```

Si `git status --short graphify-out` no muestra cambios, omitir este commit.
