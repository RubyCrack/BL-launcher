# Diseño: reducer de estado de telemetría

## Objetivo

Extraer de `CarTelemetryManager` las reglas puras de prioridad y caducidad de datos,
manteniendo exactamente el comportamiento actual y sin cambiar `CarState`, sus
consumidores ni las fuentes CAN/OBD.

## Decisión

Se creará `CarTelemetryStateReducer` en `hardware.canbus.state`. Será un componente
sin dependencias Android que transformará `CarTelemetryManager.CarState` a partir de
una fuente seleccionada y de la vigencia de sus timestamps.

`CarTelemetryManager` seguirá siendo propietario de preferencias, timestamps,
parsing, recuperación CAN, coalescencia y publicación del `StateFlow`.

## Contrato

El reducer expondrá:

- `resolvePriorities(state, source)`: calcula `rpm`, `velocidad` y `timeout`.
- `applyTimeouts(state, source, nowMs, lastCanEventMs, lastCanDriveEventMs,
  lastObdEventMs, timeoutMs)`: limpia los mismos campos que hoy y vuelve a resolver
  prioridades usando la fuente recibida.

La fuente será uno de los valores públicos actuales: `auto`, `autoai`, `icar` o
`torque`. Una fuente desconocida se normalizará como `auto` antes de invocar el
reducer, igual que ahora.

## Reglas preservadas

- RPM: Torque válido primero; CAN válido como fallback; `0` sin datos.
- Velocidad: Torque válido primero; CAN válido como fallback; `0` sin datos.
- En modo Torque, `timeout` refleja únicamente `obdTimedOut`.
- En otros modos, `timeout` exige caída CAN y, en automático, también caída OBD.
- Timeout CAN limpia carrocería, clima, autonomía, RPM y velocidad CAN.
- Timeout de conducción CAN limpia solo RPM y velocidad CAN.
- Timeout OBD limpia métricas OBD, consumos, RPM y velocidad OBD.
- Los valores `UNKNOWN_INT` y `UNKNOWN_FLOAT` mantienen su semántica actual.

## Flujo

1. Cada procesador construye un `CarState` parcial como actualmente.
2. El manager llama a `resolvePriorities()` antes de publicar.
3. En cada tick del watchdog, el manager llama una vez a `applyTimeouts()`.
4. El reducer devuelve un nuevo estado; el manager conserva `emitCoalesced()`.

## Pruebas

- Prioridad Torque sobre CAN y fallback cuando Torque caduca.
- Exclusión de CAN en modo Torque.
- Semántica de `timeout` por cada fuente.
- Limpieza exacta de campos por timeout CAN, conducción CAN y OBD.
- Casos justo antes y exactamente en el umbral de 10 segundos.
- Verificación final con `testDebugUnitTest`, `assembleDebug` y `git diff --check`.

## Fuera de alcance

- Corregir reglas funcionales o cambiar prioridades.
- Mover `CarState` fuera de `CarTelemetryManager`.
- Cambiar intervalos, PIDs, parsing, fuentes o recuperación pasiva.
