# Diseno: preparacion tolerante para apps de musica lentas

## Objetivo

Hacer que Spotify, Deezer y otras apps externas funcionen de forma fiable en radios
con poca RAM y almacenamiento lento, donde una sesion multimedia puede tardar hasta
10 segundos en aparecer, sin penalizar a las apps que responden rapido ni alterar la
radio nativa Jancar.

## Problema actual

El flujo automatico considera una app preparada cuando
`MediaController.transportControls.play()` no lanza una excepcion. Eso solo confirma
que Android acepto la orden Binder; no confirma que la app haya terminado de arrancar
ni que este reproduciendo.

Como consecuencia:

- La solicitud de auto-resume se consume demasiado pronto.
- Home puede programar el retorno solo 2 segundos despues de enviar `play()`.
- Spotify puede volver a segundo plano mientras aun crea su proceso o MediaSession.
- Si hay dos apps configuradas, la segunda se lanza tras solo 1 segundo y puede
  interrumpir la inicializacion de la primera.

## Decision

Se creara un coordinador JVM puro para el ciclo de preparacion automatica de musica.
Una app externa solo estara `READY` cuando su MediaSession confirme
`PlaybackState.STATE_PLAYING` o `PlaybackState.STATE_BUFFERING`.

Enviar `play()` correctamente cambia el estado a `PLAY_REQUESTED`, pero no consume la
solicitud ni dispara el retorno a Home. La solicitud permanece activa durante un
maximo de 30 segundos y permite reintentos espaciados.

No se aumentara el limite a 60 segundos. Treinta segundos cubren ampliamente el
arranque observado de hasta 10 segundos y reducen el riesgo de reactivar una app
cuando el usuario ya ha cambiado de contexto.

## Estados y tiempos

El coordinador mantendra una solicitud por paquete con estos estados logicos:

- `WAITING_SESSION`: la app fue lanzada, pero aun no hay MediaController coincidente.
- `PLAY_REQUESTED`: existe sesion y se envio `play()`, pendiente de confirmacion.
- `READY`: la sesion confirmo `PLAYING` o `BUFFERING`; se consume una sola vez.
- `EXPIRED`: pasaron 30 segundos sin confirmacion; se elimina sin retorno rapido.
- `CANCELLED`: una apertura manual o cierre del manager cancela la solicitud.

Constantes:

- Ventana total: `30_000 ms`.
- Intervalo minimo entre intentos de `play()`: `3_000 ms`.
- Maximo de intentos de `play()` por solicitud: `5`.
- Gracia tras confirmacion real antes de volver a Home: `3_000 ms`.
- Separacion entre dos apps de autoarranque: `12_000 ms`.

Estos valores son limites, no esperas obligatorias. Si Spotify confirma reproduccion
en 4 segundos, el flujo continua inmediatamente y vuelve a Home aproximadamente en
el segundo 7.

## Flujo Play desde Home sin sesion

1. El usuario pulsa Play y no existe un controlador activo.
2. `MusicManager` lanza el paquete preferido en modo automatico y crea la solicitud.
3. Un job ligero comprueba la sesion en Main sin bloquear el hilo; tambien reaccionan
   los callbacks normales de MediaSession.
4. Cuando aparece una sesion pausada del mismo paquete, se envia `play()` si el
   intervalo y limite de intentos lo permiten.
5. Los callbacks posteriores comprueban el estado real.
6. Solo `PLAYING` o `BUFFERING` consumen la solicitud y notifican
   `onAutoResumeReady` una vez.
7. Home espera 3 segundos y vuelve al dashboard.
8. Si expira la ventana, se detiene el job y se permanece dentro de la app para que el
   usuario pueda resolver red, login o un bloqueo.

## Flujo de autoarranque

El mismo coordinador se usa cuando `HomeAutoLaunchController` lanza una app externa.
La diferencia es el retorno general elegido por el usuario:

- `never`: no vuelve a Home si la app nunca confirma reproduccion.
- `30s`: conserva el retorno general a los 30 segundos.
- `1m`: conserva el retorno general al minuto.

Si la reproduccion se confirma antes, el retorno de readiness de 3 segundos conserva
su prioridad actual y puede sustituir al retorno general. Si no se confirma, nunca se
crea un retorno de readiness falso.

Cuando hay dos apps configuradas, la segunda se lanza 12 segundos despues de la
primera. No se intenta detectar readiness multimedia para una app arbitraria como
Zlink o navegacion; la separacion conservadora evita acoplar el autoarranque general
a MediaSession.

## Radio nativa y apertura manual

- La radio nativa conserva `NativeRadioAutoReturnGate`, fuente OEM activa y frecuencia
  conocida como senal de readiness. No usa reintentos de `play()` ni la espera externa.
- `abrirAppManualmente` cancela cualquier solicitud pendiente y nunca programa
  retorno a Home.
- Una accion manual posterior siempre gana frente a jobs, reintentos o timers
  automaticos pendientes.
- Bluetooth y fuentes proxy Jancar conservan sus reglas actuales.

## Coordinacion y propiedad

`MusicAutoResumeCoordinator` sera puro y propietario de paquetes pendientes,
timestamps, intentos y decisiones. Expondra operaciones equivalentes a:

- `mark(packageName, nowMs)`.
- `evaluate(packageName, playingOrBuffering, nowMs): Decision`.
- `recordPlayDispatched(packageName, nowMs)`.
- `cancel(packageName)` y `clear()`.
- `hasPendingRequests(nowMs)`.

Las decisiones posibles seran `WAIT`, `REQUEST_PLAY`, `READY` y `EXPIRED`.
`MusicManager` seguira siendo responsable de Android: leer PlaybackState, enviar
`transportControls.play()`, lanzar/cancelar el job y notificar a Home.

Solo puede existir un job de espera por instancia de `MusicManager`. El job termina
cuando no quedan solicitudes, al expirar, en una apertura manual o en `liberar()`.

## Diagnostico

Se registraran, solo cuando el logger acepte eventos, transiciones compactas con:

- Paquete.
- Estado anterior y decision.
- Edad de la solicitud.
- Numero de intento.
- PlaybackState observado.
- Motivo de finalizacion: `ready`, `expired`, `manual_cancel` o `manager_release`.

No se registrara en cada tick si no cambia la decision; se reutilizara un gate de
cambio o heartbeat para evitar I/O y ruido en la radio.

## Pruebas

- Una sesion que aparece a los 10 segundos sigue pendiente y solicita `play()`.
- Aceptar `play()` no produce `READY`.
- `PLAYING` y `BUFFERING` producen `READY` exactamente una vez.
- Los reintentos respetan 3 segundos y un maximo de cinco envios.
- La solicitud expira a partir de 30 segundos y deja de reintentar.
- La cancelacion manual impide readiness y retorno tardios.
- Una solicitud nueva del mismo paquete reemplaza la anterior.
- La radio nativa conserva su camino actual.
- El retorno rapido usa 3 segundos y la segunda app usa 12 segundos.
- Verificacion final: guard de concurrencia, tests JVM completos, APK debug y
  `git diff --check`.

## Criterios de aceptacion

- Ningun retorno rapido ocurre solo porque `play()` no haya lanzado excepcion.
- Apps rapidas no esperan el timeout completo.
- Spotify puede tardar 10 segundos en publicar sesion sin perder el auto-resume.
- Play desde Home permanece en la app si no hay confirmacion en 30 segundos.
- Autoarranque conserva `never`, `30s` y `1m` como fallback general.
- La apertura manual nunca vuelve automaticamente a Home.
- No cambian MediaSession selection, transporte, metadatos ni fuentes nativas.

## Fuera de alcance

- Detectar visualmente si una Activity externa termino de dibujarse.
- Consultar memoria libre o crear tiempos distintos por modelo de radio.
- Anadir una preferencia de usuario para estos intervalos.
- Reiniciar o matar procesos externos.
- Cambiar la politica de seleccion de MediaSession.
- Refactorizar el controller Binder CAN pausado.
