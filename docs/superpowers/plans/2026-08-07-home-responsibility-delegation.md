# Home Responsibility Delegation Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Extraer navegacion, Performance Safety y modo nocturno de `HomeActivity` sin cambiar el comportamiento visible ni funcional del Home.

**Architecture:** `HomeActivity` conserva ciclo de vida, collectors y gestores Android. Tres controladores pequenos reciben los estados ya disponibles; politicas puras y contratos de Activity protegen las decisiones actuales y evitan duplicacion.

**Tech Stack:** Kotlin, Android Views/ViewBinding, StateFlow existente, JUnit 4 y Gradle.

## Global Constraints

- Compatibilidad minima Android 9 / API 28.
- No modificar XML, recursos, preferencias persistidas ni comportamiento visual.
- No cambiar cadencias, umbrales, orden de collectors o fuentes de datos.
- No crear scopes, handlers, receivers, polling ni un `HomeCoordinator`.
- `HomeActivity` sigue siendo duena del ciclo de vida, permisos, collectors y gestores.
- No tocar los cambios locales de Classic o LeakCanary del checkout principal.
- No generar APK.

---

### Task 1: Delegar la presentacion de navegacion

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/ui/home/navigation/HomeNavigationController.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/ui/home/navigation/HomeNavigationControllerContractTest.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt`
- Modify: `app/src/test/java/com/ruben/launcherruby/ui/home/HomeLifecycleContractTest.kt`

**Interfaces:**
- Consumes: `NavigationState.State`, `NavigationState.Maneuver` y las seis vistas existentes.
- Produces: `bind(views)`, `showLoading(distance, instruction)`, `render(state)` y `clear()`.

- [ ] **Step 1: Escribir contratos en rojo**

Exigir un `NavigationViews` nullable, el mapeo exacto de todas las maniobras, distancia vacia como `"--"`, ETA vacia oculta y limpieza de referencias. Ampliar `HomeLifecycleContractTest` para exigir `HomeNavigationController.clear()` en `onDestroy`.

```kotlin
@Test
fun navigationControllerOwnsCurrentPresentationContract() {
    assertTrue(controller.contains("fun showLoading(distance: String, instruction: String)"))
    assertTrue(controller.contains("fun render(state: NavigationState.State)"))
    assertTrue(controller.contains("state.distance.ifBlank { \"--\" }"))
    assertTrue(controller.contains("fun clear()"))
}
```

- [ ] **Step 2: Ejecutar RED**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest \
  --tests com.ruben.launcherruby.ui.home.navigation.HomeNavigationControllerContractTest \
  --tests com.ruben.launcherruby.ui.home.HomeLifecycleContractTest --console=plain
```

Expected: falla porque el controlador no existe o `onDestroy` aun no delega.

- [ ] **Step 3: Implementar controlador e integracion minimos**

El controlador no recibe Context ni Activity. `bind` recibe card, progress, distance, street, turn y eta. `showLoading` conserva la ruta usada por MapManager; `render` conserva visibilidad, textos e iconos; `clear` elimina el holder.

En `HomeActivity`, enlazar tras resolver vistas, sustituir `activarNavegacionUI`, `onNavigationStateChanged`, `iconoManiobra` y la limpieza de warm resume por delegacion. Llamar a `clear()` en `onDestroy`.

- [ ] **Step 4: Ejecutar GREEN**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest \
  --tests com.ruben.launcherruby.ui.home.navigation.HomeNavigationControllerContractTest \
  --tests com.ruben.launcherruby.ui.home.HomeLifecycleContractTest \
  --tests 'com.ruben.launcherruby.features.maps.navigation.*' --console=plain
```

Expected: `BUILD SUCCESSFUL`.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/ruben/launcherruby/ui/home/navigation/HomeNavigationController.kt app/src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt app/src/test/java/com/ruben/launcherruby/ui/home/navigation/HomeNavigationControllerContractTest.kt app/src/test/java/com/ruben/launcherruby/ui/home/HomeLifecycleContractTest.kt
git commit -m "refactor: delegate home navigation presentation"
```

---

### Task 2: Delegar Performance Safety

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/ui/home/dashboard/HomePerformanceSafetyController.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/ui/home/dashboard/HomePerformanceSafetyControllerTest.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt`
- Modify: `app/src/test/java/com/ruben/launcherruby/ui/home/HomeLifecycleContractTest.kt`

**Interfaces:**
- Consumes: modo Safety, `MapSafetyState.State`, autonomia, estado CAN y proveedores Performance/FPS.
- Produces: `isActive`, `applyMode(safety, showSpeed)`, `onMapSafetyState(state)`, `onRange(rangeKm)`, `onCanLog(active)`, `refresh()` y `clear()`.

- [ ] **Step 1: Escribir pruebas en rojo**

Usar un renderer fake. Probar que no renderiza mientras esta inactivo; conserva radar/autonomia previos; renderiza ambos al activar; una entrada identica no repinta; Performance/FPS se consultan al refrescar. Exigir en el contrato de Activity la delegacion de entradas y `clear()`.

```kotlin
@Test
fun latestInputsAreRenderedWhenSafetyBecomesActive() {
    controller.onRange(420)
    controller.onMapSafetyState(stateWithRadar)
    controller.applyMode(safety = true, showSpeed = true)
    assertEquals(420, renderer.snapshots.single().rangeKm)
    assertEquals("RADAR", renderer.snapshots.single().radarTitle)
}
```

- [ ] **Step 2: Ejecutar RED**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest \
  --tests com.ruben.launcherruby.ui.home.dashboard.HomePerformanceSafetyControllerTest \
  --tests com.ruben.launcherruby.ui.home.HomeLifecycleContractTest --console=plain
```

Expected: falla porque el controlador no existe.

- [ ] **Step 3: Implementar estado, renderer Android e integracion**

El `Renderer` expone `setMode(active, showSpeed)` y `render(Snapshot)`. El adaptador Android actualiza los mismos bindings, `SafeRouteView`, Card y Cruise. `Snapshot` contiene radar, CAN, Performance, autonomia y FPS.

Eliminar de `HomeActivity` los cuatro caches Safety y los dos helpers de renderizado. Mantener inicio/parada de grabaciones y sustituir sus repintados por `refresh()`. Usar `isActive` para el needle sweep y visibilidad de velocidad.

- [ ] **Step 4: Ejecutar GREEN**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest \
  --tests com.ruben.launcherruby.ui.home.dashboard.HomePerformanceSafetyControllerTest \
  --tests com.ruben.launcherruby.ui.home.dashboard.HomeCardDashboardControllerContractTest \
  --tests com.ruben.launcherruby.ui.home.dashboard.HomePerformanceMusicContractTest \
  --tests com.ruben.launcherruby.ui.home.HomeLifecycleContractTest --console=plain
```

Expected: `BUILD SUCCESSFUL`.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/ruben/launcherruby/ui/home/dashboard/HomePerformanceSafetyController.kt app/src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt app/src/test/java/com/ruben/launcherruby/ui/home/dashboard/HomePerformanceSafetyControllerTest.kt app/src/test/java/com/ruben/launcherruby/ui/home/HomeLifecycleContractTest.kt
git commit -m "refactor: delegate home safety presentation"
```

---

### Task 3: Delegar modo nocturno

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/ui/home/theme/HomeNightModePolicy.kt`
- Create: `app/src/main/java/com/ruben/launcherruby/ui/home/theme/HomeNightModeController.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/ui/home/theme/HomeNightModePolicyTest.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/ui/home/theme/HomeNightModeControllerTest.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt`
- Modify: `app/src/test/java/com/ruben/launcherruby/ui/home/HomeLifecycleContractTest.kt`

**Interfaces:**
- Consumes: modo, hora inicial/final, ubicacion, luces conocidas y callbacks actuales de tema/mapa.
- Produces: `setMode(mode)`, `apply()`, `onLightsChanged(lights)`, `onLocation(location)`, `reapplyAfterMapInflation()` y `clear()`.

- [ ] **Step 1: Escribir pruebas en rojo**

Probar: `on` siempre noche, `off` siempre dia, `gps` usa solar o cae al horario, `auto` usa horario, rangos cruzando medianoche, inicio igual a fin siempre noche y alpha `1f/0.4f/0.75f`. Probar que luces no cambian tema en `on/off`, repetidos no reaplican y ubicacion solo reevalua al superar 10.000 m.

```kotlin
@Test
fun wrappedScheduleTreatsLateAndEarlyHoursAsNight() {
    assertTrue(HomeNightModePolicy.isNight("auto", 23, 21, 7, null))
    assertTrue(HomeNightModePolicy.isNight("auto", 6, 21, 7, null))
    assertFalse(HomeNightModePolicy.isNight("auto", 12, 21, 7, null))
}
```

- [ ] **Step 2: Ejecutar RED**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest \
  --tests 'com.ruben.launcherruby.ui.home.theme.*' \
  --tests com.ruben.launcherruby.ui.home.HomeLifecycleContractTest --console=plain
```

Expected: falla porque politica y controlador no existen.

- [ ] **Step 3: Implementar politica, controlador e integracion**

La politica es Kotlin puro. El controlador conserva modo, luces, noche y copia de `Location`; mantiene `Location.distanceTo`, 10.000 m y `SolarDaylightCalculator`. Recibe proveedores de hora/preferencias y callbacks `applyHeadlightTheme(Boolean?)`, `applyMapNight(Boolean)`, `applyModeAlpha(Float)`.

En `HomeActivity`, reemplazar caches y helpers nocturnos. La propiedad persistente sigue escribiendo `Prefs.Key.MODO_NOCHE`; perfil, telemetria, GPS e inflado del mapa delegan al controlador.

- [ ] **Step 4: Ejecutar GREEN**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest \
  --tests 'com.ruben.launcherruby.ui.home.theme.*' \
  --tests 'com.ruben.launcherruby.features.maps.location.*' \
  --tests com.ruben.launcherruby.ui.home.HomeLifecycleContractTest \
  --tests com.ruben.launcherruby.ui.home.map.HomeMapPresentationContractTest --console=plain
```

Expected: `BUILD SUCCESSFUL`.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/ruben/launcherruby/ui/home/theme app/src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt app/src/test/java/com/ruben/launcherruby/ui/home/theme app/src/test/java/com/ruben/launcherruby/ui/home/HomeLifecycleContractTest.kt
git commit -m "refactor: delegate home night mode"
```

---

### Task 4: Verificacion integral y aislamiento

**Files:**
- Modify: `docs/superpowers/plans/2026-08-07-home-responsibility-delegation.md`
- Verify: todos los archivos cambiados desde `54cbe85`.

- [ ] **Step 1: Ejecutar suite y compilacion**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest compileDebugKotlin --console=plain
```

Expected: `BUILD SUCCESSFUL`.

- [ ] **Step 2: Ejecutar guard y comprobaciones Git**

```bash
./scripts/check-coroutine-guard.sh
git diff --check 54cbe85..HEAD
git status --short
git diff --stat 54cbe85..HEAD
```

Expected: guard y diff pasan; solo aparecen plan, controladores, tests y `HomeActivity`.

- [ ] **Step 3: Confirmar reduccion y ausencia de recursos**

```bash
wc -l app/src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt
git diff --name-only 54cbe85..HEAD
```

Expected: `HomeActivity` tiene menos de 2.396 lineas y no hay archivos bajo `app/src/main/res`.

- [ ] **Step 4: Marcar las casillas completadas y commit**

```bash
git add docs/superpowers/plans/2026-08-07-home-responsibility-delegation.md
git commit -m "docs: record home delegation implementation"
```

