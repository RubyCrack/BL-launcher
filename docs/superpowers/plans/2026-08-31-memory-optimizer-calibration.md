# Memory Optimizer Calibration Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Permitir que el optimizador basico solicite detener aplicaciones de usuario inactivas en Android 9 sin perder las protecciones actuales.

**Architecture:** Se mantiene `killBackgroundProcesses` como unico backend para aislar la prueba. La politica de inactividad incorpora umbrales cortos y la politica de seleccion deja de tratar la mera declaracion de servicios como actividad real; la doble revalidacion existente permanece intacta.

**Tech Stack:** Kotlin, Android SDK 28+, JUnit 4, Gradle.

**Spec:** `docs/superpowers/specs/2026-08-31-memory-optimizer-calibration-design.md`

## Global Constraints

- No anadir Shizuku, root, ADB local ni comandos shell.
- No generar APK.
- Mantener protegidos launcher, musica, navegacion, llamadas, paquetes OEM/Jancar, sistema y paquetes con notificaciones activas.
- Los mensajes deben hablar de solicitudes de detencion, no de cierres confirmados.

---

### Task 1: Umbrales de inactividad utilizables

**Files:**
- Modify: `app/src/test/java/com/ruben/launcherruby/ui/home/memory/HomeMemoryInactivityPolicyTest.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/home/memory/HomeMemoryInactivityPolicy.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/core/prefs/Prefs.kt`

**Interfaces:**
- Produces: `HomeMemoryInactivityPolicy.options` con IDs `1m`, `5m`, `15m`, `30m`, `1h`, `2h`, `4h` y `DEFAULT_ID = "5m"`.

- [ ] **Step 1: Escribir tests fallidos para opciones, duraciones y fallback a cinco minutos**
- [ ] **Step 2: Ejecutar `./gradlew testDebugUnitTest --tests com.ruben.launcherruby.ui.home.memory.HomeMemoryInactivityPolicyTest` y confirmar el fallo esperado**
- [ ] **Step 3: Anadir las opciones `1m` y `5m`, cambiar ambos defaults a `5m` y conservar la normalizacion de preferencias validas existentes**
- [ ] **Step 4: Repetir el test dirigido y confirmar que pasa**

### Task 2: Desbloqueo controlado de aplicaciones con servicios declarados

**Files:**
- Modify: `app/src/test/java/com/ruben/launcherruby/ui/home/memory/HomeMemoryOptimizationPolicyTest.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/home/memory/HomeMemoryOptimizationPolicy.kt`

**Interfaces:**
- Consumes: `MemoryEvaluationContext` y las protecciones existentes.
- Produces: candidatos limitados por actividad y seguridad, sin excluirlos solo por `hasDeclaredServices`.

- [ ] **Step 1: Cambiar el test de modo limitado para exigir que una app antigua con servicios declarados sea candidata**
- [ ] **Step 2: Ejecutar `./gradlew testDebugUnitTest --tests com.ruben.launcherruby.ui.home.memory.HomeMemoryOptimizationPolicyTest` y confirmar que falla por `DECLARED_SERVICE`**
- [ ] **Step 3: Eliminar exclusivamente la rama `DECLARED_SERVICE` de la evaluacion; no modificar ninguna otra exclusion**
- [ ] **Step 4: Ejecutar el test dirigido y confirmar que todas las protecciones siguen pasando**

### Task 3: Contrato completo y verificacion de la rama

**Files:**
- Modify: `app/src/test/java/com/ruben/launcherruby/ui/home/memory/HomeMemoryOptimizerTest.kt`
- Modify: `app/src/test/java/com/ruben/launcherruby/ui/home/memory/HomeMemoryOptimizerControllerTest.kt` solo si el nuevo default afecta sus expectativas.

**Interfaces:**
- Consumes: backend falso de `HomeMemoryOptimizerTest`.
- Produces: prueba integral de solicitud para una app inactiva con servicio y pruebas de no solicitud para protegidas, recientes y notificando.

- [ ] **Step 1: Cambiar el test integral para exigir una solicitud en modo limitado para una app antigua con servicios**
- [ ] **Step 2: Ejecutar `./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.ui.home.memory.*'` y confirmar el fallo esperado antes de producción**
- [ ] **Step 3: Ajustar solo fixtures o expectativas afectadas por el contrato aprobado**
- [ ] **Step 4: Ejecutar `./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.ui.home.memory.*'`**
- [ ] **Step 5: Ejecutar `./gradlew testDebugUnitTest compileDebugKotlin` y `git diff --check`**
- [ ] **Step 6: Revisar el diff para confirmar que no hay permisos, dependencias, comandos shell ni cambios visuales**

## Resultado experimental

La prueba en radio decide el futuro de la funcion. Si no aparecen solicitudes razonables o no hay efecto reproducible sobre procesos/RAM, el siguiente cambio eliminara el boton del Home, el selector de Ajustes y el codigo del optimizador en lugar de seguir ampliando privilegios o mostrando una mejora ficticia.
