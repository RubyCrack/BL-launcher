# Classic Music Readability And Next Track Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Mejorar la legibilidad musical de Classic y mostrar título/artista de la siguiente pista cuando la MediaSession activa publique una cola válida.

**Architecture:** Un resolver Kotlin puro transforma modelos de cola simples en `NextTrack?`; `MusicSessionConnectionController` notifica cambios y `MusicManager` publica un `StateFlow` separado. Classic enlaza una fila opcional y usa la paleta ya calculada para resolver colores de progreso con contraste, sin afectar Card/Performance.

**Tech Stack:** Kotlin, Android MediaSession/MediaController, XML/ViewBinding, StateFlow, JUnit 4 y Gradle.

## Global Constraints

- Conservar los modos de carátula cuadrada y vinilo y su preferencia por perfil.
- Eliminar solo en Classic el glow que aparenta selección.
- Usar 22sp para título, 16sp para artista y 14sp para siguiente pista.
- Consultar exclusivamente MediaSession; no añadir OAuth, Spotify SDK/Web API ni Deezer SDK.
- Ocultar la siguiente pista con `GONE` ante cola ausente, ambigua o incompleta.
- Mantener line, block y ring, seek de 48dp y cero asignaciones nuevas en `onDraw()`.
- No modificar Card, Performance, radio ni acciones multimedia.

---

### Task 1: Resolver puro de siguiente pista

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/features/music/queue/MusicNextTrackResolver.kt`
- Test: `app/src/test/java/com/ruben/launcherruby/features/music/queue/MusicNextTrackResolverTest.kt`

**Interfaces:**
- Consumes: `CurrentTrack(activeQueueItemId: Long?, mediaId: String, title: String, artist: String)` y `List<QueueTrack>`.
- Produces: `NextTrack(title: String, artist: String)` mediante `MusicNextTrackResolver.resolve(current, queue): NextTrack?`.

- [x] **Step 1:** Escribir pruebas para queue ID, media ID, fallback título/artista, coincidencia ambigua, último elemento, cola vacía y siguiente sin datos.
- [x] **Step 2:** Ejecutar `MusicNextTrackResolverTest` y confirmar fallo por símbolos ausentes.
- [x] **Step 3:** Implementar normalización y resolución ordenada sin dependencias Android.
- [x] **Step 4:** Repetir la prueba y confirmar que pasa.

### Task 2: Publicación y ciclo de vida de cola MediaSession

**Files:**
- Modify: `app/src/main/java/com/ruben/launcherruby/features/music/session/MusicSessionConnectionController.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/features/music/MusicManager.kt`
- Test: `app/src/test/java/com/ruben/launcherruby/features/music/session/MusicSessionConnectionControllerContractTest.kt`
- Test: `app/src/test/java/com/ruben/launcherruby/features/music/MusicManagerNextTrackContractTest.kt`

**Interfaces:**
- Consumes: `MediaController.queue`, `PlaybackState.activeQueueItemId` y metadatos actuales.
- Produces: `MusicManager.nextTrack: StateFlow<NextTrack?>` y callback `onQueueChanged(MediaController?)`.

- [x] **Step 1:** Escribir contratos para callback inicial/de cambio, flow separado, conversión de QueueItem y limpiezas en cambio de sesión/stop/radio.
- [x] **Step 2:** Ejecutar ambas clases y confirmar los fallos esperados.
- [x] **Step 3:** Añadir callback de cola al controlador y publicar/limpiar el flow desde MusicManager usando el resolver.
- [x] **Step 4:** Repetir ambas clases y las pruebas de sesión existentes.

### Task 3: Carátula, tipografía y fila de siguiente pista en Classic

**Files:**
- Modify: `app/src/main/res/layout/activity_home.xml`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/home/HomeViews.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/home/dashboard/HomeClassicDashboardController.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt`
- Create: `app/src/main/java/com/ruben/launcherruby/ui/home/music/NextTrackTextFormatter.kt`
- Test: `app/src/test/java/com/ruben/launcherruby/ui/home/dashboard/HomeClassicLayoutContractTest.kt`
- Test: `app/src/test/java/com/ruben/launcherruby/ui/home/music/NextTrackTextFormatterTest.kt`

**Interfaces:**
- Consumes: `MusicManager.nextTrack`.
- Produces: `txtNextTrack` con texto `Siguiente · título — artista` o `GONE`.

- [x] **Step 1:** Escribir contratos de tamaños, glow oculto, fila exclusiva de Classic y formatter con campos parciales.
- [x] **Step 2:** Ejecutar las pruebas y confirmar los fallos.
- [x] **Step 3:** Ajustar XML/binding, formatear el texto y colectar el flow dentro de `repeatOnLifecycle(STARTED)`.
- [x] **Step 4:** Repetir pruebas de layout, formatter y bindings de los tres dashboards.

### Task 4: Contraste adaptativo de progreso

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/ui/home/music/MusicProgressContrastResolver.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/home/music/HomeAlbumArtController.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt`
- Modify: `app/src/main/res/layout/activity_home.xml`
- Create: `app/src/main/res/drawable/bg_classic_music_progress_contrast.xml`
- Test: `app/src/test/java/com/ruben/launcherruby/ui/home/music/MusicProgressContrastResolverTest.kt`
- Test: `app/src/test/java/com/ruben/launcherruby/ui/home/dashboard/HomeClassicLayoutContractTest.kt`

**Interfaces:**
- Consumes: acento y fondo `dimmed` de `HomePaletteExtractor.Result`.
- Produces: `Colors(active, track)` con contraste mínimo y cápsula negra al 24% detrás de line/block/ring.

- [x] **Step 1:** Escribir pruebas de acento ya legible, acento similar al fondo y fondos claros/oscuros.
- [x] **Step 2:** Ejecutar las pruebas y confirmar fallo por resolver/cápsula ausentes.
- [x] **Step 3:** Implementar cálculo WCAG puro, propagar fondo de paleta y aplicar active/track a los tres estilos.
- [x] **Step 4:** Repetir pruebas focalizadas y confirmar que no hay asignaciones en `onDraw()`.

### Task 5: Integración y QA

**Files:**
- Verify all modified files.

**Interfaces:**
- Consumes: tareas 1-4.
- Produces: APK Debug y captura 1280x720 verificables.

- [x] **Step 1:** Ejecutar todas las pruebas focalizadas de música, sesión y Classic.
- [x] **Step 2:** Ejecutar `testDebugUnitTest assembleDebug`.
- [x] **Step 3:** Ejecutar `git diff --check` y revisar aislamiento de Card/Performance.
- [x] **Step 4:** Instalar en emulador 1280x720 y revisar carátula cuadrada/vinilo, cola ausente y contraste visual.
