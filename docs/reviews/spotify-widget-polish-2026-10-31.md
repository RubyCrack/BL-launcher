# Carátula de fondo y retorno Spotify — 2026-10-31

- Se sustituyeron los cuatro degradados de borde por un único sombreado ovalado continuo. Los bordes de Classic y Performance son más suaves; Card conserva su intensidad menor. Se mantiene el límite de contraste (RGB <= 76), el presupuesto de 384 px, el recorte y la propiedad de los bitmaps. No se añade trabajo por fotograma ni desenfoque.
- La página de callback válido muestra una cuenta atrás de cinco segundos. El script usa una fecha límite para tolerar temporizadores suspendidos y cancela el intento pendiente al pulsar el botón. Las respuestas denegadas, inválidas y caducadas no activan la cuenta atrás.
- El retorno también se programa desde Android con un Job del ViewModel, usando el contexto de aplicación y la ruta existente que conserva Ajustes. Se cancela al volver manualmente, cambiar de perfil, desconectar o destruir el modelo. Esto evita depender del intento JavaScript, que Chrome puede bloquear sin un gesto del usuario: [documentación oficial](https://developer.chrome.com/docs/android/intents).

## Validación

- `./gradlew testDebugUnitTest assembleDebug connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.ruben.launcherruby.ui.views.MusicBackdropScrimTest,com.ruben.launcherruby.ui.settings.SettingsSpotifyConnectionTest`: BUILD SUCCESSFUL; **2.764 pruebas unitarias sin fallos**, **9 instrumentadas sin fallos**, APK debug compilado.
- Pruebas adicionales en el emulador API 28: `SettingsSpotifyConnectionTest#acceptedConsentReturnsFromBackgroundToSettingsAfterFiveSeconds` y `MusicPanelPresentationTest#paleArtworkPreviewsKeepSoftColorAndNoPanelBands`: **2 pruebas sin fallos**. La primera verifica retorno real desde segundo plano a la sección Spotify y que no ocurre antes de cinco segundos; la segunda genera vistas de Classic, Card y Performance.
- Comprobación del script real generado con Node VM: cuenta 5–4–3–2–1, sin navegación anticipada ni duplicada, cancelación manual y temporizadores retrasados.
- Las pruebas unitarias del temporizador nativo atraviesan un callback loopback válido y comprueban cancelación por retorno manual, cambio de perfil y destrucción del modelo.
- Inspección de la matriz de renderizado Android con imágenes claras, oscuras, saturadas, panorámicas, verticales y transparentes. `git diff --check` sin errores. Revisión independiente de renderizado, temporizador y ciclo de vida realizada.

No se ha probado en la radio física ni con una cuenta Spotify real. Las pruebas del emulador validan el retorno nativo sin depender del navegador. Graphify se actualiza mediante AST; mantiene sus avisos de extracción parcial de Kotlin y de recursos XML no modelados.

## Ajuste posterior: viñeta mínima y Spotify DJ

Petición del usuario: un sombreado apenas perceptible en laterales y extremos superior e inferior; considerar el artista tardío y la siguiente canción durante DJ como casos de reproducción dinámica para futuros cambios.

Se reduce la intensidad adicional del perímetro a 0x30 (Classic/Performance) y 0x24 (Card), con radios relativos iguales en ambos ejes. Se mantiene el oscurecimiento global para legibilidad. Una prueba de píxeles comprueba que los cuatro puntos medios tienen intensidad similar y un oscurecimiento leve, sin marco opaco.

Investigación de metadatos, sin cambiar su comportamiento:

- El widget obtiene el artista de `MediaMetadata` mediante `MusicStateAssembler`; actualiza al recibir callbacks de metadatos.
- El widget calcula «Siguiente» con `MediaController.queue` y `MusicNextTrackResolver`. Si no puede localizar de forma inequívoca la pista actual, devuelve null.
- La biblioteca obtiene su cola por REST con `SpotifyLibraryRepository.queue`. Son fuentes diferentes: una coincidencia visual o una discrepancia no prueban por sí solas un fallo del DJ.
- La captura no permite medir el retraso del artista ni determinar qué fuente omitió o conservó información antigua. Para diagnosticarlo hace falta una transición DJ reproducida con metadatos, identificador de pista y callbacks de cola; sin tokens ni datos personales en el registro.

Prioridades propuestas para una siguiente intervención:

1. Vincular todas las actualizaciones tardías al identificador de pista y a la sesión; evitar mezclar título nuevo con artista o carátula anterior. Tratar los campos ausentes como transición pendiente, sin inferir que el DJ está activo.
2. Mostrar «Siguiente» solo con información vigente y coincidente con la reproducción actual. Evaluar la cola REST ya implementada como respaldo únicamente tras comprobar cuenta, pista y dispositivo; no asumir que el elemento siguiente de una playlist estática es la cola del DJ.
3. Recuperar estado al despertar la radio o reconectar, con peticiones acotadas y respeto de Retry-After; sin sondeo continuo.
4. Llevar al widget una indicación discreta del dispositivo activo cuando la reproducción esté fuera de la radio.

Referencias oficiales: [DJ](https://support.spotify.com/us/article/dj/), [cola actual](https://developer.spotify.com/documentation/web-api/reference/get-queue) y [reproducción actual](https://developer.spotify.com/documentation/web-api/reference/get-the-users-currently-playing-track).

Validación del ajuste mínimo: `testDebugUnitTest assembleDebug connectedDebugAndroidTest` con selección de `MusicBackdropScrimTest` y `MusicPanelPresentationTest#paleArtworkPreviewsKeepSoftColorAndNoPanelBands`: BUILD SUCCESSFUL, 41 s; **2.765 pruebas unitarias sin fallos y 3 pruebas en el emulador API 28 sin fallos**. Matriz de píxeles revisada y APK debug actualizado. El caso DJ queda documentado para la siguiente intervención; no se ha confirmado su causa ni se ha cambiado la selección de artista o siguiente pista.
