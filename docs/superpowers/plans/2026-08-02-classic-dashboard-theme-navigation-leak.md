# Classic Dashboard Theme, Navigation And Listener Leak Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Restaurar la presentación musical anterior de Classic, espaciar su dock, tematizar estáticamente el velocímetro, abrir Ajustes desde las filas de conectividad y detener la acumulación provocada por el ciclo de vida propio de `NotificationReceiver`.

**Architecture:** Los cambios visuales permanecen bajo `HomeClassicDashboardController`; un resolver Kotlin puro deriva colores estáticos para el velocímetro y un navegador inyectable encapsula los intents de Ajustes. El listener elimina la llamada tardía a `requestUnbind()` y conserva únicamente limpieza de estado propio, con validación de contrato y LeakCanary.

**Tech Stack:** Kotlin, Android XML/ViewBinding, `GradientDrawable`, Android `Settings`, JUnit 4, LeakCanary, Gradle y ADB.

## Global Constraints

- Solo Classic cambia visualmente; Card y Performance deben conservarse.
- Mantener los estilos musicales `line`, `block` y `ring` y el seek táctil actual.
- Usar 16dp entre las seis acciones centrales del dock y mantener Aplicaciones abajo.
- El fondo del velocímetro sigue exclusivamente al tema, nunca a la carátula.
- No añadir `AnimatedGradientView`, animaciones o asignaciones en `ClassicSpeedometerView.onDraw()`.
- Las tres filas de conectividad conservan objetivos táctiles de al menos 48dp.
- No usar reflexión, proceso separado ni exclusiones de LeakCanary para el listener.
- No incluir ni revertir cambios ajenos ya presentes en el worktree.

---

### Task 1: Restaurar progreso y espaciar dock

**Files:**
- Modify: `app/src/main/res/layout/activity_home.xml`
- Modify: `app/src/main/res/layout/layout_classic_vertical_dock.xml`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/home/music/HomeAlbumArtController.kt`
- Delete: `app/src/main/java/com/ruben/launcherruby/ui/home/music/MusicProgressContrastResolver.kt`
- Delete: `app/src/main/res/drawable/bg_classic_music_progress_contrast.xml`
- Modify: `app/src/test/java/com/ruben/launcherruby/ui/home/dashboard/HomeClassicLayoutContractTest.kt`
- Delete: `app/src/test/java/com/ruben/launcherruby/ui/home/music/MusicProgressContrastResolverTest.kt`

**Interfaces:**
- Consumes: color activo de tema o paleta musical mediante `onApplyProgressColor: (Int) -> Unit`.
- Produces: progreso sin cápsula, track al 20% del activo y márgenes de dock de 16dp.

- [x] **Step 1: Escribir contratos que describan la regresión visual deseada**

Actualizar `HomeClassicLayoutContractTest` para exigir ausencia de `musicProgressContrastBase` y del drawable. Ampliar `verticalDockUsesApprovedOrderAndTouchTargets()` para extraer las tags `btnMusic`, `btnPhone`, `btnWeb`, `btnSettings` y `btnHome` y exigir `android:layout_marginTop="16dp"`; su comprobación actual mantiene `btnApps` fuera de `classicDockPrimaryActions`.

- [x] **Step 2: Ejecutar las pruebas y observar RED**

Run:
```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest \
  --tests com.ruben.launcherruby.ui.home.dashboard.HomeClassicLayoutContractTest
```

Expected: FAIL porque existe la cápsula y los márgenes siguen en 8dp.

- [x] **Step 3: Restaurar la implementación anterior**

Eliminar la vista y drawable de contraste, retirar `MusicProgressContrastResolver`, devolver `HomeAlbumArtController.onApplyProgressColor` a `(Int) -> Unit` y restaurar `HomeActivity.aplicarColorProgreso(color)` con:

```kotlin
val trackColor = ColorUtils.setAlphaComponent(color, 51)
```

Aplicar `color` y `trackColor` a línea, bloque y anillo. Cambiar únicamente los cinco `layout_marginTop` del grupo central a `16dp`.

- [x] **Step 4: Ejecutar pruebas focalizadas**

Run: el comando de Step 2 más `HomeMusicProgressLayoutContractTest` y `HomeMusicProgressAccessibilityContractTest`.

Expected: PASS.

---

### Task 2: Fondo estático temático del velocímetro

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/ui/home/dashboard/ClassicSpeedThemeStyleResolver.kt`
- Modify: `app/src/main/res/layout/activity_home.xml`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/home/dashboard/HomeClassicDashboardController.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/ui/home/dashboard/ClassicSpeedThemeStyleResolverTest.kt`
- Modify: `app/src/test/java/com/ruben/launcherruby/ui/home/dashboard/HomeClassicDashboardControllerContractTest.kt`

**Interfaces:**
- Consumes: `primary: Int`, `secondary: Int`, `accent: Int` de `ThemeManager.ThemeColors`.
- Produces: `ClassicSpeedThemeStyle(startColor: Int, endColor: Int, accentColor: Int)` y `HomeClassicDashboardController.applyThemeColors(primary, secondary, accent)`.

- [x] **Step 1: Escribir pruebas puras del resolver**

Cubrir:

```kotlin
assertEquals(darkPrimary, resolve(darkPrimary, darkSecondary, accent).startColor)
assertEquals(darkSecondary, resolve(darkPrimary, darkSecondary, accent).endColor)
assertEquals(accent, result.accentColor)
assertTrue(relativeLuminance(lightResult.startColor) < 0.35)
assertTrue(relativeLuminance(lightResult.endColor) < 0.20)
```

- [x] **Step 2: Ejecutar el resolver en RED**

Run:
```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest \
  --tests com.ruben.launcherruby.ui.home.dashboard.ClassicSpeedThemeStyleResolverTest
```

Expected: FAIL por símbolos ausentes.

- [x] **Step 3: Implementar resolución y superficie**

Implementar un resolver sin dependencias Android que preserve temas oscuros ya coloreados y derive dos tonos oscuros del acento cuando `primary` sea claro o la pareja `primary`/`secondary` sea neutra. Añadir `classicSpeedThemeBackground` como primera vista `match_parent` del card. En `applyThemeColors`, crear una sola vez por cambio:

```kotlin
GradientDrawable(
    GradientDrawable.Orientation.TL_BR,
    intArrayOf(style.startColor, style.endColor)
).apply { cornerRadius = resources.getDimension(R.dimen.classic_card_radius) }
```

Asignarlo al fondo y pasar `style.accentColor` a la aguja. Sustituir `setAccentColor()` desde `HomeActivity` por `applyThemeColors()`; el resto de widgets sigue usando el acento existente.

- [x] **Step 4: Probar propiedad e integración**

El contrato debe exigir `classicSpeedThemeBackground`, `GradientDrawable.Orientation.TL_BR`, `classicSpeedometer.setAccentColor(style.accentColor)` y que la paleta de carátula no invoque `applyThemeColors`.

Run: resolver, `HomeClassicDashboardControllerContractTest`, `HomeClassicLayoutContractTest` y `ClassicSpeedometerViewContractTest`.

Expected: PASS.

---

### Task 3: Filas de conectividad hacia Ajustes

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/ui/home/dashboard/ClassicSettingsNavigator.kt`
- Modify: `app/src/main/res/layout/activity_home.xml`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/home/dashboard/HomeClassicDashboardController.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/ui/home/dashboard/ClassicSettingsNavigatorTest.kt`
- Modify: `app/src/test/java/com/ruben/launcherruby/ui/home/dashboard/HomeClassicDashboardControllerContractTest.kt`

**Interfaces:**
- Produces: `enum class ClassicSettingsDestination(val action: String)` y `ClassicSettingsNavigator.open(destination): Boolean`.
- Consumes: función inyectada `openAction: (String) -> Boolean`; producción la adapta a `Context.startActivity()`.

- [x] **Step 1: Escribir pruebas del navegador**

Casos:

```kotlin
specific action succeeds -> only specific action attempted, returns true
specific action fails -> Settings.ACTION_SETTINGS attempted, returns true
both fail -> returns false without throwing
```

Verificar las acciones exactas de Bluetooth, Wi-Fi y ubicación.

- [x] **Step 2: Ejecutar en RED**

Run:
```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest \
  --tests com.ruben.launcherruby.ui.home.dashboard.ClassicSettingsNavigatorTest
```

Expected: FAIL por símbolos ausentes.

- [x] **Step 3: Implementar navegador y bindings**

El adaptador Android usa `Intent(action)` y captura `ActivityNotFoundException`, `SecurityException` y fallos de resolución. Marcar cada row como `clickable`, `focusable`, con `?attr/selectableItemBackground`, y enlazar:

```kotlin
binding.rowBluetooth.setOnClickListener { navigator.open(BLUETOOTH) }
binding.rowWifi.setOnClickListener { navigator.open(WIFI) }
binding.rowGps.setOnClickListener { navigator.open(LOCATION) }
```

En `destroy()`, asignar `null` a los tres listeners.

- [x] **Step 4: Ejecutar pruebas y contratos**

Expected: las tres acciones, fallback, feedback XML y limpieza pasan; no hay cambios en Card/Performance.

---

### Task 4: Ciclo de vida de NotificationReceiver

**Files:**
- Modify: `app/src/main/java/com/ruben/launcherruby/core/notifications/NotificationReceiver.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/core/notifications/NotificationReceiverLifecycleContractTest.kt`

**Interfaces:**
- Consumes: callbacks estándar `onListenerDisconnected()` y `onDestroy()`.
- Produces: limpieza idempotente de `navKey`, `NavigationState` y `weakInstance`, sin solicitar unbind durante destrucción.

- [x] **Step 1: Escribir contrato de ciclo de vida**

Extraer el cuerpo de `onDestroy()` y exigir:

```kotlin
assertTrue(body.contains("limpiarEstadoServicio()"))
assertTrue(body.contains("super.onDestroy()"))
assertFalse(body.contains("requestUnbind()"))
```

Comprobar también que `onListenerDisconnected()` limpia estado.

- [x] **Step 2: Ejecutar y observar RED**

Run:
```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest \
  --tests com.ruben.launcherruby.core.notifications.NotificationReceiverLifecycleContractTest
```

Expected: FAIL porque `onDestroy()` contiene `requestUnbind()`.

- [x] **Step 3: Aplicar el cambio mínimo**

Eliminar únicamente el bloque `requestUnbind()` y su comentario. Mantener:

```kotlin
override fun onDestroy() {
    limpiarEstadoServicio()
    super.onDestroy()
}
```

- [x] **Step 4: Ejecutar contratos y pruebas de navegación/notificaciones**

Run: contrato nuevo y `NotificationAccessPolicyTest`.

Expected: PASS.

---

### Task 5: Verificación integral y LeakCanary

**Files:**
- Modify: `docs/superpowers/plans/2026-08-02-classic-dashboard-theme-navigation-leak.md` para marcar pasos ejecutados.

**Interfaces:**
- Consumes: Tasks 1-4.
- Produces: APK debug verificado, capturas y evidencia del ciclo de vida.

- [x] **Step 1: Ejecutar toda la suite y compilar**

Run:
```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest assembleDebug --console=plain
git diff --check
```

Expected: BUILD SUCCESSFUL y diff limpio.

- [x] **Step 2: Instalar y comprobar Classic oscuro**

Instalar `app-debug.apk`, abrir `HomeActivity`, capturar 1280x720 y verificar: progreso sin cápsula, dock a 16dp, Aplicaciones abajo, fondo oscuro temático y aguja con acento.

- [x] **Step 3: Comprobar tema Light y filas**

Cambiar a `Light`, confirmar degradado oscuro legible y abrir cada fila. Verificar que Bluetooth, Wi-Fi y GPS llegan a su pantalla o al fallback y que Back retorna al launcher.

- [x] **Step 4: Validar acumulación del listener**

Registrar el contador inicial de LeakCanary. Alternar de forma controlada el grant del listener con `cmd notification disallow_listener` / `allow_listener` cinco veces, esperando a que termine cada transición. Forzar GC/análisis y comparar:

- Cero crecimiento: hipótesis confirmada.
- Una retención estable sin crecimiento: documentar limitación framework/OEM.
- Crecimiento por ciclo: no declarar resuelto; conservar trazas y volver a investigación.

- [x] **Step 5: Revisar aislamiento y registrar cambios**

Comprobar `git status`, excluir archivos ajenos y crear un único commit de implementación con mensaje:

```bash
git commit -m "feat: refine classic theme and connectivity"
```

## Execution Evidence

- Suite unitaria completa y `assembleDebug`: `BUILD SUCCESSFUL`.
- Classic oscuro a 1280x720: progreso fino sin cápsula, dock a 16dp, Apps abajo y velocímetro con degradado/aguja del tema.
- Tema Light: el resolver puro verifica dos tonos oscuros legibles derivados del acento; el cambio manual de preferencia no seleccionó el perfil activo del emulador y se restauró a `Dark` al terminar.
- Wi-Fi y GPS abren directamente sus actividades de Ajustes. La imagen Android 9 probada resuelve Bluetooth, pero su actividad se cierra porque el hardware emulado no ofrece configuración Bluetooth; el fallback y la selección OEM están cubiertos por pruebas.
- Cinco ciclos controlados del listener dejaron una única retención estable de 2.2 kB desde JNI en `NotificationListenerWrapper`, sin crecer a cinco ni volver a las 33 instancias. Se documenta como retención framework/OEM de API 28, sin reflexión ni exclusiones de LeakCanary.
