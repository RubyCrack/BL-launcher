# Diseno: delegacion de la conexion Jancar CAN Bus

## Objetivo

Reducir la responsabilidad y el riesgo de concurrencia de `JancarCanBusClient`
aislando el ciclo de vida de la conexion Android Binder, sin modificar las
transacciones OEM, la decodificacion de `Parcel`, la telemetria publicada ni los
eventos diagnosticos existentes.

## Decision

Se creara `JancarCanBusConnectionController` en
`hardware.canbus.connection`. Sera especifico del servicio CAN Jancar y propietario
de:

- El `Context.applicationContext` usado para binding.
- El `ServiceConnection` y el estado idempotente de `bindService`.
- El receiver de `autoai.intent.action.CANBUS_SERVICE_START`.
- La referencia al Binder CAN activo y su lock.
- El `IBinder.DeathRecipient` y la generacion que invalida muertes obsoletas.
- La desvinculacion y nuevo binding tras reinicio del servicio OEM.

`JancarCanBusClient` conservara:

- El Binder listener `ICanBusListener` y el despacho de callbacks.
- `getCanService`, `registerListener`, getters iniciales y transacciones OEM.
- La decodificacion de dashboard, puertas, luces, radar, HVAC y alarmas.
- `NativeCanState`, contadores, gates de diagnostico y publicacion del `StateFlow`.
- La API publica actual: `start`, `state`, `captureSnapshot`,
  `requestPassiveRecovery` y `callbackDiagnostics`.

No se creara todavia una infraestructura Binder generica para radio, Bluetooth,
media u otros clientes Jancar. Esa generalizacion solo se evaluara cuando este
controller especifico haya sido validado en la radio.

## Contrato

El controller recibira:

- El `CoroutineScope` de IO que ya posee `JancarCanBusClient`.
- `resolveCanBusBinder(uiBinder)` para ejecutar la transaccion existente
  `getCanService` sin mover el protocolo al controller.
- `onBinderReady(canBinder)` para registrar el listener y leer el estado inicial.
- `onConnectionChanged(connected, event)` para conservar la publicacion actual.
- `onDiagnostic(message)` para conservar los mensajes de diagnostico actuales.

Expondra:

- `start(context)`, idempotente y process-scoped.
- `activeBinder(): IBinder?`, que devuelve una instantanea segura para snapshots y
  recuperacion pasiva.

El rebind sera una operacion privada usada exclusivamente por el broadcast de
reinicio OEM y los eventos de binding que requieren reconexion.

El controller no conocera `NativeCanState`, preferencias, Home, telemetria,
descriptores Binder, codigos de transaccion ni formatos `Parcel`.

## Flujo de conexion

1. `BlackBirdApplication` continua llamando a `JancarCanBusClient.start(context)`.
2. El cliente delega `start` al controller.
3. El controller registra una sola vez el receiver de reinicio y solicita el binding.
4. `onServiceConnected` conserva el evento `service_connected` y ejecuta en IO
   `resolveCanBusBinder`.
5. Si se obtiene el Binder CAN, el controller lo instala, enlaza su
   `DeathRecipient` y llama a `onBinderReady`.
6. El cliente registra su listener y ejecuta los getters iniciales sin cambios.
7. `captureSnapshot` y `requestPassiveRecovery` piden una instantanea del Binder
   activo al controller antes de operar.

## Desconexion y recuperacion

- `onServiceDisconnected` invalida el Binder y publica `service_disconnected`.
- `onBindingDied` invalida, deshace el binding anterior y solicita uno nuevo.
- `onNullBinding` limpia el estado de binding y publica `null_binding`.
- El broadcast OEM fuerza un rebind limpio con el evento
  `service_restart_rebind`.
- La muerte de un Binder reemplazado no puede borrar la conexion nueva; se conserva
  `ConnectionGeneration` como puerta atomica.
- Si `linkToDeath`, `getCanService`, registro del listener o lectura inicial fallan,
  se mantienen los mensajes y la tolerancia actuales. Esta extraccion no introduce
  retries, backoff ni nuevos timeouts.
- `start` no puede duplicar receivers ni bindings aunque sea llamado repetidamente.

## Concurrencia y propiedad

- La referencia al Binder y su `DeathRecipient` se actualizan bajo un unico lock
  propiedad del controller.
- El trabajo bloqueante de setup continua en `DispatcherProvider.io` mediante el
  scope process-scoped existente.
- Los callbacks Binder pueden llegar en paralelo; la publicacion de telemetria sigue
  usando `MutableStateFlow.update` dentro del cliente.
- El receiver y el controller viven durante el proceso, igual que el singleton
  actual; no se introduce un ciclo de vida mas corto ni una nueva referencia a una
  Activity.
- El controller solo retiene `applicationContext`.

## Pruebas

- Una puerta JVM pura verificara inicio idempotente, rebind y transiciones de estado
  sin depender de Android Binder.
- `ConnectionGenerationTest` seguira verificando que una muerte obsoleta no consume
  la conexion vigente.
- Se anadiran pruebas para fallo de binding, reemplazo del Binder, invalidacion y
  solicitud de recuperacion sobre una instantanea estable.
- Las pruebas existentes de diagnosticos y `NativeCanTelemetryReducer` deben seguir
  pasando sin cambios de contrato.
- Verificacion final: `check-concurrency-patterns.sh`, `testDebugUnitTest`,
  `assembleDebug` y `git diff --check`.
- Validacion en radio: arranque en frio, dos llamadas consecutivas a `start`, ciclo
  ACC, reinicio del servicio CAN, recuperacion pasiva y recepcion posterior de
  dashboard, puertas y luces.

## Criterios de aceptacion

- `JancarCanBusClient` ya no declara `ServiceConnection`, `BroadcastReceiver`,
  `DeathRecipient`, estado `bound` ni lock del Binder.
- La API consumida por Application, telemetria, Settings y diagnosticos no cambia.
- Los nombres de eventos y mensajes de diagnostico actuales se conservan.
- No cambian descriptores, codigos de transaccion, orden de lectura ni valores de
  telemetria.
- El controller ignora muertes tardias de un Binder reemplazado.
- Guard de concurrencia, tests y APK debug terminan correctamente.

## Fuera de alcance

- Extraer los decodificadores CAN o los modelos anidados.
- Modificar la recuperacion de salud o sus intervalos.
- Introducir retries, backoff, timeout o unbind al cerrar Home.
- Unificar los ciclos Binder de todos los clientes Jancar.
- Cambiar logging, calibracion HVAC, interpretacion PSA o comportamiento visible.
