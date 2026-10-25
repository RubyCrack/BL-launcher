# Pastilla de retorno durante el arranque automático — 2026-10-22

Revisión con Thermo-Nuclear, Kotlin Coroutines & Flows y Kotlin Testing; corrección Ponytail full. Navegación inicial mediante Graphify.

## Causa contrastada

El usuario identifica la cuenta atrás de regreso a Home, ausente al abrir Spotify automáticamente. No se refiere a controles flotantes de reproducción.

El arranque automático terminaba en `scheduleReturnAfterDelay()`: un temporizador sin ventana. El overlay solo era solicitado por `scheduleReturnAfterAutoResume()`, asociado a una selección musical, y necesitaba un `selectionTarget`. El arranque no registraba ese destino para el overlay. Además, MusicManager separa intencionadamente la confirmación de reproducción del regreso de arranque, para respetar la segunda aplicación y el modo configurado.

La prueba de regresión, con permiso de superposición concedido, reprodujo **cero solicitudes de overlay tras abrir una aplicación automáticamente**, cuando se esperaba una. Registro: `/tmp/spotify-overlay-baseline.log`.

## Corrección

Al completar la secuencia, Home registra su destino final y el plan de arranque y utiliza el mismo recorrido de overlay que ya existía. No se añade otro coordinador ni un segundo flujo de confirmación musical.

- **30 segundos / un minuto:** la pastilla muestra ese tiempo desde que termina la secuencia de aplicaciones.
- **Nunca:** no se muestra una cuenta atrás ni se programa un regreso.
- **Dos aplicaciones:** la pastilla espera a que termine la secuencia; no cancela ni adelanta la segunda apertura.
- **Quedarme:** conserva el modo manual y cancela el regreso automático; otra pulsación permite volver.
- **Sin permiso de superposición:** se conserva el regreso temporizado con el tiempo configurado.
- El plan acompaña al regreso para conservar la comprobación de perfil y preferencias después de las operaciones suspendidas.

El servicio recibe la duración y reutiliza su controlador y CountDownTimer actuales. Los recorridos existentes de selección musical conservan cinco segundos. Las duraciones inválidas vuelven al valor predeterminado del servicio; el controlador puro rechaza valores no positivos. Se mantienen las generaciones que descartan callbacks antiguos y la liberación al cerrar Home.

No se modifican XML, estilo, botones, permisos declarados, dependencia alguna ni la reanudación de MusicManager.

## Verificación

- **2.466 pruebas unitarias**, sin fallos, errores ni omisiones: duración y progreso de 5/30/60 segundos, reinicio, validación, cancelación y callbacks antiguos, además de la batería completa.
- **37 pruebas instrumentadas correctas en Android 9 / RADIO_C4**: controlador de arranque, servicio real de ventanas y transiciones musicales.
- Se comprueban solicitud de overlay, duración transmitida, cambio de preferencia durante la cuenta atrás, modo Nunca, falta de permiso, dos aplicaciones, parada manual y regreso por pulsación.
- Las pruebas del servicio verifican los textos de las cuentas atrás de 30 y 60 segundos en una ventana real y que la pulsación envía MANUAL. Se conserva la prueba temporal de cinco segundos y de ausencia de regreso automático tras quedarse.
- `assembleDebug`, `compileReleaseKotlin` y `git diff --check` correctos. No se ha generado un APK release.
- Registros finales: `/tmp/spotify-overlay-final.log` y `/tmp/spotify-overlay-runtime-final.log`. Grafo actualizado mediante `graphify update .`.

## Límite de la prueba

El recorrido de arranque se prueba con un paquete disponible en el emulador y un contexto controlado; el servicio y sus ventanas se prueban realmente en Android 9. No se ha iniciado una instalación real de Spotify ni se ha probado la radio AC8257. Para mostrar la pastilla, el permiso de superposición debe estar concedido; la ruta sin permiso conserva el temporizador.
