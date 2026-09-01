# Refactor estructural conservador de MapManager

## Objetivo

Reducir la complejidad y el tamano de `MapManager` sin modificar el comportamiento visible ni funcional del mapa. La refactorizacion separara la gestion de la superficie Google Maps y el seguimiento de camara en controladores cohesionados, manteniendo `MapManager` como fachada estable para Home.

Esta fase no introducira `MapOperationalState` ni otro estado global compartido. Tampoco cambiara zoom, inclinacion, desplazamiento frontal, tiempos de animacion, umbrales GPS, radares, estilos, busqueda, rendimiento termico ni presentacion visual.

## Problema actual

`MapManager` ya delega reglas puras y subsistemas especializados, pero todavia posee simultaneamente:

- ciclo de vida y liberacion de `MapView`;
- disponibilidad y configuracion de `GoogleMap`;
- carga y aplicacion de estilos y del icono del coche;
- recepcion, filtrado y coalescing de posiciones GPS;
- heading fiable, marcador, perfiles y movimiento de camara;
- autocentrado, zoom manual y seguimiento termico;
- coordinacion de radares, estado de seguridad y diagnosticos;
- busqueda externa y API publica consumida por Home.

El resultado es una clase de mas de 800 lineas cuyo estado mutable mezcla recursos de Android con decisiones de seguimiento. Crear un unico objeto `MapOperationalState` solo trasladaria esa mezcla a otra clase y ampliaria el acoplamiento.

## Enfoque elegido

Se aplicara una arquitectura de fachada con dos controladores de grano medio:

- `MapSurfaceController`: propietario de `MapView`, `GoogleMap`, configuracion, estilos y recursos visuales de inicializacion.
- `MapCameraController`: propietario del pipeline GPS que termina en marcador, camara y autocentrado.
- `MapRadarCoordinator`: se conserva como subsistema independiente existente.
- `MapManager`: coordina los tres componentes y mantiene la API publica actual.

No se crearan controladores individuales para cada regla. Las clases puras existentes, como `MapCameraPolicy`, `MapPositionController`, `MapHeadingReliabilityLatch` y `MapAutoCenterCoordinator`, pasaran a ser detalles internos de `MapCameraController`.

## Responsabilidades

### MapManager

- Mantener los metodos publicos usados por Home y otros consumidores.
- Delegar el ciclo de vida y los cambios de estilo en `MapSurfaceController`.
- Delegar posicion, camara, zoom y autocentrado en `MapCameraController`.
- Entregar cada ubicacion aceptada al radar sin duplicar el procesamiento de camara.
- Conectar o desconectar el `GoogleMap` de camara y radares cuando la superficie quede lista o sea liberada.
- Mantener busqueda externa y el callback de navegacion, porque no forman parte del runtime interno del mapa.
- Conservar la referencia de instancia activa mientras siga siendo necesaria para los consumidores actuales.

`MapManager` no poseera directamente `MapView`, marcadores, perfiles de camara, deadlines de autocentrado ni estado de estilos.

### MapSurfaceController

- Ser el unico propietario de la referencia nullable a `MapView`.
- Ejecutar `onCreate`, `onStart`, `onResume`, `onPause`, `onStop`, `onLowMemory`, `onSaveInstanceState` y `onDestroy`.
- Solicitar `getMapAsync` y configurar `GoogleMap` cuando este disponible.
- Aplicar opciones de UI, padding por dashboard y listeners de gestos.
- Resolver y aplicar estilos mediante `MapAssetLoader`.
- Cargar el descriptor del icono del coche y entregarlo mediante callback, sin conocer el marcador.
- Emitir las fases de arranque y errores actuales.
- Publicar `onMapAttached(map)` y `onMapDetached(map)` como eventos explicitos.

El controlador no procesara GPS, no movera la camara y no conocera radares. La configuracion que necesita provocar comportamiento externo se expresara mediante callbacks tipados.

### MapCameraController

- Ser propietario de la ultima posicion, velocidad, heading y posicion de seguimiento de camara.
- Poseer `MapGpsUpdateCoordinator`, `MapPositionController`, `MapHeadingReliabilityLatch`, `MapMarkerMotionController`, `MapCameraPolicy`, `MapCameraProfileUpdateGate`, `MapAutoCenterCoordinator` y diagnosticos de camara.
- Aceptar o rechazar fixes GPS con las reglas actuales.
- Mantener el coalescing al hilo principal y calcular velocidad efectiva.
- Actualizar marcador y camara con los mismos perfiles, umbrales y cadencias actuales.
- Gestionar pausa por gesto, reanudacion, centrado manual, zoom y modo termico.
- Aceptar `attachMap(map)` y `detachMap(map)` sin obtener el mapa desde estado global.
- Exponer el ultimo fix valido solo mediante operaciones concretas, por ejemplo `centerOnCurrentLocation()` y callbacks de ubicacion procesada.

El controlador no consultara preferencias, no aplicara estilos, no buscara destinos y no ejecutara consultas de radar.

### MapRadarCoordinator

Se mantiene sin reestructuracion interna. `MapManager` continuara controlando activacion y animaciones decorativas, adjuntara el mapa explicitamente y entregara las ubicaciones procesadas necesarias para consultas, relevancia y `MapSafetyState`.

## Flujo de datos

### Inicializacion del mapa

1. Home llama a `MapManager.inicializar(savedInstanceState)`.
2. `MapManager` delega en `MapSurfaceController`.
3. Al recibir `GoogleMap`, la superficie lo configura y emite `onMapAttached(map)`.
4. `MapManager` adjunta ese mapa a `MapCameraController` y `MapRadarCoordinator`.
5. La superficie carga el icono del coche y `MapManager` lo entrega a la camara.
6. La camara centra en el ultimo fix disponible o, si no existe, `MapManager` solicita el centrado inicial configurado conservando la conducta actual.

### Actualizacion GPS

1. Home llama a `MapManager.actualizarPosicion(location)`.
2. `MapManager` delega la posicion en `MapCameraController`.
3. La camara filtra, agrupa y procesa el fix en Main, actualizando heading, marcador y seguimiento.
4. Cuando el fix queda procesado, la camara emite un callback con la `Location`, bearing fiable opcional y velocidad efectiva.
5. `MapManager` entrega esos valores a `MapRadarCoordinator`, actualiza `MapSafetyState` y registra el diagnostico de radar.

El callback sera un evento inmutable de una sola entrega, no un estado operativo compartido ni observable.

### Gestos y controles

- El listener de gesto instalado por la superficie invoca `MapCameraController.pauseAutoCenter()`.
- `centrarEnMiUbicacion`, `zoomIn` y `zoomOut` siguen entrando por `MapManager` y se delegan en la camara.
- El callback `onAutoCenterPausedChanged` conserva exactamente su contrato actual.
- El presupuesto termico solo cambia la cadencia interna de camara, como en la implementacion vigente.

### Liberacion

1. `MapManager` marca la instancia como liberada e impide nuevas delegaciones.
2. Desconecta el mapa de camara y radares.
3. Libera camara y radar, cancelando callbacks, animadores y trabajos pendientes.
4. Libera la superficie, que ejecuta `MapView.onDestroy`, anula `MapView` y `GoogleMap`, y cancela cargas de recursos.
5. Cualquier callback tardio comprueba su propia generacion o estado liberado antes de entregar resultados.

El orden sera explicito y cubierto por tests para no reintroducir la fuga `MapView -> Activity` ya corregida.

## API y compatibilidad

La API publica de `MapManager` permanecera estable durante esta fase:

- metodos de ciclo de vida;
- configuracion de modo noche, estilo, radares y animaciones;
- modo de camara calmada;
- actualizacion de posicion;
- centrado y zoom;
- busqueda y limpieza;
- liberacion y acceso controlado a la instancia activa.

El inventario actual confirma que ningun consumidor de produccion accede directamente a `MapManager.googleMap`. Esa propiedad dejara de formar parte de la superficie accesible y toda manipulacion del mapa pasara por una operacion explicita.

## Errores y concurrencia

- Todo acceso a `GoogleMap`, marcadores y camara continuara en Main.
- Se mantendra la copia defensiva de `Location` y el reloj monotono `elapsedRealtime`.
- La superficie conservara el manejo actual de errores de permisos, estilos e inicializacion.
- Una inicializacion fallida no adjuntara un mapa parcial a camara ni radar.
- `detachMap` comprobara identidad para que un callback antiguo no desconecte un mapa nuevo.
- Los callbacks asincronos de estilo, icono o radar no podran actuar despues de `release`.
- La liberacion sera idempotente.

## Estrategia de pruebas

La extraccion se desarrollara conservando primero los contratos actuales y anadiendo tests funcionales:

### MapCameraController

- acepta y rechaza fixes con los mismos limites de precision;
- conserva coalescing y entrega solo el snapshot GPS mas reciente;
- no mueve camara durante la pausa de autocentrado;
- reanuda en el deadline y con centrado manual;
- conserva perfiles, proyeccion frontal y heading fiable;
- respeta cadencias normal y termica;
- no entrega eventos ni mueve marcadores tras `release`;
- adjuntar y separar mapas no conserva referencias obsoletas.

### MapSurfaceController

- reenvia el ciclo de vida de `MapView` una unica vez y en orden;
- configura el mapa y emite attach solo tras completar la configuracion obligatoria;
- aplica el estilo vigente y rechaza resultados asincronos obsoletos;
- conserva padding y opciones segun dashboard;
- `release` destruye y anula las referencias aunque existan callbacks pendientes;
- un fallo de inicializacion emite el diagnostico actual y no publica el mapa.

### Integracion MapManager

- cada mapa se adjunta y separa de camara y radar de forma simetrica;
- una posicion procesada alimenta radar y seguridad una sola vez;
- los metodos publicos delegan en el componente correcto;
- busqueda y callbacks de navegacion conservan el comportamiento actual;
- los tests de contrato que inspeccionan texto fuente se sustituyen cuando sea posible por contratos funcionales.

La verificacion final ejecutara tests especificos de mapas, `testDebugUnitTest`, `lintDebug` y `git diff --check`. No se generara APK.

## Orden de implementacion

1. Fijar los contratos de comportamiento existentes y retirar la exposicion innecesaria de `MapManager.googleMap`.
2. Introducir `MapCameraController` y migrar por bloques posicion, marcador, seguimiento, autocentrado y zoom.
3. Integrar el callback tipado de ubicacion procesada con radar y seguridad.
4. Introducir `MapSurfaceController` y migrar ciclo de vida, configuracion, estilo y carga de recursos.
5. Hacer explicito el attach/detach de mapa y validar el orden de liberacion.
6. Reducir `MapManager` a coordinacion y API publica, eliminando estado ya migrado.
7. Sustituir contratos fragiles basados en busqueda de texto y ejecutar la verificacion completa.

## Criterios de aceptacion

- `MapManager` queda aproximadamente entre 250 y 350 lineas, salvo justificacion concreta.
- No se introduce `MapOperationalState` ni un contenedor mutable equivalente.
- Camara y superficie tienen propiedad exclusiva sobre su estado y recursos.
- No cambian zoom, inclinacion, umbrales, tiempos, estilos, radares ni apariencia.
- La API publica de `MapManager` sigue siendo compatible con Home.
- No quedan referencias a `MapView`, `GoogleMap`, marcadores o callbacks despues de liberar.
- Los tests de mapas, la suite completa y Android Lint finalizan correctamente.

## Fuera de alcance

- Cambios visuales o de UX del mapa.
- Nuevos proveedores cartograficos o navegacion embebida.
- Modificar fusion GPS/CAN, relevancia de radares o cache offline.
- Recalibrar zoom, tilt, look-ahead, animaciones o frecuencia de renderizado.
- Refactorizar internamente `MapRadarCoordinator` o `RadarRepository`.
- Crear una arquitectura generica reutilizable para otros widgets.
