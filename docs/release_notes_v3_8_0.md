versionCode: 58

# BlackBird Launcher v3.8.0 — Pre-release (Beta)

> [!NOTE]
> **Canal Beta.** Entrega preliminar de la serie **v3.8.0**. Consolida el **aislamiento de sesiones multimedia ante ciclos de reposo profundo de la MCU**, la **recuperación y reanudación fuera de línea del actualizador OTA**, la **admisión estricta de muestras GPS en el subsistema de tiempo**, la **protección de memoria por streaming en consultas de radares Overpass**, el **blindaje del ordenador de viaje ante reposo de hardware y segundo plano**, el **escalado térmico en toda la instrumentación del salpicadero de rendimiento**, el **rebalanceo de espaciado y armonización de superficies en el salpicadero**, y la **modernización de autenticación e integración con Spotify**.
>
> Validada con **2.771 pruebas unitarias, de contrato e integración (0 fallos)** y verificada en Android 9 (API 28).

---

## ✨ Novedades y Mejoras

### 📐 Rebalanceo espacial y acabado estilizado en el Salpicadero (`ui/home`)
- **Espaciado simétrico de 12dp en Salpicadero Clásico:** reestructuración de márgenes en `activity_home.xml` para garantizar una separación uniforme de 12dp entre filas y columnas, eliminando la compresión vertical de 4dp y evitando la colisión visual entre las esquinas redondeadas de 22dp alrededor de la barra de volumen.
- **Acabado homogéneo en modo "Estilizado" (`HomeGraphicsQualityStyler`):** elevación de todas las tarjetas (`classicMusicCard`, `classicSpeedCard`, `classicVolumeCard`, `classicConnectivityCard`, `classicWeatherCard`, `classicSafeRouteCard` y `musicWidget`) con un fondo carbón mate `#23252A` tintado al 4% con el color de acento activo, bisel de 1dp nítido y gradiente vertical continuo al 6% en la superficie principal.
- **Sincronización de la barra vertical lateral (`classicVerticalDock`):** adopción del mismo degradado vertical continuo (`Orientation.TOP_BOTTOM`) en modo estilizado e igualación de tono base a `@color/classic_surface` en modo estándar para una integración perfecta con el fondo.

### 🎵 Viñeta difuminada de carátula y sincronización musical (`ui/home/music`)
- **Viñeta ovalada con desvanecimiento al 47%:** implementación de máscara de viñeta suave (`0x78` en Card, `0x88` en Classic) en `HomeMusicBackdropRenderingPolicy` para fundir la carátula con el fondo de la tarjeta sin cortes rectangulares duros.
- **Sincronización atómica de siguiente pista (`txtNextTrack`):** consolidación en una única emisión de estado para asegurar que el título y artista de la siguiente pista correspondan siempre de forma atómica a la canción en curso y con validación de `queueId`.

### 🟢 Modernización de autenticación y conectividad con Spotify (`features/spotify`)
- **Página local de retorno OAuth moderna:** rediseño visual de la página de retorno del servidor loopback local con paleta oscura, confirmación visual de conexión, estado claro de sondeo (*probe status*) y mecanismo asistido de retorno a la app.
- **Exposición de destino activo y reloj de tiempo real:** seguimiento de dispositivo de reproducción activo (`activeDeviceDestination`) y uso de `SystemClock.elapsedRealtime` para evitar desajustes temporales en la caché de tokens de sesión.

### ⚡ Blindaje de sesiones multimedia ante ciclos de reposo MCU
- **Aislamiento transaccional por revisión de potencia (`powerRevision`):** `MusicNativeSourceCoordinator` y `MusicManager` monitorizan el ciclo de energía de la placa base (`JancarMcuEventMonitor`). Si el vehículo entra en reposo profundo (*deep sleep*) o se produce un corte de contacto, cualquier solicitud de reanudación automática (`tryResumePackageInBackground`, `markAutoResumeLaunch`, `markStartupAutoLaunch`) o recuperación de radio OEM pendiente de la sesión previa queda invalidada de forma inmediata.
- **Protección contra reproducciones fantasma al arrancar:** al quitar el contacto mientras una canción o app estaba pendiente de reanudarse, la orden se descarta limpiamente mediante `onPowerSessionInvalidated`, garantizando que la música o la radio no arranquen de forma imprevista en el siguiente viaje.
- **Transacciones Binder de Radio OEM protegidas (`JancarRadioClient`):** `reopenForContinuity` comprueba de forma sincrónica si la MCU sigue activa y mantiene la misma revisión antes de enviar transacciones IPC de apertura (`TRANSACTION_OPEN`) o sintonización de frecuencia (`TRANSACTION_SET_FREQ`), abortando de inmediato si la unidad ha entrado en suspensión.

### 🔄 Recuperación y reanudación atómica de OTA fuera de línea (`core/updater`)
- **Persistencia anticipada de metadatos:** los metadatos de la release (`<sha256>.json`) se sincronizan en memoria flash eMMC con `fsync` antes de solicitar el primer byte del paquete APK.
- **Restauración offline en pausa:** tras un corte de contacto o reinicio del proceso, si existe una descarga parcial incompleta se restaura localmente como `Phase.PAUSED` con su porcentaje exacto de avance, sin necesidad de consultar el catálogo en GitHub ni disponer de red al encender el coche en un garaje subterráneo.
- **Reanudación por HTTP Range:** al pulsar **Reanudar**, el actualizador solicita únicamente los bytes pendientes mediante la cabecera `Range: bytes=<offset>-`, manteniendo intacta la validación criptográfica (tamaño exacto, SHA-256 y firma digital del instalador).

### 🌤️ Admisión monótona de GPS y robustez en Tiempo (`features/weather`)
- **Filtro estricto de muestras GPS:** `WeatherManager` utiliza el reloj monótono del sistema (`SystemClock.elapsedRealtime`) para descartar lecturas desordenadas o caducadas en movimiento antes de evaluar el geofencing.
- **Simplificación arquitectónica (Ponytail):** eliminación de capas intermedias vacías (`WeatherGeocoderDispatcher`), integrando el ejecutor aislado con timeout directamente en `AndroidWeatherGeocoder`.
- **Parseo resiliente de códigos meteorológicos:** `WeatherResponseParser` maneja tokens numéricos y de cadena de forma segura, catalogando códigos ausentes como desconocidos (`-1`) en lugar de interpretar fallos como cielo despejado (0).

### 📡 Streaming con cota de memoria y validación en Radares (`features/maps/radar`)
- **Validación preventiva de coordenadas:** comprobación estricta de rangos de latitud y longitud antes de despachar solicitudes HTTP, evitando ocupar slots de red con coordenadas inválidas.
- **Límite de seguridad en streaming (4 MB):** incorporación de `ForwardingSource` acotado para abortar respuestas Overpass gigantes que pudieran comprometer la memoria RAM del sistema.
- **Parseo plano sin recursión:** sustitución de parsers sintácticos recursivos propios por `JsonReader` nativo en streaming, ahorrando 78 líneas netas de código, reduciendo la recolección de basura (GC) y eliminando el riesgo de desbordamiento de pila (*StackOverflow*).
- **Despacho coherente con la posición actual:** el controlador despacha consultas de red usando la ubicación más reciente (`latestLocation ?: sample`) al finalizar búsquedas en caché local.

### 📊 Ordenador de Viaje y Telemetría Robusta (`TripComputer`)
- **Aislamiento de hardware y revisiones de energía:** `TripComputer.tick(...)` recibe el estado de la MCU (`powerAwake`, `powerRevision`). Ante cortes de contacto (`!powerAwake`), pausa la integración al instante; tras un despertar con cambio de revisión, establece `minimumSampleAtMs = nowMillis`, descartando cualquier muestra residual previa al reposo.
- **Aislamiento en segundo plano:** acotación estricta de intervalos válidos (`dtMillis in 1..5000 ms`). Navegar en aplicaciones externas (Google Maps o Waze) no suma minutos fantasma al tiempo de viaje ni distorsiona la velocidad media.
- **Preservación del contrato en memoria:** se mantiene la integración ligera en memoria RAM sin dependencias de bases de datos locales pesadas para la sesión activa.

### 🌡️ Presupuesto Térmico en Salpicadero de Rendimiento (`PerformanceDashboard`)
- **Escalado en 3 fases para 8 relojes y tacómetro:** `CircularGaugeView` y `AngularTachoView` se adaptan dinámicamente al presupuesto térmico del vehículo:
  - **NORMAL (<75 °C):** 33 ms (~30 FPS continuos).
  - **WARM (75 °C – 82 °C):** 50 ms (~20 FPS) para reducir calentamiento.
  - **HOT (>82 °C):** Desactivación completa de animaciones de aguja pasando a redibujado estático bajo demanda, protegiendo al SoC contra estrangulamiento térmico.
- **Propagación reactiva:** `HomePerformanceDashboardController` y `HomeActivity` vinculan el cambio térmico hacia todos los componentes gráficos de rendimiento.

---

## 🛠️ Correcciones

- **Elementos visuales pegados en el salpicadero clásico:** corrección de la asimetría 3:1 de espaciado vertical/horizontal mediante márgenes simétricos de 6dp por tarjeta (12dp totales entre componentes) y aireado del contorno de la barra de volumen.
- **Inconsistencia de widgets en modo estilizado:** eliminación del desfase visual donde solo el velocímetro recibía color; ahora todos los widgets (`classicMusicCard`, `classicVolumeCard`, `classicConnectivityCard`, `classicWeatherCard`, `classicSafeRouteCard`) comparten acabado carbón mate (`#23252A`), borde definido y tinte ambiental unificado.
- **Barra lateral izquierda con tono discordante:** alineación de orientación y color de `classicVerticalDock` con la superficie principal tanto en modo estándar (`@color/classic_surface`) como estilizado (`Orientation.TOP_BOTTOM` al 6%).
- **Fuga de metadatos de audio y llamada en Bluetooth OEM:** purga atómica de títulos, contactos y duración al apagar el módulo Bluetooth Jancar.
- **Reproducción fantasma tras corte de contacto:** cancelación definitiva de órdenes de reproducción pendientes de sesiones anteriores al detectar un cambio de revisión de energía (`powerRevision`).
- **Llamadas IPC a servicios de radio en suspensión:** interrupción segura de reintentos de continuidad OEM si la placa base entra en reposo antes de completar la transacción Binder.
- **Limpieza de estado en autoarranque:** purga atómica del controlador de espera (`autoResumeWaitController.clear()`) y anulación de paquetes pendientes de retorno al suspenderse el sistema.
- **Descargas OTA huérfanas tras apagado:** prevención de purgas erróneas de archivos `.part` al mantener los metadatos de recuperación vinculados.
- **Consultas Overpass fuera de rango:** descarte inmediato con mensaje de error `"invalid_coordinates"` sin emitir tráfico de red.
- **Acumulación de tiempo muerto en viaje:** pausa automática de integración cuando la app no está visible o sufre pausas superiores a 5 segundos.
- **Veto de saltos GPS en `LocationFusionEngine`:** cálculo de plausibilidad física contrastado contra el intervalo satelital real (`gpsDtS`) en vez del reloj del hilo del sistema, evitando descartar posiciones válidas ante retardos transitorios del loop.
- **Consumo instantáneo en paradas prolongadas:** expiración limpia a `STALE` tras 5 segundos sin muestras nuevas y rechazo de unidades incompatibles.

---

## 🧪 Validación

- **2.771 pruebas superadas (0 fallos, 0 errores, 0 omitidas).**
- Compilación limpia de la aplicación debug y de la suite completa de pruebas unitarias y de integración en Android 9 (API 28).
- Nuevas suites de pruebas unitarias añadidas y actualizadas en esta versión:
  - `MusicBackdropRenderingTest` (validación de máscara de viñeta al 47% y gradiente suave).
  - `HomeMatteSurfaceTest` (contrato de bordes finos neutros y acabado mate sin overlays intrusivos).
  - `HomeClassicLayoutContractTest` (contrato de espaciado, touch targets mínimos de 48/64dp y layout sin mapa).
  - `PerformanceTripPowerTest` (corte de viaje y descarte de muestras extemporáneas ante revisiones de energía de la MCU).
  - `TripBackgroundLifecycleTest` (aislamiento del tiempo transcurrido ante navegación en segundo plano).
  - `PerformanceThermalBudgetTest` (verificación de cadencia gráfica en tacómetro y relojes circulares bajo niveles WARM y HOT).
  - `LocationFusionCoincidentTickTest` (coherencia temporal y atenuación de saltos GPS).
  - `OtaPartialRecoveryTest` (restauración offline y reanudación por rango).
  - `RadarRepositoryHardeningTest` (validación de coordenadas y límites de streaming).
  - `WeatherGpsAdmissionTest` (admisión monótona y cancelación de geocodificación).
  - `MusicPowerSessionTest` (estrés de 20 ciclos de reposo/despertar).

---

<details open>
<summary><b>🔧 Detalle técnico de cambios (para desarrolladores)</b></summary>

### Dependencias y Configuración
- `gradle/libs.versions.toml` & `app/build.gradle.kts`:
  - Incorporación de `mockk = "1.13.9"` (`io.mockk:mockk`) en `testImplementation` para pruebas unitarias deterministas.

### Componentes y Contratos Modificados en v3.8.0

#### 1. Multimedia y Energía MCU
- `MusicNativeSourceCoordinator.kt`:
  - Incorporación de `powerState: StateFlow<McuState>` y callback `onPowerSessionInvalidated: () -> Unit`.
  - Método sincrónico `powerSessionRevision(): Long?` que detecta cambios en `current.powerRevision` o transiciones a reposo (`!current.powerAwake`).
  - Al invalidarse la sesión: cancela `continuityJob`, ejecuta `autoReturnGate.clear()`, invoca `NativeRadioContinuityProcess.clear()` y notifica a `onPowerSessionInvalidated()`.
- `MusicManager.kt`:
  - Vinculación de `onPowerSessionInvalidated` para ejecutar `autoResumeWaitController.clear()` y resetear `pendingAutoResumeReturnPackage = null`.
  - Verificación de `powerSessionRevision()` antes de autorizar comandos de reproducción en segundo plano.
- `JancarRadioClient.kt`:
  - Guardas sincrónicas `powerStillCurrent()` antes de transacciones Binder `TRANSACTION_OPEN` y `TRANSACTION_SET_FREQ`.

#### 2. Actualizador OTA (`core/updater`)
- `OtaUpdater.kt`:
  - `saveReleaseMetadata(context, release)` invocado bajo `cacheMutex` antes del inicio de la petición HTTP.
  - `restoreVerifiedApk(context)` evalúa `resumable` y restaura el estado a `OtaState.Phase.PAUSED` con progreso proporcional `(partial.length() * 100 / release.size).toInt()`.
  - `removeCachedRelease(context, digest, keepPartial = true)` conserva las extensiones `.part` y `.json`.
- `docs/ota-release-protocol.md`:
  - Actualización del protocolo documentando la restauración local fuera de línea y la reanudación atómica por rango.

#### 3. Tiempo (`features/weather`)
- `WeatherManager.kt`:
  - Seguimiento de `elapsedNowMs` para descarte de fijaciones GPS extemporáneas (`fix.sampledAtElapsedMs <= it.sampledAtElapsedMs`).
  - Despacho inmediato en `DispatcherProvider.mainImmediate` y uso directo de `WeatherFormat.emojiDeWeathercode`.
- `WeatherResponseParser.kt`:
  - Uso de `JsonToken` para lectura resiliente de `weathercode` y valor predeterminado `-1` para lecturas incompletas.
- `AndroidWeatherGeocoder.kt`:
  - Incorporación directa de `IsolatedBlockingCallExecutor("WeatherGeocoder")` eliminando `WeatherGeocoderDispatcher.kt`.

#### 4. Radares (`features/maps/radar` & `data`)
- `RadarRepository.kt`:
  - `callTimeout(30, TimeUnit.SECONDS)` en cliente OkHttp.
  - Validación previa con `radarCoordinatesOrNull(lat, lng, true, true)`.
  - Streaming con `ForwardingSource` limitado a `MAX_RESPONSE_BYTES = 4MB`.
  - Reemplazo del analizador léxico recursivo por `JsonReader` plano.
- `RadarRuntimeController.kt`:
  - Comprobación cooperativa de cancelación con `ensureActive()`.
  - Coordinación de peticiones de red usando la posición GPS más reciente (`latestLocation ?: sample`).

#### 5. Ordenador de Viaje y Rendimiento Térmico
- `TripComputer.kt`:
  - Firma `tick(speedKmh, sampledAtMs, nowMillis, powerAwake, powerRevision)`.
  - Descarte de muestras con `sampledAtMs !in minimumSampleAtMs..nowMillis` o `dtMillis !in 1..5000L`.
  - Cálculo simplificado de `avgSpeedKmh` sin divisiones por cero.
- `HomePerformanceDashboardController.kt`:
  - Integración de `setThermalLevel(level)` sobre todos los gauges y el tacómetro.
  - Paso de `power.powerAwake` y `power.powerRevision` en cada tick de viaje.
- `AngularTachoView.kt` & `CircularGaugeView.kt`:
  - Integración con `ThermalRenderBudget.intervalMs(level)`.
  - Desactivación de animaciones en modo `HOT` con actualización instantánea de lectura en reposo.
- `LocationFusionEngine.kt`:
  - Uso de `gpsDtS` en la estimación de plausibilidad física (`plausibleM`).

#### 6. Salpicadero y Calidad Gráfica (`ui/home/theme` & layout)
- `HomeGraphicsQualityStyler.kt`:
  - En modo `enhanced`, aplicación sistemática de `CLASSIC_CARD_ENHANCED_BASE = #23252A` con 4% de tinte de acento sobre todas las tarjetas de `CLASSIC_CARDS` y `musicWidget`.
  - Intensificación de degradado superior en `classicMainSurface` del 3% al 6% de acento.
  - `styleClassicDock`: orientación del degradado cambiada a `TOP_BOTTOM` con el mismo 6% de tinte ambiental y borde de 1dp.
- `activity_home.xml`:
  - Rebalanceo de márgenes verticales: incorporación de `marginBottom="6dp"` en tarjetas superiores, `marginTop="6dp"` y `marginBottom="6dp"` en tarjeta de volumen, y `marginTop="6dp"` en tarjetas inferiores.
  - Generación de un espacio uniforme de 12dp en todos los ejes, separando limpiamente el radio de esquina de 22dp entre componentes.
- `bg_classic_dock_rail.xml`:
  - Color sólido unificado a `@color/classic_surface` para correspondencia visual idéntica con el fondo principal en modo estándar.

#### 7. Música y Spotify (`ui/home/music` & `features/spotify`)
- `HomeMusicBackdropRenderingPolicy.kt`:
  - Ajuste de opacidad de máscara de desvanecimiento de borde (*vignette*) al 47% (`0x78` para Card, `0x88` para Classic) para fundir la carátula suavemente con el fondo oscuro.
- `ClassicMusicPanelLayout.kt`:
  - Emisión atómica sincronizada de `txtNextTrack` con validación de `queueId` para evitar carreras entre metadatos de pista actual y pista siguiente.
- `SpotifyAuthLoopbackServer.kt` & `SettingsSpotifyAccountController.kt`:
  - Servidor loopback con interfaz HTML moderna en tema oscuro, confirmación visual de conexión y manejo explícito de estados de sondeo (*probe status*).
  - Exposición de destino activo de dispositivo y uso de `elapsedRealtime` para la expiración de caché de sesión.

### Nuevas Suites de Pruebas
- `app/src/test/java/com/ruben/launcherruby/ui/views/MusicBackdropRenderingTest.kt`
- `app/src/test/java/com/ruben/launcherruby/ui/home/theme/HomeMatteSurfaceTest.kt`
- `app/src/test/java/com/ruben/launcherruby/ui/home/dashboard/HomeClassicLayoutContractTest.kt`
- `app/src/test/java/com/ruben/launcherruby/ui/home/dashboard/PerformanceTripPowerTest.kt`
- `app/src/test/java/com/ruben/launcherruby/ui/home/TripBackgroundLifecycleTest.kt`
- `app/src/test/java/com/ruben/launcherruby/ui/views/PerformanceThermalBudgetTest.kt`
- `app/src/test/java/com/ruben/launcherruby/features/maps/location/LocationFusionCoincidentTickTest.kt`
- `app/src/test/java/com/ruben/launcherruby/core/updater/OtaPartialRecoveryTest.kt`
- `app/src/test/java/com/ruben/launcherruby/features/maps/data/RadarRepositoryHardeningTest.kt`
- `app/src/test/java/com/ruben/launcherruby/features/weather/WeatherGpsAdmissionTest.kt`
- `app/src/test/java/com/ruben/launcherruby/features/music/session/MusicPowerSessionTest.kt`

</details>
