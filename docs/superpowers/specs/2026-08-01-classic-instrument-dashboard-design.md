# Classic Instrument Dashboard

## Objetivo

Reemplazar el dashboard `classic` actual por un panel instrumental inspirado en
`idea.webp`. La nueva pantalla conserva la clave de preferencia `classic`, no
incluye mapa embebido y reutiliza los estados reales de BL-LAUNCHER para musica,
velocidad, clima, CAN bus, volumen y conectividad. Los dashboards `card` y
`performance` quedan fuera del cambio.

## Composicion visual

La pantalla usa una base oscura fija y se adapta a 1024x600 y 1280x720:

- Fondo negro, dock vertical redondeado a la izquierda y una gran superficie
  gris carbon para el contenido.
- Dock con siete accesos de al menos 56dp, en este orden: navegacion, musica,
  telefono, buscador, ajustes, optimizacion y aplicaciones.
- Hora en la esquina superior izquierda de la superficie principal.
- Fila superior con musica a la izquierda y velocimetro a la derecha.
- Franja central de volumen multimedia a todo el ancho.
- Fila inferior con clima/CAN bus a la izquierda y conectividad a la derecha.

Los margenes, radios y proporciones siguen la referencia. Los objetivos tactiles
son de 48dp como minimo y los controles frecuentes usan 56dp o mas. La pantalla
no introduce blur, sombras grandes ni mas de dos superficies translucidas
apiladas.

## Dock

El dock reutiliza las acciones existentes de Home. Los botones son circulares y
verticales, con icono activo claro y estado pulsado mediante el patron de rebote
ya existente. En 1024x600 se reduce el espacio entre botones, nunca el objetivo
tactil. No se crea paginacion ni un menu secundario.

## Tarjeta musical

La tarjeta muestra caratula, titulo, artista, fuente de audio, progreso y los
controles anterior, play/pausa, siguiente, shuffle y repeat. No se muestra una
cola `Up next`, porque las sesiones de Spotify, Bluetooth y radio OEM no la
publican de forma consistente.

`AnimatedGradientView` ocupa el fondo de la tarjeta. Usa la paleta dinamica de
la caratula cuando esa preferencia esta habilitada y, en caso contrario, el
acento del tema sobre la base oscura. Solo se anima mientras hay reproduccion y
el presupuesto termico y de movimiento lo permiten. El gradiente queda estatico
al pausar para evitar trabajo continuo en la PowerVR GE8300.

La tarjeta de llamada Bluetooth conserva el comportamiento actual y sustituye
temporalmente a la tarjeta musical durante una llamada.

## Velocimetro

El panel superior derecho contiene un velocimetro analogico y digital de 0 a
180 km/h, con aguja y arco como en la referencia. Consume la velocidad
normalizada/fusionada que Home ya utiliza, sin abrir una segunda fuente de GPS o
CAN. La aguja se limita visualmente a 180; el valor digital conserva la lectura
real. Sin dato fiable se muestra `--` y la aguja vuelve a cero de forma acotada.

La vista personalizada precalcula geometria y objetos de dibujo fuera de
`onDraw()`, no crea objetos por frame y solo se invalida cuando cambia la
velocidad visible.

## Volumen multimedia

La franja `Media volume` controla `AudioManager.STREAM_MUSIC`. Incluye barra
arrastrable, boton para bajar y boton para subir. Refleja cambios realizados por
los controles fisicos del equipo y vuelve a consultar el volumen en `onResume`.
El gesto de silencio queda expresamente fuera de esta version.

Las escrituras se limitan al rango que devuelve `AudioManager`; el controlador
evita realimentar `setStreamVolume()` mientras esta actualizando la barra desde
el sistema.

## Clima y CAN bus

La tarjeta inferior izquierda reutiliza `WeatherUiState`: temperatura,
descripcion, ciudad y etiqueta de fuente. Cuando la fuente sea CAN bus, la
etiqueta y la temperatura siguen el estado normalizado existente; no se crea un
segundo lector de telemetria. Los datos obsoletos conservan el tratamiento de
alpha actual y los datos ausentes muestran marcadores neutros.

## Conectividad

La tarjeta inferior derecha contiene tres filas:

- Bluetooth: apagado, disponible o conectado; cuando exista, nombre del
  dispositivo enlazado.
- Wi-Fi: estado, SSID y calidad de senal cualitativa.
- GPS: `Sin fix`, `Debil`, `Buena` o `Excelente`, con satelites y precision como
  detalle secundario cuando esten disponibles.

La calidad se representa con icono, texto y color; nunca depende solo del color.
Los permisos denegados, servicios OEM no disponibles y valores temporalmente
desconocidos producen un estado neutro en vez de ocultar la fila o lanzar una
excepcion.

## Arquitectura

`activity_home.xml` pasa a representar exclusivamente el nuevo Classic y
conserva los IDs comunes que permitan reutilizar los controladores de musica,
telefono, tema y dock. La logica nueva no se incorpora directamente a
`HomeActivity`:

- `HomeClassicDashboardController` enlaza y renderiza los bloques exclusivos de
  Classic.
- `ClassicSpeedometerView` dibuja el velocimetro sin asignaciones en el camino
  caliente.
- `HomeMediaVolumeController` encapsula `AudioManager`, la barra y su ciclo de
  vida.
- Un proveedor/controlador de estado de conectividad entrega snapshots tipados
  y reutilizables, sin duplicar consultas dentro de cada vista.

`HomeActivity` conserva el enlace de ciclo de vida y entrega estados ya
normalizados a estos componentes. Card y Performance mantienen sus bindings y
controladores actuales.

## Eliminacion del mapa en Classic

`HomeMapSurfacePolicy` solo exige mapa para `card`. `classic`, `performance` y
los valores desconocidos no inicializan `MapManager`; los valores desconocidos
siguen inflando el fallback Classic y por tanto deben compartir su politica sin
mapa. Se eliminan del binding Classic el `ViewStub`, controles de zoom, busqueda
y overlays exclusivos del mapa.

El boton de navegacion del dock sigue abriendo la aplicacion seleccionada. No se
incluye navegacion embebida ni una tarjeta de instrucciones en este dashboard.

## Ciclo de vida y rendimiento

Los listeners de volumen y conectividad se registran al iniciar/reanudar Home y
se liberan al parar o destruir la Activity. Las consultas de sistema que puedan
bloquear no se ejecutan en `onDraw()` ni en cada frame. Los textos e iconos usan
dirty checks para evitar escrituras repetidas.

El dashboard respeta la supresion de movimiento por temperatura y velocidad. La
base oscura es fija en esta primera version; los temas solo afectan acentos y el
gradiente musical. Light no convierte las superficies a blanco.

## Pruebas y validacion

- Contrato XML del nuevo Classic: IDs obligatorios, dock vertical, objetivos
  tactiles y ausencia de `ViewStub`/`MapView`.
- Politica de mapa: solo `card` devuelve `requiresMap=true`.
- Estado y limites del velocimetro, incluida la lectura superior a 180 y el
  estado sin dato.
- Politica de volumen: limites, sincronizacion externa y ausencia de escritura
  recursiva.
- Clasificacion de calidad Wi-Fi y GPS, incluidos permisos o datos ausentes.
- Regresion de bindings comunes de musica, llamada y dock.
- `testDebugUnitTest` y `assembleDebug` completos.
- Inspeccion visual a 1024x600 y 1280x720, con musica reproduciendo y pausada,
  volumen minimo/medio/maximo y estados conectados/desconectados.

## Fuera de alcance

- Gesto o boton de silencio.
- Cola musical `Up next`.
- Mapa o navegacion embebida.
- Redisenar Card, Performance o Settings.
- Transformar la base del dashboard con temas claros.
