# Diseño: delegación de conexiones de telemetría

## Objetivo

Reducir la responsabilidad y el riesgo de ciclo de vida de `CarTelemetryManager`
aislando el registro de broadcasts, el hilo receptor, los observadores de servicios
Jancar y el ticker del watchdog, sin modificar parsing, prioridades, timeouts ni el
contenido de `CarState`.

## Decisión

Se creará `TelemetrySourceConnectionController` en
`hardware.canbus.connection`. Será reiniciable y propietario de:

- Los receivers de CAN/HVAC y Torque.
- El `HandlerThread` y su `Handler`.
- El `CoroutineScope` de conexión.
- Los jobs de `JancarCanBusClient`, `JancarCarServiceClient` y watchdog.
- La transacción de registro y rollback de receivers.

`CarTelemetryManager` seguirá siendo propietario de `CarState`, coalescencia,
preferencias de fuente, parsing de intents, fusión de fuentes, timestamps, timeouts,
`CanHealthRecoveryPolicy` y publicación del `StateFlow`.

## Contrato

El controlador recibirá `Context.applicationContext` y un
`TelemetrySourceConnectionListener`. El listener expondrá:

- `onCarIntent(intent: Intent)` para broadcasts CAN y HVAC.
- `onTorqueIntent(intent: Intent)` para muestras Torque.
- `onNativeCanState(state: JancarCanBusClient.NativeCanState)`.
- `onCarServiceState(state: JancarCarServiceClient.CarServiceState)`.
- `onWatchdogTick(nowMs: Long)` cada dos segundos.

El listener se conservará mediante `WeakReference`; ninguna instancia registrada en
Android ni job de un singleton podrá retener `CarTelemetryManager` después de que su
propietario deje de referenciarlo.

El controlador expondrá:

- `start(): Boolean`, idempotente y reiniciable; devuelve `true` solo cuando todos
  los receivers quedaron registrados y los jobs iniciados.
- `stop()`, idempotente; desregistra receivers, cancela jobs y scope, elimina mensajes
  y detiene el `HandlerThread`.
- `isStarted: Boolean` de solo lectura para diagnóstico y pruebas.

## Flujo

1. `CarTelemetryManager.registrar()` llama a `start()` bajo su lock actual.
2. El controlador crea el hilo receptor y registra primero CAN/HVAC y después Torque.
3. Si el segundo registro falla, revierte el primero, detiene el hilo y propaga el error.
4. Tras registrar, crea un scope nuevo y observa los dos `StateFlow` Jancar.
5. Cada muestra se entrega al listener sin transformarla; el manager ejecuta los
   procesadores existentes.
6. El ticker llama a `onWatchdogTick()`; el manager conserva recuperación y timeouts.
7. `desregistrar()` llama a `stop()` y después limpia exclusivamente su coalescencia.

## Concurrencia y ciclo de vida

- Los intents continúan procesándose en `BBirdTelemetryRx`, no en Main.
- Los estados Jancar y ticks continúan en `DispatcherProvider.default`.
- `start()` no puede duplicar receivers ni collectors.
- `stop()` marca el controlador como detenido antes de desregistrar o cancelar.
- Un fallo parcial de registro siempre ejecuta rollback y deja `isStarted == false`.
- Los callbacks comprueban que el controlador sigue iniciado y que el listener existe.
- El controlador no conoce preferencias, `CarState`, Home ni lógica de recuperación.

## Pruebas

- Una puerta JVM pura verificará `start`, doble `start`, `stop`, reinicio e
  invalidación de callbacks tardíos.
- Se conservarán las pruebas de `ReceiverRegistrationTransaction` y políticas CAN.
- La integración verificará que `CarTelemetryManager` ya no posee receivers,
  `HandlerThread` ni jobs de conexión.
- Verificación final: `testDebugUnitTest`, `assembleDebug` y `git diff --check`.
- En radio: AutoAI, ICar y Torque; recreación de Home; cambio rápido de perfil; y
  registro/desregistro repetido sin callbacks duplicados.

## Fuera de alcance

- Cambiar PIDs, acciones de broadcast o reglas de prioridad CAN/OBD.
- Cambiar los intervalos de coalescencia, watchdog o timeout.
- Modificar `CarState`, su API pública o la recuperación pasiva de AutoAI.
- Refactorizar `JancarCanBusClient` o `JancarCarServiceClient` internamente.
