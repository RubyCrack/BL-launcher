# Telemetry Source Connection Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Extraer de `CarTelemetryManager` el ciclo de vida de receivers y observadores Jancar sin cambiar el estado ni la interpretación de telemetría.

**Architecture:** Una puerta JVM pura modelará inicio, parada y generaciones. `TelemetrySourceConnectionController` poseerá receivers, hilo, scope, collectors y ticker; entregará muestras mediante un listener débil. `CarTelemetryManager` conservará todos los procesadores y la publicación.

**Tech Stack:** Kotlin, Android BroadcastReceiver/HandlerThread, coroutines/StateFlow, JUnit 4, Gradle.

## Global Constraints

- No cambiar PIDs, acciones de broadcast, prioridades ni `CarState`.
- Mantener coalescencia de 40 ms, watchdog de 2 s y timeout de 10 s.
- No añadir dependencias.
- El controlador no puede retener fuertemente `CarTelemetryManager`.

---

### Task 1: Puerta reiniciable de conexión

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/hardware/canbus/connection/TelemetryConnectionGate.kt`
- Test: `app/src/test/java/com/ruben/launcherruby/hardware/canbus/connection/TelemetryConnectionGateTest.kt`

**Interfaces:**
- Produces: `start(): Long?`, `accepts(Long): Boolean`, `stop()`, `isStarted`.

- [ ] Escribir pruebas que verifiquen primer inicio, doble inicio rechazado, callbacks invalidados por `stop()` y reinicio con una generación nueva.
- [ ] Ejecutar la prueba focalizada y confirmar fallo por clase ausente.
- [ ] Implementar estado `started` y contador `generation`; `start()` devuelve `null` si ya está iniciado y `stop()` incrementa generación.
- [ ] Ejecutar la prueba focalizada y confirmar éxito.
- [ ] Commit: `test(canbus): define telemetry connection lifecycle`.

### Task 2: Controlador de fuentes Android

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/hardware/canbus/connection/TelemetrySourceConnectionListener.kt`
- Create: `app/src/main/java/com/ruben/launcherruby/hardware/canbus/connection/TelemetrySourceConnectionController.kt`

**Interfaces:**
- Consumes: `Context`, `TelemetrySourceConnectionListener`, `TelemetryConnectionGate`.
- Produces: `start(): Boolean`, `stop()`, `isStarted`.

- [ ] Definir el listener con `onCarIntent`, `onTorqueIntent`, `onNativeCanState`, `onCarServiceState` y `onWatchdogTick`.
- [ ] Implementar receivers que validan acción y generación antes de entregar al listener débil.
- [ ] Implementar registro transaccional usando `ReceiverRegistrationTransaction`; ante excepción ejecutar rollback, parar hilo y relanzar.
- [ ] Iniciar un scope nuevo con collectors de ambos clientes Jancar y ticker `delay(2_000L)`.
- [ ] Implementar `stop()` idempotente: invalidar gate, desregistrar, cancelar scope, eliminar mensajes y `quitSafely()`.
- [ ] Ejecutar `compileDebugKotlin` y las pruebas de conexión.
- [ ] Commit: `refactor(canbus): own telemetry source connections`.

### Task 3: Delegación desde CarTelemetryManager

**Files:**
- Modify: `app/src/main/java/com/ruben/launcherruby/hardware/canbus/CarTelemetryManager.kt`

**Interfaces:**
- Consumes: `TelemetrySourceConnectionController` y su listener.

- [ ] Hacer que el manager implemente el listener delegando cada callback a los procesadores existentes.
- [ ] Sustituir receivers, `HandlerThread`, jobs de conexión y ticker por una instancia del controlador.
- [ ] Mantener un scope privado únicamente para `emitCoalesced`; recrearlo al registrar y cancelarlo al desregistrar.
- [ ] Preservar instalación de Torque, reset de pending state y `CanHealthRecoveryPolicy`.
- [ ] Confirmar mediante `rg` que el manager ya no posee `BroadcastReceiver`, `HandlerThread`, `receiverHandler`, `nativeCanJob` ni `jancarCarJob`.
- [ ] Ejecutar `testDebugUnitTest`, `assembleDebug` y `git diff --check`.
- [ ] Commit: `refactor(canbus): delegate telemetry source lifecycle`.
