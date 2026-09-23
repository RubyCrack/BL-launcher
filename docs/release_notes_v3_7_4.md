# BL-LAUNCHER v3.7.4 — Notas Técnicas de la Versión Oficial

La versión **v3.7.4** se publica oficialmente como una actualización de consolidación arquitectónica, estabilidad y privacidad, construida directamente sobre la versión estable v3.7.3. Introduce un orquestador centralizado de reanudación y perfiles, un sistema de arrendamiento atómico para notificaciones de guiado, reconciliación telemétrica de velocidad, privacidad reforzada en comunicaciones CAN-Bus y Bluetooth, resiliencia climática ante saltos temporales del reloj del vehículo, y blindaje de ciclo de vida en segundo plano con consumo cero de CPU/GPU.

---

## 1. Ciclo de Vida, Reanudación y Marcha Atrás (`HomeResumeCoordinator`)

- **Orquestación Centralizada de Reanudación (`HomeResumePort`):**
  - Desacoplamiento de la secuencia de `onResume` para garantizar la sincronización atómica del perfil activo del conductor en disco y memoria (`synchronizeActivityProfile` y `synchronizeManagerProfile`) antes de activar subsistemas pesados.
  - Recreación limpia (`HomeResumeResult.RECREATE`) ante cambios de estilo de dashboard realizados con la actividad pausada.
  - Tolerancia a fallos de lectura de perfil (`HomeResumeResult.DEFERRED`) con reintento automático en el siguiente ciclo.
- **Gating Síncrono de Marcha Atrás:**
  - Consulta en tiempo real del estado de marcha atrás en el microcontrolador (`JancarMcuEventMonitor`).
  - Supresión síncrona del mapa, animaciones complejas y efectos visuales (`suppressForReverse()`) para priorizar el rendimiento y la señal de vídeo de la cámara trasera.
- **Sincronización Estricta de Telemetría CAN-Bus:**
  - Registro de telemetría del vehículo (`registerTelemetryIfReady`) supeditado a la culminación exitosa de los componentes esenciales de inicio.

---

## 2. Telemetría y Rendimiento (`CarTelemetryManager`)

- **Reconciliación de Frescura al Reanudar (`reconcileTelemetryFreshness`):**
  - Validación de timestamps de origen frente al reloj del sistema al volver a primer plano, descartando muestras de velocidad residuales previas a la pausa.
- **Precisión en Estado Detenido:**
  - Diferenciación matemática entre **0 km/h** (vehículo detenido, dato válido) y **señal no disponible** (`null` / `--`).
- **Retención Segura en Pérdida de Cobertura GPS (`HomeThermalBudgetController`):**
  - Conservación de la política de reducción de movimiento ante pérdidas de satélites en túneles a alta velocidad, evitando la reactivación errónea de animaciones por interpretar ausencia de señal como 0 km/h.

---

## 3. Privacidad Reforzada y Colas Acotadas en Diagnósticos CAN (`CanBusDiagnosticLogger`)

- **Privacidad Estricta en Registro Telemétrico (`CanLogPrivacyContractTest`):**
  - Exclusión sistemática de latitud y longitud GPS privadas en las trazas de volcado.
  - Ofuscación del número de chasis (VIN) a indicador booleano (`vinPresent`).
  - Truncado numérico de coordenadas de radares a 3 decimales (`%.3f`).
- **Cola Acotada y Control de Memoria (`DiagnosticSessionAdmission`):**
  - Límite estricto de 256 eventos en memoria con descarte controlado (`droppedEvents`) para prevenir errores de memoria (*OutOfMemory*) durante ráfagas de datos del bus.
  - Política de autoguardado periódico (`DiagnosticAutosavePolicy`) y cierre seguro de flujos (`DiagnosticWriterCloser`).
  - Esquema de sesión v2 con métricas de antigüedad de bus (`canAgeMs`, `icarAgeMs`) y motivos tipados de parada.

---

## 4. Preservación de Navegación y Arrendamiento de Notificaciones (`NotificationReceiver`)

- **Arrendamiento de Sesión (`NotificationListenerLease`):**
  - Control de propiedad por arrendamiento para invalidar callbacks procedentes de instancias destruidas o procesos en desconexión.
  - Operaciones de publicación y desregistro condicionadas a la titularidad del arrendamiento activo (`ownsLease`).
- **Filtrado Temprano de Paquetes (`NavigationNotificationRouter.isSupportedPackage`):**
  - Discriminación inmediata en puerta de entrada: las notificaciones ajenas a Google Maps (`com.google.android.apps.maps`) y Waze (`com.waze`) se descartan en <1 µs, eliminando la creación de objetos `NavigationNotificationPayload` y el procesado de expresiones regulares.
- **Control de Ciclo de Vida y Diagnósticos:**
  - Supresión de llamadas a `requestRebindIfSupported()` durante la destrucción deliberada del servicio o cuando ya existe otra instancia activa.
  - Validación tipada del componente exacto en `LauncherDiagnostics` mediante `NotificationAccessPolicy.isComponentEnabled`.
  - Persistencia sin parpadeos de la instrucción activa en `NavigationState.state.value` al regresar de otra aplicación.

---

## 5. Clima y Sincronización Horaria (`WeatherManager`)

- **Protección ante Desajustes Horarios (`WeatherPolicy` con `ClockSanity`):**
  - Detección y filtrado de marcas temporales futuras anómalas (`isSignificantlyFuture`, tolerancia 60 s), habituales tras arranques en frío o desconexiones de batería antes de sincronizar satélites.
  - Desbloqueo automático del throttle si los registros previos contienen fechas futuras inválidas.
  - Control de petición por desplazamiento GPS (> 10 km) protegido ante inversiones temporales (*rollback*).
- **Fusión Pura CAN-Bus + API Meteorológica (`WeatherStateFactory.mergeApiIntoCanbus`):**
  - Preservación de la lectura de temperatura exterior del sensor físico del vehículo por CAN-Bus, actualizando metadatos de pronóstico (código meteorológico, icono, ciudad y estado de caché) procedentes de la API Open-Meteo.
- **Aislamiento Geográfico de Celdas (`WeatherCityResolver`):**
  - Retorno de `"--"` ante fallos de geocodificación en coordenadas nuevas sin contaminar la caché de la zona conocida anterior.
  - Actualización programada al reanudar mediante la cola secundaria de inicio (`HomeStartupOperations.runRestoreSecondary`).

---

## 6. Subsistema Bluetooth y Privacidad (`JancarBluetoothClient`)

- **Protección de Datos Personales en Registros y Diagnósticos:**
  - Sustitución de cadenas de texto plano por indicadores booleanos de presencia (`callNumberPresent`, `callNamePresent`, `connDeviceNamePresent`, `musicTitlePresent`, etc.) en exportaciones de diagnóstico (`toDiagnosticLines`).
  - Saneamiento de trazas de Binder en logcat (`BT_CONNECT_STATUS`, `BT_CALL_STATUS`, `BT_MUSIC_ID3`, `BT_CALL_PREVIEW`), omitiendo direcciones MAC, números telefónicos y títulos de medios.
- **Recuperación Automática de Enlace (`onBindingDied`):**
  - Limpieza atómica de estado a valores neutros por defecto (`clearedForServiceLoss()`), liberación del enlace muerto y reprogramación inmediata de conexión (`start()`) ante caídas del demonio `com.jancar.btservice`.

---

## 7. Soporte de Aplicaciones OEM (`AppsActivity`)

- **Identificación Canónica de Componentes (64 bits):**
  - Identificador `AppInfo.componentStableId` combinando hash de paquete y clase de actividad para evitar colisiones en aplicaciones del fabricante que comparten el mismo paquete APK.
  - Estado vacío accesible (`txtAppsEmpty`) y área táctil del botón de cierre ensanchada a 56dp.

---

## 8. Purificación de Pantallas de Arranque (`MainActivity` y `AdminActivity`)

- **Pasarelas Puras de Perfiles:**
  - `MainActivity`: Eliminación de servicios pesados de música, clima, velocímetro GPS y corrutinas de fondo en la selección inicial de usuario.
  - `AdminActivity`: Supresión de consultas HTTP de geocodificación y llamadas bloqueantes a `Geocoder`. Guardado síncrono instantáneo en disco (`guardarCambios`).
  - `SettingsActivity`: Sincronización bidireccional automática de perfiles mediante `registerForActivityResult`.

---

## 9. Multimedia y Radio Nativa (`MusicManager`)

- **Coordinador Asíncrono de Sintonización (`MusicNativeRadioSeekCoordinator`):**
  - Registro de instantánea inmutable de búsqueda (`MusicNativeRadioSeekSnapshot`) con validación de generación, token de sesión y perfil.
  - Supresión de órdenes de salto huérfanas si el usuario cambia de fuente o perfil antes de completarse la llamada IPC.
- **Caché Caliente de Reproductores (`MusicPreferredPackageCache`):**
  - Persistencia en memoria del paquete preferido con invalidación y recarga en caliente al conmutar perfiles de conductor (`synchronizeActiveProfile`).

---

## 10. Optimización HMI, Ajustes y Consumo en Segundo Plano

- **Normalización Ergonómica en Ajustes (`SettingsActivity`):**
  - Tipografía unificada para títulos de página (`Text.BL.Settings.PageTitle`, 22sp Montserrat) y normalización de paddings de pantalla (20dp/28dp).
  - Feedback táctil mediante `RippleDrawable` dinámico adaptado a esquinas redondeadas.
  - Indicadores semánticos en permisos (`✓` / `!`) y destrucción secuencial a prueba de fugas de ventana (`SettingsTeardownCoordinator`).
- **Consumo Cero en Segundo Plano:**
  - Suspensión síncrona y liberación de capas hardware en animaciones durante estados de pausa (`onPause`): `AnimatedBackgroundView`, `RadioWaveView`, `HomeVinylController` y `AnimatedGradientView`.

---

## 11. Cobertura de Pruebas

Toda la versión 3.7.4 está respaldada por una batería completa de pruebas automatizadas ejecutadas en entorno limpio con resultado 100% verde:

- `HomeResumeCoordinatorTest`, `HomeResumeIntegrationContractTest`
- `NotificationListenerSnapshotTest`, `NotificationReceiverLifecycleContractTest`, `NavigationNotificationRouterTest`, `NotificationAccessGrantContractTest`
- `WeatherPolicyTest`, `WeatherStateFactoryTest`, `WeatherCityResolverTest`, `HomeStartupOperationsTest`
- `JancarBluetoothClientTest`, `CanLogPrivacyContractTest`
- `HomeTelemetrySpeedContractTest`, `CarTelemetryStateReducerTest`, `DiagnosticSessionIntegrityTest`, `DiagnosticAutosavePolicyTest`
- `AppComponentIdentityTest`, `AppsEmptyStateContractTest`
- `MainProfileSelectorContractTest`, `AdminProfileManagementContractTest`
- `SettingsControlStylerContractTest`, `SettingsXmlHierarchyContractTest`, `SettingsPermissionsControllerContractTest`, `SettingsPalettePolicyTest`, `SettingsErrorViewerRequestRegressionTest`, `SettingsTeardownCoordinatorTest`
- `MusicNativeRadioSeekCoordinatorTest`, `MusicPreferredPackageCacheTest`
- `HomePhoneCardControllerTest`, `HomeRadioWaveControllerTest`, `HomeVinylControllerTest`, `HomeThemeMotionControllerTest`
