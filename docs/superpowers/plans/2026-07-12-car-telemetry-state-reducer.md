# Car Telemetry State Reducer Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Extraer las reglas puras de prioridad y timeout de `CarTelemetryManager` sin cambiar su comportamiento público.

**Architecture:** `CarTelemetryStateReducer` operará sobre `CarTelemetryManager.CarState` y los identificadores de fuente existentes. El manager seguirá aportando fuente y timestamps, y conservará parsing, recuperación, coalescencia y publicación.

**Tech Stack:** Kotlin, JUnit 4, Gradle Android.

## Global Constraints

- Mantener exactamente prioridades, campos limpiados y umbral `>= timeoutMs`.
- No mover ni modificar `CarState`.
- No añadir dependencias ni tocar parsing, PIDs o conexiones.

---

### Task 1: Reducer puro y pruebas de caracterización

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/hardware/canbus/state/CarTelemetryStateReducer.kt`
- Test: `app/src/test/java/com/ruben/launcherruby/hardware/canbus/state/CarTelemetryStateReducerTest.kt`

**Interfaces:**
- Produces: `resolvePriorities(CarState, String): CarState`.
- Produces: `applyTimeouts(CarState, String, Long, Long, Long, Long, Long): CarState`.

- [ ] **Step 1: Write failing priority tests**

Caracterizar Torque válido sobre CAN, fallback a CAN cuando OBD caduca, exclusión de CAN en modo Torque y la semántica de `timeout` para las cuatro fuentes.

- [ ] **Step 2: Run focused test and verify RED**

Run: `./gradlew testDebugUnitTest --tests com.ruben.launcherruby.hardware.canbus.state.CarTelemetryStateReducerTest`
Expected: compilation failure because `CarTelemetryStateReducer` does not exist.

- [ ] **Step 3: Implement `resolvePriorities`**

Copiar literalmente las condiciones actuales de habilitación CAN/Torque, fallback a cero y cálculo de `timeout`.

- [ ] **Step 4: Add failing timeout tests**

Caracterizar timeout CAN completo, timeout CAN de conducción y timeout OBD justo antes y exactamente en el umbral, comprobando todos los campos limpiados.

- [ ] **Step 5: Implement `applyTimeouts`**

Aplicar cada regla usando el estado de entrada para las condiciones, acumular cambios en `current` y finalizar con `resolvePriorities(current, source)`.

- [ ] **Step 6: Run focused tests and verify GREEN**

- [ ] **Step 7: Commit**

```bash
git add app/src/main/java/com/ruben/launcherruby/hardware/canbus/state/CarTelemetryStateReducer.kt app/src/test/java/com/ruben/launcherruby/hardware/canbus/state/CarTelemetryStateReducerTest.kt
git commit -m "refactor(canbus): extract telemetry state reducer"
```

### Task 2: Delegación desde CarTelemetryManager

**Files:**
- Modify: `app/src/main/java/com/ruben/launcherruby/hardware/canbus/CarTelemetryManager.kt`

**Interfaces:**
- Consumes: both reducer methods from Task 1.

- [ ] **Step 1: Replace priority calls**

Usar `CarTelemetryStateReducer.resolvePriorities(state, telemetrySource)` en los procesadores existentes sin cambiar cuándo se publica.

- [ ] **Step 2: Replace watchdog timeout chain**

Invocar una vez `applyTimeouts` con los tres timestamps y `SOURCE_TIMEOUT_MS`; mantener `checkNativeCanHealth(nowMs)` antes del reducer.

- [ ] **Step 3: Remove obsolete methods**

Eliminar `resolverPrioridades`, `checkCanTimeout`, `checkCanDriveTimeout` y `checkObdTimeout`.

- [ ] **Step 4: Verify complete project**

Run: `./gradlew testDebugUnitTest`
Run: `./gradlew assembleDebug`
Run: `git diff --check`

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/ruben/launcherruby/hardware/canbus/CarTelemetryManager.kt
git commit -m "refactor(canbus): delegate telemetry state reduction"
```
