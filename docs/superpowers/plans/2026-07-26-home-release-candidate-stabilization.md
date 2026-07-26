# Home Release Candidate Stabilization Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Probar y reforzar la integracion de arranque, perfiles y caratulas de Home sin radio, instrumentacion ni APK.

**Architecture:** Extraer la transaccion de archivos a un componente JVM generico con codec inyectado, mantener `AlbumArtSnapshotStore` como adaptador Android/IO y modelar el dimensionado mediante una politica pura. Completar la evidencia con estados de escritura reintentables y escenarios que encadenen las politicas de produccion existentes.

**Tech Stack:** Kotlin, JUnit 4, `java.io.File`, `java.nio.file.Files`, coroutines y Android `Bitmap` en el adaptador de produccion.

## Global Constraints

- Min SDK 28 y ninguna API posterior a 28.
- Sin dependencias nuevas, Robolectric ni pruebas instrumentadas.
- Sin acceso a disco o compresion en Main.
- Sin caches, loops, handlers o animaciones nuevas.
- Sin cambios visuales, de navegacion, `MediaSession`, telemetria o auto-launch.
- No ejecutar `assembleDebug` ni generar una APK.
- Usar TDD: cada cambio de produccion debe nacer de una prueba que falle por el motivo esperado.

---

### Task 1: Transaccion JVM de snapshots

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/features/music/artwork/AlbumArtSnapshotDiskStore.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/features/music/artwork/AlbumArtSnapshotDiskStoreTest.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/features/music/artwork/AlbumArtSnapshotStore.kt`

**Interfaces:**
- Produces: `internal interface AlbumArtSnapshotCodec<T>` con `encode(value, destination): Boolean` y `decode(source): T?`.
- Produces: `internal class AlbumArtSnapshotDiskStore<T>` con `read(key): T?` y `write(key, value): Boolean`.
- Consumes: `AlbumArtSnapshotFilePolicy.fileStem`, `temporaryFileName` y `shouldDeleteDuringSweep`.

- [ ] **Step 1: Escribir tests fallidos de lectura, corrupcion y barrido**

Crear un codec de texto que escriba bytes UTF-8 y devuelva `null` para el
contenido `"corrupt"`. Usar `TemporaryFolder` para probar que:

```kotlin
@Test fun read_sweepsOrphanTemporaryAndExpiredSnapshots()
@Test fun read_deletesCorruptRequestedSnapshot()
@Test fun read_keepsFreshMatchingSnapshot()
```

- [ ] **Step 2: Ejecutar los tests y verificar RED**

Run:

```bash
./gradlew testDebugUnitTest \
  --tests com.ruben.launcherruby.features.music.artwork.AlbumArtSnapshotDiskStoreTest
```

Expected: FAIL porque `AlbumArtSnapshotDiskStore` y `AlbumArtSnapshotCodec` no existen.

- [ ] **Step 3: Implementar lectura y barrido minimos**

`read` debe crear/inspeccionar el directorio solo en el hilo llamante, barrer
archivos mediante la politica existente, rechazar claves invalidas, borrar
snapshots no frescos y borrar el solicitado cuando `codec.decode` devuelva
`null`.

- [ ] **Step 4: Escribir tests fallidos de reemplazo seguro**

Cubrir:

```kotlin
@Test fun failedEncoding_preservesPreviousSnapshot()
@Test fun successfulEncoding_replacesPreviousSnapshotAndLeavesNoTemporary()
@Test fun failedMove_preservesPreviousSnapshotAndDeletesTemporary()
```

Inyectar `moveFile: (File, File) -> Boolean` para simular fallo del movimiento.

- [ ] **Step 5: Ejecutar los tests y verificar RED**

Expected: los casos de escritura fallan porque `write` aun no publica
reemplazos.

- [ ] **Step 6: Implementar escritura temporal y move con reemplazo**

El movimiento por defecto intentara:

```kotlin
Files.move(
    source.toPath(),
    destination.toPath(),
    StandardCopyOption.ATOMIC_MOVE,
    StandardCopyOption.REPLACE_EXISTING
)
```

Si `AtomicMoveNotSupportedException` ocurre, repetira con
`REPLACE_EXISTING`. Cualquier fallo devuelve `false`; el `finally` elimina el
temporal y nunca borra antes el destino valido.

- [ ] **Step 7: Adaptar `AlbumArtSnapshotStore`**

Mantener `withContext(DispatcherProvider.io)` y `snapshotMutex`. Implementar un
codec Android privado que reutilice las funciones actuales de
compresion/decodificacion y delegar `readBlocking`/`writeBlocking` al disk
store.

- [ ] **Step 8: Verificar y confirmar**

Run:

```bash
./gradlew testDebugUnitTest \
  --tests 'com.ruben.launcherruby.features.music.artwork.*'
./gradlew compileDebugKotlin --console=plain
```

Commit:

```bash
git add app/src/main/java/com/ruben/launcherruby/features/music/artwork \
  app/src/test/java/com/ruben/launcherruby/features/music/artwork
git commit -m "fix: make album snapshot transactions recoverable"
```

---

### Task 2: Dimensionado y pico de memoria

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/features/music/artwork/AlbumArtSnapshotSizingPolicy.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/features/music/artwork/AlbumArtSnapshotSizingPolicyTest.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/features/music/artwork/AlbumArtSnapshotStore.kt`

**Interfaces:**
- Produces: `AlbumArtSnapshotSize(width: Int, height: Int, estimatedBytes: Int)`.
- Produces: `AlbumArtSnapshotSizingPolicy.resolve(width, height): AlbumArtSnapshotSize?`.
- Produces: `AlbumArtSnapshotSizingPolicy.sampleSizeFor(width, height): Int`.

- [ ] **Step 1: Escribir tests fallidos de limites**

Cubrir dimensiones invalidas, no escalado de `300x300`, escalado proporcional de
`2048x1024` a `512x256`, lados minimos de un pixel y
`estimatedBytes <= 512 * 512 * 2`.

- [ ] **Step 2: Ejecutar y verificar RED**

Run:

```bash
./gradlew testDebugUnitTest \
  --tests com.ruben.launcherruby.features.music.artwork.AlbumArtSnapshotSizingPolicyTest
```

- [ ] **Step 3: Implementar la politica pura**

Usar `Long` durante multiplicaciones y conversiones para evitar overflow. El
resultado final usa dos bytes por pixel.

- [ ] **Step 4: Integrar la politica en el codec Android**

`BitmapFactory.Options.inSampleSize` consumira `sampleSizeFor`. Si el bitmap
decodificado ya es `RGB_565` y tiene exactamente el tamano objetivo, devolverlo
sin crear otra copia. Si se crea una copia, reciclar la instancia decodificada
en `finally`; nunca reciclar el bitmap recibido por `write`.

- [ ] **Step 5: Verificar y confirmar**

Run:

```bash
./gradlew testDebugUnitTest \
  --tests 'com.ruben.launcherruby.features.music.artwork.*'
./gradlew compileDebugKotlin --console=plain
```

Commit:

```bash
git add app/src/main/java/com/ruben/launcherruby/features/music/artwork \
  app/src/test/java/com/ruben/launcherruby/features/music/artwork
git commit -m "perf: bound album snapshot bitmap copies"
```

---

### Task 3: Reintento correcto de escrituras

**Files:**
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/home/music/HomeAlbumArtHandoffState.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/home/music/HomeAlbumArtController.kt`
- Modify: `app/src/test/java/com/ruben/launcherruby/ui/home/music/HomeAlbumArtHandoffStateTest.kt`

**Interfaces:**
- Replaces: `shouldPersist(write)` por `begin(write): Boolean`.
- Produces: `complete(write, success)` para cerrar solo la operacion que siga en curso.
- Keeps: `onTrimMemory()` para olvidar estado deduplicado regenerable.

- [ ] **Step 1: Escribir tests fallidos de fallo, cancelacion y finalizacion antigua**

Cubrir:

```kotlin
@Test fun failedWrite_canRetrySameBitmap()
@Test fun completedWrite_deduplicatesSameBitmap()
@Test fun staleCompletion_doesNotClearNewerInFlightWrite()
@Test fun trimMemory_forgetsCompletedAndInFlightWrites()
```

- [ ] **Step 2: Ejecutar y verificar RED**

Run:

```bash
./gradlew testDebugUnitTest \
  --tests com.ruben.launcherruby.ui.home.music.HomeAlbumArtHandoffStateTest
```

- [ ] **Step 3: Implementar estado sincronizado minimo**

Mantener `inFlight` y `completed`. `begin` rechaza coincidencias con cualquiera.
`complete` solo modifica estado si `inFlight == write`, y solo asigna
`completed = write` cuando `success` es `true`.

- [ ] **Step 4: Integrar resultado en el controlador**

Cancelar el job anterior despues de aceptar la nueva operacion. Ejecutar:

```kotlin
var success = false
try {
    success = snapshotStore.write(key, bitmap)
} finally {
    snapshotWriteState.complete(write, success)
}
```

El `finally` permite reintento tras excepcion o cancelacion.

- [ ] **Step 5: Verificar y confirmar**

Run:

```bash
./gradlew testDebugUnitTest \
  --tests com.ruben.launcherruby.ui.home.music.HomeAlbumArtHandoffStateTest
./gradlew compileDebugKotlin --console=plain
```

Commit:

```bash
git add app/src/main/java/com/ruben/launcherruby/ui/home/music \
  app/src/test/java/com/ruben/launcherruby/ui/home/music
git commit -m "fix: retry failed album snapshot writes"
```

---

### Task 4: Escenarios de candidato y contratos de ciclo de vida

**Files:**
- Create: `app/src/test/java/com/ruben/launcherruby/ui/home/HomeReleaseCandidateScenarioTest.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/ui/home/HomeLifecycleContractTest.kt`
- Modify: `app/src/test/java/com/ruben/launcherruby/ui/home/startup/HomeStagedStartupControllerTest.kt`

**Interfaces:**
- Consumes: `ProfileSessionCoordinator`, `MusicArtworkRevisionState`,
  `HomeAlbumArtHandoffState`, `HomeAlbumArtDeadlineState` y
  `HomeStagedStartupController`.
- Produces: solo evidencia de integracion; no se anade API de produccion.

- [ ] **Step 1: Escribir escenarios de perfil, fuente y metadata**

Probar secuencias:

```kotlin
@Test fun coldStartDelayedArtwork_recreationKeepsOnlyCurrentSnapshotRequest()
@Test fun profileSwitch_rejectsOldSnapshotAndAcceptsCurrentPublication()
@Test fun spotifyRadioBluetooth_rejectsLateSpotifyPublication()
@Test fun realNullRealTrackChange_animatesOnlyAcceptedNewArtwork()
@Test fun pauseResume_preservesDeadlineAndSemanticRevision()
```

El primer escenario crea un estado de Home, activa una lectura sin caratula,
publica artwork real y crea una segunda instancia. Debe demostrar que la
solicitud de la instancia anterior queda invalidada y que la instancia recreada
solo acepta la pareja perfil-paquete vigente.

- [ ] **Step 2: Escribir escenario de destruccion y recreacion**

Extender el fake scheduler para ejecutar callbacks retirados y probar que una
instancia destruida no publica etapas mientras una instancia nueva completa
exactamente una vez.

- [ ] **Step 3: Escribir contratos estaticos de `HomeActivity`**

Extraer por nombre los cuerpos de `onStop`, `onPause`, `onDestroy`,
`onTrimMemory` y `onLowMemory`; afirmar delegaciones semanticas a los
controladores sin depender de numeros de linea.

- [ ] **Step 4: Ejecutar los escenarios**

Run:

```bash
./gradlew testDebugUnitTest \
  --tests 'com.ruben.launcherruby.ui.home.*' \
  --tests 'com.ruben.launcherruby.core.startup.*' \
  --tests 'com.ruben.launcherruby.features.music.*'
```

Expected: PASS sin cambios adicionales de produccion. Si un escenario falla por
un defecto real, anadir primero el test unitario minimo que lo reproduce,
corregir solo la politica propietaria y volver a ejecutar este paso.

- [ ] **Step 5: Confirmar**

```bash
git add app/src/test/java/com/ruben/launcherruby/ui/home
git commit -m "test: cover Home release candidate scenarios"
```

---

### Task 5: Auditoria final completa sin APK

**Files:**
- Modify only if a verification failure proves a defect within this spec.

**Interfaces:**
- Consumes all deliverables from Tasks 1-4.
- Produces final evidence for every requirement in the design.

- [ ] **Step 1: Ejecutar pruebas y compilaciones**

```bash
./gradlew testDebugUnitTest compileDebugKotlin compileDebugUnitTestKotlin \
  --console=plain
```

- [ ] **Step 2: Ejecutar Android Lint**

```bash
./gradlew lintDebug --console=plain
```

- [ ] **Step 3: Ejecutar guardas de repositorio**

```bash
bash scripts/check-concurrency-patterns.sh
bash scripts/audit-code.sh quick
git diff --check master...HEAD
```

La auditoria rapida puede conservar los cinco avisos preexistentes; no puede
anadir fallos ni avisos nuevos causados por esta rama.

- [ ] **Step 4: Auditar requisitos uno a uno**

Relacionar cada escenario, garantia de archivos, limite de memoria, enlace de
ciclo de vida y restriccion Android 9 con su test o salida de compilacion.
Confirmar tambien que no existe APK nueva en el diff y que `master` sigue
intacto.

- [ ] **Step 5: Revisar estado final**

```bash
git status --short --branch
git log --oneline master..HEAD
git diff --stat master...HEAD
```
