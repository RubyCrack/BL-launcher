# Classic Dashboard Visual Refinement

## Objetivo

Corregir los defectos observados en el Classic real a 1280x720 sin rediseñar los bloques que ya
funcionan. El cambio afecta exclusivamente al dock vertical, la tarjeta musical y el
velocímetro. Volumen, clima/CAN, conectividad, Card y Performance quedan fuera de alcance.

La referencia visual principal sigue siendo `idea.webp`; la captura de dispositivo
`codex-clipboard-0258f2e7-0dfa-4b4f-957c-9cb42b2f22d0.png` documenta los defectos actuales.

## Dock Vertical

- Apps permanece anclado al extremo inferior, como en la referencia.
- Navegación, música, teléfono, búsqueda, ajustes y optimizador forman un único grupo centrado
  verticalmente en el espacio disponible sobre Apps.
- Los seis botones mantienen 56dp y una separación uniforme mínima de 8dp.
- El grupo no usa un separador flexible entre sus elementos y no puede quedar pegado al borde
  superior.
- Los iconos defectuosos se sustituyen por `VectorDrawable` monocromos compatibles con tintado.
  Ajustes utiliza un engranaje limpio; shuffle y repeat no reutilizan bitmaps con fondo o formas
  corruptas.
- El icono dinámico de la aplicación musical puede seguir sustituyendo el icono musical del dock.

## Tarjeta Musical

`AnimatedGradientView` ocupa todo el fondo de `classicMusicCard`, por detrás del contenido y
recortado por las esquinas de la tarjeta. El padding solo se aplica al contenido, nunca al fondo.

La composición se divide en tres bandas:

1. Cabecera: carátula, fuente, título y artista/estado.
2. Progreso: barra horizontal legible, área táctil de 48dp y tiempos alineados debajo.
3. Controles: una fila centrada y estable con
   `shuffle · anterior · play/pausa · siguiente · repeat`.

Los cinco controles conservan al menos 48dp; play/pausa usa 56dp o más. Shuffle y repeat usan
vectores limpios y no alteran el ancho al cambiar de estado. Para Spotify se muestran cuando la
fuente activa es Spotify; permanecen deshabilitados hasta que la acción correspondiente sea
ejecutable, evitando ocultarlos durante la negociación inicial de MediaSession. Para otras
fuentes se conserva la política de capacidades existente.

Los estilos de progreso line, block y ring siguen funcionando. La corrección no añade otra fuente
de estado musical ni cambia las acciones de reproducción.

## Velocímetro

`ClassicSpeedometerView` mantiene la API pública y las fuentes actuales, pero reconstruye su
geometría:

- Centro del dial situado en la zona inferior de la vista.
- Semicírculo superior visible de 180 grados, sin recorte.
- Arco exterior, 19 marcas radiales y etiquetas `0`, `90` y `180`.
- Aguja desde el centro inferior hacia la escala, con cola corta y pivote contrastado.
- Valor digital grande sobre el pivote y unidad `km/h` debajo.
- Título y unidad exterior del XML no compiten con el dial.

El valor digital conserva velocidades superiores a 180, mientras la aguja se limita a 180.
Sin dato se muestra `--`. La vista continúa sin crear objetos en `onDraw()`; geometría,
paths, puntos y métricas se recalculan únicamente en `onSizeChanged()`.

## Adaptación Y Seguridad

- Objetivo principal: 1280x720, validando también 1024x600.
- Elementos táctiles de 48dp como mínimo y 8dp entre botones del dock.
- Texto activo de 14sp como mínimo; velocidad digital claramente dominante.
- Base oscura fija y acentos controlados por el tema/dynamic album background existentes.
- Sin blur, sombras grandes, animaciones nuevas ni asignaciones en hot paths.
- Los perfiles PAPA y RUBEN comparten estructura, pero conservan sus preferencias visuales.

## Arquitectura

- XML limita su responsabilidad a geometría, capas y targets táctiles.
- `ClassicSpeedometerView` es el único propietario del dibujo del dial.
- `HomeClassicDashboardController` conserva el binding y el acento.
- La política de visibilidad/capacidad de shuffle y repeat se mantiene en la capa musical
  existente, sin introducir lógica multimedia en la vista.
- No se modifican las fuentes de CAN, OBD, GPS, clima o conectividad.

## Pruebas Y QA

- Contrato del dock: Apps al final, seis acciones agrupadas, 56dp y separación mínima.
- Contrato musical: fondo full-bleed, cinco controles en orden, targets y vectores válidos.
- Pruebas de política Spotify para estados antes y después de anunciar capacidades.
- Pruebas de geometría del velocímetro: centro inferior, arco visible, límites y ausencia de
  asignaciones en `onDraw()`.
- `testDebugUnitTest`, `assembleDebug` y `git diff --check`.
- Captura en dispositivo a 1280x720 y, cuando esté disponible, 1024x600.
- Smoke visual con Spotify pausado/reproduciendo, metadatos largos, sin carátula y progreso
  line/block/ring.

## Fuera De Alcance

- Cambios en volumen, clima/CAN o conectividad.
- Rediseño de Card, Performance o Settings.
- Nuevas acciones multimedia o una cola `Up next`.
- Cambios en prioridades CAN/OBD/GPS.
- Mover Apps al grupo central del dock.
