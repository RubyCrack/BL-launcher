versionCode: 60

# BlackBird Launcher v3.8.0 — Pre-release (Beta)

> [!NOTE]
> **Canal Beta.** Entrega preliminar de la serie **v3.8.0**. Consolida la fiabilidad ante ciclos de reposo profundo de la MCU (STR), el actualizador OTA autónomo fuera de línea, la estandarización ergonómica de diálogos HMI, la telemetría robusta en rendimiento, el aislamiento atómico de perfiles y fondos, la robustez del subsistema de aplicaciones, el blindaje y estabilidad de sesión en Spotify, las mejoras de ciclo de vida, navegación, cámara y radares en el mapa, y el endurecimiento integral del salpicadero Performance y sus vistas de instrumentación.
>
> Validada con **3.177 pruebas unitarias en 553 informes (0 fallos)**. Las **695 pruebas instrumentadas en emulador Android 9 (API 28, AVD `RADIO_C4`, 0 fallos)** pertenecen a una ejecución anterior; las pruebas instrumentadas de esta revisión compilan, pero están pendientes de ejecución.

---

## 🚀 Novedades y Mejoras Principales

### 🏎️ Tacómetro y Salpicadero de Rendimiento
- **HMI / Feat:** Tacómetro rediseñado con suavizado continuo de aguja ante frecuencias OBD (3–10 Hz) y memoria de pico (*Peak Hold* 1.1 s) con caída progresiva.
- **HMI:** Marcas cada 250 RPM orientadas por la normal de la curva, gradiente dinámico precomputado y tipografía tabular numérica (`tnum`) de ancho fijo para lectura clara de un vistazo.
- **Perf:** Escalonamiento térmico en instrumentación (30 FPS en uso normal, 20 FPS en modo térmico cálido y 0 FPS en reposo o pantalla apagada) con pintado inmediato del último valor crítico al entrar en ahorro térmico (`HOT`) y propagación unificada de presupuesto térmico y reposo hacia `SafeRouteView` en los tres diseños (`Card`, `Classic` y `Performance`).
- **Feat / HMI:** Soporte dinámico para unidades imperiales (`DIST · mi`, `MEDIA · mph`) sin alterar los acumulados en kilómetros, botón de reinicio de viaje con diálogo de confirmación táctil de 48 dp, contraste y tamaño mejorados en cabeceras secundarias (`#B3FFFFFF` a 11–12 sp) y nueva tarjeta **FAP** en Performance (estado y distancia desde la última regeneración según la consulta directa en Ajustes → OBDII, durante el mismo ciclo de encendido) reemplazando la fila redundante de consumo.
- **HMI / Fix:** Tarjeta de música en Performance sin recuadro rectangular interior (fondo recortado de borde a borde al radio de 20 dp), jerarquía XML aplanada sin contenedores anidados redundantes y márgenes corregidos en el botón de reinicio de viaje.
- **Safety:** Barrido de agujas de bienvenida condicionado estrictamente a velocidad confirmada de 0 km/h; lecturas dudosas o en movimiento lo bloquean por seguridad.
- **Fix:** Caducidad estricta de velocidad a 1.501 ms sin muestras CAN/OBD con respaldo GPS automático en `Card` y `Classic`, velocidad 100% GPS en `Performance` (inmune a tramas CAN `0` en radios AC8257), semilla GPS preservada al cambiar de diseño en caliente e invalidación inmediata de muestras previas tras un reposo rápido.

- **Telemetría:** Retirada la integración externa de Torque. Los perfiles que la seleccionaban pasan a Automático (CAN/ICar). El adaptador ELM327 se verifica en Ajustes → OBDII y, cuando está activado, Performance lo sondea en vivo mediante `ObdDashboardTelemetry` para alimentar sus 9 indicadores (con prioridad sobre CAN/ICar y respaldo campo a campo, incluyendo voltaje de batería del adaptador `ATRV` cuando la ECU no expone el PID `0142` y reconexión inmediata sin penalización de 10 s si el clon ELM327 no soporta `ATRV`, mostrando `CAN + OBD` u `OBD OK` en el indicador de estado) además de mostrar la última lectura válida del FAP del mismo ciclo de encendido; las trazas OBD se añaden al registro CAN si está grabando.

### 🎵 Multimedia, Spotify y Radio OEM
- **HMI:** Tarjeta musical optimizada para alta luminosidad con tipografía ampliada (título a 22 sp, artista a 16 sp) y viñeta perimetral antirreflejos para fundir suavemente la carátula.
- **HMI / Feat:** Explorador táctil de Spotify mejorado: filas de 64 dp, carátulas de 48×48 dp, botón contextual "Abrir Spotify" ante errores de conexión y soporte para colas de reproducción.
- **Feat / Fix:** Servidor local loopback moderno para inicio de sesión en Spotify con paleta oscura, confirmación visual y retorno asistido al launcher; enlace con `SO_REUSEADDR` evitando errores de puerto ocupado ante reintentos rápidos, lectura búferizada contra *fragmented writes* y cancelación estructurada en corrutinas.
- **Fix / Perf:** Aislamiento de tokens y perfiles en Spotify: `pendingAuthProfile` previene la invalidación prematura de tokens o purga de carátulas durante visitas pasivas a Ajustes, y el enfriamiento por tasa de peticiones (HTTP 429) se restablece limpiamente al desconectar o re-autenticar.
- **Fix / Perf:** Memoria optimizada en carátulas de Spotify: descarte de asignaciones innecesarias de `OkHttpClient` y servicios durante eventos del sistema `onTrimMemory`/`onLowMemory` si el cargador de carátulas no ha sido inicializado; compartición de pool HTTP (`SpotifyHttpClient.CLIENT`) y serialización estricta de la purga de disco con exclusión mutua para evitar bloqueos mutuos o carreras de archivos.
- **Fix / HMI:** Resiliencia y concurrencia en la ventana emergente de biblioteca de Spotify: aislamiento de fallos con `SupervisorJob`, resolución robusta ante expiración de sesión (HTTP 401) en cargas paralelas de pistas y reproducción sin congelar la interfaz, y desacople seguro del adaptador de `RecyclerView` previniendo parpadeos y estados inconsistentes.
- **Fix / HMI:** Experiencia unificada en Ajustes de Spotify: estabilidad del avatar de usuario durante verificaciones de estado, protección contra desvinculaciones de vista tardías y cancelación del temporizador de retorno automático ante navegación entre pestañas o recreación de la actividad.
- **Fix:** Supresión estricta de reproducción musical en segundo plano durante llamadas Bluetooth activas o al sintonizar la radio analógica OEM.
- **Fix:** Desacoplamiento total entre el fondo del salpicadero y la carátula musical: al seleccionar «Tema», el fondo conserva la paleta elegida en los tres diseños (Classic, Card y Performance).
- **Fix / HMI:** Barra de progreso musical con avance táctil suave, referencia visual en tiempo real y auto-confirmación para eliminar saltos erráticos de la barra.
- **Fix:** Desactivación de controles de salto temporal (`soportaSeek = false`) en emisoras de radio analógica y transmisiones sin duración definida.

### 🔄 Actualizador OTA y Sistema
- **Feat:** Descarga y preparación automática de actualizaciones en segundo plano tras el arranque (`switchPrepareUpdates`) con notificaciones persistentes de progreso.
- **Feat:** Reanudación offline mediante cabeceras HTTP Range y restauración atómica en pausa tras cortes de contacto o arranques en garajes sin cobertura.
- **Safety:** Verificación obligatoria de vehículo detenido a 0 km/h (`DrivingActionGuard` + `OtaStationaryGps`) acotada al ciclo de encendido actual (`powerRevision`) y actividad en primer plano antes de mostrar avisos o abrir el instalador del APK, con respaldo de precisión horizontal GPS (`<= 25 m`) para HALs GNSS Android 9 que no reportan `hasSpeedAccuracy()`.
- **Fix:** Reserva previa garantizada de 128 MiB libres en eMMC y persistencia anticipada con `fsync` de metadatos antes de solicitar bytes del APK, evitando descargas truncadas.
- **HMI:** Formateador nativo en pantalla de notas de versión (`OtaNotesFormatter`) que traduce la descripción de GitHub a texto enriquecido legible sin marcas Markdown crudas.

### 🔌 Conectividad y Hardware OBD2
- **Feat / Fix:** Compatibilidad ampliada con adaptadores Bluetooth LE (vGate iCar Pro BLE 4.0, VLINK) y Classic SPP, verificando descriptor CCCD (`0x2902`) antes de suscribir notificaciones.
- **Feat:** Consulta puntual opcional (*opt-in*) del filtro de partículas (FAP) para Citroën C4 II (9HP), mostrando estado de regeneración, km desde la última regeneración, media de las últimas 10, hollín (g/L), presión diferencial (mbar), nivel de cenizas (%) y distancia estimada hasta sustitución.
- **Fix:** Búsqueda BLE resistente a ráfagas de anuncios de alta frecuencia sin desbordamientos de cola, conservando el nombre descubierto al actualizar la señal y sin contaminar la traza del adaptador si falla el escaneo.
- **Fix:** Cierre asíncrono ordenado y rastreo atómico de operaciones en sockets Bluetooth, evitando bloqueos o sockets huérfanos tras fallos de conexión.
- **Perf:** Detección de PIDs soportados por la ECU optimizada en una sola pasada de bits y decodificación hexadecimal sin asignación de objetos temporales.
- **HMI:** Diagnóstico en Ajustes con indicador de progreso activo, lectura de voltaje de batería del adaptador y capacidades admitidas por el vehículo con cierre seguro de sesión.
- **Fix / Resiliencia:** Aislamiento total de la telemetría OBD2 en vivo respecto al resto de observadores de `HomeActivity` (`obdObserverJob` independiente y acotado a `obdActiveState` tras `RESUMED`); si falta el prompt ELM327, se reinicia la sesión para resincronizar el protocolo, y una muestra vacía no se informa como `OBD OK`. Se mantienen reintentos con retroceso acotado (`10/20/30 s`) ante cortes transitorios o Bluetooth desactivado y liberación rápida de sesiones Bluetooth al cancelar o salir de Ajustes.

### 🗺️ Sensores, Navegación, GPS y Clima
- **Perf / HMI:** Ticker del marcador de navegación y radares ajustado a cadencia constante de 20 FPS (5 FPS en modo calmado) sin tirones en el mapa.
- **Ciclo de vida:** La navegación externa se pausa durante ACC OFF y, al reanudarse o reconstruirse el listener, conserva la notificación de ruta activa mientras siga publicada.
- **Cámara y superficie:** El perfil de cámara comparte un único cálculo de calibración, conserva la estabilización del zoom y vuelve a centrar sobre la posición conocida al reanudar el mapa. Los fallos de creación de `MapView` impiden llamadas posteriores a su ciclo de vida.
- **Radar y memoria:** La caché LRU comparte su recencia entre instancias del almacén. Bajo presión de memoria se detienen los efectos de onda mientras el mapa visible conserva los marcadores, y se eliminan publicaciones y marcadores al ocultar el mapa.
- **Fix:** Posicionamiento fiable en túneles sin satélites: conservación del último rumbo fiable y límite de predicción de 12 segundos sin derivas anómalas.
- **Fix:** Respaldo meteorológico monótono ante pérdida de red móvil (15/30/60 min) sin bucles de reintento en segundo plano ni consumo de batería en reposo.
- **Fix:** Estilo automático del mapa según horario (`auto`) corregido bajo tema Claro: al llegar la noche fuerza mapa oscuro en lugar de mantenerse en claro, y sincroniza la preferencia de estilo del mapa al cambiar de perfil sin recrear Inicio.
- **HMI:** Indicadores claros de estado GPS y fuentes meteorológicas («Vehículo», «Último dato», «Tiempo») eliminando tecnicismos y acrónimos internos.

### ⚙️ Ajustes y Gestión de Perfiles
- **HMI / Fix:** Auditoría ergonómica integral en las 6 pestañas de Ajustes: botones de 56–64 dp, textos legibles en pantallas de 1024×600, scroll horizontal en subpestañas y corrección de contraste en tema Claro.
- **HMI / Fix:** Cajón de aplicaciones, administración de perfiles y selector de inicio homogeneizados: fondo de contraste garantizado en tema Claro para el cajón de apps, recuperación limpia ante errores de escaneo, legibilidad mejorada en fechas/cuenta atrás y accesibilidad completa en controles.
- **Feat / Fix:** Guarda monotónica de lanzamiento en el cajón de aplicaciones (`2.000 ms` con autorrecuperación en caso de fallo o `onResume`) protegiendo contra toques dobles involuntarios sin sobrecarga de corrutinas ni bloqueos permanentes.
- **Feat:** Selector de aplicaciones con estado de carga interactivo, reintento ante errores y preservación de la selección previa; aislamiento de errores en selectores rápidos y de música ante fallos transitorios en paquetes instalados.
- **Fix:** Exportación segura y duradera de registros diagnósticos CAN, rendimiento y OBD a memorias USB/SAF y almacenamiento local en segundo plano sin congelar la interfaz ni corromper datos por cortes de alimentación o desconexiones de USB.
- **Fix:** Purga atómica de fondos de pantalla y fotos de perfil huérfanas en disco al restablecer valores por defecto.
- **Fix:** Selector de perfiles de inicio protegido contra fallos de disco (`IOException`) o cortes rápidos de alimentación, con cuenta atrás visible.

### 🛡️ Ergonomía HMI y Calidad del Código
- **HMI:** Curvas cinemáticas inerciales automotrices (`UiMotionInterpolators`) con interpolador `PathInterpolator(0.2f, 0f, 0f, 1f)` en tacómetro y velocímetro.
- **HMI:** Estandarización de todos los diálogos del sistema con `LauncherDialogBuilder` (ancho al 88%, bordes redondeados y protección contra toques involuntarios en marcha).
- **Perf:** Consumo estricto de 0 FPS en reposo (ACC_OFF), silenciando animadores, gradientes y sensores, y respeto absoluto al modo de reducción de animaciones del sistema.
- **Safety:** Rotación de rumbo por arco corto (*shortest-arc*) en el velocímetro clásico (evitando giros bruscos de 350° al cruzar el norte) y retorno a Inicio protegido ante cambios conscientes de app.

---

<details>
<summary><b>🛠️ Detalles técnicos, IPC y arquitectura interna (para desarrolladores)</b></summary>

### 🔄 Fontanería OTA, Caché y Almacenamiento eMMC
- **Recuperación HTTP 416:** Reinicio único sin cabecera Range conservando bytes parciales ante HTTP 503 transitorio; el descriptor del parcial ejecuta `sync()` ante cancelación o fallo de E/S antes de cerrarse.
- **Promoción atómica:** La transición de archivo `.part` a `.apk` se blinda contra fallos de `syncDirectory`: si falla la sincronización del directorio, el APK previo permanece intacto y un reintento posterior reutiliza el archivo ya movido sin corromper el instalador.
- **Poda selectiva:** La limpieza automática conserva parciales y metadatos válidos de versiones recientes mientras elimina APKs obsoletos o corrompidos; `OtaUpdater.check` restaura APKs verificados en reposo y `SettingsGeneralController` limpia notificaciones de estado al cambiar de canal.

### ⚡ Ciclo de Energía MCU (STR), Binders e IPC
- **Aislamiento por generación:** `powerRevision` invalida transacciones y callbacks iniciados antes del reposo profundo (ACC_OFF), evitando reanudaciones fantasma al despertar.
- **Desacople en `wakeDispatcher`:** `JancarCanBusConnectionController` y `JancarCarServiceClient` desacoplan el `pingBinder()` al despertar hacia `wakeDispatcher` con guardas `isCurrentWake()` por generación.
- **Sincronización `MediaSession` y Carátulas:** `MusicSessionConnectionController` traslada lecturas Binder (`getActiveSessions`, metadatos, estado, cola) a `IsolatedBlockingCallExecutor` (timeout 1.000 ms, cola acotada `queueCapacity = 8` y drenaje `ArrayDeque` en `refreshCandidates()`), fusionando callbacks recibidos en vuelo con `receivedDuringRead`.
- **Memoria y Bitmaps:** `AlbumArtProcessor` implementa caché por pista (`ArtworkTrack`), backoff de 2.000 ms ante fallos URI y verificación de identidad estricta de objeto para bitmaps reciclados (`WeakReference`); `MusicManager.kt` se reduce a **943 líneas** al profundizar `MusicStateAssembler` (estados fallback sin controlador y `currentTrack`) y `MusicSourceProfileResolver` (`isStandardSessionPackage`, `selectSession`).

### 🏎️ Telemetría, Frecuencias y Gráficos
- **Módulo `TachoDynamics` sin asignaciones:** Suavizado continuo de aguja y retención de pico encapsulados con estado primitivo reutilizable sin asignar memoria en `onDraw`, deadline único `peakWakeAtMs` que evita reprogramar callbacks del `Handler` en cada frame, ruta `renderSweep` aislada para no registrar picos ficticios en el barrido de bienvenida (conservando `realRpm` y el hold activo), limpieza conjunta de barra y pico al desactivar animaciones y desacoplamiento de `GaugeThresholds`.
- **Renderizado por Hardware y cero asignaciones por frame:** Reemplazo de marcas individuales por búfer único de segmentos (`canvas.drawLines`) en `AngularTachoView`, shader de gradiente por zonas precalculado en `onSizeChanged`, cacheo de instancias en `SafeRouteRadarPresentation` y `SafeRouteLogBadgeState` eliminando asignaciones e invalidaciones redundantes en `SafeRouteView.setData()`, y pintado garantizado del estado final al entrar en `ThermalLevel.HOT` (`interval == null`) en `AngularTachoView`, `CircularGaugeView` y `ClassicSpeedometerView`.
- **Deduplicación en `ViewFrameScheduler`:** Deduplica `pendingDeadline` para evitar reprogramar callbacks ya encolados en el mismo frame de pantalla y reinicia la compuerta de intervalo al desactivar el limitador.
- **Aislamiento térmico y optimización en salpicaderos:** `ThermalSensorReader` aísla lecturas bloqueantes de `/sys/class/thermal` en un único worker por `powerRevision` con timeout de 2 s, `HomeHmiSafetyController` etiqueta como `CPU` únicamente sensores de SoC/CPU reales (`ThermalZonePolicy`), `HomePerformanceDashboardController` consolida las 8 referencias de relojes en una lista indexada por `GaugeId` con dirty-checks de barra superior/estado/FAP y limpieza completa en `prepareDestroy()`, y `ObdDashboardTelemetry` consulta `ATRV` cada 5 s cuando `Pid.VOLTAGE` (`0142`) no está soportado.

### 🔌 Arquitectura OBD2, GATT BLE y Sockets SPP
- **Transacciones seguras BLE:** Sincronización con `Mutex`, verificación obligatoria de descriptor CCCD (`0x2902`) en características RX/TX y descarte de notificaciones no suscritas o callbacks tardíos en `BleObdTransport`.
- **Control de tiempos SPP:** Plazo de 10 s compartido entre conexión segura y fallback inseguro, límites de escritura a 5 s y lecturas a 10 s, con cierre inmediato de sockets bloqueados ante cancelación.
- **Rastreo atómico de sockets:** `pendingSocketOperations` en Classic SPP garantiza que `awaitClosed()` espere ordenadamente la finalización del cierre físico antes de notificar fin de transporte; retirada inmediata de sockets rechazados en el hilo de E/S dentro de `connectSocket` y guarda `continuation.isActive` antes de reanudar `suspendCancellableCoroutine`.
- **Límites de tamaño:** Cada intercambio de capacidades inicializa el ELM327 (`ATZ` → `ATE0` → `ATL0` → `ATH0` → `ATSP0`) con un límite de hasta 4 KiB y 8 s de plazo máximo, reforzando la decodificación en `ObdHexDecoder`, el reporte de `ObdProbe` y los mensajes de diagnóstico en `SettingsObdController`.
- **Sonda FAP Citroën C4 II y descubrimiento BLE sin fugas:** `C4FapProbe` valida protocolo CAN (`6`/`A6`) y referencia de software `EDC17C10_BR2` (`21FE`) antes de leer el bloque multiframe `21CB` tras cerrar la lectura estándar; `ObdDiscovery` sustituye el canal sin acotar por un mapa `pending` sincronizado + `Channel.CONFLATED` (`MAX_DEVICES = 40`) y desacopla el `ScanCallback` nativo con `DetachableBleScanCallback` al detener el escaneo para evitar fugas de memoria en el stack Bluetooth de Android 9; y `SettingsObdController` aísla los fallos de búsqueda respecto a `ObdTrace` unificando `obdProgress` y el opt-in efímero `switchObdC4Fap` en `setOperationActive`.

### 🗺️ Sensores, Navegación y Clima Monótono
- **Fusión y rumbo:** Validación y publicación de muestras GNSS mediante `LocationFusionAdapter` y `LocationFusionEngine`, con cálculos geográficos compartidos en `GeoMath` para cámara y radares.
- **Navegación externa:** `NotificationReceiver` sincroniza cambios de alimentación y recuperación del listener, mientras `NavigationNotificationCoordinator` conserva el candidato de ruta vigente durante una resincronización.
- **Cámara y superficie del mapa:** `MapCameraPolicy` centraliza el perfil calibrado, `MapAutoZoomStabilizer` aplica el suavizado, y `MapSurfaceController` evita avanzar el ciclo de vida después de un fallo de creación.
- **Radar:** `RadarCacheStore` comparte el LRU entre instancias; `RadarRuntimeController` invalida resultados al pausar o cambiar alimentación, y `RadarOverlayManager` protege las operaciones de Google Maps y reduce efectos de animación bajo presión de memoria.
- **Streaming de radares Overpass:** Lectura plana sin recursión mediante `JsonReader` acotada a 4 MB de memoria para evitar picos en el heap de Dalvik/ART.
- **Reloj monotónico y estilo de mapa:** `WeatherManager` y caducidad de velocidad utilizan `SystemClock.elapsedRealtime()` para ser inmunes a saltos de hora civil por red celular o sincronización GPS, `WeatherManager` revalida `GPS_ACTIVADO` antes de lanzar o completar peticiones dirigidas por GPS, y `MapSurfaceController.resolveStyleResId` junto con `HomeDashboardCoordinator.applyStaticProfileState` garantizan mapa oscuro nocturno en modo `auto` bajo tema `Light` y sincronización de `MAP_STYLE_MODE` entre perfiles.

### ⚙️ Ciclo de Vida en Ajustes, SAF y Gestión de Memoria
- **Fijación de ficheros diagnósticos (*pinned files*):** `DiagnosticLogStorage` (`allocatePinned`/`withPinnedSource`/`deleteUnlessPinned` y `preserveFileName` en `pruneOldLogs`) ancla y preserva los archivos activos durante exportaciones SAF/USB para impedir que podas automáticas los borren en mitad de o tras una transferencia.
- **Durabilidad física con `fsync` y fallback `ATOMIC_MOVE` en API 28:** `DiagnosticLogStorage.exportLegacy` sincroniza el archivo temporal de Descargas con `fd.sync()` antes de validar bytes. En SAF y MediaStore el proveedor controla la persistencia. La sincronización del descriptor se intenta cuando el proveedor lo expone como archivo; degradación elegante a `REPLACE_EXISTING` si el sistema de archivos FUSE/sdcardfs rechaza `AtomicMoveNotSupportedException`.
- **Retención balanceada de rendimiento en API 28:** Poda automática de informes `performance_*.txt` en la carpeta pública de descargas (límite de 10 archivos preservando el actual) evitando el crecimiento descontrolado en eMMC.
- **Sincronización y persistencia atómica en diarios de rendimiento:** `PerformanceRuntimeJournal` previene carreras entre muestreadores y exportadores con `@Synchronized`; `FrameMetricsLogger` fija archivos temporales con pines de retención antes de exportar, haciéndolo inmune a reinicios o saltos hacia atrás del reloj RTC.
- **Protección de permisos y transiciones atómicas:** `HomeDockController` canaliza la detención de rendimiento a través del flujo de permisos unificado; `DiagnosticRecordingTransitions` cancela limpiamente su estado ocupado ante excepciones o destrucción de actividades (`cancelIfAwaitingPermission`), previniendo bloqueos permanentes de interfaz.
- **Idempotencia de métricas de frame:** `PerfProbe.attachFrames` deduplica registros sobre la misma ventana (`WeakHashMap`), evitando duplicación de listeners y conteos inflados tras el reemplazo dinámico de salpicaderos.
- **Estado OBD ante cancelación/ACC_OFF:** `SettingsObdController.showFailure` verifica `currentCoroutineContext().isActive` para no sobrescribir el estado de desconexión tras un corte de energía o cancelación.
- **Cajón de apps en tema Claro:** `AppsActivity` muestra `backgroundGradient` únicamente bajo tema `Light` y conserva `animatedBackground` en temas oscuros/coloreados.
- **Guarda monotónica de lanzamiento en `AppsActivity`:** Sustitución de bandera booleana susceptible a bloqueos por reloj monotónico `SystemClock.elapsedRealtime()` con umbral de 2.000 ms y centinela `-1L`, liberado de inmediato en `onResume()` o si la llamada a inicio falla.
- **Registro de aplicaciones y ciclo de energía MCU:** `AppRegistryManager` ignora eventos de desinstalación transitorios durante actualizaciones de paquetes (`EXTRA_REPLACING`), difiere rescaneos en reposo (`!powerAwake`), sincroniza el registro del receptor broadcast con cerrojo privado y delega `loadPackageApps` fuera del hilo principal únicamente si es invocado desde el Main Looper.
- **Resolución robusta en catálogo OEM:** `JancarAppCatalog.createLaunchIntent` resuelve componentes explícitos iterando sobre múltiples coincidencias de paquetes frecuentes sin secuestrar `com.android.settings` hacia menús de ingeniería.
- **Aislamiento de fallos y poda de memoria en selectores:** `HomeAppFallbackController`, `HomeMusicAppSelectorController` y adaptadores (`AppsAdapter`, `AppSelectionAdapter`) capturan excepciones de E/S o de paquetes corruptos relanzando `CancellationException` de corrutinas; `SettingsAppSelectorController` aísla la cancelación de cargas de iconos por pestaña y `BlackBirdApplication.onTrimMemory` purga `AppIconCache` a nivel de proceso bajo presión de memoria del sistema (`TRIM_MEMORY_RUNNING_LOW`).
- **Fugas de vista en Ajustes:** Retención mediante `WeakReference<View>` sobre raíces y anulación de listeners/adaptadores en los controladores de las 6 secciones, evitando retención indebida del árbol de vistas tras cerrar la actividad.
- **Decodificación de iconos segura:** `AppIconCache` normaliza el contexto a `applicationContext` antes de encolar decodificaciones de bitmaps.

### 🎵 Arquitectura y Concurrencia en Spotify
- **Loopback OAuth estructurado:** `SpotifyLoopbackCallbackServer` sustituye el hilo huérfano y callback manual por corrutinas estructuradas con `withTimeoutOrNull` y cancelador en segundo plano con `CoroutineStart.UNDISPATCHED`. Sockets configurados con `SO_REUSEADDR` para erradicar fallos `PORT_IN_USE` en reintentos rápidos bajo Linux/Android, buffers de lectura de hasta 8 KiB tolerando fragmentación HTTP y sanitización estricta de orígenes.
- **Ciclo de vida de tokens y respaldo 429:** `SpotifyAccountRepository` aísla los perfiles de sesión activa mediante `pendingAuthProfile` en `SettingsSpotifyViewModel`, previniendo purgas accidentales de credenciales o carátulas al navegar por Ajustes. El contador de enfriamiento por tasa de peticiones (*rate-limit cooldown*) se reinicia a `0L` al desconectar o reconectar, y `withAccessToken` comprueba credenciales previas para evitar desconexiones destructivas en cascada.
- **Poda perezosa de memoria y pool HTTP compartido:** `SpotifyServices` expone `trimArtworkMemoryIfInitialized()` permitiendo que `HomeActivity.onTrimMemory` y `onLowMemory` limpien la caché de carátulas sin instanciar prematuramente la pila completa de servicios ni reservar memoria de red innecesaria. `SpotifyArtworkLoader` comparte el `OkHttpClient` global optimizado (`SpotifyHttpClient.CLIENT`), valida identificadores de perfil contra `ProfilePrefsManager.PROFILES` y previene bloqueos mutuos mediante exclusión mutua estricta (`Mutex`) adquiriendo concurrentemente los permisos de descarga antes de ejecutar la purga en disco.
- **Concurrencia en ventana de biblioteca y desacople de vistas:** `HomeSpotifyLibraryModel` aísla el recolector continuo de identidad y relanza `RECONNECT_REQUIRED` ante respuestas HTTP 401 para cancelar peticiones hermanas y presentar inmediatamente la interfaz de reconexión. `HomeSpotifyLibraryController` migra a `SupervisorJob` garantizando que fallos puntuales en carátulas o adaptadores no derriben el modelo, desvincula el adaptador antes de limpiar la colección para eliminar parpadeos, y centraliza el mapeo de errores en `SpotifyFailureMessages.kt`.
- **Estabilidad de UI en Ajustes:** `SettingsSpotifyViewModel` y su controlador preservan el avatar y perfil durante la fase `Checking`, eliminan cargas locales duplicadas, guardan la referencia del recolector para evitar anulaciones tardías de vista y cancelan de forma determinista el temporizador de auto-retorno al pausar o recrear `SettingsActivity`.

### 🛡️ Calidad de Código y Métricas
- **Límites de tamaño:** Todos los ficheros de producción se mantienen ampliamente bajo el techo de 1.000 líneas (`MusicManager.kt` en 943; layouts de Inicio en 896, 912 y 927 líneas).
- **Consistencia de APIs y ciclo de vida:** Se preservan intactas las APIs públicas, formatos persistidos en disco y políticas `boot_id` sin dependencias externas; `ProfilePrefsManager` soporta lectura/escritura explícita por `profileId`, `HomeAutoLaunchController`/`AutoResumeOverlayReturnController` conservan el plazo restante si el overlay de retorno no está disponible sin cancelar prematuramente en `HomeResumeCoordinator`, y `AppsActivity`, `AdminActivity` y `MainActivity` liberan sus `OnClickListener` en `onDestroy()`.
- **Desacople en arquitectura:** Separación modular de pestañas de fondo (`SettingsImageController`) y delegación directa al motor gráfico HWUI de Android eliminando capas estáticas intermedias en `CircularGaugeView`.

</details>

---

## 🧪 Validación y Pruebas

- **Pruebas unitarias (`testDebugUnitTest`):** **BUILD SUCCESSFUL — 3.177 pruebas en 553 ficheros (0 fallos, 0 errores, 0 omitidas).**
- **Pruebas instrumentadas en emulador (`connectedDebugAndroidTest`, AVD `RADIO_C4` Android 9 / API 28):** **695 pruebas ejecutadas (0 fallos, 0 errores, 0 omitidas)** en la ejecución previa a la auditoría visual de Ajustes y a las mejoras finales de tacómetro, salpicadero, pantallas secundarias y Spotify (compilación `compileDebugAndroidTestKotlin` verificada; reejecución en emulador pendiente).
- **Validación en hardware:** Las pruebas automatizadas no sustituyen la comprobación en el autorradio físico; el comportamiento de ciclos STR de la MCU, audio OEM y adaptadores OBD reales requieren validación final en vehículo.
