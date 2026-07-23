# Continuidad persistente de carátulas en Home

**Fecha:** 2026-07-24  
**Estado:** Diseño aprobado

## Objetivo

Evitar que `ic_music_note` aparezca brevemente mientras una radio Android 9 lenta espera la carátula publicada por `MediaSession`. Home debe conservar continuidad visual durante arranques fríos y cambios de pista sin bloquear el hilo principal, aumentar de forma relevante la memoria ni mostrar carátulas de otro perfil o aplicación.

## Situación actual

`HomeAlbumArtController` ya conserva una carátula real en memoria durante un máximo de 8 segundos cuando una emisión transitoria entrega `null`. Esto funciona durante cambios de pista dentro del mismo proceso. En un arranque frío, `caratulaFlow` comienza en `null`, `hasRealAlbumArt` es falso y los layouts Classic y Card ya contienen `ic_music_note`; por ello el icono aparece antes de que llegue el bitmap real.

El modo Performance tiene además dos escritores sobre `albumArtCruise`: `HomeAlbumArtController`, a través de `views.imgAlbum`, y `HomeCruisePanelController.onAlbumArt`. La continuidad debe tener una sola autoridad para evitar que un consumidor restaure una imagen y el otro la borre con el mismo `null` transitorio.

## Diseño

### Caché persistente acotada

Se añadirá un `AlbumArtSnapshotStore` en `features/music/artwork`. Guardará como máximo una imagen por pareja perfil-paquete musical, dentro de un directorio privado de la aplicación. Los nombres de archivo se derivarán de identificadores normalizados, nunca de texto de canción.

Cada snapshot tendrá:

- Perfil propietario.
- Paquete de la aplicación musical.
- Marca temporal de escritura.
- Imagen de hasta 512 px en `RGB_565`, codificada como JPEG con calidad moderada.

El store rechazará archivos ausentes, vacíos, corruptos o con más de 30 días. La lectura, escalado, compresión y escritura se harán en `DispatcherProvider.io`. La escritura usará un temporal y renombrado para que un apagado de la radio no deje un archivo parcial. Los fallos de almacenamiento o decodificación degradarán silenciosamente al comportamiento sin caché.

Para limitar almacenamiento, al guardar se eliminarán snapshots caducados y se conservará solo el más reciente de cada pareja perfil-paquete. No se persistirán placeholders, iconos de radio, bitmaps genéricos ni imágenes marcadas como no válidas para carátula real.

### Arranque y espera

Al enlazar las vistas de Home, `HomeAlbumArtController` solicitará el snapshot del perfil activo y del paquete musical preferido. Cuando `MediaSession` resuelva por primera vez el paquete real, o cambie de fuente, el controlador invalidará la solicitud anterior y consultará la pareja perfil-paquete efectiva. Los layouts Classic y Card dejarán de declarar `ic_music_note` como `android:src`; mientras se resuelve la caché, el contenedor conservará su fondo y no mostrará un destello de icono.

La carga usará un token de generación compuesto por perfil y paquete. El resultado solo se aplicará si la Activity sigue viva y el perfil/paquete esperado no ha cambiado. Si durante la lectura llega una carátula real, esta gana y el resultado tardío de disco se descarta.

Cuando el snapshot sea válido se mostrará como imagen provisional y se considerará apto para el margen de entrega existente de 8 segundos. Al llegar el bitmap actual, el crossfade de 350 ms lo sustituirá. Si no hay snapshot ni carátula real, se esperará hasta 1.5 segundos antes de mostrar `ic_music_note`; así una entrega normal no produce parpadeo y el usuario sigue recibiendo un fallback cuando realmente no hay artwork.

### Cambios de estado

- **Cambio de canción en la misma aplicación:** se conserva la imagen visible hasta 8 segundos y se cruza con la nueva. Un `null` transitorio no borra la imagen.
- **Pausa y reanudación:** no modifican la carátula ni reinician el timeout.
- **Cambio de aplicación:** solo se acepta el snapshot cuyo paquete coincida con la nueva fuente. La imagen de la aplicación anterior no se mantiene como fallback de la nueva.
- **Cambio de perfil:** se invalida cualquier carga pendiente y se consulta exclusivamente la caché del nuevo perfil.
- **Radio nativa sin artwork:** conserva el comportamiento actual y muestra el icono de la emisora/aplicación; no usa snapshots musicales.
- **Sesión inactiva real:** una vez agotado el margen y sin bitmap válido, se muestra el placeholder musical.

### Autoridad única de renderizado

`HomeAlbumArtController` será el único componente que escriba la carátula principal referenciada por `HomeViews.imgAlbum` en Classic, Card y Performance. `HomeCruisePanelController` dejará de limpiar o reemplazar esa misma vista desde el collector de `caratulaFlow`. Texto y controles del panel Performance seguirán bajo su controlador actual.

### Persistencia de una carátula nueva

Tras aceptar un bitmap real, Home lo mostrará inmediatamente y lanzará la persistencia en segundo plano. Las escrituras se deduplicarán por perfil, paquete y una clave ligera del bitmap para no recomprimir en cada emisión repetida de `StateFlow`. Una nueva solicitud cancelará o volverá obsoleto el resultado anterior, sin bloquear la presentación en pantalla.

## Límites para Android 9

- Ninguna lectura o compresión en Main.
- Un único bitmap provisional decodificado por Home, en `RGB_565` y con lado máximo de 512 px.
- Sin librerías nuevas ni cachés LRU de disco generales.
- Cancelación de jobs en `onDestroy` y liberación de referencias en presión de memoria.
- Sin animación adicional: se reutiliza el crossfade existente y se respeta el presupuesto térmico/de movimiento actual.

## Pruebas

Se extraerá una política pura que decida `KEEP_VISIBLE`, `SHOW_CACHED`, `SHOW_PLACEHOLDER` o `IGNORE_STALE` según fuente, perfil, paquete, bitmap real y tiempo transcurrido. Las pruebas JVM cubrirán:

- Arranque con snapshot coincidente.
- Arranque sin snapshot durante y después del margen de 1.5 segundos.
- Rechazo de snapshot de otro paquete o perfil.
- Llegada de carátula real antes de completar la lectura.
- `null` transitorio durante cambio de pista y durante pausa.
- Timeout de 8 segundos sin carátula nueva.
- Radio nativa sin artwork.
- Archivo corrupto o caducado.

La verificación final incluirá la suite unitaria completa, compilación Kotlin, Android Lint y el guard de concurrencia. No se generará APK salvo petición expresa.

## Fuera de alcance

- Descargar carátulas desde Internet.
- Mantener un historial por canción.
- Cambiar el diseño visual de la tarjeta musical.
- Modificar la selección de `MediaSession` o el procesamiento actual de metadatos.
