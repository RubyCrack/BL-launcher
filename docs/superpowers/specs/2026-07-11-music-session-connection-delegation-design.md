# Diseño: delegación de conexión de sesiones musicales

## Objetivo

Reducir la responsabilidad de `MusicManager` aislando el ciclo de vida de las
sesiones multimedia Android, sin cambiar selección de sesión, auto-resume, radio OEM,
Bluetooth OEM ni publicación de `MusicState`.

## Decisión

Se creará `MusicSessionConnectionController` en `features.music.session`.
Será propietario de `MediaSessionManager`, el listener de sesiones activas, el
`MediaController` activo, el `MediaControllerCompat` asociado y sus callbacks.

`MusicManager` seguirá siendo propietario de la política de selección (`SessionSelector`),
persistencia de paquete preferido, auto-resume, procesamiento de metadata, carátula y
emisión de los `StateFlow` públicos.

## Contrato

El controlador recibirá:

- `Context` de aplicación.
- `ComponentName` del notification listener.
- `Handler` principal para registrar callbacks de sesión.
- `selectController: (List<MediaController>) -> MediaController?`.
- `onControllerChanged: (MediaController?) -> Unit`.
- `onSessionUpdateRequested: () -> Unit`.

Expondrá:

- `start(): Boolean`, idempotente; registra el listener y conecta las sesiones iniciales.
- `stop()`, idempotente; desregistra callbacks y listener, y borra referencias Android.
- `activeController: MediaController?` y `compatController: MediaControllerCompat?` de solo lectura.

Los callbacks de metadata, playback, shuffle y repeat sólo invalidarán mediante
`onSessionUpdateRequested`. La decisión de auto-resume seguirá ejecutándose desde
`MusicManager` al recibir esa señal, igual que la selección de preferencia y la publicación.

## Flujo

1. `MusicManager.iniciar()` invoca `connectionController.start()`.
2. El controlador obtiene sesiones activas, llama a `selectController` y conecta sólo si
   cambió el token de sesión.
3. Ante cambio de sesión, llama a `onControllerChanged`; MusicManager resetea sus caches,
   procesa paquete preferido, programa auto-resume y solicita publicación.
4. Callbacks de sesión solicitan una actualización; MusicManager conserva la lógica actual de
   debounce, auto-resume y publicación.
5. `MusicManager.liberar()` invoca `connectionController.stop()` antes de cancelar su scope.

## Seguridad

- Los callbacks Android se registran con el `Handler` de Main.
- `stop()` desregistra cada callback antes de liberar referencias.
- El controlador no conoce `SharedFlow`, `StateFlow`, preferencias, radio ni Bluetooth OEM.
- Si falta el permiso de notification listener, `start()` devuelve `false`; MusicManager mantiene
  su registro diagnóstico actual.

## Verificación

- Añadir pruebas JVM de una política pura de cambio de token si se extrae.
- Ejecutar `:app:testDebugUnitTest`, `:app:assembleDebug` y `git diff --check`.
- Verificar en unidad real: Spotify/Deezer, Bluetooth OEM, radio nativa, cambio de fuente y
  recreación de Home sin callbacks duplicados.
