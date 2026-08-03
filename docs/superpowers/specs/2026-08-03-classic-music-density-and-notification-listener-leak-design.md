# Classic Music Density And Notification Listener Leak Design

**Date:** 2026-08-03

## Goal

Mejorar la lectura y el aprovechamiento vertical del widget musical Classic, aumentar la separación del dock y tratar correctamente el patrón que LeakCanary atribuye a `NotificationReceiver` en Android 9 sin alterar el ciclo de vida productivo del listener.

## Scope

- Solo cambia visualmente el dashboard Classic.
- Card y Performance conservan tamaños, restricciones y barras actuales.
- El dock Classic mantiene seis acciones centradas y Apps anclado abajo.
- La lógica de Spotify, Deezer, radio, MediaSession, shuffle, repeat y siguiente pista no cambia.
- La corrección del leak solo afecta a la instrumentación LeakCanary de builds debug.

## Leak Diagnosis

La pantalla de LeakCanary agrupa 44 detecciones históricas con la misma firma. No representa 44 instancias coexistiendo:

- `dumpsys notification` muestra una sola conexión viva para `core.notifications.NotificationReceiver`.
- Cada uno de los heap dumps revisados contiene un único objeto retenido.
- La ruta es siempre `GC Root native -> NotificationListenerWrapper -> this$0 -> NotificationReceiver`.
- Cada instancia retiene aproximadamente 2.1-2.4 kB.
- La aplicación limpia `navKey`, `NavigationState` y `weakInstance`; no existe una referencia fuerte propia en la ruta.
- Android conserva nombres históricos del listener en `enabled_notification_listeners`, pero solo el componente actual existe y está conectado.

`NotificationListenerService.onBind()` crea un wrapper Binder interno que contiene la referencia `this$0`. Su `onDestroy()` no anula ese wrapper. En API 28 el objeto nativo puede mantenerlo después de que ActivityThread haya destruido el Service, por lo que LeakCanary lo observa como fuga de aplicación aunque la raíz pertenezca al framework.

## Leak Treatment

La ruta exacta de API 28 se clasificará como `LibraryLeakReferenceMatcher` en la configuración debug de LeakCanary:

- Patrón: campo de instancia `android.service.notification.NotificationListenerService$NotificationListenerWrapper.this$0`.
- Descripción: retención Binder nativa del framework Android 9 tras `Service.onDestroy()`.
- Aplicación limitada a `Build.VERSION.SDK_INT == 28`.
- La referencia seguirá apareciendo como `LIBRARY LEAK`; no se ignorará ni se borrará del heap.
- Cualquier ruta diferente hacia `NotificationReceiver` seguirá siendo `APPLICATION LEAK`.
- Release no cambia porque no empaqueta LeakCanary.

No se usará `requestUnbind()` en `onDestroy()`, reflexión sobre `mWrapper`, un proceso separado, una espera global mayor ni limpieza automática de datos históricos. Estas alternativas pueden romper el listener o reducir la sensibilidad del diagnóstico para fugas reales.

## Classic Music Layout

### Artwork And Metadata

- `cardAlbum`: 100dp cuadrados, desde 88dp.
- `albumGlowView`: 108dp cuadrados, desde 96dp, y permanece oculto para evitar apariencia de selección.
- `txtSongName`: 24sp, negrita, una línea y elipsis final.
- `txtArtistAndAlbum`: 18sp, una línea y elipsis final.
- `txtNextTrack`: 16sp, una línea con formato `Siguiente · título — autor` y elipsis final.
- La visibilidad de siguiente pista sigue controlada por el estado actual; no se reserva una segunda línea.
- `btnSelectorMusica` conserva un objetivo táctil de 48dp.

La carátula más alta desplaza el contenedor de progreso hacia abajo sin introducir offsets absolutos. Los metadatos caben dentro de la altura de la carátula y no se superponen con la fuente de audio.

### Progress Styles

El `progressContainer` conserva al menos 48dp de altura y el overlay táctil cubre todo su ancho. Se aumenta solo el grosor visible:

- `line`: 14dp.
- `block`: 12dp.
- `ring`/pill: 18dp.

Los tres estilos mantienen el mismo `max`, progreso, tintes, seek táctil y labels de tiempo. Los tiempos permanecen debajo del contenedor y los controles conservan su fila de 64dp y sus cinco acciones.

## Classic Dock

- `btnNav`, `btnMusic`, `btnPhone`, `btnWeb`, `btnSettings` y `btnHome` permanecen dentro de `classicDockPrimaryActions` con gravedad central.
- Los cinco márgenes entre acciones pasan de 16dp a 24dp.
- Los botones permanecen en 56dp, por encima del mínimo táctil de 48dp.
- `btnApps` permanece fuera del grupo ponderado y anclado abajo.
- El conjunto ocupa 456dp, por lo que cabe centrado en la altura útil de 1280x720 sin colisionar con Apps.

## Testing

### Automated

- Contrato XML de tamaños de carátula y tipografía.
- Contrato XML independiente para los grosores `line`, `block` y `ring`.
- Contrato del dock a 24dp, grupo central y Apps fuera del grupo.
- Prueba de configuración debug que exige el matcher exacto solo en API 28.
- Contrato de lifecycle que impide reintroducir `requestUnbind()`.
- Suite completa `testDebugUnitTest` y `assembleDebug`.

### Visual And Functional QA

- Classic a 1280x720 con una pista larga y siguiente canción visible.
- Comprobar que título, artista y siguiente pista no se solapan ni invaden el selector.
- Capturar y revisar `line`, `block` y `ring` con progreso parcial.
- Confirmar tiempos visibles y seek táctil en los tres estilos.
- Confirmar seis acciones centradas con 24dp y Apps abajo.
- Provocar un ciclo controlado del listener y verificar que la firma conocida aparece como `LIBRARY LEAK`, no como fuga de aplicación; cualquier firma nueva se considera regresión.

## Acceptance Criteria

- El widget usa mejor el espacio vertical y la jerarquía musical es legible a distancia.
- Las tres barras son más visibles sin perder su área táctil ni funcionalidad.
- El dock tiene separación de 24dp y permanece centrado.
- No hay cambios visuales en Card ni Performance.
- No hay cambios de ciclo de vida o comportamiento del listener en release.
- La ruta JNI conocida de Android 9 queda clasificada de forma transparente como fuga del framework, sin ignorar otras fugas.
