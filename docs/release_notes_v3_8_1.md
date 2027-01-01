versionCode: 68

# BlackBird Launcher v3.8.1 — Pre-release

> **Fecha**: 2027-01-01

> [!NOTE]
> **Canal pre-release.** Entrega preliminar de la serie **v3.8.1**, enfocada en diagnósticos OBD-II / C4 (FAP, DTC, Eolys, presión de rail y marcha estimada), consumo instantáneo filtrado (`> 30 km/h`), fluidez de Classic minimal y Home, seguridad en marcha en Ajustes, accesibilidad del cajón de aplicaciones/dock y control directo de LEDs físicos en radios Jancar AC8257.

---

## 🚀 Novedades principales

### 🚘 CANBus y consumo
- **Consumo instantáneo filtrado por velocidad (`> 30 km/h`):** Oculta las lecturas cuando la velocidad es `<= 30 km/h` o no está disponible, usando la misma cadena `CAN ?: OBD ?: GPS` para consumo instantáneo y media acumulada. El registro de diagnóstico conserva el valor crudo junto con el estado de filtrado.
- **Alarmas PSA tolerantes a nulos:** Se omiten entradas `Parcelable` nulas sin descartar las alertas válidas. Puertas, luces, intermitentes y temperatura exterior vencen según su propia última lectura, aunque sigan llegando RPM u otros datos CANBUS.
- **Herramientas de telemetría:** `scripts/analyze-fuel-telemetry.py` alineado al umbral `> 30 km/h`, soporte OBD-only, verificación de continuidad GPS/OBD y nuevo analizador CAN PSA. `scripts/benchmark_music.py` valida bloques `gfxinfo` sin ambigüedad y mantiene restauración *fail-closed* de reproducción.
- **Continuidad de telemetría:** Se preservan las lecturas válidas durante transiciones de alimentación, se fusiona el muestreo de consumo instantáneo y media bajo un mismo lock (`stateLock`) pausando el histórico al cambiar de fuente, se valida la restauración de totales guardados y se evita reutilizar datos caducados al recuperar la conexión.

### 🔌 OBD2, FAP/DPF, DTC y Eolys
- **Parseo CAN unificado y códigos de avería (DTC):** Unificado el parseo `ATH1` y añadida la lectura de DTC PSA mediante `ObdDtc`.
- **Sonda de aditivo Eolys (Citroën C4 II):** Nueva sonda `C4EolysProbe` para las bombas `PADDGO_E5` y `PADDGO_TI_E6` (`6C1`/`601`): valida la referencia de pieza tras abrir sesión `10C0`, lee el porcentaje de nivel, consulta sus averías con `17FF00` y cierra la sesión con `1081`. Si la referencia no está validada, conserva la referencia detectada en estado `UNVALIDATED` (*fail-closed*) sin dar un nivel falso ni lanzar la lectura de fallos.
- **Presión de rail (`0123`) y velocidad en vivo (`010D`):** Sustituye `0111` (mariposa diésel fija al `100%`) en Classic minimal. Tras un primer timeout o error de E/S, `0123` realiza como máximo un reintento a los `30 s` para evitar bucles de desconexión.
- **Marcha estimada:** Nuevo `ObdGearEstimator` calibrado para el C4 II HDi de 5 marchas con confirmación de 2 muestras consecutivas.
- **FAP / DPF (C4 B7):** Validación de `21FE` dentro de `10C0`, longitud ISO-TP dinámica de 12 bits (`>= 29 B` en `21CB8001`), reutilización del transporte OBD vivo en **Leer FAP**, trazas `OBD_FAP` en grabación automática y visualización de valores crudos `22D5xx` en Ajustes. Las operaciones manuales OBD comprueban el estado de conducción antes de iniciarse y al ejecutar solicitudes pendientes. La lectura compartida conserva el control del transporte.
- **Autoconexión y `0101`/`0121`:** Reintento cada `15 s` durante 3 minutos (12 intentos, incluido `BLUETOOTH_UNAVAILABLE`) y después cada `60 s`. Lectura única multi-ECU de `0101`/`0121` y respaldo automático de `0142` a `ATRV`.
- **Autoarranque de grabación OBD:** El interruptor de inicio automático ahora arranca una sesión de diagnóstico **OBD** en vez de CAN (si hay adaptador configurado). El aviso `"Registro OBD Auto-Iniciado"` se retrasa 5 s y solo se muestra si esa misma sesión sigue activa en `RECORDING`.
- **Exportación y UX en Ajustes:** Exportación SAF fuera del hilo único de almacenamiento, aviso `polite` de accesibilidad en el detalle de sonda y caché de icono de dispositivo durante ráfagas BLE.
- **Lecturas y grabación FAP:** Se amplía la identificación del FAP del C4 y se protege la publicación de lecturas ante cambios de adaptador, reposo y ciclos de alimentación. La interpretación de valores específicos requiere validación en el vehículo.

### 🏎️ Classic OBD, Performance y efectos
- **Tacómetro amortiguado:** Física amortiguada crítica sin sobreoscilación, límite de `20 fps` (`50 ms`) en Classic minimal, reconstrucción selectiva de *shaders* y umbral `1f` consistente en `AngularTachoView`.
- **Menos *jank* en Classic minimal:** Tarjetas pre-mezcladas opacas, *glows* (`neon`/`thermal`/`metal`) desactivados en `minimal`, `RadioWaveView` opaco sin degradado cuando `!isThermalGlowEnabled` y sincronización con `postOnAnimationDelayed`. Classic, Card y Performance evitan actualizar elementos ocultos y recuperan los valores al mostrarlos. Se corrigió el recorte de la aguja sobre la velocidad digital.
- **Performance y efectos visuales:** La lectura FAP se limpia al pausar y se recupera al reanudar; Canvas aplica modo e intensidad juntos; los indicadores omiten el halo metálico en `WARM` y `HOT`; y la batería reutiliza `resolveBatteryVoltage()` (`0142` / `ATRV`). Las métricas de frames activan sus listeners bajo demanda y los liberan cuando dejan de ser necesarios.
- **Trabajo gráfico en segundo plano:** El vinilo, el ecualizador y los fondos reducen sus actualizaciones cuando Home queda oculto y recuperan su presentación al volver.
- **Diagnósticos y memoria en Home:** `FrameMetricsLogger` y `FrameStatsAccumulator` usan presupuestos según tasa de refresco y filtran etapas no finitas (`NaN`/`n/a`). `HomeMemoryOptimizer` reduce asignaciones y revalida procesos y acceso a notificaciones tras consultas lentas para evitar ventanas TOCTOU.
- **Classic compacto y recorte de imágenes:** Nueva superficie `ClassicMainSurface` que comparte cabecera en pantallas `< 420dp`, conectividad Classic sin redibujos GPS redundantes y recorte `CENTER_CROP` exacto en `ImageDecode` y vistas de perfil/fondo.

### 🎵 Música, radio y Spotify
- **Ecualizador de radio y fondo:** `ClassicMusicPanelLayout` coloca `radioWaveView` a la derecha del álbum sin recortes ni solapes; `RadioWaveView` pausa la captura con tamaño `0×0`; y el fondo dinámico en Classic es opaco (`alpha = 1f`) en radio y `0.72` en Spotify/apps de música.
- **Spotify y STR:** Protección frente a proxies OEM (`com.jancar.services`) y rearmado de auto-launch tras `ACC_OFF → ACC_ON`. Se estabiliza la recuperación de metadatos y del fondo al cambiar de canción o volver a Home.
- **Reproducción y recuperación:** `HomeVinylController` usa `postOnAnimationDelayed` con guardas de ciclo de vida; `HomeMusicBackdropController` comparte `lifecycleScope`; FFT omitida en silencio; y se eliminan reevaluaciones duplicadas de radio al salir de marcha atrás o despertar por ACC.
- **Cambios de fuente y carátulas:** Se refuerza la continuidad entre radio, Bluetooth y Spotify, la publicación de carátulas y la recuperación del fondo. Se ajustan la legibilidad, los controles y las animaciones del widget en Classic, Card y Performance.

### 📱 Cajón de aplicaciones y dock
- **Carga de iconos y caché:** Nuevo `DispatcherProvider.iconLoader` dedicado para no competir con telemetría/GPS; `AppIconCache` mide tamaño real en memoria (`allocationByteCount / 1024`), reescala iconos grandes y cachea fallos negativos para evitar IPC repetido. `AppRegistryManager` recupera fallos previos de registro y `JancarAppCatalog` cachea respaldos por escaneo sin usar lanzador en accesos directos CAN con `dataUri`.
- **Fluidez y estabilidad:** `launchMode="singleTop"` y `uiMode` en el manifest, estado de error con botón **Reintentar**, actualizaciones parciales de estilo (`PAYLOAD_STYLE`), `loadLabel` protegido, bloqueo de doble toque en `AppSelectionDialog` y ordenación alfabética española mediante `Collator`.
- **Accesibilidad:** Descripciones específicas en los 6 botones del dock inferior, rol `Button` y acción de pulsación larga anunciada en las celdas del cajón, título marcado como encabezado y mejoras de espaciado y barra de scroll.

### ⚙️ Ajustes, seguridad en marcha y accesibilidad
- **Seguridad:** Confirmación y guardia de conducción (`DrivingActionGuard`) en instalación OTA y botón **Salir**; aviso explícito cuando el estado de conducción es desconocido (`UNKNOWN`); y botón de depuración `btnPreviewPhoneCard` visible solo en `BuildConfig.DEBUG`. Se refuerza la recuperación de sesiones y de actualizaciones incompletas.
- **Ciclo de vida y fugas:** `FLAG_KEEP_SCREEN_ON` aplicado al volver a Ajustes (`onResume()`); cierre de diálogos y liberación de listeners en GPS, imágenes (sin ciclo `WeakHashMap` ni retención de `wallpaperMutex`), Tweaks de Android (`unbind()`) y popups de música.
- **Wi-Fi y GPS:** Cabecera Wi-Fi compactada para dar espacio a la lista de redes, emparejamiento de red activa por BSSID con respaldo por SSID único, refresco sin `startScan()` en `NETWORK_STATE_CHANGED_ACTION` y detección de ubicación/permiso desactivado en Android 9; teclado en GPS con `adjustPan|stateHidden` y `flagNoExtractUi`, pistas (`hint`), `labelFor` y normalización de coma decimal (`,` → `.`).
- **OTA y clima:** Parseo único del catálogo beta OTA, validación estricta de `versionCode`, protección de pares sustitutos UTF-16 en notas y actualización de progreso sin redibujar toda la ficha. `WeatherManager` agrupa ráfagas GPS de 1 Hz por ciclo de encendido y mantiene la edad monotónica de caché.
- **Avanzado y apariencia:** Estado de telemetría actualizado al combinar `health`, CAN, CarService y MCU; muestreador de recursos persistido con `by lazy` y lectura real de `_SC_CLK_TCK`; polling automático de tema activo solo en modo `auto`; contraste ON/OFF mejorado en `SwitchCompat` y `SeekBar`; avatar de Perfil adaptado al tema Claro/Oscuro; etiquetas de accesibilidad en los 6 interruptores de Movimiento; y fila *Launcher principal* alineada en horizontal en *Permisos del sistema*.
- **Freeform sin barra superior (Waze, Android 9):** Nuevo servicio de accesibilidad opcional `FreeformCaptionCollapseService` («BlackBird Freeform») con acceso directo y estado real en *Ajustes → Pantalla y GPS* (`Ocultar barra superior de Waze`). Sin root ni Shizuku, desplaza el arranque `16 px` a la derecha y realiza un único ajuste táctil de borde izquierdo usando la diferencia de ancho (evitando el offset `-40 px` de `surfaceInsets` en Android 9) para colapsar `android:id/caption` a `GONE` y recuperar los `42 px` reales del mapa.

### 🏠 Home, transiciones y hardware Jancar
- **Transiciones de pantalla:** Home conserva el vinilo, el fondo y los indicadores al abrir Ajustes, Aplicaciones o apps externas, pausando la presentación al quedar cubierto y recuperándola al volver. Ajustes usa ventana opaca.
- **Observadores y tareas periódicas:** Observadores síncronos migrados de `collectLatest` a `collect`; `HomePeriodicTasksController` usa un único `launchWhileAwake()` sensible a `powerAwake`/`powerRevision`; y `ClassicSpeedometerView` omite movimientos subpíxel.
- **LEDs físicos (Jancar AC8257):** `ThemeManager.updatePhysicalButtonsColor()` escribe directamente `global_ledlight` en `content://com.jancar.settings.provider/settings` (modo `MANUAL = 2`, con `insert` + `update` si falta la fila para notificar al servicio OEM), ahora aislado en su propio carril `DispatcherProvider.oemSettingsIpc` con `Channel(Channel.CONFLATED)` para no bloquear `JancarSystemClient` ni telemetría.
- **Endurecimiento de infraestructura, Spotify y UI:** Validación TLS `CertPathBuilder("PKIX")` con filtrado de anclas vigentes para reloj AC8257 y `serverAuth` estricto en hoja; `AppErrorLog` y `LeakTraceStore` con `fsync`/borrado de parciales y poda segura ante saltos de reloj a 2018; `FileUtils` con `CancellationSignal`, guarda de symlinks y cierre de streams fuera de `storage`; `JancarMcuEventMonitor` con lectura segura de `extras` y truncado acotado a 32 caracteres sin asignaciones intermedias; `SpotifyAccountRepository` con cooldown de `RATE_LIMITED` bajo `refresh.withLock` y `commitReplacing`/`commitRefresh` separados; `SpotifyLoopbackCallbackServer` tolerante a STR y lectura O(n) de cabeceras; `LauncherBackgrounds.trimCache()` en `onTrimMemory()`/`onLowMemory()`; `HomePhoneCardController.onPause()` con `lastState` como única fuente de verdad; y `AppSelectionDialog` unificado sobre `LauncherDialogBuilder(transparentWindow = true)` (eliminando `AppSelectionDialogLifecycle` y `AppSelectionDialogStyler`).
- **Memoria, Spotify/ZLink y retorno a Home:** `Spotify` (`com.spotify.music` y `com.spotify.lite`) y `ZLink` quedan siempre protegidos frente al optimizador de memoria aunque cambie la fuente a radio sin notificaciones; la limpieza activa se cancela en `onPause()`, `ACC_OFF` y `detach()`; y en Android 14+ se devuelve `LOCAL_ONLY` sin consultar ni detener apps de terceros. `BlackBirdApplication.onTrimMemory()`/`onLowMemory()` unifican el vaciado de cachés de iconos y carátulas; `SpotifyArtworkLoader` evita rellenar la caché tras un `trimMemory()` en vuelo; y al volver de Spotify o ZLink se conservan los colores cacheados de la canción liberando el fondo grande en `TRIM_MEMORY_UI_HIDDEN`.
- **Radares, GPS y `SafeRouteView`:** `RadarCanonicalizer` respeta `ClockSanity` (evitando que relojes AC8257 de 2018 o futuros borren radares válidos) y aplica el techo de 2.000 registros con deduplicación entre zonas; `RadarCacheStore` rechaza UTF-8 malformado para no desplazar el backup válido y acota sobre la marcha la decodificación de títulos (`<= 256` caracteres); `HomeTelemetryCoordinator` mantiene vivo el vencimiento del mapa bajo GPS impreciso continuo; `MapManager.expireLocation()` y el filtro de precisión protegen el overlay; `RadarRelevancePolicy` detecta radares a `0 m` en rumbo sur; `RadarRuntimeController` conserva `queryAnchor` tras `ACC_OFF` y evita degradar `READY / NETWORK` a `STALE_CACHE` a los 5 km; y `SafeRouteView` escala sus textos de estado sin truncarlos en modo compacto. Se refuerza la recuperación de GPS y clima tras el reposo y se valida la vigencia de los datos ante cambios de reloj.
- **Notificaciones de navegación y despertar STR:** `NotificationReceiver` garantiza la resincronización tras despertar (`onPowerChanged(true)` y `ACTION_SCREEN_ON`), protege `registerScreenOnReceiver()`, preserva la ventana de gracia de 15 s si el propietario activo sigue malformado e invalida `inventoryReady` solo cuando falla la lectura. Se recuperan los callbacks cuando cambia el servicio tras el reposo.
- **Llamadas y servicios Jancar:** Se corrigen la presentación de llamadas Bluetooth y el retorno a Home. Se refuerza la recuperación de los clientes OEM tras cambios de estado.
- **Arranque en frío:** La creación de clientes de clima se difiere hasta que se necesitan. Las mediciones en emulador todavía no demuestran una reducción del tiempo total de arranque.

---

## 🛠️ Detalles técnicos

<details>
<summary>Ver implementación y límites</summary>

### 🔌 OBD2, diagnóstico y exportación
- **Parseo CAN `ATH1` y sondas C4:** `ObdCanReply` centraliza la coincidencia de cabecera (`ATS0`/espaciado), filtro de eco y rechazo *fail-closed* ante estados fatales del adaptador. `ObdDtc` y `C4EolysProbe` (`ATSH6C1`, `ATCRA601`, `ATCAF1`, `ATCFC1`) reutilizan este núcleo; `ObdDtcStatus.UNVALIDATED` conserva la referencia parcial sin marcarla como válida ni consultar `17FF00`.
- **Exportación SAF:** `SettingsObdExportController` pasa de `DispatcherProvider.storage` (1 hilo) a `DispatcherProvider.io` con `withTimeout(10_000L)`, evitando que un USB/SD lento bloquee perfiles, wallpapers o caché.
- **Caché de iconos OBD:** `SettingsObdController` rastrea `deviceIconState` por dirección y limpia el mapa en `bind()`/`refreshTheme()` para evitar recargar drawables y forzar `requestLayout()` en cada ráfaga BLE.

### ⚙️ Ajustes, ciclo de vida y accesibilidad
- **Contratos existentes preservados:** Se mantienen sin cambios `switchObdEnabled` (olvida adaptador al apagar), `SettingsHierarchyStyler` (`height == 1 || width == 1`), `SettingsOperationalNoticesController` (`alpha = 0.55f` sin avisos) y `tab_user_profile.xml` (`64dp`) para respetar sus pruebas de contrato vigentes.
- **Diagnósticos y `PerfProbe`:** `sampleInFlight` con orden estricto de locks (`sessionLock -> closeLock`), `WeakReference<Window>` y guarda `DESTROYED` en `attachFrames()`, `Locale.US` en informes, parser de `/proc/stat` sin `Regex` en `CpuThreadSampler` y `@Volatile var failure` en `PerformanceRuntimeJournal`. Se acotan las operaciones de almacenamiento y se protege la recuperación de registros cuando una exportación USB se bloquea.

### 📱 Cajón de apps y verificación
- **Concurrencia de iconos:** `DispatcherProvider.iconLoader` (`Dispatchers.IO.limitedParallelism(2)`) aísla las cargas de `PackageManager` y decodificación de bitmaps respecto a `DispatcherProvider.telemetry`.
- **Verificación:** Compilación debug correcta y 3.813 pruebas unitarias aprobadas. Se ejecutaron pruebas instrumentadas seleccionadas de música y Home en Android 9.
- **Pendiente en hardware real:** Validación del FAP y las transiciones ACC/STR en radio Android 9 física (`1024×600` / `800×480 hdpi`, PowerVR GE8300, `fontScale=1.3`, contraste al sol, ACC/audio real y ELM327/BLE en coche).

</details>
