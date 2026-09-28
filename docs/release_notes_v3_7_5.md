# BlackBird Launcher v3.7.5 (Pre-Release)

> [!NOTE]
> **Versión Preliminar (Pre-Release):** Gran actualización que introduce el nuevo motor de radares Headless para todos los cuadros, aguja analógica continua a 60 FPS, estabilizador dinámico de auto-zoom en navegación, acabado gráfico realzado («Glassmorphism Lite») con acento dinámico de carátula seguro (WCAG AA), diálogo de aviso legal optimizado para autorradios, gestión modular de ajustes visuales y reproducción, overlay de mapa optimizado con particionado geográfico, gestión inteligente de proveedores GPS y ciclo de vida de mapas no bloqueante, actualizador OTA integrado en la app, reanudación inteligente de música, optimización gráfica eliminando sobrecargas de Glow/slots, protecciones de foco en Home, seguridad en marcha y telemetría CAN avanzada.

---

### 📡 Radar & Navegación
* **Added:** Motor de radares *Headless* (`RadarRuntimeController`): detección continua de cinemómetros en segundo plano unificada para todos los salpicaderos (Clásico, Tarjetas y Rendimiento) sin depender de que Google Maps esté visible ni inflar vistas pesadas.
* **Added:** Overlay de radares optimizado con particionado espacial (`NearbyRadarDisplayPolicy`): indexación por celdas geográficas de 0.01° y selección de los cinemómetros más cercanos en un radio de 5 km (máx. 18 marcadores simultáneos), eliminando sobrecargas y micro-tirones (jank) en Google Maps.
* **Improved:** Decodificación asíncrona y escalado de icono de radar (`RadarOverlayManager`): decodificación fuera del hilo principal (`DispatcherProvider.io`) del marcador gráfico ilustrado (`radar_marker.png`) adaptado dinámicamente a la densidad de la pantalla (48dp), con fallback automático a marcador vectorial y ciclo de vida seguro con referencias débiles.
* **Improved:** Actualizaciones atómicas en estado de seguridad de radares (`MapSafetyState`): mutaciones protegidas con `_state.update` mediante CAS loop, eliminando condiciones de carrera entre las actualizaciones de brújula y las entregas del radar.
* **Refactored:** Eliminado el antiguo `MapRadarCoordinator` (-346 líneas de código acoplado); el renderizador visual de Google Maps pasa a ser un observador opcional exclusivo del salpicadero de tarjetas.
* **Fixed:** Corregida la omisión de radares en la autovía A-62 (Madrid) en el cuadro Clásico, provocada por la ausencia de un mapa inflado en su diseño XML.
* **Optimized:** Consulta geográfica Overpass (OpenStreetMap) optimizada a radio de 10 km solicitando estrictamente nodos físicos (`node["highway"="speed_camera"]`): reducción de datos transferidos en un **-70%** (de 17,6 KB a 5,3 KB) y tiempo de respuesta en un **-66%** (de 1,69 s a 0,58 s).
* **Fixed:** Eliminado el falso estado «Vía Libre» en `SafeRouteView` al arrancar sin cobertura o durante la carga; introducida máquina de estados tipada (`SEARCHING`, `UNAVAILABLE`, `STALE_CACHE`, `READY`).
* **Fixed:** Protección ante pérdida de señal GPS (`onFixExpired`): si se interrumpe la recepción de satélites o el fix caduca (>15s), la distancia del radar se oculta de inmediato mostrando «SIN POSICIÓN GPS», eliminando distancias métricas congeladas engañosas sin perder los radares de la zona en memoria.
* **Added:** Transparencia de origen en `SafeRouteView`: cuando un radar procede de la caché sin conexión (`STALE_CACHE`), el título cambia automáticamente a **«RADAR EN CACHÉ»** para advertir al conductor de la antigüedad de los datos.
* **Security:** Descarte de `getLastKnownLocation` en arranque en frío: la lógica de radares exige únicamente fijaciones satelitales frescas en vivo, eliminando posiciones obsoletas del sistema al encender la radio.
* **Added:** Retención de zona de radares en memoria: evita el vaciado de datos y falsas alarmas al cruzar túneles o circular por zonas con pérdida temporal de cobertura móvil.
* **Improved:** Deduplicación atómica de entregas (`HomeRadarRecordDeliveryGate`): suprime invalidaciones de interfaz redundantes cuando la lista de cinemómetros no ha variado.

### 🎨 Acabado Gráfico Realzado («Glassmorphism Lite») & Acento Dinámico
* **Added:** Calidad gráfica configurable (`HomeGraphicsQualityStyler`): nuevo selector en Ajustes («Estándar» vs «Realzado») para activar un acabado visual contemporáneo tipo cristal satinado sin penalización de rendimiento en la GPU.
* **Added:** Acento dinámico de carátula seguro (`HomeArtworkAccentPolicy`): extracción de colores dominantes y vibrantes de la carátula en reproducción propagados armónicamente a ribetes, dock inferior, fondos de RPM y acentos de control.
* **Security:** Algoritmo de contraste estricto (WCAG AA): normalización a plata neutro (`#B8C1CA`) ante portadas blancas, elevación armónica de canales RGB en portadas oscuras y búsqueda binaria para asegurar un contraste mínimo de 4.5:1 en el botón Home e iconos de acción.
* **Added:** Preservación de indicaciones de clima: el widget de clima mezcla solo un 18% del color de la carátula, manteniendo intacta la lectura cromática de frío (azul) o calor (naranja).
* **Security:** Blindaje de datos de conducción: el velocímetro digital (`txtVelocidad`, `txtKmh`) y las barras de guiado de navegación quedan expresamente excluidos de los acentos dinámicos para garantizar legibilidad absoluta al volante.
* **Improved:** Dock inferior unificado (`bottomDockSurface`): acabado satinado oscuro con ribete fino de 1.5dp tintado con el acento activo.
* **Optimized:** Intensidad de fondo sin sobrecoste (`AnimatedGradientView.setColorIntensity`): modulación directa de colores en el shader OpenGL del cuadro Rendimiento (0.46f), suprimiendo pasadas de overdraw a pantalla completa en la GPU.
* **Improved:** Reloj centrado y HUD desplazado en cuadro Clásico: anclaje simétrico del reloj sobre el divisor vertical con tipografía Montserrat Bold y reubicación de las notificaciones HUD (`InAppAlertManager`) al lateral derecho para no tapar los datos de conducción.

### 🛰️ Posicionamiento GPS & Proveedores de Ubicación
* **Added:** Gestión resiliente de proveedores con auto-recuperación (`HomeLocationStatusController`): soporte inteligente de fallback entre satélites GPS y red celular (`HomeLocationProviderPolicy`) según la disponibilidad en la autorradio.
* **Added:** Máquina de estados de señal GPS (`HomeGpsStatus`): monitorización explícita (`DISABLED`, `WAITING`, `FRESH`, `STALE`, `INACTIVE`) con detección reactiva ante cambios en los ajustes de ubicación de Android (`PROVIDERS_CHANGED_ACTION`).
* **Fixed:** Distinción de suspensión de pantalla vs fallo de GPS: al pausar Home o apagar la pantalla (`stopGpsForScreenStop`), el estado pasa a `INACTIVE` en vez de reportar un falso fallo `DISABLED`, evitando alertas erróneas al reanudar la conducción.
* **Fixed:** Reseteo preventivo del velocímetro ante pérdida de señal: tras 15 segundos sin fijación satelital válida, el velocímetro muestra `--` de forma limpia en lugar de congelar la última velocidad registrada.

### 🗺️ Google Maps & Salpicadero Card
* **Added:** Estabilizador dinámico de auto-zoom en cámara (`MapAutoZoomStabilizer`): filtro paso bajo exponencial (EMA con constante de tiempo de 1.200 ms) combinado con histéresis y reposo (900 ms de persistencia y variación mínima de 0,15 niveles de zoom) conectado a `MapCameraController`, eliminando los continuos saltos de zoom y el efecto acordeón provocados por las fluctuaciones de velocidad (jitter) de las antenas GPS en autorradios.
* **Added:** Presentación de estados no bloqueante en salpicadero (`HomeMapPresentationController`): avisos contextuales no intrusivos (`Sin conexión`, `Cargando mapa`, `Mapa sin confirmar`, `GPS desactivado o sin permiso`, `Buscando señal GPS`, `Señal GPS sin actualizar`).
* **Fixed:** Transición fluida ante confirmación de carga demorada (`HomeMapStatusPolicy`): evita que el launcher quede bloqueado mostrando el mensaje «Mapa sin confirmar» si el callback `OnMapLoaded` se retrasa; si el mapa ya está listo y configurado (`lastMapReadyAgeMs`), el sistema pasa de forma natural a mostrar la cartografía activa o el estado real del GPS (`GPS_WAITING` o sin aviso si ya hay cobertura satelital), impidiendo falsas alarmas visuales.
* **Added:** Watchdog acotado de renderizado de 12 segundos: si el SDK de Google Maps tarda en responder o no confirma la carga de teselas (`OnMapLoadedCallback`), se retira el escudo protector (`mapFlashbangShield`) y se pasa a estado interactivo no bloqueante, impidiendo que la pantalla se quede congelada o inaccesible.
* **Added:** Banner de inicio calmado (`mapStartupStatusBanner`): visibilidad garantizada sobre el escudo oscuro de arranque para que el usuario conozca en todo momento el progreso del mapa sin destellos ni bloqueos visuales.
* **Improved:** Diagnóstico desacoplado de configuración vs renderizado (`MapDiagnostics`): seguimiento separado del ciclo de preparación del mapa (`markMapReady`) y confirmación de renderizado completo (`markMapLoaded`).
* **Fixed:** Supresión de falsas alertas de red en arranque (`HomeStartupMapWarningPolicy`): evita mostrar advertencias prematuras de desconexión mientras los módems de la autorradio inicializan la conexión tras el encendido.

### 🏎️ Cuadro de Instrumentos & Velocímetro (HMI)
* **Improved:** Aguja física continua a 60 FPS (`ClassicSpeedometerView` con `ClassicNeedleMotionPolicy`): interpolación cinemática fluida mediante `ValueAnimator` finito, eliminando los saltos escalonados entre tramas discretas de GPS y bus CAN.
* **Improved:** Cero latencia en lecturas digitales: la velocidad numérica en pantalla y los subsistemas de seguridad de la radio mantienen lectura síncrona en tiempo real sin desfase.
* **Fixed:** Cierre seguro y prevención de fugas en GPU: cancelación inmediata del animador y restablecimiento determinista a cero al desasociar la vista del salpicadero (`onDetachedFromWindow`).

### 🏠 Ciclo de Vida, Salpicaderos y Rendimiento en Home (`HomeActivity`)
* **Improved:** Protección de foco en `onResume()`: cancelación inmediata del lanzamiento de la segunda aplicación en cola si el conductor regresa a la pantalla de inicio tras abrirse la primera app, evitando que la radio le robe la pantalla de forma inesperada.
* **Improved:** Cancelación síncrona de comprobaciones de música: interrupción instantánea de verificaciones en segundo plano al volver a Home o entrar a Ajustes.
* **Fixed:** Salida limpia sin asignaciones en `onDestroy()`: si la pantalla de inicio se destruye antes de inflar la interfaz (redirecciones inmediatas al selector de perfiles), se cancela la traza de inicio del mapa (`PerfProbe`) y se evita la instanciación innecesaria de controladores pesados.
* **Fixed:** Desacoplamiento de auto-arranque ante cambios de salpicadero: la marca de arranque automático pertenece a la sesión de encendido de la autorradio (`bootIdActual`), previniendo relanzamientos accidentales de aplicaciones al alternar entre cuadros (recreate) o volver desde la administración de usuarios.
* **Improved:** Panel Performance reactivo: actualización continua a 1 Hz del ordenador de a bordo (`TripComputer`) sincronizada con el ciclo de vida de la actividad y suspensión síncrona (`pauseTrip`) al pausar.
* **Refactored:** Aligeramiento de layouts XML: eliminación de slots obsoletos e innecesarios (`slot_clima_expandido.xml`, `slot_shuffle_repeat.xml`), reduciendo el tiempo de inflado y el peso en memoria del salpicadero Card.

### 🎵 Multimedia, Carátulas y Fondos Dinámicos
* **Added:** Política de reanudación musical con verificación asíncrona (`BackgroundMusicResumePolicy`): al arrancar el vehículo con una app de medios en auto-inicio (ej. Spotify), se solicita reproducción en segundo plano sin levantar la ventana; si tras 3 segundos el proceso no ha iniciado la reproducción, se abre visualmente (`OPEN_APP`) para forzar el arranque y se programa el auto-retorno al Launcher.
* **Refactored:** Desacoplamiento de ajustes musicales: división limpia entre **Música visual** (dentro de la sección de Gráficos/Apariencia) y **Reproducción** (Auto Resume y True Shuffle dentro de Funciones).
* **Added:** Política de estado para lienzos de música (`MusicCanvasStatusPolicy`): control refinado desde Ajustes para los fondos y carátulas dinámicas.
* **Refactored:** Optimización gráfica en chips modestos: eliminación completa del antiguo efecto Glow de carátula (`HomeAlbumGlowController`, `BlurAuraBufferState`), suprimiendo capas de blur intensivas en GPU y liberando ciclos de procesador para la conducción.
* **Improved:** Ondas de radio físicas (`RadioWaveView`): animación reactiva de sintonización analógica FM/AM mejorada y estabilizada.
* **Improved:** Resiliencia de fuentes OEM (`MusicNativeSourceCoordinator`): los observadores pasivos del sintonizador de radio físico arrancan de forma independiente y garantizada, incluso si la sesión multimedia de Android (`MediaSession`) tarda en responder o falla.

### 🔄 Sistema & Actualizaciones OTA Integradas
* **Added:** Motor de actualización directa OTA en la app (`OtaUpdater` + `OtaDownloadService`): permite comprobar, descargar e instalar nuevas versiones desde **Ajustes ➔ Sistema ➔ Actualización** directamente en la pantalla de la radio vía Wi-Fi o datos móviles sin necesidad de memorias USB.
* **Added:** Canales de actualización seleccionables (**Estable** vs **Beta**): nuevo selector táctil de canal integrado en la tarjeta de actualización de Ajustes. El canal *Estable* consulta únicamente releases definitivas oficiales, mientras que el canal *Beta* permite descubrir, verificar e instalar versiones preliminares (pre-releases) con el `versionCode` más reciente de forma segura.
* **Improved:** Selector dinámico en catálogo (`OtaReleaseParser.selectFromCatalog`): paginación y ordenación semántica por `versionCode` y firmas de artefacto único con suma SHA-256 verificable, impidiendo la instalación accidental de compilaciones en borrador o no firmadas.
* **Security:** Verificación criptográfica estricta: validación automática de suma SHA-256 contra la API pública de GitHub Releases, comprobación de firma APK y coincidencia de `versionCode` antes de ofrecer la instalación.
* **Improved:** Descarga resiliente con reanudación: soporte de cabeceras HTTP `Range` para continuar descargas interrumpidas por cortes de cobertura en ruta sin empezar de cero.
* **Fixed:** Compuerta de reinicio de descargas (`OtaDownloadRestartGate`): previene bucles e invocaciones duplicadas o redundantes del servicio de descarga en segundo plano.

### 🚗 Telemetría & Bus CAN
* **Improved:** Reductor telemétrico de viaje (`CarTelemetryStateReducer`, `TripComputer`): trazabilidad precisa de velocidad satelital sincronizada, consumo instantáneo y consumo medio del vehículo.
* **Added:** Trazabilidad de desmontaje del mapa (`MAP_RELEASE`): eventos de diagnóstico dedicados en el bus de telemetría para monitorizar el ciclo de vida de `MapView` y la liberación de `mapManager` en `HomeActivity.onDestroy()`, asegurando la prevención de fugas de memoria.
* **Added:** Monitor de marchas experimental (`ICAR_GEAR_CANDIDATE`): evaluación pasiva mediante compuerta de eventos del estado de marcha en cajas automáticas PSA sin saturación del bus.
* **Fixed:** Retención acotada de muestras de rendimiento (`PerfSampleRetention`): preservación garantizada de la primera muestra de arranque y de las muestras más recientes sin desbordamiento de memoria.

### 🛡️ Seguridad en Marcha, Aviso Legal & Ajustes
* **Added:** Rediseño ergonómico del diálogo de aviso legal (`LegalNoticeController`, `dialog_legal_notice.xml`): contenedor flotante de 560dp con scroll interno, separadores finos y botón de 56dp («Entendido»), adaptado a resoluciones de autorradio (1024×600 y 1280×720) sin botones cortados.
* **Added:** Protección de ajustes críticos en marcha: restricción de operaciones delicadas de configuración mientras el vehículo se encuentra en movimiento para evitar distracciones durante la conducción.
* **Refactored:** Reorganización de ajustes: sección de funciones depurada, eliminando pestañas no utilizadas (`driving tabs`) y simplificando los controles.
* **Refactored:** Centralización de ajustes de movimiento (`MotionSettingsManager`, `HomeThemeMotionController`): simplificación de controles de animación en ajustes de pantalla oscura y optimización de perfiles visuales.
* **Fixed:** Corrección de contraste en controles segmentados (`applySegmentOptionState`): estandarización a píldora sólida clara de alto contraste con texto negro al seleccionar opciones en Ajustes (selector de canales de actualización y modo tacómetro/ruta segura), eliminando estados oscuros ilegibles o bordes invertidos.

---

### 🧪 Verificación y Pruebas
* **1.954 pruebas unitarias y de contrato en verde (0 fallos):** Suite completa verificada con éxito (`./gradlew testDebugUnitTest`). Se incorporaron baterías dedicadas de tests:
  - `HomeArtworkAccentPolicyTest`: 13 pruebas que validan contraste mínimo de 4.5:1, normalización de portadas blancas/oscuras y preservación de tonos térmicos del clima.
  - `HomeMusicModeControlsControllerTest`: verificación del tinte dinámico de carátula en botones de shuffle y repeat.
  - `SettingsNavigationPolicyTest` y `SettingsMusicDelegationContractTest`: desacoplamiento de navegación entre música visual y reproducción.
  - `HomeLocationProviderPolicyTest` y `HomeLocationStatusControllerContractTest`: conmutación dinámica de proveedores GPS.
  - `NearbyRadarDisplayPolicyTest` y `MapRadarAttachedMapContractTest`: particionado geográfico de cinemómetros.
  - `HomeMapStatusPolicyTest` y `HomeMapPresentationContractTest`: temporización y mensajería no bloqueante de mapa.
  - `MapAutoZoomStabilizerTest`: validación del filtro exponencial de velocidad, amortiguación de fluctuaciones GPS y supresión de picos falsos en arranque.
  - `OtaReleaseParserTest`: pruebas exhaustivas de parsing de metadatos OTA, discriminación de canales Estable/Beta y precedencia de versiones por `versionCode`.
  - `SettingsXmlHierarchyContractTest`: validación de la jerarquía de vistas de la pestaña de actualización con los nuevos botones táctiles de canal.
  - `HomeGraphicsQualityStylerInstrumentedTest`: prueba de interfaz instrumentada que comprueba el centrado matemático del reloj sobre la guía divisoria vertical (`classicVerticalSplit`) al alternar calidad gráfica en vistas reales en todos los salpicaderos.
