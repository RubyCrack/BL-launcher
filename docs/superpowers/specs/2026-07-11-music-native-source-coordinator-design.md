# Diseño: coordinación de fuentes nativas de música

## Objetivo

Reducir la responsabilidad de `MusicManager` agrupando la observación de las
fuentes OEM (radio, Bluetooth y fuente multimedia activa) y la recuperación de
radio nativa. El comportamiento visible no cambia.

## Decisión

Se creará `MusicNativeSourceCoordinator` en `features.music.session`. Será
propietario de los tres collectors que hoy viven en `MusicManager`:

- `JancarMediaSourceClient.source`.
- La combinación de fuente multimedia y `JancarRadioClient.snapshot`.
- `JancarBluetoothClient.snapshot`.

El coordinador recibirá un `CoroutineScope`, una función para validar la
generación de ciclo de vida y callbacks semánticos. No publicará `MusicState`,
no elegirá sesiones y no escribirá preferencias.

## Contrato

El coordinador expondrá:

- `start(generation)`, idempotente para la instancia activa.
- `stop()`, que cancela todos sus collectors.
- `onHomeForegroundChanged(foreground)`.
- `recordNativeRadioLaunch(packageName, nowMs)`.
- `armNativeRadioAutoReturn(packageName, nowMs)`.

Sus callbacks hacia `MusicManager` serán:

- `onStateRefreshRequested()` cuando una fuente relevante cambie.
- `onNativeRadioReady(packageName)` cuando la radio ya esté lista para el
  auto-resume.
- `onNativeRadioContinuityRequired(packageName, frequency)` cuando la Activity
  OEM haya apagado una radio lanzada recientemente y Home vuelva a primer plano.
- `onDiagnostic(message)` para conservar los eventos CAN existentes.

## Invariantes

- Se conservan las ventanas actuales de continuidad (12 horas) y retorno
  automático (30 segundos).
- Bluetooth sólo solicita refresco cuando la fuente multimedia activa es BT.
- Radio sólo solicita refresco cuando la fuente activa es RADIO.
- Eventos de una generación antigua no ejecutan callbacks ni recuperan radio.
- La recuperación mantiene la llamada actual a
  `JancarRadioClient.reopenForContinuity(packageName, frequency)`.
- `MusicManager` conserva la decisión de `onAutoResumeReady`, los paquetes
  preferidos, la selección de MediaSession y la publicación de UI.

## Flujo

1. `MusicManager.iniciar()` arranca el coordinador con su generación actual.
2. El coordinador observa la fuente OEM y emite una petición de refresco.
3. Si corresponde, evalúa continuidad o retorno con los gates existentes y
   comunica únicamente el resultado a `MusicManager`.
4. `MusicManager.liberar()` detiene el coordinador antes de cancelar su scope.

## Verificación

- Pruebas JVM para el filtrado de eventos por fuente y generación.
- `:app:testDebugUnitTest` y `:app:assembleDebug`.
- `git diff --check`.
- Prueba real: radio nativa, Bluetooth A2DP, cambio de fuente y recreación de
  Home, comprobando que no haya callbacks duplicados.
