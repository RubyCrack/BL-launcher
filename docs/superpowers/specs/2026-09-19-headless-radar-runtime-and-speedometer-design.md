# Runtime de radar sin mapa y velocímetro Classic fluido

## Objetivo

Hacer que la detección de radares funcione en los dashboards Classic, Card y Performance sin exigir un `MapView`, sin añadir un mapa invisible y sin aumentar el coste permanente de CPU, memoria o OpenGL. Como segundo bloque independiente, suavizar únicamente el movimiento de la aguja del velocímetro Classic manteniendo inmediata la velocidad digital y todos los datos funcionales.

La prioridad es corregir el fallo observado en el coche: con Classic activo, `SafeRouteView` permanecía en «Vía libre» al pasar por dos radares fijos de la A-62 que sí existen tanto en la relación de la DGT como en OpenStreetMap.

## Evidencia y causa

`activity_home.xml`, utilizado por Classic, no contiene `MapView`. `activity_home_performance.xml` tampoco contiene uno. El único mapa de Home se infla desde el stub del dashboard Card.

`HomeActivity.inicializarMapaPostLaunch()` solo crea `MapManager` cuando encuentra `R.id.mapView`. Actualmente `MapManager` es también el único propietario de `MapRadarCoordinator`. Como consecuencia, Classic y Performance no crean el coordinador, no consultan la caché ni la red y nunca actualizan `MapSafetyState` con un radar.

El texto «Vía libre» agrava el fallo: `SafeRouteView` representa con el mismo estado la ausencia confirmada de un radar cercano y la ausencia total de datos. La interfaz comunica una certeza que el sistema no posee.

La fuente no es la causa del caso observado. La consulta Overpass reproducida alrededor del polígono Los Villares devolvió los radares A-62 km 233,35 y 233,6. La consulta vigente devolvió además relaciones de control duplicadas: 88 elementos y 17,6 KB, frente a 35 cámaras físicas y 5,3 KB al limitarla a nodos `highway=speed_camera`. En la muestra medida, el tiempo bajó de 1,69 s a 0,58 s.

## Enfoques descartados

### MapView invisible en Classic y Performance

Reutilizaría el flujo actual, pero inicializaría Google Maps, OpenGL, teselas y recursos visuales que esos dashboards no muestran. Perjudicaría el arranque, la memoria y la estabilidad térmica. Queda prohibido por este diseño.

### Detector duplicado para dashboards sin mapa

Un detector exclusivo para Classic y Performance sería una modificación más pequeña, pero crearía dos propietarios de red, caché, backoff, relevancia y ciclo de vida. Ambos acabarían divergiendo y podrían consultar simultáneamente durante una recreación. También queda descartado.

## Arquitectura elegida

Se extraerá el runtime funcional del radar de `MapManager` y del renderizador de Google Maps.

### RadarRuntimeController

Será el único propietario de la detección para todos los dashboards. No dependerá de `MapView`, `GoogleMap`, marcadores ni zoom. Sus responsabilidades serán:

- recibir muestras de ubicación aceptadas por Home;
- decidir cuándo consultar caché o red mediante distancia, estado y backoff;
- poseer `RadarRepository`, `RadarCacheStore`, `RadarCanonicalizer` y `RadarRelevancePolicy`;
- mantener el conjunto canónico de cámaras de la zona actual;
- calcular el radar relevante con ubicación, bearing y velocidad efectivos;
- publicar un snapshot tipado con disponibilidad, fuente, cantidad, error resumido y radar seleccionado;
- rechazar callbacks tardíos mediante generación y estado liberado;
- liberar llamadas, coroutines y callbacks de forma idempotente.

El controlador recibirá dependencias por constructor cuando eso facilite pruebas, pero no se introducirá un contenedor genérico ni una capa de inyección adicional.

### RadarOverlayManager

Continuará siendo responsable únicamente de la representación opcional en Google Maps:

- crear, actualizar y retirar marcadores;
- animar el radar cercano cuando la política de movimiento lo permita;
- adjuntar y separar un `GoogleMap` por identidad;
- consumir la lista canónica solo cuando esta cambie.

No decidirá consultas, no será la fuente de verdad para la relevancia y no conservará el ancla de red. Si no existe mapa, el runtime seguirá funcionando sin crear ningún recurso gráfico.

### MapManager

Dejará de poseer red, caché y selección del radar. Cuando exista un mapa:

- adjuntará o separará el overlay opcional;
- entregará al overlay las revisiones de cámaras publicadas por el runtime;
- mantendrá únicamente las animaciones y marcadores del mapa.

El mapa no condicionará la consulta. Cambiar el zoom, ocultar el mapa o usar otro dashboard no podrá detener la detección.

### HomeActivity

Será el propietario de ciclo de vida del runtime durante la sesión visible de Home:

- lo creará para Classic, Card y Performance;
- aplicará la preferencia perfilada `RADAR_ON`;
- le entregará cada ubicación real o predicha aceptada por `HomeMapFusionController`;
- resolverá la velocidad con la muestra válida de vehículo y usará GPS como fallback;
- conectará su snapshot con `MapSafetyState` y `SafeRouteView`;
- lo liberará una sola vez en `onDestroy`;
- entregará el mismo runtime a `MapManager` cuando exista mapa.

Una recreación por cambio de dashboard cancelará el propietario anterior antes de que el nuevo acepte resultados. La caché en disco permitirá recuperar la zona sin duplicar una descarga válida.

## Modelo de estado

El estado funcional distinguirá al menos:

- `DISABLED`: preferencia de radares desactivada;
- `SEARCHING`: habilitado, pero aún sin resultado de caché o red;
- `READY`: existe una zona válida, aunque no haya un radar relevante;
- `STALE_CACHE`: se usan datos persistidos antiguos mientras se intenta actualizar;
- `UNAVAILABLE`: no hay datos utilizables y el último intento falló.

El snapshot conservará:

- radar seleccionado opcional;
- número de cámaras canónicas cargadas;
- fuente `CACHE` o `NETWORK` cuando corresponda;
- instante monotónico de la última transición;
- causa de error acotada y sin coordenadas precisas ni contenido remoto.

El snapshot será pasivo y residente en memoria. No escribirá en disco ni generará logs mientras el registro CAN esté apagado. Si el registro está activo, los eventos existentes usarán este estado como fuente y conservarán el filtrado de privacidad actual.

## Semántica de SafeRoute

`SafeRouteView` dejará de usar «Vía libre» como fallback universal:

- `DISABLED` → «Radares desactivados»;
- `SEARCHING` → «Buscando radares»;
- `UNAVAILABLE` → «Sin datos de radar»;
- `STALE_CACHE` sin radar relevante → «Datos de radar en caché»;
- `READY` sin radar relevante → «Sin radar cercano»;
- radar seleccionado → título, distancia y dirección como hasta ahora.

La interfaz nunca afirmará que la ruta está libre cuando todavía no dispone de datos.

## Consulta y caché

La consulta Overpass utilizará un radio de 10 km y solicitará nodos físicos:

```text
node["highway"="speed_camera"](around:10000,lat,lon);
out body;
```

Se usa `out body` porque el parser necesita las coordenadas `lat` y `lon` del
nodo además de sus tags; `out tags` omitiría la posición y dejaría la respuesta
sin cámaras utilizables.

OpenStreetMap define `highway=speed_camera` sobre un nodo situado en la cámara fija. Las relaciones `enforcement=maxspeed` describen el tramo, la dirección y los miembros asociados; consultar sus centros como cámaras independientes produce duplicados y posiciones sintéticas.

Se conservarán:

- cliente OkHttp compartido;
- cancelación por identidad de petición;
- backoff exponencial y tratamiento de HTTP 429;
- parser streaming y límites de coordenadas;
- canonicalización defensiva;
- caché atómica y sus límites de tamaño;
- radio de elegibilidad de caché y número máximo de zonas.

La política de actualización dejará de depender del zoom. La primera ubicación válida consultará caché y, si procede, red. Una respuesta correcta fijará el ancla de zona; una ubicación suficientemente alejada solicitará otra zona. Un fallo sin datos mantendrá `UNAVAILABLE` y respetará el backoff existente.

## Flujo de datos

1. `HomeLocationStatusController` entrega una ubicación aceptada a `HomeMapFusionController`.
2. La salida real o predicha se envía siempre a `RadarRuntimeController`, exista o no mapa.
3. El runtime consulta primero la caché de zona y solicita red conforme a su política.
4. Cada entrega válida sustituye atómicamente la revisión de cámaras.
5. `RadarRelevancePolicy` selecciona el radar aplicable con las reglas actuales de distancia y dirección.
6. El snapshot actualiza `MapSafetyState` y los tres `SafeRouteView`.
7. Si Card tiene un mapa adjunto, el overlay recibe esa misma revisión y actualiza los marcadores.

No habrá dos consultas ni dos conjuntos de cámaras para una misma sesión.

## Velocímetro Classic

El número digital seguirá cambiando inmediatamente con cada muestra válida. La velocidad entregada a mapas, radar, telemetría y seguridad no se filtrará ni retrasará.

La vista mantendrá una fracción independiente para la aguja renderizada:

- `setSpeed()` actualizará de inmediato texto y accesibilidad;
- la aguja interpolará desde su posición visible hasta el nuevo objetivo;
- una nueva muestra reorientará la transición desde la posición ya renderizada, sin salto hacia el valor anterior;
- la duración será corta y acotada para no introducir sensación de retraso;
- el estado sin datos cancelará la transición y volverá de forma determinista a cero;
- `onDetachedFromWindow()` cancelará cualquier animador;
- `onDraw()` seguirá sin crear objetos.

Se utilizará un único animador finito, activo solo durante cambios. No se añadirá animación infinita ni se suavizará el número digital.

## Concurrencia y ciclo de vida

- Red, parsing y caché permanecerán fuera de Main.
- Estado, `MapSafetyState`, overlay y vistas se publicarán en Main.
- Cada petición y carga de caché tendrá un token de generación.
- Desactivar radares invalidará entregas pendientes, cancelará red y limpiará estado y overlay.
- Separar un mapa limpiará marcadores sin liberar el runtime.
- Destruir Home liberará runtime y overlay; los callbacks tardíos serán no-op.
- Adjuntar un mapa nuevo no permitirá que un callback del mapa anterior lo modifique.
- La propiedad del runtime será única y explícita para evitar consultas duplicadas.

## Estrategia de pruebas

### Radar sin mapa

- Classic crea y alimenta el runtime aunque no exista `R.id.mapView`.
- Performance conserva la misma capacidad sin mapa.
- La primera ubicación válida inicia caché y consulta.
- Un hit de caché puede producir radar relevante sin `GoogleMap`.
- Un resultado de red puede producir radar relevante sin `GoogleMap`.
- Adjuntar después un mapa representa la revisión ya cargada sin repetir la consulta.

### Estado y seguridad

- Antes del primer resultado se muestra `SEARCHING`, nunca «Vía libre».
- Error sin caché produce `UNAVAILABLE`.
- Caché antigua produce `STALE_CACHE` mientras la red se actualiza.
- Resultado válido sin radar cercano produce `READY` y «Sin radar cercano».
- Desactivar invalida resultados tardíos y produce `DISABLED`.

### Consulta y entrega

- La query solo solicita nodos `highway=speed_camera` con radio de 10 km.
- Fixtures con los nodos de la A-62 km 233,35 y 233,6 se parsean y seleccionan.
- No se entregan relaciones duplicadas como cámaras adicionales.
- Se mantienen backoff, 429, timeout, canonicalización y escritura atómica de caché.
- Mapa sustituido o runtime liberado rechazan callbacks antiguos.

### Velocímetro

- El texto digital cambia inmediatamente.
- La aguja parte de la fracción actualmente renderizada.
- Una muestra durante la transición reorienta sin salto.
- Nulo cancela y vuelve a cero.
- La separación de la vista cancela el animador.
- `onDraw()` continúa sin asignaciones.

La verificación evitará repetir validaciones globales ya cerradas. Ejecutará los tests focalizados de radar, mapas, Home Classic, Performance y velocímetro, además de `compileDebugKotlin`, `assembleDebug`, `git diff --check` y `graphify update .`.

## Orden de implementación

1. Fijar con tests el fallo actual: Classic y Performance no reciben radar sin mapa y `SafeRoute` confunde ausencia de datos con ruta libre.
2. Introducir el estado tipado y el runtime sin dependencia de Google Maps.
3. Migrar repositorio, caché, canonicalización, selección y ancla desde `MapRadarCoordinator`.
4. Conectar ubicación y ciclo de vida desde Home para los tres dashboards.
5. Convertir el overlay en consumidor opcional y retirar la propiedad funcional del radar de `MapManager`.
6. Reducir la consulta Overpass a cámaras físicas y verificar los fixtures de Los Villares.
7. Aplicar la semántica nueva de `SafeRouteView`.
8. Añadir el suavizado visual de la aguja como bloque independiente.
9. Ejecutar la verificación focalizada y actualizar el grafo.

## Criterios de aceptación

- Classic y Performance detectan radares sin crear `MapView`, `GoogleMap` ni contexto OpenGL.
- Card conserva marcadores y detección usando el mismo runtime único.
- El radar no depende del zoom ni de la visibilidad del mapa.
- Los dos radares de prueba de Los Villares están presentes en fixtures y son seleccionables.
- `SafeRoute` distingue búsqueda, indisponibilidad, caché y zona válida.
- «Vía libre» deja de representar ausencia de datos.
- No se duplican consultas, caches ni propietarios de red.
- La aguja se mueve con continuidad y el número digital permanece inmediato.
- No cambia la velocidad consumida por radar, mapas, telemetría o seguridad.
- No quedan trabajos, callbacks, animadores o referencias a mapas tras liberar.
- Las pruebas focalizadas, compilación y APK debug finalizan correctamente.

## Riesgos y mitigaciones

- **Cambio de propietario:** se hará por fases con un solo runtime activo y contratos que impidan doble consulta.
- **Callbacks obsoletos:** tokens de generación y liberación idempotente.
- **Menor cobertura por retirar relaciones:** se conservarán cámaras físicas `highway=speed_camera`, que son el objeto adecuado para aviso puntual; los fixtures cubrirán los radares reales observados.
- **Carga de UI por la aguja:** animador finito, duración corta, sin asignaciones en dibujo y cancelación al separar la vista.
- **Datos de OSM incompletos:** la interfaz indicará indisponibilidad o ausencia de registros sin prometer una ruta libre.

## Fuera de alcance

- Añadir un mapa invisible a Classic o Performance.
- Empaquetar una base de datos oficial completa de la DGT.
- Avisos sonoros, límites legales o cálculo de exceso de velocidad.
- Radares móviles o predicción de controles temporales.
- Cambiar los conos, distancias o puntuación de `RadarRelevancePolicy`.
- Modificar la fusión GPS/CAN o el movimiento de la cámara.
- Suavizar o retrasar la velocidad funcional fuera de la aguja Classic.
