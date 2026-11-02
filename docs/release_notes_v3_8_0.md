versionCode: 58

# BlackBird Launcher v3.8.0 — Pre-release (Beta)

> [!NOTE]
> **Canal Beta.** Entrega preliminar de la serie **v3.8.0**. Consolida el **aislamiento de sesiones multimedia ante ciclos de reposo profundo de la MCU**, la **recuperación y reanudación fuera de línea del actualizador OTA**, la **preparación y descarga automática de actualizaciones en inicio con notificaciones de estado**, el **ciclo de vida seguro de instalación OTA protegido contra distracciones al volante**, la **profundización arquitectónica de la gestión de fondos desacoplándola del controlador de temas**, la **admisión estricta de muestras GPS en el subsistema de tiempo**, la **protección de memoria por streaming en consultas de radares Overpass**, el **blindaje del ordenador de viaje ante reposo de hardware y segundo plano**, el **escalado térmico en toda la instrumentación del salpicadero de rendimiento**, el **rebalanceo de espaciado y armonización de superficies en el salpicadero**, la **caducidad independiente de temperatura exterior CAN**, la **cancelación de reanudaciones residuales al seleccionar música o abrir el cajón de apps**, la **recuperación resiliente del selector de perfiles ante fallos de E/S**, la **eliminación garantizada de fondos huérfanos tras fallos de restablecimiento**, el **aislamiento de E/S con timeout en exportaciones SAF**, el **diagnóstico granular de indisponibilidad GPS y fuentes meteorológicas**, el **enrutamiento resiliente de permisos denegados y watchdog de escaneo Wi-Fi en Ajustes**, el **restablecimiento seguro a fondo de pantalla por defecto con aislamiento de perfil**, la **resiliencia en el selector de aplicaciones con estados de carga y orden de inicio inteligente**, la **confirmación asistida de reinicio de viaje parcial, unidades imperiales y ergonomía HMI en Performance**, la **sincronización horaria multizona en el reloj del salpicadero**, la **estandarización visual y ergonómica de diálogos HMI con LauncherDialogBuilder**, la **purga de fragmentos huérfanos y recursos layouts en desuso**, y la **modernización de autenticación e integración con Spotify**.
>
> Validada con **2.833 pruebas unitarias (0 fallos)** y **49 pruebas instrumentadas en Android 9 (API 28)**.

---

## ✨ Novedades y Mejoras

### ⚙️ Resiliencia en permisos y gestión de conectividad en Ajustes (`ui/settings`)
- **Detección de denegación permanente (`SettingsPermissionsController`):** si el usuario o la ROM OEM deniegan un permiso en tiempo de ejecución sin opción de diálogo (*never ask again*), el botón conmuta dinámicamente a **"Abrir Android"** y el estado a **"En Android"**, enrutando directamente a `ACTION_APPLICATION_DETAILS_SETTINGS` con degradación suave a `ACTION_SETTINGS`.
- **Invalidación y refresco inmediato de pestaña:** al resolver la solicitud de permisos (`onRequestPermissionsResult`), `SettingsActivity` invalida la caché del tab de permisos y recarga la vista al instante para reflejar el estado real sin salir y volver a entrar en Ajustes.
- **Watchdog de escaneo Wi-Fi y gestión asistida (`SettingsWifiController`):** temporizador de seguridad de 10 segundos (`scanTimeout`) que recupera la interfaz del estado "Buscando redes…" si Android no emite el broadcast de escaneo; diferenciación de estados (apagado, sin redes, búsqueda rechazada o sin permisos) y botón directo de 64dp para gestionar redes en los ajustes del sistema.
- **Muestreo seguro de Bluetooth (`SettingsHealthStatusController`):** integración con `BluetoothConnectionResolver.sample()` para consultar de forma no bloqueante y segura el estado real de conexión (Desactivado, Disponible, Conectado o Desconocido), evitando excepciones no capturadas ante fallos de Binder en el adaptador.

### 🖼️ Restablecimiento atómico a fondo de pantalla por defecto (`ui/settings`)
- **Aislamiento transaccional y supresión de herencia global (`SettingsImageController`):** la acción `restoreDefaultWallpaper()` fija de forma atómica cadenas vacías `""` para `WALLPAPER_PATH` y `WALLPAPER_PREPARED_PATH` en las preferencias del perfil activo (`replaceProfileStringsSync`), asegurando que no se produzca un retroceso involuntario al fondo global heredado de otros perfiles o instalaciones legadas.
- **Cancelación preventiva de decodificaciones en vuelo:** la restauración cancela y espera cualquier importación de imagen pendiente (`wallpaperJob?.cancel()`), invalidando la caché en memoria de `LauncherBackgrounds` y notificando a la actividad con refresco visual inmediato de la vista previa.

### 📱 Resiliencia en selector de aplicaciones y resumen de inicio automático (`ui/settings`)
- **Estados de carga, fallo y reintento (`SettingsAppSelectorController`):** si la consulta de aplicaciones al sistema OEM arroja error o una excepción de seguridad (`SecurityException`), el selector presenta de forma no destructiva los estados `Cargando apps…` y `No se pudieron cargar las apps`, habilitando un botón de `Reintentar` y conservando el paquete configurado intacto sin sobreescribirlo con valores nulos o selecciones arbitrarias.
- **Resumen dinámico de secuencia de inicio (`txtAutoStartSummary`):** en la pestaña de automatización (`tab_features_automation.xml`), la interfaz informa en tiempo real sobre el estado del inicio inteligente: desactivado, sin comprobar, sin aplicaciones disponibles, o la secuencia ordenada de arranque configurada (`Orden de inicio: App 1 → App 2`).

### ⏱️ Ergonomía HMI, confirmación de reinicio de viaje y unidades imperiales (`ui/home/dashboard`)
- **Desacoplamiento táctil de 48dp y diálogo modal (`btnResetTripPerf`):** el reinicio del ordenador de viaje parcial en el salpicadero de rendimiento se independiza de la franja de crucero mediante un botón con objetivo táctil de 48dp de altura mínima. Incorpora un diálogo modal de confirmación (`AlertDialog`) con explicación clara del alcance de la sesión, protegiendo al conductor de reseteos accidentales en marcha y descartándose automáticamente al pausar el launcher.
- **Conversión dinámica de unidades imperiales (`HomeTelemetryFormatter`):** soporte para millas (`DIST · mi`) y velocidad media en mph (`MEDIA · mph`) basado en la unidad de velocidad activa, calculando la presentación al vuelo sin alterar la precisión ni la integración interna de distancias en kilómetros.
- **Tipografía optimizada para conducción:** ampliación del tamaño de fuente en las unidades de viaje a 12sp para una lectura clara e instantánea en pantallas automotrices de 1024x600.

### 🕒 Sincronización horaria multizona y coherencia temática de llamadas (`ui/home`)
- **Actualización dinámica de huso horario (`HomeClockFormatter`):** el método `snapshot()` asigna explícitamente `format.timeZone = TimeZone.getDefault()` en cada muestreo sobre los formateadores de hora, día, mes y número, garantizando que cambios de zona horaria por sincronización GPS o desplazamiento geográfico se reflejen de inmediato sin necesidad de recrear la actividad.
- **Paleta reactiva en tarjeta de llamadas (`HomeThemeMotionController`):** la aplicación de temas actualiza el fondo animado de la tarjeta de teléfono (`phoneAnimatedBackground`) con la paleta de colores activa sin reiniciar ni provocar saltos en la animación de llamadas activas.

### 🚀 Preparación de actualizaciones OTA en inicio y notificaciones (`core/updater`, `ui/settings`)
- **Comprobación de fondo tras primer frame (`OtaStartupUpdates`):** nueva opción en Ajustes (`switchPrepareUpdates`) que, al arrancar el launcher, ejecuta una única búsqueda asíncrona tras estabilizarse la interfaz principal. Si hay una nueva versión disponible, inicia la descarga silenciosa en segundo plano respetando el canal configurado (Estable o Beta).
- **Canal de notificaciones dedicado (`OtaUpdateNotifications`):** publicación de notificaciones persistentes de progreso y avisos claros al finalizar (`Actualización lista para instalar`), al pausarse o ante errores de red, enrutando directamente a la pestaña de actualizaciones de Ajustes.
- **Ciclo de vida seguro de instalación (`SettingsGeneralController`):** validación exhaustiva de que la actividad esté en estado `RESUMED` antes de confirmar la instalación, cancelación atómica de tareas de instalación previas (`cancelInstallRequest`) y protección preventiva con `DrivingActionGuard` para exigir que el vehículo esté detenido.
- **Inmunidad ante metadatos ilegibles (`OtaUpdater`):** el recolector de caché no elimina archivos temporales o cargas útiles si los metadatos sufrieron un error de E/S transitorio, preservando descargas parciales para recuperaciones sin conexión.

### 🧱 Profundización arquitectónica en la gestión de fondos (`ui/settings`)
- **Desacoplamiento modular de fondos (`SettingsImageController`):** eliminación de la costura superficial en `SettingsThemeController`, transfiriendo `bindWallpaper` y la actualización del estado de selección de fondo a `SettingsImageController`.
- **Simplificación de interfaces:** reducción del constructor de `SettingsThemeController` de 8 a 5 dependencias, eliminando tres lambdas delegados y simplificando drásticamente el arnés de pruebas de la interfaz de Ajustes.

### 🛡️ Estandarización visual y ergonómica de diálogos HMI (`LauncherDialogBuilder`)
- **Cabecera y dimensiones automotrices unificadas (`LauncherDialogBuilder`):** implementación de un constructor de diálogos compartido que reemplaza a `AlertDialog.Builder` en toda la aplicación (`DrivingActionGuard`, `LegalNoticeController`, `HomeStartupPermissionsController`, `SettingsGeneralController`, `SettingsMemoryOptimizerController`, `SettingsOperationalNoticesController`, etc.). Garantiza cabeceras consistentes con `dialog_launcher_header.xml`, ancho delimitado al 88% de la pantalla (máximo 720dp), tipografía Inter y fondos oscuros con bordes redondeados (`bg_legal_notice_dialog`).
- **Ahorro de recursos en selector de apps (`AppSelectionDialogStyler`):** eliminación del bucle de animación de gradiente de fondo en el diálogo de selección de aplicaciones para reducir drásticamente el consumo de CPU y memoria en segundo plano, fijando colores sólidos limpios y descansados (`dialog_surface` y `dialog_outline`).

### 🧹 Purga de fragmentos huérfanos y recursos obsoletos (`ui/fragments`, `core/prefs`, `core/updater`)
- **Eliminación de componentes legados sin uso:** supresión de `AboutFragment.kt` y su layout asociado `fragment_about.xml`, obsoletos tras la migración a pestañas desacopladas en Ajustes.
- **Limpieza de constantes en desuso (`Prefs.Default`):** purga de claves y valores predeterminados sin referencias activas (antiguos modos de movimiento custom, horas de noche estáticas, toggles de visualizador de radio y rutas de fondo heredadas).
- **Saneamiento de parsers y drawables:** eliminación del parser redundante `OtaReleaseParser.parse(String)` y del drawable huérfano `bg_toggle_selected.xml`.

### 🛰️ Diagnóstico granular de GPS y legibilidad meteorológica (`ui/home`, `ui/dashboard`)
- **Causas precisas de indisponibilidad GPS (`HomeGpsStatus`):** sustitución de la condición genérica de "Sin fix / GPS desactivado" por estados explícitos: `DISABLED` (desactivado en el launcher), `PERMISSION_REQUIRED` (sin permiso de ubicación), `PROVIDERS_DISABLED` (ubicación apagada en Android) y `UNAVAILABLE` (servicio de ubicación ausente), propagados con coherencia a la tarjeta de conectividad clásica y a los avisos del mapa.
- **Fuentes meteorológicas legibles para conducción (`HomeWeatherUiMapper`):** sustitución de acrónimos técnicos por términos claros y legibles de un vistazo: `Vehículo` (en lugar de CAN / CAN/CACHE), `Último dato` (en lugar de CACHE), `Tiempo` (en lugar de API), y etiquetado de muestras guardadas como `guardado` sin usar terminología de desarrollo.

### 🛡️ Aislamiento de exportaciones diagnósticas SAF con timeout (`hardware/canbus/diagnostics`)
- **Pool de hilos dedicado y límite de tiempo (`IsolatedBlockingCallExecutor`):** las operaciones de E/S contra proveedores de documentos de Android (Storage Access Framework) se ejecutan en un ejecutor aislado (`DiagnosticProvider`, 2 hilos) con un timeout estricto de 10 segundos (`withProviderIo`), impidiendo que un proveedor OEM colgado o una memoria USB bloqueada saturen el despachador de almacenamiento (`DispatcherProvider.storage`) y congelen la persistencia de perfiles o base de datos.
- **Propagación estricta de cancelación:** si la corutina solicitante se cancela, `CancellationException` se relanza de inmediato respetando el ciclo de vida de la actividad.

### 🧹 Purga de imágenes huérfanas tras restablecimientos fallidos (`core/prefs`)
- **Inspección exhaustiva de directorio en reintentos (`ProfilePrefsManager`):** al ejecutar `clearAllSettings()`, la limpieza de fotos personalizadas y fondos de pantalla inspecciona directamente el listado físico de `filesDir` excluyendo las rutas retenidas, asegurando que si un intento de reseteo previo falló a mitad de camino y ya había vaciado las preferencias de un perfil, las imágenes huérfanas residuales sean detectadas y eliminadas en el siguiente reintento.

### 🛡️ Recuperación ante fallos de persistencia de perfil (`ui/main`)
- **Desbloqueo de interfaz ante error de E/S (`onLaunchFailure`):** si la escritura del perfil seleccionado falla en el almacenamiento (`IOException`), `MainActivity` cancela de inmediato la puerta de selección (`profileLaunchGate.cancelSelection()`), desactiva las animaciones de transición y restaura el selector visual (`restaurarEstadoVisual()`), evitando que la pantalla quede bloqueada o con botones invisibles y permitiendo al usuario reintentar la selección de inmediato.

### 🌡️ Caducidad independiente de Temperatura Exterior CAN (`hardware/canbus`)
- **Sellado temporal propio (`nativeAmbientAtMs`):** `JancarCanBusClient` fecha exclusivamente las muestras con temperatura exterior válida (`lastAmbientAtMs`), en lugar de heredar la edad de la trama completa del cuadro de instrumentos.
- **Expiración desacoplada de Velocidad y RPM:** `CarTelemetryManager` y `CarTelemetryStateReducer` evalúan la frescura de la temperatura exterior de forma independiente. Si el sensor de temperatura deja de emitir o se desconecta, expira limpiamente al estado desconocido tras el tiempo límite (`SOURCE_TIMEOUT_MS`) y conmuta al proveedor meteorológico de respaldo, incluso si el vehículo sigue circulando y transmitiendo velocidad o revoluciones recientes.
- **Coexistencia multi-fuente segura:** la recepción de temperatura exterior válida vía iCar o broadcasts CAN libera la marca nativa, evitando que la expiración de una lectura nativa previa anule datos vigentes de otra interfaz.

### 🎵 Cancelación preventiva de música en navegación y selección (`features/music`)
- **Cancelación al abrir el cajón de aplicaciones (`HomeDockController`):** al pulsar el botón de aplicaciones (`btnApps`) en el dock de inicio, se invoca preventivamente `cancelPendingAutoResume()` antes de navegar a `AppsActivity`, garantizando que ninguna orden de auto-reproducción previa interfiera mientras el usuario explora otras aplicaciones del vehículo.
- **Purga de reanudaciones pendientes:** `MusicAppLaunchCoordinator` purga de forma atómica todas las solicitudes de reanudación automática encoladas (`autoResumeWaitController.clear()`) cuando el usuario selecciona manualmente otra aplicación musical (`MANUAL_OPEN`), evitando que una app previamente descartada intente reproducir en segundo plano más tarde.
- **Trazabilidad diagnóstica acotada:** `MusicSessionConnectionController` y `MusicManager` registran eventos de sesión multimedia (metadatos, estado de reproducción y cola) con límite estricto de 120 eventos por sesión, marcas de tiempo monótonas y sin exponer cadenas de texto privadas ni identificadores crudos.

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

- **Imágenes huérfanas tras fallo de restablecimiento parcial:** detección y purga física de archivos de imagen no retenidos en `filesDir` al reintentar el borrado total de fábrica en `ProfilePrefsManager`.
- **Inanición de almacenamiento por bloqueos en SAF:** ejecución de llamadas a ContentProvider externo bajo `IsolatedBlockingCallExecutor` con timeout de 10 segundos, evitando que proveedores colgados bloqueen `DispatcherProvider.storage` y la persistencia de perfiles.
- **Mensaje genérico engañoso en fallo de GPS:** desglose explícito de causas de error en `HomeGpsStatus` (desactivado en launcher, falta de permiso, proveedores desactivados en Android o servicio no disponible) en salpicadero y mapa.
- **Bloqueo indefinido en búsqueda de redes Wi-Fi:** implementación de watchdog de 10 segundos (`scanTimeout`) en `SettingsWifiController` para abortar el estado de espera si el sistema operativo no notifica resultados de escaneo.
- **Enrutamiento roto en permisos con denegación permanente:** apertura guiada de `ACTION_APPLICATION_DETAILS_SETTINGS` cuando `shouldShowRequestPermissionRationale` devuelve falso tras un rechazo previo.
- **Bloqueo visual en selector de perfiles tras error de E/S:** recuperación automática mediante `onLaunchFailure` en `MainActivity` cancelando la puerta de selección y restaurando la visibilidad del selector ante excepciones de escritura.
- **Reanudación residual al acceder al cajón de aplicaciones:** purga preventiva de solicitudes de reproducción en espera al pulsar el botón de aplicaciones del dock (`HomeDockController.btnApps`).
- **Temperatura exterior CAN congelada tras corte o fallo de sensor:** cómputo desacoplado de frescura con `nativeAmbientAtMs`; la lectura caduca a desconocido tras el timeout aunque el vehículo siga emitiendo velocidad o RPM activas.
- **Reanudación involuntaria de app musical descartada:** cancelación atómica del controlador de espera (`autoResumeWaitController.clear()`) al seleccionar manualmente otra fuente de música en `MANUAL_OPEN`.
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

- **2.833 pruebas unitarias superadas (0 fallos, 0 errores, 0 omitidas).**
- **49 pruebas instrumentadas sin fallos en Android 9 (API 28, Radio C4).**
- Compilación limpia de la aplicación debug y de la suite completa de pruebas unitarias y de integración en Android 9 (API 28).
- Nuevas suites de pruebas unitarias e instrumentadas añadidas y actualizadas en esta versión:
  - `OtaStartupUpdatesTest` (ciclo de vida de preparación automática al inicio y sincronización de canal).
  - `OtaUpdateNotificationsTest` (canales de notificación, progreso y rutas hacia Ajustes).
  - `OtaCacheIsolationTest` (retención de descargas parciales ante metadatos corruptos o ilegibles).
  - `OtaInstallRequestLifecycleTest` (cancelación atómica de solicitudes de instalación y verificación de estado en UI).
  - `OtaStartupOptionTest` (persistencia de preferencia de inicio y solicitud de permiso de notificaciones).
  - `OtaNotificationRouteTest` (navegación profunda desde notificaciones hacia la pestaña de actualizaciones).
  - `OtaStartupCheckGuardTest` (guardas contra consultas duplicadas en el mismo proceso de aplicación).
  - `OtaStartupRuntimeTest` (verificación instrumentada de inicio de descarga tras el primer frame).
  - `OtaSettingsRouteTest` (verificación instrumentada de navegación y permisos en Ajustes).
  - `LauncherDialogBuilderTest` (tipografía, anchura de ventana y retención de callbacks en diálogos compartidos).
  - `HomeClockFormatterTest` (actualización de zona horaria y sincronización multizona).
  - `PerformanceTripInteractionTest` (aislamiento modal de reinicio de viaje y conversión a unidades imperiales).
  - `HomePhoneThemeRefreshTest` (actualización de paleta en tarjeta de teléfono sin reiniciar llamadas activas).
  - `SettingsAppSelectorRecoveryTest` (recuperación de selector ante excepciones de consulta y retención de selección previa).
  - `SettingsWallpaperDefaultButtonTest` (invalidación de preview y retiro atómico de fondo preparado).
  - `ResetOrphanRegressionTest` (eliminación de imágenes de fondo huérfanas en reintentos tras fallo de borrado previo).
  - `DiagnosticProviderIoTest` (aislamiento contra bloqueos en ContentProviders de SAF externos y preservación de persistencia de perfil).
  - `HomeGpsUnavailableReasonTest` (clasificación exhaustiva de causas de indisponibilidad de GPS en inicio y cambio de proveedores).
  - `SettingsBluetoothStatusTest` (mapeo seguro de estado de conexión Bluetooth OEM vs. excepciones de adaptador del sistema).
  - `SettingsOperationalNoticeRouteTest` (recuperación de rutas alternativas ante rechazo de pantallas de permisos en ROMs OEM).
  - `PermissionSettingsRouteRegressionTest` (persistencia de estado de denegación permanente y degradación a ajustes nativos).
  - `SettingsWifiRuntimeTest` (comportamiento de watchdog ante escaneos bloqueados, errores de permisos y gestión en Android).
  - `SettingsGpsLocationRuntimeTest` (aislamiento de coordenadas cargadas hasta confirmación explícita de guardado).
  - `MainSelectionFailureRegressionTest` (recuperación de interfaz y reintento de selección ante fallos de persistencia en disco).
  - `MainDrawerLifecycleContractTest` (orden de llamada de cancelación de auto-reanudación previa a la apertura de `AppsActivity`).
  - `CarTelemetryManagerSampleFreshnessTest` (caducidad de temperatura exterior con reloj inyectado, desconexión y velocidad activa).
  - `CarTelemetryStateReducerTest` (expiración independiente de temperatura exterior nativa frente a fallbacks).
  - `NativeCanTelemetryReducerTest` (admisión y rechazo de temperatura ambiental sin alterar otros sensores).
  - `MusicAppLaunchCoordinatorTest` (cancelación de reanudación automática en lanzamiento manual).
  - `MusicSessionDiagnosticTest` (trazabilidad acotada a 120 eventos y privacidad de metadatos).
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
- Protocolo de actualización OTA:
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
- `MusicAppLaunchCoordinator.kt`:
  - `launch(packageName, mode)` purga `cancelAutoResume()` ante `MusicAppLaunchMode.MANUAL_OPEN`.
- `MusicManager.kt`:
  - Método público `cancelPendingAutoResume()` que encadena `autoResumeWaitController.clear()` y `cancelAutoResumeReturn()`.
  - Registro acotado de diagnóstico `MUSIC_METADATA` limitado a 120 eventos por sesión sin exponer datos privados.
- `HomeDockController.kt`:
  - Invocación de `cancelPendingAutoResume()` al pulsar `btnApps` previo a la navegación al cajón de aplicaciones.
- `MusicSessionConnectionController.kt`:
  - `recordCallback` registra transiciones de metadatos, reproducción y cola de reproducción con identificador secuencial y tiempo monótono.
- `HomeMusicBackdropRenderingPolicy.kt`:
  - Ajuste de opacidad de máscara de desvanecimiento de borde (*vignette*) al 47% (`0x78` para Card, `0x88` para Classic) para fundir la carátula suavemente con el fondo oscuro.
- `ClassicMusicPanelLayout.kt`:
  - Emisión atómica sincronizada de `txtNextTrack` con validación de `queueId` para evitar carreras entre metadatos de pista actual y pista siguiente.
- `SpotifyAuthLoopbackServer.kt` & `SettingsSpotifyAccountController.kt`:
  - Servidor loopback con interfaz HTML moderna en tema oscuro, confirmación visual de conexión y manejo explícito de estados de sondeo (*probe status*).
  - Exposición de destino activo de dispositivo y uso de `elapsedRealtime` para la expiración de caché de sesión.

#### 8. Telemetría CAN y Temperatura Exterior (`hardware/canbus`)
- `JancarCanBusClient.kt`:
  - Asignación de `lastAmbientAtMs = now` únicamente si `ambientTelemetry != UNKNOWN_INT`.
- `CarTelemetryManager.kt`:
  - Evaluación de frescura con `CarTelemetryStateReducer.isFreshSample(nativeState.lastAmbientAtMs, now, SOURCE_TIMEOUT_MS)`.
- `CarTelemetryStateReducer.kt`:
  - Expiración de `temperaturaExterior` cuando `nativeAmbientAtMs` supera el tiempo de caducidad sin alterar el resto de lecturas del bus CAN.
- `NativeCanTelemetryReducer.kt`:
  - Parámetro `acceptAmbient` para gestionar de forma aislada la admisión de temperatura exterior.
- `CanBroadcastTelemetryReducer.kt` & `IcarTelemetryReducer.kt`:
  - Actualización y coexistencia de `nativeAmbientAtMs` ante tramas broadcast o decodificadores iCar.

#### 9. Selector de Perfiles y Resiliencia de UI (`ui/main/profile`)
- `MainActivity.kt`:
  - Manejador `recuperarSelectorTrasError()` que anula la puerta de selección, desactiva animaciones y restablece el estado visual e interactivo de los perfiles.
- `MainProfileLaunchController.kt`:
  - Propagación del callback `onLaunchFailure` ante excepciones `IOException` al persistir el perfil activo en disco.

#### 10. Persistencia y Gestión de Almacenamiento (`core/prefs`)
- `ProfilePrefsManager.kt`:
  - `clearAllSettings()` inspecciona exhaustivamente los archivos físicos en `filesDir` contra los retenidos para borrar fondos e imágenes huérfanas derivadas de fallos de reseteo previos.

#### 11. Aislamiento de E/S SAF en Diagnóstico (`hardware/canbus/diagnostics`)
- `DiagnosticLogStorage.kt`:
  - Introducción de `IsolatedBlockingCallExecutor("DiagnosticProvider", threads = 2)` y `withProviderIo()` con timeout de 10s para aislar llamadas al ContentResolver de SAF externo.
  - Comprobación segura de permisos legados sin bloquear el despachador de disco principal.
- `SettingsCanLogController.kt`:
  - Adopción de `DiagnosticLogStorage.withProviderIo()` con propagación explícita de `CancellationException`.

#### 12. Estado y Diagnóstico de Sensores en Home (`ui/home`, `ui/home/map`, `ui/home/dashboard`)
- `HomeGpsStatus.kt`:
  - Incorporación de estados explícitos `PERMISSION_REQUIRED`, `PROVIDERS_DISABLED` y `UNAVAILABLE`.
- `HomeLocationStatusController.kt`:
  - Publicación del motivo real de indisponibilidad ante falta de permiso, ausencia de servicio o proveedores apagados en Android.
- `HomeMapPresentationController.kt` & `HomeMapStatusPolicy.kt`:
  - Enrutamiento y visualización de cadenas específicas para cada motivo de fallo satelital en la vista de mapa.
- `ClassicConnectivityState.kt`:
  - Formateo de detalle en fila de conectividad clásica (`"Desactivado"`, `"Sin permiso"`, `"Ubicación apagada"`, `"Sin servicio"`).
- `HomeWeatherUiMapper.kt`:
  - Normalización de fuentes de tiempo a términos de conducción: `Vehículo`, `Último dato` y `Tiempo`.

#### 13. Robustez de Permisos, Conectividad y Ajustes (`ui/settings`)
- `SettingsPermissionsController.kt`:
  - Registro de denegaciones previas en `requestHistory` y detección de denegación permanente (`!shouldShowRequestPermissionRationale`).
  - Conmutación automática a botón de apertura de Ajustes de Android (`ACTION_APPLICATION_DETAILS_SETTINGS`) y etiqueta `"En Android"`.
- `SettingsActivity.kt`:
  - Invocación de `settingsPermissionsController.onRequestPermissionsResult` e invalidación automática de la caché de la pestaña `gen_permisos`.
- `SettingsWifiController.kt`:
  - Watchdog `scanTimeout` de 10 segundos para restaurar interfaz tras escaneos perdidos.
  - Distinción entre búsqueda en curso, lista vacía, wifi apagado, escaneo rechazado y error de permiso.
  - Botón de gestión de redes en Android con fallback suave.
- `SettingsHealthStatusController.kt`:
  - Lectura segura de Bluetooth mediante `BluetoothConnectionResolver.sample()`.
- `SettingsGpsController.kt`:
  - Aislamiento de coordenadas en memoria hasta acción de guardado explícita y externalización de cadenas.

#### 14. Fondo por Defecto y Limpieza de Caché (`ui/settings`)
- `SettingsImageController.kt`:
  - Método `restoreDefaultWallpaper()` con sincronización atómica bajo `wallpaperMutex.withLock` e incremento de `wallpaperGeneration`.
  - Inserción de cadenas vacías `""` para `WALLPAPER_PATH` y `WALLPAPER_PREPARED_PATH` en el perfil activo vía `replaceProfileStringsSync`, suprimiendo la herencia de fondos globales legados.
  - Cancelación preventiva y espera de decodificaciones de fondo en curso (`wallpaperJob?.join()`).
  - Invalidación de caché en memoria mediante `LauncherBackgrounds.invalidateWallpaperCache()`.
- `SettingsThemeController.kt`:
  - Recepción de callback `restoreDefaultWallpaper: () -> Unit` e invalidación inmediata del tag `R.id.settings_image_request` y drawable en `imgWallpaperPreview` al pulsar la tarjeta de fondo por defecto.
- `SettingsActivity.kt`:
  - Delegación de `settingsImageController::restoreDefaultWallpaper` en el constructor perezoso de `SettingsThemeController`.

#### 15. Selector de Apps y Resumen de Automatización (`ui/settings`)
- `SettingsAppSelectorController.kt`:
  - Captura no destructiva de errores en `loadLauncherApps()` preservando `CancellationException` para soporte de corrutinas cooperativas.
  - Estados visuales en tiempo de ejecución: `settings_apps_loading`, `settings_apps_failed`, `settings_apps_empty` y botón dinámico `settings_apps_retry`.
  - Callback de restauración `restoreLoadingSelection` para recuperar la etiqueta previa si la selección se descarta o cancela mientras se consultan las aplicaciones.
  - Callback `onAppsChanged` en `AppSelectorConfig` para notificar al resumen de automatización cuando las aplicaciones se cargan o cambian.
  - Generación de resumen dinámico en `txtAutoStartSummary` evaluando si el inicio automático está apagado, sin comprobar, vacío o mostrando la secuencia formateada.
- `SettingsFeaturesController.kt`:
  - Supresión de la gestión redundante de `switchAutoLaunchApps`, concentrada ahora íntegramente en `SettingsAppSelectorController.bindAutomationApps`.
- `tab_features_automation.xml`:
  - Adición de `txtAutoStartSummary` con tipografía Inter de 14sp para resumen en vivo del inicio inteligente.

#### 16. Ergonomía HMI y Telemetría en Salpicadero de Rendimiento (`ui/home/dashboard`, `ui/home/telemetry`)
- `HomePerformanceDashboardController.kt`:
  - Botón táctil `btnResetTripPerf` de 112dp x 48dp minHeight, desacoplado del contenedor general `cruiseTripStripPerf`.
  - Diálogo modal de confirmación `AlertDialog` con textos explicativos (`R.string.trip_reset_title`, `trip_reset_message`, `trip_reset`, `trip_cancel`), protegido por `isAttachedToWindow` y descartado automáticamente en `pause()`.
  - Re-renderizado de unidades y valores de viaje parcial al conmutar entre km/h y mph.
- `HomeTelemetryFormatter.kt`:
  - Parámetros `inKm: Boolean = true` en `formatTripDistance(km, inKm)` y `formatTripAvgSpeed(kmh, inKm)` para conversión dinámica a millas (`/ 1.609344`) sin alterar los totales acumulados en disco.
- `activity_home_performance.xml`:
  - Aumento del tamaño de texto de unidades de viaje de 10sp a 12sp para legibilidad a distancia.
  - Inserción de `btnResetTripPerf` con fondo `@drawable/bg_action_btn`.

#### 17. Sincronización Horaria y Coherencia Temática (`ui/home`, `ui/home/theme`)
- `HomeClockFormatter.kt`:
  - Actualización atómica de `format.timeZone = TimeZone.getDefault()` en cada invocación de `snapshot()` sobre `timeFormat`, `shortDay`, `month`, `dayName` y `dayNumber`.
- `HomeThemeMotionController.kt`:
  - Aplicación de colores del tema activo a `views.phoneAnimatedBackground` al cambiar el tema visual, preservando la animación de llamada activa.

#### 18. Preparación de Actualizaciones en Inicio y Notificaciones OTA (`core/updater`, `ui/settings`)
- `OtaStartupUpdates.kt`:
  - Componente de preparación de actualizaciones ejecutado una sola vez por proceso de aplicación tras el renderizado del primer frame de `HomeActivity`.
  - Comprobación no intrusiva de canal (`Prefs.Key.OTA_CHANNEL`) y arranque automático de descarga silenciosa si la versión está disponible (`Phase.AVAILABLE`).
- `OtaUpdateNotifications.kt`:
  - Canal de notificaciones de baja intrusión (`ota_download`) con barra de progreso persistente (`PROGRESS_ID = 3207`) y avisos de estado claro (`STATUS_ID = 3208`).
  - Navegación profunda con `PendingIntent` hacia la pestaña de actualizaciones del salpicadero de Ajustes (`settings_section = system`, `settings_tab = update`).
- `OtaDownloadService.kt`:
  - Supresión de canales internos duplicados delegando íntegramente la gestión visual a `OtaUpdateNotifications`.
  - Limpieza asegurada del estado de primer plano con `stopForeground(STOP_FOREGROUND_REMOVE)` al finalizar o pausar descargas.
- `OtaUpdater.kt`:
  - Retención de archivos de carga útil (`.part` y `.apk`) en `abandonedFileAgeMs` ante errores de E/S al leer metadatos (`IOException`), protegiendo la reanudación offline contra limpiezas prematuras de caché.
- `SettingsGeneralController.kt`:
  - Vinculación de `switchPrepareUpdates` con la preferencia global `Prefs.Key.OTA_PREPARE_ON_START` y solicitud asistida de permiso `POST_NOTIFICATIONS` en Android 13+.
  - Cancelación transaccional de instalaciones previas con `cancelInstallRequest()` e invalidación por generación (`installGeneration`).
  - Validación de visibilidad (`updateView.isShown`) y estado de ciclo de vida (`Lifecycle.State.RESUMED`, `!isFinishing`) antes de despachar el instalador del paquete APK verificado.

#### 19. Desacoplamiento Modular de Fondos de Pantalla (`ui/settings`)
- `SettingsImageController.kt`:
  - Incorporación de `bindWallpaper(binding, settingsUiStyler, pickWallpaper)` y `actualizarSeleccionWallpaper`, concentrando el ciclo de vida de la vista previa de fondo, la invocación del selector de documentos del sistema y el botón de restauración por defecto.
- `SettingsThemeController.kt`:
  - Extracción de la pestaña de fondos de pantalla, reduciendo el constructor de 8 a 5 parámetros (`activity`, `profilePrefs`, `settingsUiStyler`, `animatedBackgroundView`, `onThemeApplied`).
- `SettingsAppearanceSectionController.kt`:
  - Delegación limpia de la vinculación de la pestaña de fondos directamente a `SettingsImageController`.

#### 20. Estandarización de Diálogos HMI (`ui/common`, `ui/legal`, `ui/settings`)
- `LauncherDialogBuilder.kt`:
  - Especialización de `AlertDialog.Builder` aplicando el tema `@style/ThemeOverlay_BL_Dialog`, cabecera personalizada (`dialog_launcher_header.xml`), ancho de ventana al 88% (máximo 720dp) y fondo automotriz `@drawable/bg_legal_notice_dialog`.
- `AppSelectionDialogStyler.kt`:
  - Eliminación de la animación de fondo cíclica (`AnimatedGradientView`) para ahorrar ciclos de CPU y memoria en segundo plano, sustituyéndola por colores sólidos de superficie y contorno de diálogo (`R.color.dialog_surface`, `R.color.dialog_outline`).

#### 21. Saneamiento de Código Muerto y Recursos Legados (`ui/fragments`, `core/prefs`, `core/updater`)
- `AboutFragment.kt` & `fragment_about.xml`:
  - Eliminación de clase de fragmento y layout huérfano no referenciados.
- `bg_toggle_selected.xml`:
  - Supresión de recurso drawable no referenciado.
- `Prefs.kt`:
  - Purga de constantes por defecto en desuso dentro de `Prefs.Default`.
- `OtaRelease.kt`:
  - Supresión de la sobrecarga no utilizada `OtaReleaseParser.parse(String)`.

### Nuevas Suites de Pruebas
- `app/src/test/java/com/ruben/launcherruby/core/updater/OtaCacheIsolationTest.kt`
- `app/src/test/java/com/ruben/launcherruby/core/updater/OtaNotificationRouteTest.kt`
- `app/src/test/java/com/ruben/launcherruby/core/updater/OtaStartupCheckGuardTest.kt`
- `app/src/test/java/com/ruben/launcherruby/core/updater/OtaStartupUpdatesTest.kt`
- `app/src/test/java/com/ruben/launcherruby/core/updater/OtaUpdateNotificationsTest.kt`
- `app/src/test/java/com/ruben/launcherruby/ui/settings/OtaInstallRequestLifecycleTest.kt`
- `app/src/test/java/com/ruben/launcherruby/ui/settings/OtaStartupOptionTest.kt`
- `app/src/androidTest/java/com/ruben/launcherruby/core/updater/OtaStartupRuntimeTest.kt`
- `app/src/androidTest/java/com/ruben/launcherruby/ui/settings/OtaSettingsRouteTest.kt`
- `app/src/test/java/com/ruben/launcherruby/ui/common/LauncherDialogBuilderTest.kt`
- `app/src/test/java/com/ruben/launcherruby/ui/home/HomeClockFormatterTest.kt`
- `app/src/test/java/com/ruben/launcherruby/ui/home/dashboard/PerformanceTripInteractionTest.kt`
- `app/src/test/java/com/ruben/launcherruby/ui/home/theme/HomePhoneThemeRefreshTest.kt`
- `app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsAppSelectorRecoveryTest.kt`
- `app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsWallpaperDefaultButtonTest.kt`
- `app/src/test/java/com/ruben/launcherruby/core/prefs/ResetOrphanRegressionTest.java`
- `app/src/test/java/com/ruben/launcherruby/hardware/canbus/diagnostics/DiagnosticProviderIoTest.kt`
- `app/src/test/java/com/ruben/launcherruby/ui/home/map/HomeGpsUnavailableReasonTest.kt`
- `app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsBluetoothStatusTest.kt`
- `app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsOperationalNoticeRouteTest.kt`
- `app/src/test/java/com/ruben/launcherruby/ui/settings/PermissionSettingsRouteRegressionTest.kt`
- `app/src/test/java/com/ruben/launcherruby/ui/main/profile/MainSelectionFailureRegressionTest.java`
- `app/src/test/java/com/ruben/launcherruby/ui/activities/MainDrawerLifecycleContractTest.kt`
- `app/src/androidTest/java/com/ruben/launcherruby/hardware/canbus/CarTelemetryManagerSampleFreshnessTest.kt`
- `app/src/test/java/com/ruben/launcherruby/hardware/canbus/state/CarTelemetryStateReducerTest.kt`
- `app/src/test/java/com/ruben/launcherruby/hardware/canbus/state/NativeCanTelemetryReducerTest.kt`
- `app/src/test/java/com/ruben/launcherruby/features/music/MusicAppLaunchCoordinatorTest.kt`
- `app/src/test/java/com/ruben/launcherruby/features/music/session/MusicSessionDiagnosticTest.kt`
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
