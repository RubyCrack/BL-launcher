# Home Music Mode Controls Controller Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Extraer de `HomeActivity` la presentacion de shuffle, repeat y colores de progreso sin alterar su comportamiento ni su aspecto.

**Architecture:** `HomeMusicModeControlsController` sera una clase sincronica y comprobable en JVM que transforma el estado musical en operaciones sobre `HomeMusicModeControlsViewPort`. Un adaptador privado basado en `HomeViews` aplicara esas operaciones a las vistas Android actuales; `HomeActivity` conservara listeners, comandos, estado y resolucion del acento.

**Tech Stack:** Kotlin, Android Views, JUnit 4, Gradle Android.

**Spec:** `docs/superpowers/specs/2026-09-01-home-music-mode-controls-controller-design.md`

## Global Constraints

- No modificar layouts, drawables, preferencias, `MusicManager`, listeners ni comandos multimedia.
- Classic conserva `ic_classic_repeat` y `ic_classic_repeat_one`; Card y Performance conservan `ic_repeat` y `ic_repeat_one`.
- Radio oculta ambos modos; Spotify reserva ambos controles; alpha deshabilitado `0.45f`; tinte inactivo `0x80FFFFFF`.
- La pista de progreso conserva el acento con alpha `51`.
- El controlador no mantiene estado, no crea callbacks y no inicia trabajo asincrono.

---

### Task 1: Controlador comprobable de modos y progreso

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/ui/home/music/HomeMusicModeControlsController.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/ui/home/music/HomeMusicModeControlsControllerTest.kt`

**Interfaces:**
- Consumes: `MusicManager.MusicState`, `MusicModeControlsPolicy.resolve(...)`, `HomeViews` y recursos drawable existentes.
- Produces: `HomeMusicModeControlsController.render(state, isRadio, useClassicPresentation, accent)` y `applyProgressColor(color)`.

- [ ] **Step 1: Escribir tests fallidos del contrato de renderizado**

Crear un `FakeViewPort` que registre los argumentos de:

```kotlin
interface HomeMusicModeControlsViewPort {
    fun renderShuffle(visible: Boolean, enabled: Boolean, alpha: Float, tintColor: Int)
    fun renderRepeat(visible: Boolean, enabled: Boolean, alpha: Float, iconRes: Int, tintColor: Int)
    fun applyProgressColors(progressColor: Int, trackColor: Int)
}
```

Cubrir de forma separada: radio oculta ambos controles; Spotify Classic reserva ambos controles y usa icono Classic; repeat-one usa el icono correspondiente; una fuente no Classic sigue capacidades publicadas; shuffle/repeat activos usan el acento; el progreso calcula la pista con alpha `51`.

- [ ] **Step 2: Ejecutar el test y verificar RED**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.ui.home.music.HomeMusicModeControlsControllerTest`

Expected: FAIL porque `HomeMusicModeControlsController` y su puerto todavia no existen.

- [ ] **Step 3: Implementar el controlador minimo y el adaptador Android**

Crear la clase con constructor primario sobre el puerto y constructor secundario sobre `HomeViews`. La presentacion Classic se obtiene con `MusicModeControlsPolicy.resolve`; Card/Performance usa las capacidades publicadas. El adaptador debe tratar las vistas nulas como no-op y aplicar visibilidad, enabled, alpha, tintes, iconos y colores a las tres variantes de progreso.

- [ ] **Step 4: Ejecutar el test y verificar GREEN**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.ui.home.music.HomeMusicModeControlsControllerTest`

Expected: PASS.

- [ ] **Step 5: Revisar que el controlador no posee estado o ciclo de vida**

Confirmar que no contiene `CoroutineScope`, `Job`, `Handler`, listeners, preferencias ni referencias a `Activity`/`Context`.

### Task 2: Integracion conservadora en Home

**Files:**
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt`
- Modify: `app/src/test/java/com/ruben/launcherruby/ui/home/dashboard/HomeClassicDashboardControllerContractTest.kt`

**Interfaces:**
- Consumes: `HomeMusicModeControlsController(views)` de Task 1.
- Produces: delegacion de `updateModes` y de los cambios de color de progreso al controlador.

- [ ] **Step 1: Actualizar primero el test de contrato**

Exigir que `HomeActivity` construya `HomeMusicModeControlsController(views)`, que `actualizarShuffleRepeat` delegue con `esRadioActiva()`, `classicDashboard != null` y `colorAcentoActual()`, y que `aplicarColorProgreso` delegue a `applyProgressColor`. Exigir tambien que `HomeActivity` ya no contenga la logica de iconos, tintes ni `ColorUtils.setAlphaComponent(color, 51)`.

- [ ] **Step 2: Ejecutar el contrato y verificar RED**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.ui.home.dashboard.HomeClassicDashboardControllerContractTest`

Expected: FAIL porque la actividad aun posee el renderizado.

- [ ] **Step 3: Integrar y retirar solo la logica trasladada**

Agregar `musicModeControlsController` junto a los controladores musicales. Mantener las funciones puente para no alterar los callbacks existentes, pero reducirlas a:

```kotlin
private fun actualizarShuffleRepeat(state: MusicManager.MusicState) {
    musicModeControlsController.render(
        state = state,
        isRadio = musicManager.esRadioActiva(),
        useClassicPresentation = classicDashboard != null,
        accent = colorAcentoActual()
    )
}

private fun aplicarColorProgreso(color: Int) {
    musicModeControlsController.applyProgressColor(color)
}
```

Eliminar `renderShuffleButton` y `renderRepeatButton`, y limpiar imports que queden sin uso.

- [ ] **Step 4: Ejecutar tests focalizados y verificar GREEN**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.ui.home.music.*' --tests com.ruben.launcherruby.ui.home.dashboard.HomeClassicDashboardControllerContractTest`

Expected: PASS.

### Task 3: Verificacion integral y cierre

**Files:**
- Modify: `graphify-out/*` mediante `graphify update .`

**Interfaces:**
- Consumes: implementacion integrada de Tasks 1 y 2.
- Produces: rama verificada y grafo actualizado.

- [ ] **Step 1: Ejecutar verificaciones completas**

Run: `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest lintDebug`

Expected: BUILD SUCCESSFUL sin regresiones.

- [ ] **Step 2: Comprobar formato del diff**

Run: `git diff --check`

Expected: sin salida.

- [ ] **Step 3: Actualizar Graphify**

Run: `graphify update .`

Expected: grafo actualizado; cualquier advertencia de parser preexistente se documenta sin confundirla con un fallo Kotlin.

- [ ] **Step 4: Revisar el diff y crear el commit de implementacion**

Registrar exclusivamente controlador, tests, integracion, contrato y artefactos Graphify generados por la actualizacion.
