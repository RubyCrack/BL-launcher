# Classic Dashboard Visual Refinement Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Corregir el dock, la tarjeta musical y el velocímetro del dashboard Classic para reproducir la composición de referencia en 1280x720.

**Architecture:** El XML controla capas, distribución y targets táctiles; una política Kotlin pura decide la presentación de shuffle/repeat; `ClassicSpeedometerView` conserva el dibujo y precalcula toda la geometría en `onSizeChanged()`. Los controladores y fuentes de telemetría existentes no cambian.

**Tech Stack:** Android XML, Kotlin, custom `View`/Canvas, JUnit 4 y Gradle.

## Global Constraints

- Apps permanece anclado abajo; las otras seis acciones quedan centradas con al menos 8dp.
- Los cinco controles musicales aparecen en orden `shuffle`, anterior, play/pausa, siguiente, repeat.
- Spotify mantiene shuffle/repeat visibles aunque todavía no anuncie capacidades; en ese estado se muestran deshabilitados.
- El dial muestra un semicírculo superior completo con 19 marcas y no asigna objetos en `onDraw()`.
- No modificar volumen, clima/CAN, conectividad, Card, Performance ni Settings.
- Mantener compatibilidad visual con 1280x720 y 1024x600 y targets táctiles mínimos de 48dp.

---

### Task 1: Dock vertical centrado e iconos vectoriales

**Files:**
- Modify: `app/src/main/res/layout/layout_classic_vertical_dock.xml`
- Create: `app/src/main/res/drawable/ic_classic_settings.xml`
- Test: `app/src/test/java/com/ruben/launcherruby/ui/home/dashboard/HomeClassicLayoutContractTest.kt`

**Interfaces:**
- Consumes: dimensiones `classic_dock_width` y `classic_dock_button`.
- Produces: contenedor `classicDockPrimaryActions` con seis botones y Apps como último hijo de la raíz.

- [x] **Step 1: Ampliar el contrato para exigir grupo centrado, gap de 8dp e icono vectorial.**
- [x] **Step 2: Ejecutar `HomeClassicLayoutContractTest` y confirmar el fallo.**
- [x] **Step 3: Introducir un contenedor ponderado centrado, mover dentro las seis acciones y sustituir el bitmap de ajustes.**
- [x] **Step 4: Repetir la prueba y confirmar que pasa.**

### Task 2: Tarjeta musical full-bleed y controles estables

**Files:**
- Modify: `app/src/main/res/layout/activity_home.xml`
- Create: `app/src/main/res/drawable/ic_classic_shuffle.xml`
- Create: `app/src/main/res/drawable/ic_classic_repeat.xml`
- Create: `app/src/main/res/drawable/ic_classic_repeat_one.xml`
- Create: `app/src/main/java/com/ruben/launcherruby/ui/home/music/MusicModeControlsPolicy.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt`
- Test: `app/src/test/java/com/ruben/launcherruby/ui/home/dashboard/HomeClassicLayoutContractTest.kt`
- Test: `app/src/test/java/com/ruben/launcherruby/ui/home/music/MusicModeControlsPolicyTest.kt`

**Interfaces:**
- Consumes: `MusicManager.MusicState.paqueteApp`, `soportaShuffle`, `soportaRepeat` y estado de radio.
- Produces: `MusicModeControlsPolicy.resolve(packageName, isRadio, supportsShuffle, supportsRepeat): Presentation`.

- [x] **Step 1: Añadir pruebas de layout para fondo fuera del padding, orden de cinco botones, barra legible y drawables vectoriales.**
- [x] **Step 2: Añadir pruebas puras para Spotify visible/deshabilitado, Spotify habilitado y otras fuentes por capacidades.**
- [x] **Step 3: Ejecutar ambas clases y confirmar los fallos esperados.**
- [x] **Step 4: Reestructurar la tarjeta con fondo full-bleed, padding solo en contenido y controles centrados con gaps uniformes.**
- [x] **Step 5: Crear vectores limpios y aplicar la política en `actualizarShuffleRepeat`.**
- [x] **Step 6: Ejecutar ambas clases y confirmar que pasan.**

### Task 3: Velocímetro analógico semicircular

**Files:**
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/views/ClassicSpeedometerView.kt`
- Modify: `app/src/main/res/layout/activity_home.xml`
- Test: `app/src/test/java/com/ruben/launcherruby/ui/home/dashboard/ClassicSpeedometerViewContractTest.kt`

**Interfaces:**
- Consumes: `ClassicSpeedometerState` y `setAccentColor(Int)` existentes.
- Produces: geometría con centro inferior, arco de 180 grados, 19 marcas, etiquetas y aguja limitada al rango.

- [x] **Step 1: Añadir contrato que exija centro inferior, semicírculo superior y geometría fuera de `onDraw()`.**
- [x] **Step 2: Ejecutar la prueba y confirmar el fallo.**
- [x] **Step 3: Corregir radio, centro, posiciones de textos y aguja sin asignar en `onDraw()`.**
- [x] **Step 4: Ejecutar la prueba y confirmar que pasa.**

### Task 4: Integración y validación

**Files:**
- Verify all modified production and test files.

**Interfaces:**
- Consumes: los tres entregables anteriores.
- Produces: APK Debug verificable y diff limpio.

- [x] **Step 1: Ejecutar las pruebas focalizadas de dock, música y velocímetro.**
- [x] **Step 2: Ejecutar `testDebugUnitTest assembleDebug`.**
- [x] **Step 3: Ejecutar `git diff --check` y revisar que no se tocaron widgets fuera de alcance.**
- [x] **Step 4: Si hay dispositivo conectado, instalar/capturar 1280x720 y comparar con la referencia.**
