# Auditoría Spotify: metadatos, siguiente pista, recuperación y dispositivo

Fecha: 2026-10-31. Auditoría del árbol de trabajo actual, incluidos los cambios pendientes anteriores. No se ha modificado código de producción ni pruebas.

## Alcance y método

Launcher Android 9/API 28 en una radio AC8257, un proceso y un perfil activo entre PAPA/RUBEN. Se revisaron sesiones multimedia Android, publicación de texto/carátula/cola, repositorios Spotify, ciclo de vida de Home/Ajustes y recuperación. Graphify se utilizó para localizar relaciones; el código y las pruebas fueron la fuente de verdad.

Se aplicaron investigación antes de editar, Ponytail Audit, revisión termonuclear de calidad y patrones de corutinas/Flow. Dos revisiones independientes cubrieron metadatos/cola y recuperación/dispositivo. Las recomendaciones priorizan correcciones locales y reutilización del flujo de publicación existente; no se propone añadir un SDK ni un sistema especial de estados para DJ.

## Hallazgos que corregir

### 1. P2 — Un identificador anterior puede convertir la canción actual en «Siguiente»

**Código:** `app/src/main/java/com/ruben/launcherruby/features/music/queue/MusicNextTrackResolver.kt:25`; entrada construida en `features/music/MusicManager.kt:686`.

El selector da prioridad al identificador de cola de PlaybackState sin contrastarlo con el identificador de canción de MediaMetadata. Ambos llegan mediante callbacks diferentes.

**Reproducción ejecutada contra las clases compiladas**, sin cambiar fuentes:

```text
Cola: [id1/A, id2/B, id3/C]
Metadatos actuales B + identificador id2 -> siguiente C
Metadatos actuales B + identificador anterior id1 -> siguiente B
```

La segunda combinación devuelve la misma canción que ya está sonando. Es una consecuencia comprobada del código para una transición con metadatos adelantados; no prueba que Spotify DJ emitiese esa secuencia en la captura del usuario.

**Corrección mínima:** rechazar una coincidencia por ID de cola si contradice un mediaId disponible. Ocultar la siguiente canción hasta recuperar una combinación coherente evita inventar una predicción. Cubrir ambos órdenes de callbacks y reutilización de IDs con pruebas.

### 2. P2 — «Siguiente» se publica antes de que cambie la canción actual

**Código:** `features/music/MusicManager.kt:241–246`, `features/music/MusicUpdateCoalescer.kt:8`, `ui/home/music/HomeMediaCoordinator.kt:411`.

El callback publica la siguiente pista inmediatamente y solo después solicita la publicación de la canción actual, que pasa por una ventana de 100 ms. La vista de «Siguiente» consume un flujo independiente y no conoce a qué canción pertenece.

**Secuencia derivada del código:** se muestra A/siguiente B; llega B; puede aparecer siguiente C mientras el título todavía muestra A. La animación de cambio de texto puede prolongar la discrepancia visual. Esto es distinto de un artista que tarde varios segundos en llegar.

**Corrección:** publicar canción actual y siguiente desde la misma muestra y revisión en el mecanismo de publicación existente. Si se mantiene el flujo separado, necesita identificar a la canción propietaria y suprimir resultados incompatibles. Falta una prueba del callback real de MusicManager que mantenga cerrada la ventana de publicación y compruebe ambas salidas; una prueba aislada del temporizador no cubriría el fallo.

### 3. P2 — Ajustes no se recupera de un fallo temporal de almacenamiento

**Código:** `ui/settings/SettingsSpotifyViewModel.kt:40,155`; `ui/settings/SettingsSpotifyController.kt:131`.

Una lectura que falla con STORAGE deja `hasLocalAccount=false`. Aunque las credenciales sigan guardadas y el almacenamiento se recupere, `loadLocal` rechaza cualquier estado Failed. Volver al apartado o reanudar la actividad no vuelve a leer la cuenta; el botón de prueba sigue deshabilitado. Cambiar de perfil, recrear el modelo o iniciar otra autorización permite salir, pero no es una recuperación adecuada de una lectura temporal.

**Corrección mínima:** permitir una lectura local tras STORAGE cuando el usuario vuelva al apartado. Conservar únicamente los errores de consentimiento que deban permanecer visibles. Prueba pendiente: una lectura falla, la siguiente tiene éxito y el mismo modelo recupera la cuenta sin otro OAuth.

**Evidencia:** recorrido completo de condiciones en código; no se ha inducido un fallo de almacenamiento en una radio real.

### 4. P2 — Las cachés de Spotify no envejecen durante la suspensión profunda

**Código:** `features/spotify/data/SpotifyLibraryRepository.kt:12,30,46,70`; composición en `features/spotify/SpotifyServices.kt:10`.

El repositorio persistente en memoria usa System.nanoTime como reloj. En Android no cuenta la suspensión profunda. Si se consulta justo antes de dormir y se abre de nuevo rápidamente al despertar, los datos anteriores todavía pueden considerarse recientes: reproducción/cola durante el tiempo activo restante de sus 2 segundos de caché; playlists y pistas durante el restante de sus 5 minutos. La instantánea ya publicada no se actualiza por sí sola al vencer la caché, porque el panel funciona mediante acciones explícitas.

**Corrección mínima:** inyectar `SystemClock::elapsedRealtime` al construir el repositorio en SpotifyServices. El punto de inyección ya existe; no hace falta un observador global ni sondeo continuo. Cubrir una consulta, avance del reloj a través de una suspensión simulada y nueva apertura que solicite datos frescos.

**Base técnica:** [SystemClock de Android](https://developer.android.com/reference/android/os/SystemClock) distingue uptime/nanoTime de elapsedRealtime, que incluye suspensión. No se ha reproducido una suspensión real del MCU durante esta auditoría.

## Mejora funcional pendiente: indicar dónde se ejecutan los controles

`SpotifyPlaybackContext` (`features/spotify/data/SpotifyLibraryModels.kt:7`) no conserva nombre ni ID de dispositivo. El parser (`SpotifyApiClient.kt:35–48`) descarta esa información y los comandos de reproducción se envían al dispositivo activo de la cuenta, sin un destino explícito. Solo Ajustes muestra el nombre después de una comprobación manual.

Si Spotify está activo en un móvil o altavoz, los controles REST pueden actuar allí. Este comportamiento forma parte de Spotify Connect; el problema para el usuario es que Home no muestra el destino. Se clasifica como capacidad pendiente, no como regresión ni como fallo de selección demostrado.

La mejora mínima es conservar el nombre del dispositivo junto al estado y mostrarlo de forma discreta al operar por REST. La identidad de cuenta/pista/dispositivo debe comprobarse antes de usar REST como respaldo de la cola local. Un caso de prueba debe usar un dispositivo remoto y verificar su etiqueta.

Referencia: [estado de reproducción de Spotify](https://developer.spotify.com/documentation/web-api/reference/get-information-about-the-users-current-playback).

## Artista tardío y DJ: qué queda sin demostrar

- No se encontró un temporizador específico que retenga al artista durante segundos. Hay una ventana de publicación de 100 ms y una animación que cambia el texto tras 150 ms y lo hace aparecer durante 200 ms (`HomeMusicTextController.kt:102,107,136,138`). Estos valores no son una medición de latencia extremo a extremo en la radio.
- `MusicStateAssembler.kt:25–44` distingue ARTIST ausente de ARTIST explícitamente vacío: un valor vacío no utiliza ALBUM_ARTIST. Una prueba existente fija esa política. Si Spotify publica temporalmente el artista vacío, podría explicar la ausencia; hay que capturar esa entrada antes de cambiar el comportamiento.
- El widget usa MediaController.queue; la biblioteca usa la cola REST. No hay un respaldo REST para «Siguiente» del widget. Una cola ausente, ambigua o sin sucesor devuelve null deliberadamente.
- Los modelos de cola REST conservan títulos/subtítulos pero no identidad de pista o dispositivo. No bastan por sí solos para asociar con seguridad una respuesta tardía al widget actual.
- No se debe deducir «modo DJ» por falta de artista o por una cola vacía. Se necesitan trazas de la transición real: orden de callbacks, identidad de pista, campos presentes/vacíos y momento de publicación. Sin credenciales ni datos personales.
- La API ofrece [reproducción actual](https://developer.spotify.com/documentation/web-api/reference/get-the-users-currently-playing-track) y [cola actual](https://developer.spotify.com/documentation/web-api/reference/get-queue). Su existencia no garantiza que la cola Android o una respuesta tomada en otro momento coincidan con la sesión local del DJ.

## Comprobaciones satisfactorias

Las rutas revisadas conservan cancelación de peticiones al cerrar, comprobaciones de generación/perfil para respuestas tardías, una renovación controlada tras 401 y espera por perfil tras 429. Las pruebas revisadas cubren esos mecanismos. Los trabajos de carátula incluyen cancelación y comprobaciones de revisión; no se ha demostrado una publicación de carátula antigua durante esta auditoría.

No se encontró motivo para añadir sondeo constante, SDK Spotify ni capas nuevas. La oportunidad estructural principal es que canción actual y siguiente compartan identidad y publicación, en lugar de crecer con excepciones por DJ.

## Evidencia de ejecución

```sh
./gradlew testDebugUnitTest \
  --tests '*Spotify*' --tests '*MusicNextTrack*' --tests '*MusicState*' \
  --tests '*MusicPlaybackSnapshot*' --tests '*HomeMedia*'
```

Resultado: **BUILD SUCCESSFUL**, 5 s; **164 pruebas, 0 fallos, 0 errores, 0 omitidas**. Se ejecutó además un pequeño programa Java temporal contra MusicNextTrackResolver compilado que confirmó el caso del hallazgo 1. Los archivos temporales y registros están en `/tmp/bl-spotify-audit/` y `/tmp/bl-spotify-audit-tests.log`.

Las pruebas existentes en verde no verifican los casos nuevos descritos arriba. No se repitió la suite completa ni se ejecutó una sesión Spotify/DJ real o un ciclo de sueño/despertar físico; no se hizo medición de latencia real. No se modificaron fuentes, pruebas, dependencias ni la viñeta.

## Orden recomendado

1. Rechazar identidades contradictorias en «Siguiente» y asegurar que su publicación corresponde a la canción mostrada.
2. Corregir recuperación de STORAGE y reloj de caché; ambos admiten cambios pequeños y pruebas dirigidas.
3. Capturar una transición DJ real y resolver el artista según la entrada observada.
4. Mostrar el dispositivo activo y, solo con identidad verificada, valorar un respaldo REST acotado para datos locales ausentes.

## Resolución y verificación — 2026-11-01

Los cuatro hallazgos están corregidos en el estado integrado por Antigravity (HEAD `2dd4c539`):

- Las identidades de cola y canción contradictorias devuelven «Siguiente» desconocido.
- La siguiente pista se publica dentro de MusicState; se ha eliminado su flujo/observador independiente. El texto espera a que título y subtítulo de la transición estén aplicados antes de mostrarla.
- Ajustes permite volver a leer las credenciales después de STORAGE, conservando los errores de consentimiento que deben permanecer visibles.
- SpotifyServices inyecta elapsedRealtime para que las cachés caduquen durante suspensión profunda.
- El parser, modelo y panel REST conservan y muestran el dispositivo activo como «Destino». La cola consulta el estado de reproducción con trabajo paralelo y cancelable, sin sondeo periódico.

Se conservaron los cambios posteriores de Antigravity en dashboard y viñeta. En la reanudación solo se completó la prueba de presentación del destino remoto: Classic y Card, nueve temas, etiqueta visible tanto en datos actuales como en una lectura anterior. No se cambió código de producción.

Validación del estado integrado:

- `./gradlew testDebugUnitTest assembleDebug`: **2.771 pruebas, cero fallos/errores/omitidas**, APK debug compilado. Estos pasos terminaron correctamente antes de que el primer intento instrumentado detectara que no había dispositivo conectado.
- Tras iniciar el AVD existente RADIO_C4/API 28, `connectedDebugAndroidTest` con `MusicManagerSourceTransitionsTest`, `SpotifyApiClientTest`, `HomeSpotifyLibraryRenderingTest` y `SettingsSpotifyConnectionTest`: **50 pruebas sin fallos**, BUILD SUCCESSFUL en 1 min 36 s. Las expectativas antiguas de las etiquetas se adaptaron al nuevo caso de dispositivo remoto.
- Inspección de la captura de prueba: «Actual · Destino: Móvil» visible y sin recorte en el panel Card oscuro.
- Revisión independiente sin regresiones concretas encontradas; su observación sobre falta de comprobación visual del destino quedó cubierta. `git diff --check` correcto. Graphify actualizado por AST, sin cambios de topología; conserva avisos de extracción parcial/no modelada.

Los casos de suspensión simulada, lectura fallida recuperada, IDs contradictorios, ambos órdenes de transición en MusicManager y animaciones tardías tienen pruebas. Sigue pendiente reproducir el retraso del artista con Spotify DJ real y comprobar un sueño/despertar físico de la radio; no se ha introducido un diagnóstico de DJ basado en heurísticas.
