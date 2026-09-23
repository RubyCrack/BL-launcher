# BlackBird Launcher v3.7.5 (Pre-Release)

> [!NOTE]
> **Versión Preliminar (Pre-Release):** Gran actualización que introduce el nuevo motor de radares Headless para todos los cuadros, aguja analógica continua a 60 FPS, actualizador OTA integrado en la app, reanudación inteligente de música, optimización gráfica eliminando sobrecargas de Glow/slots, protecciones de foco en Home y telemetría CAN avanzada.

---

### 📡 Radar & Navegación
* **Added:** Motor de radares *Headless* (`RadarRuntimeController`): detección continua de cinemómetros en segundo plano unificada para todos los salpicaderos (Clásico, Tarjetas y Rendimiento) sin depender de que Google Maps esté visible ni inflar vistas pesadas.
* **Refactored:** Eliminado el antiguo `MapRadarCoordinator` (-346 líneas de código acoplado); el renderizador visual de Google Maps pasa a ser un observador opcional exclusivo del salpicadero de tarjetas.
* **Fixed:** Corregida la omisión de radares en la autovía A-62 (Madrid) en el cuadro Clásico, provocada por la ausencia de un mapa inflado en su diseño XML.
* **Optimized:** Consulta geográfica Overpass (OpenStreetMap) optimizada a radio de 10 km solicitando estrictamente nodos físicos (`node["highway"="speed_camera"]`): reducción de datos transferidos en un **-70%** (de 17,6 KB a 5,3 KB) y tiempo de respuesta en un **-66%** (de 1,69 s a 0,58 s).
* **Fixed:** Eliminado el falso estado «Vía Libre» en `SafeRouteView` al arrancar sin cobertura o durante la carga; introducida máquina de estados tipada (`SEARCHING`, `UNAVAILABLE`, `STALE_CACHE`, `READY`).
* **Fixed:** Protección ante pérdida de señal GPS (`onFixExpired`): si se interrumpe la recepción de satélites o el fix caduca (>15s), la distancia del radar se oculta de inmediato mostrando «SIN POSICIÓN GPS», eliminando distancias métricas congeladas engañosas sin perder los radares de la zona en memoria.
* **Added:** Transparencia de origen en `SafeRouteView`: cuando un radar procede de la caché sin conexión (`STALE_CACHE`), el título cambia automáticamente a **«RADAR EN CACHÉ»** para advertir al conductor de la antigüedad de los datos.
* **Security:** Descarte de `getLastKnownLocation` en arranque en frío: la lógica de radares exige únicamente fijaciones satelitales frescas en vivo, eliminando posiciones obsoletas del sistema al encender la radio.
* **Added:** Retención de zona de radares en memoria: evita el vaciado de datos y falsas alarmas al cruzar túneles o circular por zonas con pérdida temporal de cobertura móvil.
* **Improved:** Deduplicación atómica de entregas (`HomeRadarRecordDeliveryGate`): suprime invalidaciones de interfaz redundantes cuando la lista de cinemómetros no ha variado.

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
* **Added:** Política de estado para lienzos de música (`MusicCanvasStatusPolicy`): control refinado desde Ajustes para los fondos y carátulas dinámicas.
* **Refactored:** Optimización gráfica en chips modestos: eliminación completa del antiguo efecto Glow de carátula (`HomeAlbumGlowController`, `BlurAuraBufferState`), suprimiendo capas de blur intensivas en GPU y liberando ciclos de procesador para la conducción.
* **Improved:** Ondas de radio físicas (`RadioWaveView`): animación reactiva de sintonización analógica FM/AM mejorada y estabilizada.
* **Improved:** Resiliencia de fuentes OEM (`MusicNativeSourceCoordinator`): los observadores pasivos del sintonizador de radio físico arrancan de forma independiente y garantizada, incluso si la sesión multimedia de Android (`MediaSession`) tarda en responder o falla.

### 🔄 Sistema & Actualizaciones OTA Integradas
* **Added:** Motor de actualización directa OTA en la app (`OtaUpdater` + `OtaDownloadService`): permite comprobar, descargar e instalar nuevas versiones desde **Ajustes ➔ Sistema ➔ Actualización** directamente en la pantalla de la radio vía Wi-Fi o datos móviles sin necesidad de memorias USB.
* **Security:** Verificación criptográfica estricta: validación automática de suma SHA-256 contra la API pública de GitHub Releases, comprobación de firma APK y coincidencia de `versionCode` antes de ofrecer la instalación.
* **Improved:** Descarga resiliente con reanudación: soporte de cabeceras HTTP `Range` para continuar descargas interrumpidas por cortes de cobertura en ruta sin empezar de cero.
* **Fixed:** Compuerta de reinicio de descargas (`OtaDownloadRestartGate`): previene bucles e invocaciones duplicadas o redundantes del servicio de descarga en segundo plano.

### 🚗 Telemetría & Bus CAN
* **Improved:** Reductor telemétrico de viaje (`CarTelemetryStateReducer`, `TripComputer`): trazabilidad precisa de velocidad satelital sincronizada, consumo instantáneo y consumo medio del vehículo.
* **Added:** Monitor de marchas experimental (`ICAR_GEAR_CANDIDATE`): evaluación pasiva mediante compuerta de eventos del estado de marcha en cajas automáticas PSA sin saturación del bus.
* **Fixed:** Retención acotada de muestras de rendimiento (`PerfSampleRetention`): preservación garantizada de la primera muestra de arranque y de las muestras más recientes sin desbordamiento de memoria.

### 🎨 Tema & Ajustes de Movimiento
* **Refactored:** Centralización de ajustes de movimiento (`MotionSettingsManager`, `HomeThemeMotionController`): simplificación de controles de animación en ajustes de pantalla oscura y optimización de perfiles visuales.

---

### 🧪 Verificación y Pruebas
* **1.890+ pruebas unitarias y de contrato en verde:** Suite completa verificada con éxito (`./gradlew testDebugUnitTest`).
