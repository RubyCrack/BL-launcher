versionCode: 57

# BlackBird Launcher v3.7.7 — Release

> [!NOTE]
> **Versión Oficial.** Novedades visuales en música y temas, junto con una profunda ronda de **estabilidad térmica y fiabilidad en el vehículo**: menos consumo de CPU y GPU, menos tráfico hacia los servicios del coche y mayor resistencia a cortes de contacto. Optimizada para el SoC MediaTek AC8257 con refrigeración pasiva.
>
> Validada con **2.714 pruebas unitarias, de contrato e integración (0 fallos)** y verificada en Android 9 (API 28) sobre autorradio real.

---

## ✨ Lo más destacado

### 🎧 Explorador visual de Spotify y multimedia
- **Biblioteca en cuadrícula** de playlists (2 columnas) con carátulas en alta resolución, cacheadas en memoria y en flash.
- **Vista detalle** con portada, título, descripción, botón de reproducir la playlist completa y lista de canciones con duración.
- **Pestaña Cola** y controles pensados para el salpicadero: filas de 64 dp, mejor contraste y geometría adaptada a pantallas compactas (800×480).
- **Carátulas fuera del hilo de interfaz (`Dispatchers.IO`):** la conversión y escalado de portadas se traslada a un hilo de fondo, eliminando tirones y bloqueos de 15–50 ms al cambiar de canción.
- **Entrega instantánea de metadatos:** título, artista y estado de reproducción aparecen de inmediato en pantalla sin esperar al procesamiento gráfico del bitmap.
- **Fondos de carátula acelerados por GPU:** sustitución del costoso desenfoque de software en CPU por máscaras nativas de degradado perimetral (`LinearGradient`), eliminando alocaciones masivas de arrays y blindando el contraste ($\ge 4.5:1$).
- **Degradado a 0 FPS en reposo:** el fondo dinámico se congela por completo a 0 FPS cuando la música está en pausa o el widget no está visible en pantalla, y coordina sus fotogramas mediante `ViewFrameScheduler` a un máximo estricto de 30 FPS en reproducción.
- **Paneles musicales ampliados:** carátula más grande en Clásico (112–124 dp) y aprovechamiento completo del ancho en Card. Botonera de Play/Pause de 64 dp y Anterior/Siguiente/Shuffle/Repeat de 52 dp.
- **Recorte de vinilo autogestionado:** `AlbumArtCardView` administra directamente su radio circular en `onSizeChanged`, recalculándolo ante cualquier cambio de dimensiones del widget y restaurando limpiamente el radio rectangular original al desactivar el giro.
- **Continuidad robusta de Radio OEM:** compuerta con memoria (`NativeRadioContinuityGate`) con un máximo de 2 reintentos espaciados, cancelándose de inmediato si el conductor cambia a Spotify o abandona Home.

### 🎨 Temas sin parpadeo y acabado mate antirreflejos
- **Cambio de tema o de modo Claro/Oscuro en caliente**, con fundido de 300 ms y sin recrear la pantalla de Ajustes (adiós a los destellos blancos).
- **Selector de temas visuales centrado:** las tarjetas de muestra de temas alinean simétricamente texto e icono de confirmación (`Gravity.CENTER`), logrando una botonera equilibrada y de toque seguro.
- **54 previsualizaciones** de salpicaderos (3 salpicaderos × 9 temas × 2 estilos) con un peso total de 656 KB, ahora regeneradas directamente en JVM con Robolectric NATIVE graphics (`build/outputs/dashboard-previews/`).
- **Selector de Estilo Visual (Normal / Estilizado):** el estilo estilizado evoluciona a un **acabado mate antirreflejos**, con bordes finos de 1 dp (`#30FFFFFF`), fondos oscuros con tinte sutil (3 % de color de acento) y supresión automática de brillos neón/metal en manómetros para conducción nocturna limpia.
- **Modo oscuro independiente por perfil:** el cambio de un conductor ya no afecta al modo automático del otro.
- **Wi-Fi con tema al vuelo:** la lista de redes Wi-Fi actualiza sus colores en caliente sin parpadeos ni necesidad de forzar un reescaneo al cambiar de tema.

### 🗺️ Mapas y navegación con seguimiento fluido
- **Seguimiento suave de cámara a 10 FPS:** la cámara de Google Maps interpola su avance junto al vehículo a 10 FPS (`CAMERA_FOLLOW_MIN_FRAME_MS = 100L`) entre lecturas GPS de 1 Hz, reduciéndose a 2 FPS (500 ms) en modo térmico calmado y asentando siempre en la coordenada exacta final (`settled`).
- **Marcador a 20 Hz y cámara a 4 Hz** para aliviar el motor OpenGL de Google Maps, con retargeting continuo del marcador sin recrear el animador `ValueAnimator`.
- **GPS más limpio y protegido:** descarte de fixes repetidos, no monotónicos o de más de 15 s.
- **Protección contra saltos de velocidad tras cortes de señal:** límite estricto de 5 s para inferir velocidad entre posiciones consecutivas, invalidando el acumulador histórico al pausar o reanudar el mapa tras salir de un túnel.
- **Caducidad programada de frescura en radares:** `HomeTelemetryCoordinator` programa automáticamente la invalidación de la posición del radar (`scheduleRadarPositionExpiry`) según la vida útil restante del último fix GPS aceptado.
- **Brújula y rumbo honestos en Clásico:** modelo de rumbo nullable que oculta la cinta y el puntero cenital cuando no hay rumbo de marcha, cancelando animaciones innecesarias y suprimiendo el falso Norte a 0°.

### ⏱️ Autoarranque con retorno manual inmediato
- **Botón dedicado "Volver" (`btnReturnHome`):** objetivo táctil amplio de 64 dp de altura mínima y 120 dp de ancho en el banner flotante de cuenta atrás al reanudar apps externas, permitiendo regresar al salpicadero con un solo toque y sin apartar la vista de la conducción.
- **Geometría adaptada:** contenedor ampliado a 600 dp con tipografía Inter de 16 sp en negrita y despacho atómico manual (`returnNow()`).
- **Pastilla flotante de cuenta atrás** configurable a 30 s, 60 s o nunca, con opción de pulsar "Quedarme" para cancelar el retorno automático.

### 🔌 Integración nativa de diagnóstico OBD-II Bluetooth
- **Pestaña dedicada en Ajustes > Conexiones:** escaneo, vinculación y lectura de adaptadores Bluetooth SPP (`tab_connections_obd.xml`) con lista de dispositivos en tiempo real e iconos dedicados.
- **Ciclo de prueba de diagnóstico OBD finito:** la verificación de enlace (`ObdProbe`) finaliza y cierra de forma ordenada el transporte Bluetooth tras identificar el comando `ATI`, suprimiendo el bucle de lectura bloqueante indefinido posterior.
- **Acotación física y admisión estricta en telemetría Torque OBD:** validación de paquetes en rangos estándar Mode 01 (RPM 0–16.383, velocidad y MAP 0–255, temperaturas -40 a 215 °C, carga y acelerador 0–100 %, tensión 0–65 V).
- **Supresión de alertas falsas de Torque en el arranque y diagnósticos:** advertencias condicionadas exclusivamente a perfiles donde la fuente de telemetría configurada sea explícitamente `torque`.

### 🌡️ Rendimiento, térmica y ciclo de vida (0 FPS en segundo plano)
- **Tope de 30 FPS** en velocímetro, tacómetro, manómetros y degradados. El velocímetro clásico se adapta a la temperatura: 30 FPS normal, 20 FPS en `WARM` y sin animaciones en `HOT`.
- **Tacómetro y manómetros de Performance acoplados al ciclo de vida:** la aguja del tacómetro y los 8 indicadores analógicos auxiliares (`CircularGaugeView`) detienen por completo su dibujado y calibración (0 FPS) al pausar o destruir la pantalla (`pause` / `destroy`), reanudándose de forma sincronizada al volver a primer plano (`resume`).
- **Pausa inmediata de sensores y mapa en `onPause`:** `HomeActivity.onPause()` invoca `pauseSensorsAndMap()`, liberando de inmediato el rastreo GNSS, la brújula y el renderizado OpenGL sin demorarse hasta la detención completa de la ventana (`onStop`).
- **Concurrencia acotada por dominio (anti-starvation):** `DispatcherProvider` introduce pools de ejecución estrictamente acotados (`limitedParallelism`) para almacenamiento flash (1 hilo), cálculo y compresión (2 hilos), carátulas (1 hilo), red (2 hilos) y telemetría de vehículo (2 hilos).
- **Volumen multimedia en segundo plano:** el control de volumen del salpicadero Clásico y sus eventos de sistema se procesan en un hilo de trabajo dedicado (`home-volume`), eliminando llamadas IPC/Binder síncronas a `AudioManager` en el hilo de interfaz.

### 🛠️ Estandarización y ergonomía en Ajustes y Salpicaderos
- **Blindaje del Sidebar de Ajustes para 480 dp:** menú con `NestedScrollView` suave manteniendo el botón de regreso (`btnVolverSettings`, 64 dp) y el título fijos, evitando recortes en pantallas de 800×480 dp.
- **Objetivos táctiles de 64 dp:** botones de subir/bajar volumen, barra de volumen, acciones del dock vertical, botones de cambio de perfiles y descarga de actualizaciones unificados a 64 dp.
- **Alineación ergonómica de consumo en Clásico:** celda de combustible unificada en una sola línea (`— L/100 km`, `≈ 6.5 L/100 km`, `5.8 L/100 km`), con autoescalado tipográfico sin desbordamientos y persistencia de consumo medio (`AverageConsumptionHistory`).
- **100% de textos localizados:** extracción de cadenas a `strings.xml`, abarcando todas las subpestañas de sección (`section_tab_*`), opciones de fondo dinámico de música (`settings_music_bg_*`) y efectos de salpicadero (`settings_effects_*`).
- **Accesibilidad e interacción táctil en switches:** vinculación semántica explícita (`TextView` con `labelFor` apuntando al switch correspondiente), eliminando asociaciones circulares en lectores de pantalla.

---

## 🛠️ Correcciones principales

- **Preservación de exportación actual ante cuotas SAF y MediaStore:** `DiagnosticLogStorage` protege por identificador único (`preserveId`) el volcado recién generado contra la poda por cuota, evitando que fechas de modificación en 0 reportadas por proveedores de almacenamiento borren el archivo actual.
- **Poda defensiva de trazas ante fallos de exportación:** `DiagnosticLogStorage.pruneAuxiliaryLogs` limpia y poda volcados auxiliares (`diagnostic_` y `oem_logcat_`) incluso si la exportación a almacenamiento externo falla, protegiendo la memoria flash eMMC interna.
- **Protección contra carreras en restablecimiento de fábrica:** `SettingsResetController` espera de forma cooperativa la cancelación de cualquier tarea activa de importación de fondos (`settingsImageController.cancelWallpaperImport()`) antes de borrar los ajustes del perfil.
- **Tolerancia a fallos en selector de apps y buscador:** `HomeAppFallbackController` captura `ActivityNotFoundException` y `SecurityException` al abrir URLs de contingencia si el sistema carece de navegador web instalado.
- **Cierres intempestivos en selector de música:** aislamiento de consultas de ContentProviders en hilo IO dedicado con `CancellationSignal` y timeout.
- **Gestos de progreso musical robustos y multitáctiles:** `PillProgressView` filtra toques multitáctiles (`ACTION_POINTER_DOWN`), cancelando el arrastre para evitar saltos accidentales de posición.
- **Sincronización instantánea de avatar al volver a Home:** `HomeStartupTasks.onResume` re-renderiza explícitamente el avatar del perfil activo en el dock tras cambiar de foto en Ajustes.
- **Frescura de velocidad en crucero constante:** el guard de seguridad (`DrivingActionSignals`) no confunde la velocidad constante en autopista con un silencio de señal CAN, evitando desbloquear ajustes de riesgo en marcha.
- **Expiración inmediata de velocidad ante silencio CAN:** temporizador estricto a 1.500 ms que invalida la lectura digital si se interrumpe la comunicación.
- **Temperaturas bajo cero correctas:** soporte integral de valores hasta -45 °C y estados `LO`/`HI` en climatización PSA Raise sin congelar lecturas meteorológicas.
- **OTA reanudable y a prueba de cortes:** verificación de paquetes `.part` completos mediante SHA-256 e instalación directa sin volver a descargar tras cortes de contacto.

---

## 🧪 Validación

- **2.714 pruebas superadas (0 fallos, 0 errores, 0 omitidas).**
- Compilación limpia de la app debug y del APK de pruebas en Android 9 (API 28).
- Pruebas instrumentadas en Android 9 sobre autorradio real: ciclo de vida completo de `HomeActivity` en los tres salpicaderos, recuperación OTA, persistencia de perfiles, temas y previsualizaciones.

---

## ⚠️ Límites conocidos

- El techo de renderizado es **30 FPS** en instrumentación y **20 FPS** en el vinilo, por diseño y para proteger el procesador MediaTek.
- La verificación de `seekTo` depende de que el reproductor implemente bien `MediaSession`; si ignora la orden sin error, el launcher respeta el estado informado.
- La exactitud física del consumo instantáneo continúa pendiente de contraste con referencia externa en carretera; los valores estimados se identifican con el prefijo `≈`.
- El explorador de Spotify gestiona playlists y cola en la sesión activa; la edición o borrado de temas debe realizarse desde la aplicación oficial.
- La diagnosis OBD-II requiere adaptadores compatibles con comandos estándar ELM327 (Bluetooth SPP).

---

## 🚘 Pruebas recomendadas en la autorradio

1. **Retorno de autoarranque:** Comprobar que el botón "Volver" (64 dp) devuelve al salpicadero de un solo toque sin esperar a que termine la cuenta atrás.
2. **Seguimiento de cámara en mapa:** Conducir en ruta y comprobar la fluidez continua a 10 FPS de la cámara de Google Maps sin tirones a 1 Hz.
3. **Continuidad de radio OEM:** Abrir la radio nativa del coche, volver a Home, alternar a Spotify y confirmar que la radio FM se silencia limpiamente sin reaperturas fantasma.
4. **Prueba de acabado mate en noche:** Seleccionar el estilo Estilizado en un tema oscuro y comprobar la ausencia de reflejos molestos en el parabrisas y la supresión de brillos en los manómetros.
5. **Corte de contacto y reanudación:** Iniciar una grabación CAN, quitar el contacto, esperar suspensión profunda, arrancar de nuevo y comprobar que la sesión y los widgets se restauran limpiamente.

---

<details open>
<summary><b>🔧 Detalle técnico de cambios (para desarrolladores)</b></summary>

### Mapas, Cámara y Navegación
- `MapCameraController`: seguimiento de cámara fluido mediante `markerMotionController` enlazado con `shouldFollowCamera = { !paused && !isAutoCenterPaused() }`, callback `onCameraFrame` con parámetro `settled: Boolean`, `CAMERA_FOLLOW_MIN_FRAME_MS = 100L` en movimiento (10 FPS) y `500L` en modo calmado por temperatura.
- `MapMarkerMotionController`: interpolación de fotogramas a 20 FPS (`MARKER_MIN_FRAME_MS = 50L`), retargeting continuo del `ValueAnimator` sin instanciación redundante y garantía de entrega del fotograma final (`finalFrame`).
- `MapPositionController`: límite de inferencia de velocidad acotado a 5.000 ms (`MAX_INFERENCE_INTERVAL_MS`), invalidación histórica al pausar o reanudar el mapa y descarte de saltos de desplazamiento tras cortes de cobertura.
- `LauncherEventBus`: bucle atómico de comparación y reemplazo (`compareAndSet`) para muestras GPS, garantizando monotonicidad temporal y descarte de callbacks obsoletos.
- `RadarRepository`: sanitización numérica en etiquetas de velocidad de radares, descartando `NaN`, `Infinity` y valores negativos.
- `HomeTelemetryCoordinator`: programación reactiva de caducidad de radares (`scheduleRadarPositionExpiry`) y revocación inmediata al invocar `stopSensors()`.

### Spotify, Multimedia y Radio OEM
- `SpotifyArtworkLoader`: caché LRU de 4 MB en RAM + 16 MB en flash (OkHttp Cache), decodificación `RGB_565` (-50 % de RAM frente a ARGB_8888) y máximo 2 descargas simultáneas en `DispatcherProvider.io`.
- `SpotifyPopupGeometry`: alturas de cromo 224/266 dp (cola) y 156/176 dp (playlists), ancho mínimo 280 dp y scroll vertical adaptado a 800×480.
- `AlbumArtCardView`: delegación interna del recorte de carátula (`setVinylShape`), cálculo dinámico de radio circular en `onSizeChanged` (`minOf(w, h) / 2f`) y retención de `rectangularRadius` para restauración limpia.
- `HomeMusicBackdropRenderingPolicy` y `BlurUtils`: ajuste perimetral por perfil; en Card `edgeFadeFraction = 0.08f` y `edgeFadeAlpha = 0x60`, preservando la portada en los laterales sin comprometer el contraste.
- `NativeRadioContinuityGate` y `NativeRadioContinuityCoordinator`: compuerta de recuperación OEM acotada a 2 intentos máximos, con retardos de enfriamiento defensivo (500 ms tras fallo de Binder, 1.500 ms tras éxito sin fuente) y cancelación inmediata si el usuario cambia de app o fuente de audio.
- `HomeVinylController`: límite temporal de deceleración fijo (`lastSpinUp + END_HOLD_MS`) y desvinculación de llamadas directas a radio de vista.
- `HomeAlbumArtController`: cancelación inmediata de paletas de color pendientes (`visualEffectsController.cancelPalette()`) en transiciones de canción.

### Autoarranque y Arranque
- `AutoResumeOverlayPresentation` y `layout_auto_resume_overlay.xml`: botón `btnReturnHome` elevado a 64 dp de altura mínima y 120 dp de ancho, contenedor expandido a 600 dp y tipografía `@font/inter` 16 sp bold.
- `AutoResumeCountdownController`: despacho atómico de `returnNow()`, transitando de forma segura a `Phase.MANUAL` y enviando `Event.RETURN` sin bloqueos de temporizador.
- `AutoResumeOverlayService`: gestión del ciclo de vida del servicio flotante y anclaje de acciones de un solo toque.

### Temas, Estilos y Ajustes
- `HomeGraphicsQualityStyler`: transformación del estilo realzado en superficie mate antirreflejos (bordes de 1 dp con alpha `#30FFFFFF`, bases oscuras `#202023` a `#10151D` y mezcla sutil del 3% con el color de acento).
- `SettingsThemeController`: fundido de 300 ms con `ValueAnimator` y `view.overlay` sin `activity.recreate()`. Supresión automática de brillos neón y metal en manómetros con estilo mate activo.
- `SettingsResetController`: espera cooperativa `beforeReset = { settingsImageController.cancelWallpaperImport() }` adquiriendo `wallpaperMutex` antes de purgar preferencias, previniendo resurrección de imágenes en tránsito.
- `SettingsActivity` y `activity_settings.xml`: estandarización del Sidebar con `NestedScrollView`, botón de regreso a 64 dp y navegación lateral accesible.
- `SettingsDashboardPreviews`: WebP regeneradas mediante Robolectric JVM test con `GraphicsMode(NATIVE)` (API 28).

### Rendimiento, Diagnósticos y Almacenamiento
- `CircularGaugeView`: métodos `setMotionActive(Boolean)` y `syncMotionVisibility()` para suspender animaciones y solicitudes de frame al pausar o destruir la vista.
- `HomePerformanceDashboardController`: propagación del ciclo de vida (`pause`, `resume`, `destroy`) a los 8 manómetros analógicos auxiliares, asegurando 0 FPS reales en segundo plano.
- `DiagnosticLogStorage`: preservación de archivo actual por `preserveId` frente a la cuota SAF y MediaStore; ordenamiento con `compareByDescending { it.first == preserveId }`. Poda defensiva de trazas auxiliares (`pruneAuxiliaryLogs`) aun cuando falle la exportación externa.
- `PerfProbe` y `PerformanceReportPolicy`: método `exportFeedback` informando duración y ruta de destino (USB o Descargas) con aviso ante capturas cortas (< 60 s). Inserción de marcas de traza `PerfProbe.mark("STOP_REQUEST origin=...")`.
- `CombinedDiagnosticRecording` y `DiagnosticRecordingTransitions`: desacoplamiento de transiciones de detención con marcado de origen y corrección de accesibilidad en `SafeRouteLogBadgeState`.

### Catálogo de Pruebas Unitarias y de Contrato (2.714 tests)
- **Mapas y Navegación:** `MapCameraControllerContractTest`, `MapMarkerMotionControllerTest`, `MapManagerCameraIntegrationContractTest`, `MapMarkerAnimatorRuntimeTest`, `MapPositionControllerTest`, `GpsFixAdmissionGateTest`, `HomeMapFusionControllerTickerTest`, `RadarSpeedTitleTest`, `ReplacementGpsPublicationTest`, `HomeRadarPositionFreshnessTest`, `RadarCacheFileRuntimeTest`, `MapDiagnosticsStateTest`, `MapSurfaceLifecycleRuntimeTest`, `MapSurfaceRuntimeTest`, `HomeMapEnvironmentRuntimeTest`, `ClassicGpsValidityTest`, `ClassicBearingFrameTest`.
- **Música y Multimedia:** `NativeRadioContinuityCoordinatorTest`, `NativeRadioContinuityGateTest`, `NativeRadioContinuityLifecycleTest`, `AndroidHomeVinylPortTest`, `HomeAlbumArtPublicationTest`, `HomeVinylControllerTest`, `MusicBackdropRenderingTest`, `SpotifyArtworkLoaderTest`, `SpotifyApiClientTest`, `SpotifyPopupGeometryTest`, `SpotifyBrowserAdapterRuntimeTest`, `HomeSpotifyLibraryRenderingTest`, `MusicStateAssemblerTest`, `MusicOptimisticPlaybackCoordinatorTest`, `MusicUpdateCoalescerTest`, `MusicSessionHandoffTest`, `AlbumArtSnapshotCancellationTest`, `AlbumArtAsyncProcessingTest`, `MusicBackdropScrimTest`, `AnimatedGradientRuntimeTest`, `AnimatedGradientFrameBudgetTest`, `SessionArtworkIsolationTest`, `SessionSelectorTest`, `HomeMusicAppIconControllerTest`, `HomeMusicPanelRenderingTest`, `HomeMusicUiAccessibilityTest`.
- **Autoarranque y Arranque:** `AutoResumeCountdownControllerTest`, `AutoResumeOverlayImmediateReturnTest`, `AutoResumeOverlayPresentationTest`, `AutoResumeOverlayServiceTest`, `HomeStartupTasksTest`, `HomeAutoLaunchPowerTest`, `HomeAutoLaunchFocusTest`.
- **Temas y Ajustes:** `HomeMatteSurfaceTest`, `SettingsDashboardEffectsTest`, `SettingsResetWallpaperRuntimeTest`, `DashboardPreviewCaptureTest`, `SettingsActivityLayoutContractTest`, `SettingsXmlHierarchyContractTest`, `AdminLayoutContractTest`, `SettingsThemePreviewRuntimeTest`, `SettingsAutomaticThemeEntryTest`, `SettingsGpsLocationRuntimeTest`, `SettingsWifiRuntimeTest`, `SettingsWifiThemeRuntimeTest`, `SettingsResourceCancellationTest`, `SettingsMapActionRuntimeTest`, `SettingsSidebarRuntimeTest`, `SettingsConnectionsStateTest`, `SettingsOperationalNoticeResolverTest`, `SettingsObdLayoutContractTest`.
- **Hardware, Telemetría y Almacenamiento:** `DiagnosticSafRetentionTest`, `DiagnosticFailedExportRetentionTest`, `CircularGaugeViewRuntimeTest`, `PerformanceReportPolicyTest`, `HomeAppFallbackFailureTest`, `HomeLifecycleContractTest`, `HomeResumeIntegrationContractTest`, `OemConnectionGenerationTest`, `JancarCarServiceLifecycleTest`, `JancarBluetoothGenerationTest`, `TelemetrySourceSelectionTest`, `CarTelemetryStateReducerTest`, `CanBinderValidationTest`, `CarTelemetryFreshnessTest`, `CanCallbackGenerationTest`, `CanBroadcastTelemetryReducerTest`, `McuPowerLifecycleTest`, `JancarCanBusConnectionRecoveryTest`, `JancarMcuEventMonitorTest`, `AverageConsumptionHistoryTest`, `CanObdAdmissionTest`, `TorqueAdmissionTest`, `TorqueAdmissionIntegrationTest`, `LauncherDiagnosticsObdTest`, `HomeStartupObdWarningPolicyTest`, `FileUtilsCancellationTest`, `DispatcherProviderTest`, `PrefsScopeTest`.
- **Salpicaderos y UI:** `ClassicRuntimeRegressionTest`, `ClassicCompassTapeResolverTest`, `ClassicConnectivityStateTest`, `ClassicCompactTouchTest`, `ClassicCompassContrastTest`, `ClassicSpeedometerTextSizesTest`, `ClassicInstrumentReadabilityTest`, `ViewFrameSchedulerTest`, `ClassicFrameBudgetTest`, `HomeNeedleSweepControllerTest`, `HomeNeedleSweepRuntimeTest`, `ClassicVolumeReadabilityTest`, `HomeClassicLayoutContractTest`, `HomePerformanceDashboardLifecycleTest`.

</details>
