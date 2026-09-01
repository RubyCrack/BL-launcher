# Home Native Radio Presentation Controller Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Extraer de `HomeActivity` el estado y la presentacion visual de radio FM nativa sin caratula conservando exactamente su comportamiento actual.

**Architecture:** `HomeNativeRadioPresentationController` gestionara la transicion activa/inactiva mediante un puerto JVM puro. Un adaptador Android privado poseera los defaults tipograficos y de altura y escribira sobre `HomeViews`; `HomeActivity` solo delegara estados y consultara `isActive`.

**Tech Stack:** Kotlin, Android Views, JUnit 4, Gradle Android.

**Spec:** `docs/superpowers/specs/2026-09-01-home-native-radio-presentation-controller-design.md`

## Global Constraints

- No modificar deteccion de radio, RDS, controles, recursos, layouts ni animaciones.
- No fusionar con `HomeRadioWaveController` ni cambiar sus permisos, captura o politica termica.
- Mantener alturas FM de `52dp` en Card y `72dp` en Classic/Performance.
- Mantener las vistas nulas como no-op y las publicaciones repetidas como no-op.
- No introducir `Context`, `Activity`, coroutines, handlers ni listeners en el controlador.

---

### Task 1: Estado de presentacion FM comprobable

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/ui/home/music/HomeNativeRadioPresentationController.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/ui/home/music/HomeNativeRadioPresentationControllerTest.kt`

**Interfaces:**
- Consumes: `MusicManager.MusicState.esRadioNativaSinCaratula` y `isCard: () -> Boolean`.
- Produces: `cacheDefaults()`, `render(state: MusicManager.MusicState)` e `isActive: Boolean`.

- [ ] **Step 1: Escribir tests fallidos del estado y las transiciones**

Definir en el test un puerto falso para:

```kotlin
interface HomeNativeRadioPresentationViewPort {
    fun cacheDefaults()
    fun render(active: Boolean, isCard: Boolean)
}
```

Comprobar por separado: estado inicial inactivo; primer estado no-FM no renderiza; entrada FM renderiza una vez y activa `isActive`; repeticion FM no renderiza; salida FM renderiza una vez y desactiva `isActive`; el flag Card se entrega al puerto.

- [ ] **Step 2: Ejecutar RED**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.ui.home.music.HomeNativeRadioPresentationControllerTest`

Expected: FAIL por referencias no resueltas al controlador y al puerto.

- [ ] **Step 3: Implementar el controlador minimo**

Crear un constructor primario con el puerto y `isCard`. `render` debe derivar el nuevo valor, retornar si coincide con `isActive`, actualizar `isActive` y llamar al puerto una sola vez. `cacheDefaults` delega en el puerto.

- [ ] **Step 4: Ejecutar GREEN**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.ui.home.music.HomeNativeRadioPresentationControllerTest`

Expected: PASS.

### Task 2: Adaptador visual Android

**Files:**
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/home/music/HomeNativeRadioPresentationController.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/ui/home/music/HomeNativeRadioPresentationContractTest.kt`

**Interfaces:**
- Consumes: `HomeViews`, `density: Float` e `isCard: () -> Boolean`.
- Produces: constructor secundario `HomeNativeRadioPresentationController(views, density, isCard)`.

- [ ] **Step 1: Escribir primero el contrato fallido del adaptador**

Exigir que el archivo del controlador contenga la captura positiva e idempotente de altura, tamanos y typeface; cancelacion de animaciones; visibilidad/alpha de album, artista y glow; restauracion de `AutoResizeTextView`; y alturas `FM_WAVE_CARD_HEIGHT_DP = 52f` y `FM_WAVE_HEIGHT_DP = 72f`.

- [ ] **Step 2: Ejecutar RED del contrato**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.ui.home.music.HomeNativeRadioPresentationContractTest`

Expected: FAIL porque el adaptador Android todavia no existe.

- [ ] **Step 3: Implementar el adaptador privado**

Mover sin alteraciones funcionales desde Home la captura de defaults, restauracion tipografica y ajuste de onda. El target de salida usa la altura capturada positiva o `params.height`; solo reasignar `layoutParams` cuando la altura cambia.

- [ ] **Step 4: Ejecutar GREEN del controlador y contrato**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.ui.home.music.HomeNativeRadioPresentation*'`

Expected: PASS.

### Task 3: Integracion conservadora en HomeActivity

**Files:**
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt`
- Modify: `app/src/test/java/com/ruben/launcherruby/ui/home/music/HomeNativeRadioPresentationContractTest.kt`

**Interfaces:**
- Consumes: constructor Android, `cacheDefaults()`, `render(state)` e `isActive`.
- Produces: `HomeActivity` sin campos, funciones ni constantes visuales FM.

- [ ] **Step 1: Ampliar primero el contrato de integracion**

Exigir que Home construya el controlador con `views`, densidad y `ui is Binding.Card`; que `finishDeferredViewBindings()` llame `cacheDefaults()`; que `updateNativeRadio` delegue en `render`; y que caratula/glow consulten `isActive`. Exigir que Home ya no contenga `fmTunerModeActive`, defaults tipograficos/de onda, `restablecerTextoCancion`, `configurarRadioWaveSintonizador` ni constantes `FM_WAVE_*`.

- [ ] **Step 2: Ejecutar RED de integracion**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.ui.home.music.HomeNativeRadioPresentationContractTest`

Expected: FAIL mientras Home siga poseyendo la implementacion antigua.

- [ ] **Step 3: Delegar y limpiar HomeActivity**

Agregar la propiedad lazy del controlador, sustituir `fmTunerActive = { fmTunerModeActive }` por `isActive`, sustituir el callback por `render`, mover el cache a `cacheDefaults`, actualizar el guard de glow y eliminar los cinco campos, tres funciones, constantes e imports sin uso.

- [ ] **Step 4: Ejecutar tests focalizados**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.ui.home.music.*' --tests com.ruben.launcherruby.ui.home.HomeLifecycleContractTest`

Expected: PASS.

### Task 4: Verificacion y cierre

**Files:**
- Modify: `graphify-out/*` mediante `graphify update .`.

**Interfaces:**
- Consumes: extraccion integrada.
- Produces: rama verificada y grafo actualizado.

- [ ] **Step 1: Ejecutar suite completa y lint**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest lintDebug`

Expected: BUILD SUCCESSFUL.

- [ ] **Step 2: Comprobar el diff**

Run: `git diff --check`

Expected: sin salida.

- [ ] **Step 3: Actualizar Graphify**

Run: `graphify update .`

Expected: grafo actualizado; documentar por separado los avisos de parser preexistentes.

- [ ] **Step 4: Revisar y registrar la implementacion**

Comprobar que no hay cambios en `app/src/main/res`, `MusicManager` ni `HomeRadioWaveController`, y crear un commit exclusivo de la extraccion.
