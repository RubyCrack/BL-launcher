# Classic Music Readability And Next Track

## Objetivo

Mejorar la tarjeta musical del dashboard Classic sin cambiar su estructura general ni afectar
Card, Performance o radio. El trabajo corrige el falso estado de selección de la carátula,
aumenta la legibilidad de título y artista, refuerza el contraste del progreso y muestra la
siguiente pista cuando la aplicación activa la publica mediante Android MediaSession.

La captura `codex-clipboard-248fb007-3388-462a-89f6-3056271fd598.png` es la referencia de los
defectos actuales.

## Carátula

- Se conservan los dos modos existentes: cuadrado redondeado y vinilo circular.
- No se cambia la preferencia de usuario ni el comportamiento de rotación del vinilo.
- El falso estado seleccionado procede de `albumGlowView`, que mide 96dp detrás de una carátula
  de 88dp y deja un marco oscuro visible en ambos modos.
- Classic elimina ese marco de reposo. La carátula no tendrá stroke, overlay ni fondo que
  sobresalga de su silueta.
- Las transiciones de artwork y el fondo dinámico continúan funcionando. El cambio no añade blur
  ni efectos animados nuevos.

## Tipografía Y Metadatos

- `txtSongName` pasa de 18sp a 22sp, mantiene peso destacado, una línea y elipsis final.
- `txtArtistAndAlbum` pasa de 14sp a 16sp, mantiene una línea y elipsis final.
- Se añade una tercera línea `txtNextTrack` con formato visual
  `Siguiente · <título> — <artista>`.
- La siguiente pista usa 14sp, una línea, elipsis final y color secundario con contraste mínimo
  de 4.5:1 sobre fondos dinámicos admitidos.
- Si título o artista de la siguiente pista falta, se usa solo el campo disponible. Si ambos
  faltan, la fila se oculta.
- La fila se oculta con `GONE`, no reserva altura y no muestra placeholders como `Sin datos`.

## Fuente De La Siguiente Pista

La primera versión usa exclusivamente la cola de la sesión multimedia activa. Android expone
`MediaController.getQueue()` y callbacks de cambio de cola cuando la aplicación propietaria la
publica. Esto evita login, SDKs adicionales y tráfico de red, y permite usar el mismo camino para
Spotify, Deezer y otros reproductores compatibles.

Referencias:

- Android `MediaController.getQueue()`: https://developer.android.com/reference/android/media/session/MediaController.html
- Spotify dispone también de `GET /me/player/queue`, pero exige OAuth y scopes de reproducción:
  https://developer.spotify.com/documentation/web-api/reference/get-queue

La API Web de Spotify queda fuera de alcance. Tampoco se añade una integración Deezer específica:
si Deezer no publica cola en su MediaSession, la fila no aparece.

## Resolución De Cola

Se introduce un resolver Kotlin puro e independiente de Android UI:

- Entrada: `PlaybackState.activeQueueItemId`, metadatos/media ID actuales cuando existan y lista
  ordenada de elementos de cola.
- Salida: `NextTrack(title, artist)` o `null`.
- Se prioriza la coincidencia entre `activeQueueItemId` y `QueueItem.queueId`; después se intenta
  media ID estable.
- Si la sesión no ofrece un identificador útil, se usa una coincidencia normalizada de título y
  artista con el elemento actual.
- Solo se devuelve el elemento inmediatamente posterior al actual.
- Si el actual es el último, la cola es vacía, la coincidencia es ambigua o el siguiente no tiene
  metadatos útiles, se devuelve `null`.
- No se adivina el siguiente elemento a partir de álbum, playlist o historial.

Con shuffle activo se respeta el orden que publique la sesión; BL-LAUNCHER no reordena la cola.

## Flujo Y Ciclo De Vida

`MusicSessionConnectionController` añade un callback de cola tanto al conectar una sesión como al
recibir `onQueueChanged`. `MusicManager` resuelve y publica un `StateFlow<NextTrack?>` separado del
`MusicState` principal para no forzar actualizaciones de artwork o reproducción.

El valor se limpia inmediatamente cuando:

- cambia el token de sesión activa;
- la sesión queda desconectada;
- la cola queda vacía o deja de identificar la pista actual;
- la fuente activa es radio;
- se detiene `MusicManager`.

La UI Classic colecciona el flujo con el mismo ciclo `STARTED` usado por los metadatos musicales.
Card y Performance no enlazan `txtNextTrack` ni consumen el nuevo flujo.

## Contraste Del Progreso

- El tramo reproducido conserva el acento del tema o de la paleta dinámica.
- El tramo pendiente deja de derivarse como el acento al 20%, combinación que desaparece sobre
  fondos de color parecido.
- El progreso activo pasa por un resolver de contraste puro: conserva el acento cuando ya es
  legible y, si no, lo mezcla gradualmente con blanco hasta alcanzar una diferencia visual mínima
  contra el color dominante del fondo dinámico.
- La pista pendiente usa blanco al 36% sobre una cápsula negra al 24%. Esta doble capa mantiene
  visibles los límites tanto con carátulas claras como oscuras sin competir con el progreso activo.
- La misma política se aplica a `line`, `block` y `ring`.
- El target táctil permanece en 48dp y no cambia la lógica de seek.
- No se añaden gradientes o asignaciones nuevas en `onDraw()`.

## Estados Y Fallos

- La ausencia de cola es un estado normal, no un error y no genera avisos al conductor.
- Los datos de una sesión anterior nunca se conservan como fallback.
- Una cola que llega antes que los metadatos se guarda solo dentro del controlador activo y se
  vuelve a resolver cuando cambian los metadatos.
- Los callbacks tardíos de un token anterior se ignoran mediante el gate/generación de sesión
  existente.
- Los textos largos no desplazan la carátula, el selector de fuente ni los controles.

## Pruebas Y QA

- Resolver: cola vacía, pista intermedia, última pista, media ID, fallback título/artista,
  coincidencia ambigua, siguiente sin metadatos y orden con shuffle.
- Conexión: publicación inicial, `onQueueChanged`, cambio de token, stop y callback tardío.
- UI: visibilidad `GONE`, formato título/artista y limpieza de datos antiguos.
- Contrato XML: título 22sp, artista 16sp, siguiente 14sp y sin glow sobresaliente en Classic.
- Progreso: resolver de contraste con fondos claros/oscuros, colores diferenciados en line, block
  y ring y sin asignaciones en hot paths.
- Smoke visual a 1280x720 con carátula cuadrada y vinilo, fondo dinámico claro y oscuro, textos
  largos, sin carátula, cola disponible y cola ausente.
- Verificación con Spotify y Deezer reales cuando estén instalados; que una app no publique cola
  se considera resultado compatible si la fila permanece oculta.
- `testDebugUnitTest`, `assembleDebug` y `git diff --check`.

## Fuera De Alcance

- OAuth, Spotify Web API o Spotify App Remote.
- SDK/API específica de Deezer.
- Mostrar más de una pista futura o permitir editar la cola.
- Cambios en Card, Performance, radio, controles de transporte o selección de fuente.
- Cambiar los modos cuadrado/vinilo o sus preferencias por perfil.
