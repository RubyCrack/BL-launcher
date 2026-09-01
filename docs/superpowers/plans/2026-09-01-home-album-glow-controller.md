# Home Album Glow Controller Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Extraer de `HomeActivity` el animador infinito, frame gate y ciclo de vida del glow de caratula sin cambiar aspecto ni reglas de activacion.

**Architecture:** Una politica pura decidira si el glow puede mostrarse. `HomeAlbumGlowController` traducira esa decision a un puerto de animacion comprobable; un adaptador Android privado poseera `ValueAnimator`, `FrameIntervalGate` y las escrituras sobre `albumGlowView`.

**Tech Stack:** Kotlin, Android `ValueAnimator`, JUnit 4, Gradle Android.

**Spec:** `docs/superpowers/specs/2026-09-01-home-album-glow-controller-design.md`

## Global Constraints

- Mantener alpha `0.4f..0.9f`, duracion `3000L`, reverse infinito y capa hardware.
- Mantener todas las reglas actuales de reproduccion, FM, movimiento, temperatura y velocidad, y bloquear de forma duradera el glow durante marcha atras.
- No modificar `HomeAlbumArtController`, layouts, recursos, Palette, blur ni backdrop.
- No introducir `Activity`, `Context`, coroutines, handlers u observers.
- Toda supresion debe cancelar, poner alpha `0f`, restaurar capa software y ocultar la vista.

---

### Task 1: Politica pura y controlador de ciclo de vida

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/ui/home/music/HomeAlbumGlowController.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/ui/home/music/HomeAlbumGlowControllerTest.kt`

**Interfaces:**
- Consumes: `MusicManager.MusicState.reproduciendo` y `HomeAlbumGlowController.Environment`.
- Produces: `update`, `updateFrameInterval`, `suppress`, `onPause` y `onDestroy`.

- [ ] **Step 1: Escribir tests RED de politica y delegacion**

Definir el puerto:

```kotlin
interface HomeAlbumGlowAnimatorPort {
    fun show()
    fun suppress()
    fun updateFrameInterval(intervalMs: Long)
    fun destroy()
}
```

Probar baseline permitido y cada bloqueo independiente: no reproduccion, movimiento desactivado, preferencia glow apagada, HOT, velocidad, radio nativa y marcha atras. Con puerto falso, comprobar que `update` llama show/suppress, `updateFrameInterval` conserva el valor, `onPause` suprime y `onDestroy` destruye.

- [ ] **Step 2: Ejecutar RED**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.ui.home.music.HomeAlbumGlowControllerTest`

Expected: FAIL por controlador, politica y puerto inexistentes.

- [ ] **Step 3: Implementar politica y controlador minimos**

Crear `Environment` con los seis booleanos de la especificacion. `HomeAlbumGlowPolicy.allows(playing, environment)` usa una conjuncion directa. El controlador no almacena estado adicional y solo traduce llamadas al puerto.

- [ ] **Step 4: Ejecutar GREEN**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.ui.home.music.HomeAlbumGlowControllerTest`

Expected: PASS.

### Task 2: Adaptador Android del animador

**Files:**
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/home/music/HomeAlbumGlowController.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/ui/home/music/HomeAlbumGlowContractTest.kt`

**Interfaces:**
- Consumes: `HomeViews.albumGlowView` y `ThermalRenderBudget.NORMAL_FRAME_INTERVAL_MS`.
- Produces: constructor secundario `HomeAlbumGlowController(views: HomeViews)`.

- [ ] **Step 1: Escribir contrato RED del adaptador**

Exigir en el archivo del controlador: `ValueAnimator.ofFloat(0.4f, 0.9f)`, duracion `3000L`, REVERSE, INFINITE, `FrameIntervalGate`, `SystemClock.uptimeMillis`, alpha inicial, capas HARDWARE/NONE, creacion lazy, inicio solo con vista no visible, y supresion alpha cero/GONE.

- [ ] **Step 2: Ejecutar RED del contrato**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.ui.home.music.HomeAlbumGlowContractTest`

Expected: FAIL porque el adaptador Android todavia no existe.

- [ ] **Step 3: Implementar adaptador privado**

El adaptador mantiene `animator: ValueAnimator?` y un unico `FrameIntervalGate`. `show` crea el animador solo si existe vista; `suppress` cancela y normaliza la superficie; `destroy` llama suppress y pone animator a null.

- [ ] **Step 4: Ejecutar tests de glow**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.ui.home.music.HomeAlbumGlow*'`

Expected: PASS.

### Task 3: Integracion completa en HomeActivity

**Files:**
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt`
- Modify: `app/src/test/java/com/ruben/launcherruby/ui/home/music/HomeAlbumGlowContractTest.kt`

**Interfaces:**
- Consumes: todas las operaciones del controlador de Tasks 1-2.
- Produces: Home sin propiedad ni configuracion directa del animador.

- [ ] **Step 1: Ampliar primero el contrato de integracion**

Exigir construccion `HomeAlbumGlowController(views)`, callback puente `updateGlow`, entorno completo, actualizacion termica de intervalo, suppress en calma termica/marcha atras/preferencias, `onPause` y `onDestroy`. Prohibir `albumGlowAnimator`, `albumGlowFrameGate`, `ValueAnimator.ofFloat` y `AnimatorListenerAdapter` dentro de Home.

- [ ] **Step 2: Ejecutar RED de integracion**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.ui.home.music.HomeAlbumGlowContractTest`

Expected: FAIL mientras Home conserve el animador.

- [ ] **Step 3: Integrar todas las rutas**

Crear el controlador lazy; delegar `actualizarGlowAnimador` construyendo `Environment`; sustituir cada bloque cancel/alpha/GONE por la operacion adecuada; sustituir frame gate termico; eliminar campos e imports Android del animador.

- [ ] **Step 4: Ejecutar tests focalizados**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.ui.home.music.*' --tests com.ruben.launcherruby.ui.home.HomeLifecycleContractTest --tests com.ruben.launcherruby.ui.home.telemetry.HomeThermalBudgetControllerTest`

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

- [ ] **Step 2: Comprobar diff y alcance**

Run: `git diff --check` y `git diff --name-only`.

Expected: sin errores y sin cambios en recursos, `MusicManager` ni `HomeAlbumArtController`.

- [ ] **Step 3: Actualizar Graphify**

Run: `graphify update .`

Expected: grafo actualizado; separar avisos de parser preexistentes.

- [ ] **Step 4: Revisar y registrar**

Revisar todas las rutas de supresion y crear un commit exclusivo de la extraccion.
