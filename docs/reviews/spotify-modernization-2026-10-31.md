# Spotify: modernización y validación — 2026-10-31

Se implementó el alcance de `docs/spotify_modernization_workflow.md` sin dependencias nuevas ni cambios de versión mínima (API 28).

## Cambios

- `SpotifyAuthModels`, `SpotifyTokenGateway`, `SpotifyAccountRepository`: perfil inmutable con nombre, producto y avatar; consulta `/v1/me` con el transporte existente, renovación, control de generación y límites de peticiones. `user-read-private` se solicita en nuevas autorizaciones; los permisos de lectura anteriores permanecen intactos.
- El perfil es opcional: las cuentas anteriores siguen funcionando sin reconectar y los errores de red, respuesta, 403 o 429 del perfil conservan la conexión. Una revocación real sigue la invalidación existente. No se guarda información personal adicional ni se imprime en los modelos de diagnóstico.
- `SettingsSpotifyViewModel`: identidad y resultado del reproductor viajan juntos en estados inmutables. La carga del perfil conserva un estado ocupado; las respuestas de perfiles anteriores no pueden publicarse. El estado local del repositorio sigue sin hacer peticiones y consultar el reproductor sigue siendo una acción explícita.
- `SettingsSpotifyController` y `tab_functions_music_playback.xml`: avatar mediante `SpotifyArtworkLoader`, nombre, chip Premium/Free cuando se conoce, progreso y textos separados para reproducción, pausa y espera. Los avatares siguen la cancelación de `collectLatest` y del ciclo de vida. Los botones conservan 64 dp y `DrivingActionGuard.runWhenStationary("conectar Spotify")`.
- `SpotifyLoopbackCallbackServer`: página oscura con ave BlackBird, verde Spotify, botón de retorno, intento de cierre tras pulsarlo y mensajes distintos para autorización recibida, denegación y caducidad. El HTML nunca incorpora datos del callback; conserva no-store, no-referrer y CSP con nonce para los estilos y el script propios.
- `SpotifyReturnActivity` y manifiesto: ruta pública fija `launcherruby://spotify-return`, sin aceptar códigos, tokens ni extras externos. Reordena Ajustes al frente sin `CLEAR_TOP`, para conservar el ViewModel que completa el intercambio OAuth. Ajustes permanece sin exportar.

## Evidencia

Comando final:

```sh
./gradlew testDebugUnitTest assembleDebug compileDebugAndroidTestKotlin
```

Resultado: **BUILD SUCCESSFUL**, 36 s. Informes XML: **2.762 pruebas, 0 fallos, 0 errores, 0 omitidas**. APK debug y fuentes de pruebas Android compilados.

Las diez pruebas adicionales cubren el parser y campos opcionales, endpoint/Bearer y errores HTTP, cancelación, estados del ViewModel con perfil lento o tardío, cuentas anteriores, presentación con temas claro/oscuro en API 28, retorno sin limpiar la pila y mensajes HTML de denegación/caducidad. Se ampliaron también las aserciones de la respuesta HTML válida.

Antes de implementar se comprobó que las pruebas nuevas no compilaban por ausencia de `profile` y `parseProfile`. Durante la suite completa se detectó que las pruebas Robolectric nuevas arrancaban `BlackBirdApplication`, cuyo inicio automático de CAN contaminaba otra prueba. Se corrigió exclusivamente su configuración para usar `android.app.Application`; CAN no se modificó. Una copia temporal del estado anterior a esta intervención pasó sus 2.752 pruebas.

La revisión independiente detectó y permitió corregir botones habilitados mientras el perfil seguía pendiente. `git diff --check` no detectó errores. Los cambios previos ajenos a Spotify se conservaron.

## Límites

- ADB no encontró dispositivos: no se ejecutaron pruebas instrumentadas ni se comprobó la pantalla en una radio real. La prueba de retorno verifica intención, flags y descarte de extras; queda pendiente comprobar el navegador y la pila real en Android 9.
- El navegador decide si permite `window.close()` y abrir el intent. El botón y la explicación permanecen visibles.
- Las cuentas autorizadas anteriormente necesitan reconectar para conceder acceso al perfil. La consulta de reproducción sigue siendo explícita; una cuenta vinculada sin comprobar no se presenta como reproductor dormido ni activo.
- Spotify documenta `product` como opcional/deprecado: si falta, se oculta el chip en vez de inventar un plan. Referencia: [Get Current User’s Profile](https://developer.spotify.com/documentation/web-api/reference/get-current-users-profile).
- Graphify se actualizó sin API/LLM. Su extractor advierte de análisis parciales de algunos archivos Kotlin y no modela los recursos XML; el grafo complementa la lectura del código.
