versionCode: 58

# BlackBird Launcher v3.8.0 — Pre-release (Beta)

> [!NOTE]
> **Canal Beta.** Apertura del ciclo **v3.8.0** tras la consolidación de la serie v3.7.x. Introduce el desacoplo de sesiones multimedia y continuidad de radio ante ciclos de reposo profundo de la MCU del vehículo, blindando el sistema frente a reproducciones fantasma o transacciones Binder zombi tras cortes de contacto.
>
> Validada con **2.717 pruebas unitarias, de contrato e integración (0 fallos)** y verificada en Android 9 (API 28) sobre autorradio real.

---

## ✨ Novedades

### ⚡ Desacoplo de sesiones multimedia ante ciclos de reposo MCU
- **Invalidación transaccional por revisión de potencia (`powerRevision`):** `MusicNativeSourceCoordinator` y `MusicManager` monitorizan el ciclo de energía de la placa base (`JancarMcuEventMonitor`). Si el vehículo entra en reposo profundo (*deep sleep*) o se produce un corte de contacto, cualquier solicitud de reanudación automática (`tryResumePackageInBackground`, `markAutoResumeLaunch`) o recuperación de radio OEM pendiente de la sesión previa queda invalidada de forma inmediata.
- **Protección contra reproducciones fantasma al arrancar:** al quitar el contacto mientras una canción estaba pendiente de cargar o un temporizador de autoarranque estaba corriendo, la orden se descarta limpiamente (`onPowerSessionInvalidated`), garantizando que la radio o el reproductor no arranquen de golpe de forma inesperada en el siguiente viaje.
- **Transacciones Binder de Radio OEM protegidas (`JancarRadioClient`):** `reopenForContinuity` comprueba de forma sincrónica si la MCU sigue activa y mantiene la misma revisión antes de enviar transacciones IPC de apertura o cambio de dial, evitando excepciones o estados colgados tras el apagado.
- **Estrés verificado:** suite de pruebas dedicada que simula 20 ciclos consecutivos de suspensión y despertar rápido (`MusicPowerSessionTest`), verificando la ausencia total de órdenes huérfanas hacia Spotify o reproductores externos.

### 🎧 Spotify integrado y multimedia de nueva generación
- **Explorador visual de Spotify:** biblioteca en cuadrícula de playlists (2 columnas), vista detalle con carátulas en alta resolución y panel de cola adaptado al salpicadero con controles de toque seguro (filas de 64 dp).
- **Procesamiento de carátulas fuera del hilo de interfaz (`Dispatchers.IO`):** escalado y conversión en segundo plano, entrega instantánea de metadatos (título, artista y estado) y eliminación de tirones de 15–50 ms al cambiar de pista.
- **Fondos de carátula acelerados por GPU:** degradados perimetrales nativos (`LinearGradient`), congelados a 0 FPS en pausa o reposo.
- **Salpicaderos Clásico y Card ampliados:** carátula de 112–124 dp en Clásico, botoneras de 64 dp (Play/Pause) y 52 dp (navegación). En Card, el degradado lateral preserva la visibilidad de la portada sin apagar los extremos.
- **Recorte de vinilo autogestionado:** `AlbumArtCardView` administra directamente su radio circular en `onSizeChanged`, recalculándolo ante cualquier cambio de dimensiones del widget y restaurando el radio rectangular original al desactivar el giro.

### 🎨 Temas sin parpadeo y nuevo acabado mate antirreflejos
- **Cambio de tema en caliente:** transición suave con fundido de 300 ms sin recrear pantallas (adiós a los destellos blancos).
- **Nuevo estilo visual "Estilizado" con acabado mate:** superficie antirreflejos con bordes finos de 1 dp (`#30FFFFFF`), fondos oscuros con tinte sutil del color de acento (3%) y supresión automática de brillos neón/metálicos en manómetros para conducción nocturna limpia.
- **54 previsualizaciones WebP renovadas:** 3 salpicaderos × 9 temas × 2 estilos generadas directamente en entorno JVM (Robolectric NATIVE graphics) con peso ultraligero (656 KB total).

### 🗺️ Navegación y mapas con seguimiento fluido
- **Seguimiento suave de cámara a 10 FPS:** la cámara de Google Maps interpola su avance junto al vehículo a 10 FPS (`CAMERA_FOLLOW_MIN_FRAME_MS = 100L`) entre lecturas GPS de 1 Hz, reduciéndose a 2 FPS (500 ms) en modo térmico calmado y asentando siempre en la coordenada exacta final (`settled`).
- **Retargeting continuo del marcador a 20 FPS:** animación en tiempo delta que actualiza el destino sin cancelar ni recrear `ValueAnimator`.
- **GPS y radares fiables:** descarte estricto de lecturas desfasadas (> 15 s) o saltos artificiales de velocidad tras salir de túneles, con caducidad automática de posición de radares si se interrumpe la señal.

### ⏱️ Autoarranque con retorno manual inmediato
- **Botón dedicado "Volver" (`btnReturnHome`):** objetivo táctil amplio de 64 dp de altura mínima y 120 dp de ancho en el banner flotante de cuenta atrás al reanudar apps externas, permitiendo regresar al salpicadero con un solo toque y sin apartar la vista de la conducción.
- **Geometría adaptada:** contenedor ampliado a 600 dp con tipografía Inter de 16 sp en negrita y despacho atómico manual (`returnNow()`).

### 🔌 Integración nativa de diagnóstico OBD-II Bluetooth
- **Gestión ELM327 en Ajustes > Conexiones:** escaneo, vinculación y lectura de adaptadores Bluetooth SPP con iconos y estados en tiempo real.
- **Verificación finita (`ObdProbe`):** cierre ordenado del canal Bluetooth tras identificar el comando `ATI`, evitando bucles de lectura bloqueantes en segundo plano.

### 🌡️ Rendimiento, térmica y ciclo de vida (0 FPS en segundo plano)
- **Manómetros y tacómetro acoplados al ciclo de vida:** la aguja del tacómetro y los 8 indicadores analógicos auxiliares (`CircularGaugeView`) detienen al 100% su dibujado y calibración (0 FPS) al pasar por `onPause` o `onDestroy`.
- **Pausa inmediata de sensores en `onPause`:** `HomeActivity.onPause()` invoca `pauseSensorsAndMap()`, liberando de inmediato el rastreo GNSS, la brújula y el renderizado OpenGL sin esperar a `onStop`.
- **Concurrencia acotada por dominio (anti-starvation):** `DispatcherProvider` introduce pools de ejecución estrictamente acotados para almacenamiento (1 hilo), cálculo/compresión (2 hilos), carátulas (1 hilo), red (2 hilos) y vehículo (2 hilos).

---

## 🛠️ Correcciones principales

- **Reproducción fantasma al arrancar:** cancelación de solicitudes de reproducción pendientes de sesiones anteriores al detectar un cambio de revisión de energía (`powerRevision`).
- **Llamadas Binder a servicios de radio suspendidos:** interrupción segura de reintentos de continuidad OEM si la placa base entra en reposo antes de completar la transacción.
- **Preservación de exportación actual ante cuotas SAF y MediaStore:** `DiagnosticLogStorage` protege el archivo recién exportado mediante identificador único (`preserveId`), evitando su borrado accidental ante fechas a 0.
- **Poda defensiva de trazas:** limpieza de volcados auxiliares (`diagnostic_` y `oem_logcat_`) incluso si la exportación externa falla, protegiendo la memoria flash eMMC interna.
- **Carreras en restablecimiento de fábrica:** espera cooperativa de cancelación en importación de fondos (`cancelWallpaperImport`) antes de limpiar ajustes de perfil.
- **Tolerancia a fallos sin navegador:** captura de `ActivityNotFoundException` y `SecurityException` al pulsar enlaces externos si el sistema carece de navegador web instalado.

---

## 🧪 Validación

- **2.717 pruebas superadas (0 fallos, 0 errores, 0 omitidas).**
- Compilación limpia de la aplicación debug y del APK de pruebas en Android 9 (API 28).
- Pruebas instrumentadas y de estrés sobre autorradio real con SoC MediaTek AC8257: ciclo de vida completo en los tres salpicaderos, recuperación OTA, persistencia de perfiles y corte de contacto con reposo profundo (*deep sleep*).

---

## ⚠️ Límites conocidos

- El techo de renderizado es **30 FPS** en instrumentación y **20 FPS** en el vinilo, por diseño y para proteger el procesador MediaTek.
- La verificación de `seekTo` depende de que el reproductor implemente bien `MediaSession`.
- La diagnosis OBD-II requiere adaptadores compatibles con comandos estándar ELM327 (Bluetooth SPP).

---

<details open>
<summary><b>🔧 Detalle técnico de cambios (para desarrolladores)</b></summary>

### Energía MCU y Gestión de Sesiones de Audio
- `MusicNativeSourceCoordinator`: colector reactivo sobre `powerState: StateFlow<McuState>`, método sincrónico `powerSessionRevision(): Long?` que detecta cambios de revisión de energía o transiciones de suspensión (`!current.powerAwake`). Al invalidarse la sesión, cancela de inmediato `continuityJob`, purga `autoReturnGate.clear()`, invoca `NativeRadioContinuityProcess.clear()` y notifica a `onPowerSessionInvalidated()`.
- `MusicManager`: compuertas de seguridad que verifican `nativeSourceCoordinator.powerSessionRevision()` antes de autorizar `markAutoResumeLaunch`, `markStartupAutoLaunch`, `tryResumePackageInBackground` y `autoResumeSession`. En caso de invalidación, purga `autoResumeWaitController.clear()` y anula `pendingAutoResumeReturnPackage`.
- `JancarRadioClient`: función `powerStillCurrent()` dentro de `reopenForContinuity`, abortando transacciones de apertura y sintonización de frecuencia (`TRANSACTION_OPEN`, `TRANSACTION_SET_FREQ`) si la MCU suspende la energía o avanza la revisión de potencia.
- `NativeRadioContinuityProcess`: método `powerAllowsRecovery()` que garantiza el descarte atómico de autorizaciones previas ante reinicios o suspensiones de la unidad de control del vehículo.

### Mapas, Cámara y Navegación
- `MapCameraController`: seguimiento de cámara fluido mediante `markerMotionController` enlazado con `shouldFollowCamera = { !paused && !isAutoCenterPaused() }`, callback `onCameraFrame` con parámetro `settled: Boolean`, `CAMERA_FOLLOW_MIN_FRAME_MS = 100L` en movimiento (10 FPS) y `500L` en modo calmado por temperatura.
- `MapMarkerMotionController`: interpolación de fotogramas a 20 FPS (`MARKER_MIN_FRAME_MS = 50L`), retargeting continuo del `ValueAnimator` sin instanciación redundante y garantía de entrega del fotograma final (`finalFrame`).
- `MapPositionController`: límite de inferencia de velocidad acotado a 5.000 ms (`MAX_INFERENCE_INTERVAL_MS`), invalidación histórica al pausar o reanudar el mapa y descarte de saltos de desplazamiento tras cortes de cobertura.

### Spotify, Multimedia y Radio OEM
- `SpotifyArtworkLoader`: caché LRU de 4 MB en RAM + 16 MB en flash (OkHttp Cache), decodificación `RGB_565` (-50 % de RAM) y máximo 2 descargas simultáneas en `DispatcherProvider.io`.
- `AlbumArtCardView`: delegación interna del recorte de carátula (`setVinylShape`), cálculo dinámico de radio circular en `onSizeChanged` (`minOf(w, h) / 2f`) y retención de `rectangularRadius` para restauración limpia.
- `HomeMusicBackdropRenderingPolicy` y `BlurUtils`: ajuste perimetral por perfil; en Card `edgeFadeFraction = 0.08f` y `edgeFadeAlpha = 0x60`, preservando la portada en los laterales sin comprometer el contraste.
- `NativeRadioContinuityGate` y `NativeRadioContinuityCoordinator`: compuerta de recuperación OEM acotada a 2 intentos máximos, con retardos de enfriamiento defensivo (500 ms tras fallo de Binder, 1.500 ms tras éxito sin fuente) y cancelación inmediata si el usuario cambia de app o fuente de audio.

### Autoarranque y Arranque
- `AutoResumeOverlayPresentation` y `layout_auto_resume_overlay.xml`: botón `btnReturnHome` elevado a 64 dp de altura mínima y 120 dp de ancho, contenedor expandido a 600 dp y tipografía `@font/inter` 16 sp bold.
- `AutoResumeCountdownController`: despacho atómico de `returnNow()`, transitando de forma segura a `Phase.MANUAL` y enviando `Event.RETURN` sin bloqueos de temporizador.

### Rendimiento, Diagnósticos y Almacenamiento
- `CircularGaugeView`: métodos `setMotionActive(Boolean)` y `syncMotionVisibility()` para suspender animaciones y solicitudes de frame al pausar o destruir la vista.
- `HomePerformanceDashboardController`: propagación del ciclo de vida (`pause`, `resume`, `destroy`) a los 8 manómetros analógicos auxiliares, asegurando 0 FPS reales en segundo plano.
- `DiagnosticLogStorage`: preservación de archivo actual por `preserveId` frente a la cuota SAF y MediaStore; ordenamiento con `compareByDescending { it.first == preserveId }`. Poda defensiva de trazas auxiliares (`pruneAuxiliaryLogs`) aun cuando falle la exportación externa.
- `PerfProbe` y `PerformanceReportPolicy`: método `exportFeedback` informando duración y ruta de destino (USB o Descargas) con aviso ante capturas cortas (< 60 s). Inserción de marcas de traza `PerfProbe.mark("STOP_REQUEST origin=...")`.

### Catálogo de Pruebas Unitarias y de Contrato (2.717 tests)
- **Energía y Sesiones de Audio:** `MusicPowerSessionTest`, `NativeRadioContinuityLifecycleTest`, `HomeAutoLaunchPowerTest`, `McuPowerLifecycleTest`, `JancarMcuEventMonitorTest`.
- **Mapas y Navegación:** `MapCameraControllerContractTest`, `MapMarkerMotionControllerTest`, `MapManagerCameraIntegrationContractTest`, `MapMarkerAnimatorRuntimeTest`, `MapPositionControllerTest`, `GpsFixAdmissionGateTest`, `HomeMapFusionControllerTickerTest`, `RadarSpeedTitleTest`, `ReplacementGpsPublicationTest`, `HomeRadarPositionFreshnessTest`, `RadarCacheFileRuntimeTest`, `MapDiagnosticsStateTest`, `MapSurfaceLifecycleRuntimeTest`, `MapSurfaceRuntimeTest`, `HomeMapEnvironmentRuntimeTest`, `ClassicGpsValidityTest`, `ClassicBearingFrameTest`.
- **Música y Multimedia:** `NativeRadioContinuityCoordinatorTest`, `NativeRadioContinuityGateTest`, `AndroidHomeVinylPortTest`, `HomeAlbumArtPublicationTest`, `HomeVinylControllerTest`, `MusicBackdropRenderingTest`, `SpotifyArtworkLoaderTest`, `SpotifyApiClientTest`, `SpotifyPopupGeometryTest`, `SpotifyBrowserAdapterRuntimeTest`, `HomeSpotifyLibraryRenderingTest`, `MusicStateAssemblerTest`, `MusicOptimisticPlaybackCoordinatorTest`, `MusicUpdateCoalescerTest`, `MusicSessionHandoffTest`, `AlbumArtSnapshotCancellationTest`, `AlbumArtAsyncProcessingTest`, `MusicBackdropScrimTest`, `AnimatedGradientRuntimeTest`, `AnimatedGradientFrameBudgetTest`, `SessionArtworkIsolationTest`, `SessionSelectorTest`, `HomeMusicAppIconControllerTest`, `HomeMusicPanelRenderingTest`, `HomeMusicUiAccessibilityTest`.
- **Autoarranque y Arranque:** `AutoResumeCountdownControllerTest`, `AutoResumeOverlayImmediateReturnTest`, `AutoResumeOverlayPresentationTest`, `AutoResumeOverlayServiceTest`, `HomeStartupTasksTest`, `HomeAutoLaunchFocusTest`.
- **Temas y Ajustes:** `HomeMatteSurfaceTest`, `SettingsDashboardEffectsTest`, `SettingsResetWallpaperRuntimeTest`, `DashboardPreviewCaptureTest`, `SettingsActivityLayoutContractTest`, `SettingsXmlHierarchyContractTest`, `AdminLayoutContractTest`, `SettingsThemePreviewRuntimeTest`, `SettingsAutomaticThemeEntryTest`, `SettingsGpsLocationRuntimeTest`, `SettingsWifiRuntimeTest`, `SettingsWifiThemeRuntimeTest`, `SettingsResourceCancellationTest`, `SettingsMapActionRuntimeTest`, `SettingsSidebarRuntimeTest`, `SettingsConnectionsStateTest`, `SettingsOperationalNoticeResolverTest`, `SettingsObdLayoutContractTest`.
- **Hardware, Telemetría y Almacenamiento:** `DiagnosticSafRetentionTest`, `DiagnosticFailedExportRetentionTest`, `CircularGaugeViewRuntimeTest`, `PerformanceReportPolicyTest`, `HomeAppFallbackFailureTest`, `HomeLifecycleContractTest`, `HomeResumeIntegrationContractTest`, `OemConnectionGenerationTest`, `JancarCarServiceLifecycleTest`, `JancarBluetoothGenerationTest`, `TelemetrySourceSelectionTest`, `CarTelemetryStateReducerTest`, `CanBinderValidationTest`, `CarTelemetryFreshnessTest`, `CanCallbackGenerationTest`, `CanBroadcastTelemetryReducerTest`, `JancarCanBusConnectionRecoveryTest`, `AverageConsumptionHistoryTest`, `CanObdAdmissionTest`, `TorqueAdmissionTest`, `TorqueAdmissionIntegrationTest`, `LauncherDiagnosticsObdTest`, `HomeStartupObdWarningPolicyTest`, `FileUtilsCancellationTest`, `DispatcherProviderTest`, `PrefsScopeTest`.
- **Salpicaderos y UI:** `ClassicRuntimeRegressionTest`, `ClassicCompassTapeResolverTest`, `ClassicConnectivityStateTest`, `ClassicCompactTouchTest`, `ClassicCompassContrastTest`, `ClassicSpeedometerTextSizesTest`, `ClassicInstrumentReadabilityTest`, `ViewFrameSchedulerTest`, `ClassicFrameBudgetTest`, `HomeNeedleSweepControllerTest`, `HomeNeedleSweepRuntimeTest`, `ClassicVolumeReadabilityTest`, `HomeClassicLayoutContractTest`, `HomePerformanceDashboardLifecycleTest`.

</details>
