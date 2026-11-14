versionCode: 60

# BlackBird Launcher v3.8.0 — Pre-release (Beta)

> [!NOTE]
> **Canal Beta.** Entrega preliminar de la serie **v3.8.0**. Consolida la fiabilidad ante ciclos de reposo profundo de la MCU, el actualizador OTA autónomo fuera de línea, la estandarización ergonómica de diálogos HMI, la telemetría robusta en rendimiento y el aislamiento atómico de perfiles y fondos.
>
> Validada con **3.020 pruebas unitarias (0 fallos)**. Las **49 pruebas instrumentadas en Android 9 (API 28)** sobre autorradio real corresponden a la validación anterior; los cambios STR y de radio OEM de esta auditoría requieren comprobación física.

---

## 🚀 Novedades y Mejoras (Changelog)

### 🔄 Actualizador OTA y Sistema
- **Robustez eMMC:** Reserva de 128 MiB libres proyectados tras descargar el APK, comprobada antes de escribir metadatos o iniciar HTTP y de nuevo si se reinicia desde cero. Es una comprobación puntual: otros procesos pueden consumir espacio después.
- **Recuperación:** HTTP 416 reinicia una sola vez sin Range; errores transitorios como HTTP 503 conservan el parcial. El descriptor del parcial ejecuta `sync()` también ante cancelación o fallo de E/S antes de cerrarse.
- **Safety OTA:** Diálogo, generación del intent del instalador y avisos emergentes requieren velocidad reciente exactamente de 0 km/h; se revalida tras verificar el APK y al entregar el aviso en Main. Se conservan las notificaciones pasivas de progreso.
- **Caché:** La comprobación automática limpia APKs ya instalados; la verificación rechaza y elimina APKs inválidos sin perder parciales recuperables. La poda de APKs antiguos conserva parciales y metadatos válidos.
- **Feat:** Preparación y descarga automática en segundo plano tras el arranque (`switchPrepareUpdates`) con notificaciones persistentes de progreso y aviso al completar.
- **Feat:** Reanudación offline por cabecera HTTP Range y restauración atómica en pausa tras cortes de contacto o arranques en garajes sin cobertura.
- **Safety:** Verificación obligatoria de vehículo detenido (`DrivingActionGuard`) y ciclo de vida de actividad (`RESUMED`) antes de abrir el instalador del APK.
- **Fix:** Persistencia anticipada con `fsync` de metadatos (`<sha256>.json`) en memoria eMMC antes de solicitar bytes del APK.
- **Fix / Robustez:** En recuperación de descargas interrumpidas tras reinicio o corte de contacto, `OtaUpdater` prioriza los bytes parciales ya descargados sobre metadatos vacíos o sin bytes de versiones más recientes. La promoción atómica de `.part` a `.apk` se protege contra fallos de `syncDirectory`: si el sincronizado de directorio falla, el APK previo permanece intacto en disco y un reintento posterior reutiliza el archivo ya movido sin corromper el instalador.
- **Fix:** Inmunidad ante fallos de E/S transitorios en metadatos, reteniendo archivos parciales (`.part`) y evitando limpiezas prematuras de caché.
- **Feat / HMI:** Formateador nativo de notas de versión (`OtaNotesFormatter`) que traduce la descripción de GitHub Releases a texto enriquecido (`Spanned`) eliminando caracteres Markdown crudos (`#`, `---`, `**`, `> [!NOTE]`), limpiando metadatos (`versionCode:`) y aplicando viñetas, negritas, cursivas y cabeceras legibles en pantalla.

### ⚡ Energía MCU, Reposo y Multimedia
- **Fix:** Los saltos de emisora OEM se descartan durante ACC_OFF y si la revisión de potencia cambia antes del fallback; la conversión de carátulas fallida se memoriza para evitar repetir trabajo y presión de memoria en cada publicación.
- **Fix (auditoría STR/Animaciones):** ACC_OFF cancela y restaura inmediatamente el barrido de agujas de bienvenida, oculta las ondas de radio y silencia los gradientes y ecualizadores animados para mantener un consumo estricto de 0 FPS en reposo.
- **Fix (auditoría STR):** ACC_OFF detiene watchdog y receptores de telemetría, polling ICar y multimedia/radio, sensores GPS/fusión y sesiones de diagnóstico OBD. Al despertar se revalidan los binders; CAN/ICar conservan un listener sano y System restablece su binding sin adelantar el arranque diferido.
- **Fix:** Los registros ICar completados se conservan individualmente: una suspensión durante el registro reanuda solo los pendientes. Las revisiones de potencia descartan resultados anteriores al reposo y las reconexiones pendientes quedan canceladas.
- **Límite OEM:** Un IPC síncrono ya iniciado puede terminar durante ACC_OFF. No se inventan transacciones de desregistro sin contrato verificado: los listeners CAN/ICar se silencian en reposo y conservan su identidad si el binder sigue vivo.
- **Fix:** Aislamiento transaccional por revisión de potencia (`powerRevision`), eliminando reanudaciones y reproducciones fantasma al encender el vehículo.
- **Fix:** Supresión estricta de reanudación y audio en segundo plano durante llamadas Bluetooth activas (`isCallActive`), bloqueando tanto apps multimedia como la continuidad de la radio OEM.
- **Fix:** Pausa automática de reproductores de streaming al sintonizar la radio analógica OEM, erradicando fuentes de audio simultáneas.
- **Fix:** Transacciones Binder de radio OEM protegidas contra llamadas durante la suspensión del sistema.
- **Fix:** Desactivación de saltos temporales (`soportaSeek = false`) en la barra de progreso para emisoras de radio y streams sin duración finita.
- **Fix:** Cancelación preventiva de reanudación automática al abrir el cajón de aplicaciones desde el dock o al cambiar manualmente de reproductor musical.
- **Fix:** Borrado inmediato de metadatos de llamada y reproducción al desconectar o apagar el Bluetooth Jancar.
- **Fix:** Sincronización atómica de la siguiente pista (`txtNextTrack`) con validación estricta de `queueId`.
- **HMI:** Mejora ergonómica de la tarjeta musical bajo luz solar: tipografías ampliadas (canción a 22 sp, artista a 16 sp) y viñeta central adaptada al perfil de tarjeta (`vignetteCenterStop`).
- **HMI:** Optimización táctil del explorador de Spotify: filas a 64 dp, carátulas a 48×48 dp, botón contextual "Abrir Spotify" ante errores de recuperación y soporte para cola y carátulas de álbum en pistas.
- **Feat:** Servidor loopback local moderno para autenticación OAuth de Spotify con paleta oscura, confirmación visual y retorno asistido.
- **Visual:** Viñeta perimetral ovalada al 47% de opacidad para fundir suavemente la carátula con la superficie sin cortes rectangulares duros.
- **Fix:** Desacoplamiento estricto entre el fondo global del salpicadero y la paleta de carátula musical. Cuando el usuario selecciona «Tema», el fondo de la pantalla principal conserva la paleta del tema sin ser sobrescrito por la reproducción musical, manteniendo el degradado dinámico de la carátula en el contenedor del reproductor en los tres diseños (Classic, Card y Performance).
- **Fix (HMI / Accesibilidad):** Los saltos temporales accesibles consecutivos en la barra de progreso musical (`HomeMusicProgressController`) toman como referencia la posición renderizada en tiempo real (`accessiblePosition`) en lugar del estado asíncrono no confirmado. Se incorpora un job de auto-confirmación (`SEEK_CONFIRM_TIMEOUT_MS = 2.500 ms`) que restaura limpiamente la posición real reportada si el reproductor demora la emisión del callback, eliminando saltos visuales desincronizados.
- **Fix (Spotify):** Distinción de estado `playAccepted` en la biblioteca de Spotify (`HomeSpotifyLibraryModel`); si el comando de reproducción fue aceptado (`204`) pero la lectura inmediata posterior de confirmación de estado falla por red transitoria, se muestra un aviso explícito al usuario en vez de marcar erróneamente el envío como fallido. La resolución del nombre de la playlist activa se desacopla para no bloquear la paginación ni los controles de la biblioteca ante demoras de red.
- **Fix / Arquitectura (Carátulas y Multimedia):** Ciclo de vida y asentamiento de carátula centralizado en `AlbumArtProcessor.sessionArtwork(...)`. Erradica condiciones de carrera donde fallos en URIs remotas dejaban trabajos asíncronos pendientes; libera inmediatamente metadatos antiguos (`albumArtMetadata`) al asentar resultado y elimina riesgo de colisiones de identidad en bitmaps reciclados (`WeakReference`) comprobando identidad estricta de objeto. Reduce `MusicManager.kt` a 981 líneas (límite < 1.000 líneas).
- **Perf (UI / Animaciones sin asignación):** Eliminación completa de asignaciones de listeners e interpoladores en cada frame durante barridos y actualizaciones continuas de telemetría en `AngularTachoView`, `CircularGaugeView`, `ClassicSpeedometerView` y `MiniEqualizerView`.
- **HMI / Arquitectura (Tipografía):** Centralización de fuentes y cachés en `UiTypography`, eliminando búsquedas repetidas en assets o reflexión y garantizando consistencia tipográfica en todo el salpicadero.

### 🏎️ Salpicadero de Rendimiento y Telemetría
- **Fix (auditoría):** Caducidad de velocidad y frescura de la media de consumo con reloj monotónico; el reloj civil queda limitado a la fecha del historial persistido. Regresión de salto NTP de +2 horas cubierta sin modificar el formato guardado.
- **Safety:** La velocidad visible vence a los 1.501 ms sin muestras y permite respaldo GPS; la publicación se agrupa en ventanas de 40 ms (máximo 25 emisiones/s). Los temporizadores permanecen separados del dispatcher de IPC para que una llamada OEM bloqueada no retrase la caducidad.
- **Fix:** Un STR breve, incluso con Home detenido, invalida las muestras anteriores y rechaza callbacks tardíos. La recuperación pasiva CAN reutiliza el mismo listener por generación de conexión.
- **HMI:** Botón dedicado de reinicio de viaje parcial (`btnResetTripPerf`) con altura táctil mínima de 48 dp y diálogo modal de confirmación anti-toques en marcha.
- **Feat:** Soporte dinámico de unidades imperiales (`DIST · mi`, `MEDIA · mph`) sin alterar los totales acumulados internamente en kilómetros.
- **HMI:** Tipografía de unidades ampliada a 12 sp para lectura clara de un vistazo en pantallas de 1024×600.
- **Safety:** Pausa inmediata de la integración del ordenador de viaje ante cortes de contacto (`!powerAwake`) y descarte de intervalos residuales previos al reposo.
- **Safety / Fix:** El barrido de agujas de bienvenida (`HomeNeedleSweepController`) exige velocidad confirmada exactamente en 0 km/h; lecturas desconocidas o desconectadas (`null` o `-1`) bloquean el barrido para impedir activaciones accidentales con el vehículo en marcha.
- **Perf:** Escalonamiento térmico en instrumentación (`CircularGaugeView` y tacómetro) con cadencias de 30 FPS en normal, 20 FPS en `WARM` y 0 FPS en reposo/pausa.
- **Fix:** Expiración desacoplada de temperatura exterior CAN si el sensor deja de emitir, conmutando al proveedor meteorológico de respaldo sin alterar velocímetro ni RPM.
- **Perf / STR:** Desacople del renderizado del ordenador de viaje (`renderTrip`) respecto al bucle de telemetría a 20 Hz, cachés sucias (*dirty checks*) en velocidad (`Performance`/`Card`) y lecturas de consumo/autonomía a 1 Hz (`Classic`), pausa inmediata de relojes del salpicadero al pasar a `ACC_OFF` respetando `hostResumed`, limpieza de *listeners* y marquesinas en `HomeCruisePanelController.unbind()`, y guarda de `LayoutParams` sin relayout redundante en `HomeGraphicsQualityStyler`.

### 🔌 Conectividad y hardware OBD2
- **Fix:** BLE retira el estado de conexión al cerrar antes del trabajo Binder serializado y descarta callbacks que no pertenecen a la característica/GATT vigente. SPP conserva la cancelación del socket y las escrituras seguras durante el cierre.
- Classic SPP comparte un plazo de 10 segundos entre la conexión segura y un único fallback inseguro ante rechazo de E/S. El transporte limita las escrituras a 5 segundos y las lecturas a 10, con plazos de consulta más cortos en el sondeo. La cancelación cierra el socket para interrumpir el bloqueo. El desbloqueo depende del firmware Bluetooth de la radio.
- BLE limita las escrituras a 20 bytes, descarta colas al cerrar, retira la suscripción local RX y desconecta antes de liberar GATT. El cierre espera el callback hasta 1 segundo de tiempo activo de Main. Un callback tardío de Android 9 vuelve a liberar el cliente sin abrir otra conexión. [Código de BluetoothGatt en Android 9](https://raw.githubusercontent.com/aosp-mirror/platform_frameworks_base/android-9.0.0_r1/core/java/android/bluetooth/BluetoothGatt.java)
- El diagnóstico inicializa el adaptador con `ATZ` → `ATE0` → `ATL0` → `ATH0` → `ATSP0`. En Ajustes, lee el voltaje del adaptador e intenta una consulta puntual de los PID Mode 01 admitidos por la ECU. Cada intercambio admite hasta 4 KiB y la consulta inicial de capacidades dispone de 8 segundos. Ajustes muestra los resultados parciales y la sesión se cierra al terminar. [Ficha de ELM327](https://www.elmelectronics.com/wp-content/uploads/2017/01/ELM327DS.pdf)
- ACC_OFF cancela la operación de Ajustes. La revisión de potencia también invalida una conexión que siga en cola tras un ciclo rápido de apagado y encendido. La integración de telemetría por Torque se conserva.
- Los patrones de SPP y BLE se contrastaron con los hallazgos estáticos de Car Scanner. Los plazos y la secuencia de BL son decisiones de esta implementación y requieren validación en la radio y el adaptador reales. [Informe de ingeniería inversa](reverse_engineering/carscanner_obd_connection_findings_2026-10-27.md)
- Auditoría OBD del 2026-11-06 con `testDebugUnitTest`. **BUILD SUCCESSFUL, 2.914 pruebas, 0 fallos, 0 errores, 0 omitidas.** Los tres archivos de transporte y sondeo quedan bajo 250 líneas.
- **Feat / Fix:** Ampliación del catálogo GATT BLE para adaptadores vGate iCar Pro BLE 4.0 / VLINK con servicios primarios `18F0` (`2AF0`/`2AF1`) y `FF12` (`FF14`/`FF15`). La selección exige obligatoriamente la presencia del descriptor de notificación CCCD (`0x2902`) antes de vincular la característica RX, previniendo suscripciones fallidas.
- **Fix:** Sincronización y visibilidad estricta entre hilos para la característica de notificaciones BLE en `BleObdTransport`. `onCharacteristicChanged` valida bajo bloqueo la referencia activa frente al UUID recibido, descartando de forma limpia notificaciones de características no suscritas o callbacks tardíos tras el cierre del transporte.
- **Perf / Robustez:** Decodificación de PIDs soportados optimizada mediante máscara de bits en una sola pasada (`supportedPidMask`), parser hexadecimal sin asignación de objetos temporales (`parseHexLine`), aislamiento estricto de timeout de escritura hacia el adaptador (`SEND_TIMEOUT`) vs timeout de respuesta de la ECU, serialización de sesiones concurrentes con `Mutex` y cierre asíncrono ordenado de clientes GATT (`awaitClosed`).
- **Fix (OBD Classic SPP):** Rastreo atómico de operaciones pendientes sobre sockets Bluetooth (`pendingSocketOperations`). `awaitClosed()` y la cancelación asíncrona esperan de forma ordenada a que la creación del socket y el cierre del socket rechazado finalicen por completo antes de notificar la culminación del cierre, evitando carreras de punteros o sockets huérfanos tras fallos de conexión.

### 🗺️ Sensores, GPS y Navegación
- **Fix:** La inicialización del mapa espera a ACC_ON y Home reconcilia la pausa tras un ciclo rápido de potencia. Los radares visibles se recalculan tras 250 m de desplazamiento y conservan la posición más reciente para las actualizaciones del catálogo.
- **Mapas — cadencia:** El ticker del marcador usa un único callback cancelable en Main, conservando 20 FPS normales y 5 FPS en modo calmado, inferiores a los límites de 30/20 FPS. Ya no recibe callbacks a la frecuencia de pantalla para descartar después la mayoría. Se conserva el arco corto 355°→5°, con regresión explícita.
- **Mapas — STR:** ACC_OFF pausa el mapa sin esperar a `Activity.onPause`; el despertar solo reanuda una vista visible y una actividad RESUMED, fuera de marcha atrás. La limpieza de sensores continúa aunque falle el SDK del mapa. Se conserva la pausa existente al abrir otra actividad y la liberación best-effort de la superficie.
- **Mapas — Perf / Caché:** Eliminación de copias de `Bundle` OEM GNSS en `LocationFusionAdapter` antes de la predicción a 10 Hz, reemplazo de copias `Location` por coordenadas primitivas en `MapRadarOverlayCoordinator`, ejecución directa en `Main` en `RadarOverlayManager` sin salto de corrutina cuando ya se está en el hilo principal, supresión de asignaciones temporales en `NavigationNotificationTextParser` y `RadarOverlayManager.animarRadarCercano`, y limpieza de lecturas/escrituras redundantes en `RadarCacheStore` y `MapStartupPhaseEmitter`.
- **GPS en túneles:** SEARCHING/sin satélites no crea un anclaje ni modifica el último rumbo o posición fiables. La precisión de 150 m conserva HOLD; WEAK mantiene su mezcla acotada y la predicción conserva su límite de 12 segundos. Fallback y limpieza de superficie ya cumplían y no requieren otra capa.
- **Clima — red móvil:** Presupuesto monotónico de fallos de 15/30/60 minutos, con jitter de hasta 60 s y máximo de una hora, sin bucles autónomos de reintento. La ausencia de red anunciada por NetworkCapabilities bloquea HTTP; cambios de ubicación y peticiones forzadas no saltan el backoff.
- **Clima — STR y caché:** ACC_OFF o una nueva revisión de potencia cancela el Call activo. Se comprueba además la revisión antes de publicar, geocodificar y persistir, evitando respuestas que se adelanten al observador. Caché de 24 horas conservada como último dato, GPS monótono con umbral de 10 km y resultados de ciudad obsoletos descartados; modelos y JSON sin cambios.
- **Auditorías B+C, 2026-11-05:** `testDebugUnitTest compileDebugAndroidTestKotlin` — BUILD SUCCESSFUL; **2.898 pruebas, 0 fallos, 0 errores, 0 omitidas**. Cámara permanece en 502 líneas; marcador pasa de 401 a 410. Desviación de tamaño: WeatherManager pasa de 423 líneas reales a 466 para concentrar conectividad, backoff y guardas de energía, sin fragmentarlo en capas vacías ni añadir dependencias. Grafo AST actualizado.
- **Pendiente en hardware:** El proyecto usa Google Maps MapView, no MapLibre. Las pruebas JVM y la compilación instrumentada no verifican liberación nativa de GL, temperatura/GPU ni ciclos físicos STR y red móvil.
- **Fix:** Diagnóstico granular de causas de indisponibilidad GPS (`DISABLED`, `PERMISSION_REQUIRED`, `PROVIDERS_DISABLED`, `UNAVAILABLE`) en lugar del genérico "Sin fix".
- **HMI:** Denominación clara de fuentes meteorológicas para conducción (`Vehículo`, `Último dato` y `Tiempo`) y supresión de acrónimos de desarrollo.
- **Fix:** Admisión monótona de muestras GPS en `WeatherManager` mediante reloj de tiempo real y descarte de lecturas desordenadas en movimiento.
- **Fix:** Cálculo de plausibilidad de saltos GPS basado en el delta de muestras satelitales en lugar de los ticks del planificador.
- **Perf:** Streaming acotado a 4 MB y parseo plano sin recursión con `JsonReader` en consultas de radares Overpass para evitar saturación de RAM.

### ⚙️ Ajustes y Gestión de Perfiles
- **Feat:** Restablecimiento atómico a fondo por defecto (`restoreDefaultWallpaper`) con asignación de cadenas vacías `""` para suprimir herencias globales legadas.
- **Refactor:** Desacoplamiento modular de la pestaña de fondos desde `SettingsThemeController` hacia `SettingsImageController`, reduciendo dependencias de 8 a 5.
- **Feat:** Selector de aplicaciones con estados de carga (`Cargando apps…`), reintento ante errores de consulta y preservación de la selección previa intacta.
- **Feat:** Resumen dinámico del orden de inicio automático de apps (`txtAutoStartSummary`) en la pestaña de automatización.
- **Fix:** Detección de denegación permanente de permisos en tiempo de ejecución con redirección asistida a los ajustes del sistema.
- **Fix:** Watchdog de 10 segundos en escaneo Wi-Fi y botón de 64 dp para abrir la configuración nativa de Android si no hay respuesta del sistema.
- **Fix:** Restauración limpia del selector de perfiles (`MainActivity`) ante fallos de persistencia en disco (`IOException`), cancelando animadores activos y la puerta de transición (`ProfileLaunchGate`) antes de renderizar nombres reales, fotos, fecha, tema y barras de sistema (`renderVisibleSelector()`). La cuenta atrás muestra el nombre visible del perfil.
- **Refactor / STR (`MainActivity`, `AdminActivity` y Ajustes):** Consolidación de micro-*wrappers* en `ui/main/profile/` (`MainProfileLaunchController`, `MainProfilePhotoController`), desvinculación de vista antes de reciclar bitmaps en caché, gating de `AnimatedGradientView` con `MotionSettingsManager` y pausa en `onPause`/`onStop` dentro de `AdminActivity`. En Ajustes, se elimina la lectura de disco en hilo principal al mostrar avatares o fondos, se conserva el icono de usuario si la foto falta o está corrupta, y la invalidación de caché de wallpaper tras un reseteo (`SettingsResetController`) se ejecuta exclusivamente en `Main`.
- **Fix:** Purga garantizada de fondos y avatares huérfanos inspeccionando físicamente `filesDir` tras fallos en reseteos previos.
- **Fix:** Aislamiento de exportaciones diagnósticas SAF en ejecutor dedicado de 2 hilos con timeout de 10 s para evitar bloqueos del despachador de disco.
- **Fix:** La exportación USB de CAN y rendimiento verifica la longitud mediante el descriptor si el proveedor SAF omite el tamaño. Informa de la carpeta elegida tras verificar la copia. Los fallos de retención o limpieza del checkpoint conservan el destino confirmado. Si se interrumpe una copia nueva, se intenta retirar el archivo parcial y se conserva el original local. La recuperación CAN reconoce los marcadores por el tipo de evento para que el nombre del destino no altere el estado de la sesión.
- **Fix:** Exportación directa de trazas de diagnóstico OBD a la carpeta configurada en almacenamiento externo/USB (ej. `canPerf`), homologando el destino con los registros CAN y de rendimiento. Se capturan excepciones de E/S con aviso visual al usuario y fallback asistido mediante selector SAF (`DrivingActionGuard`) si el destino no está disponible.
- **Fix:** Las exportaciones CAN/SAF y MediaStore verifican la copia antes de reemplazar el destino y conservan el original ante fallos de escritura o limpieza.
- **Fix (Diagnóstico CAN):** Mecanismo de fijación en memoria (*pinned files*) en `DiagnosticLogStorage` (`allocatePinned`/`withPinnedSource`/`deleteUnlessPinned`). Los archivos de registro activos, instantáneas de autoguardado en curso y sesiones en proceso de exportación se anclan para impedir que podas concurrentes (`pruneOldLogs`/`pruneAuxiliaryLogs`) o limpiezas de capacidad eliminen archivos mientras el logger aún está escribiendo o emitiendo datos a SAF/USB.

### 🛡️ Ergonomía HMI y Calidad del Código
- **HMI:** Extracción de curvas cinemáticas en `UiMotionInterpolators` con interpolador automotriz inercial `PathInterpolator(0.2f, 0f, 0f, 1f)` en tacómetro y velocímetro, y `Decelerate` en micro-interacciones táctiles.
- **Perf:** Delegación a capas aceleradas por hardware (`withLayer()`) en las animaciones de escala y traslación del dock, selector de perfiles y pestañas de ajustes.
- **Perf:** Eliminación completa del bucle de animación de respiración de perfiles en `MainActivity` y sus suscripciones a eventos de potencia y térmicos, liberando el hilo principal en reposo. Reducción de las animaciones de entrada y selección de perfiles a un presupuesto automotriz ágil de 160–240 ms.
- **Safety:** Normalización de rotación de rumbo por arco corto (*shortest-arc interpolation*) en el velocímetro clásico, erradicando giros de 350° al cruzar el norte.
- **A11y:** Respeto estricto al estado de animaciones del sistema (`ValueAnimator.areAnimatorsEnabled()`), aplicando fijación directa de valores (*snap*) sin ciclos de CPU residuales en componentes del salpicadero y en la píldora de selección del menú lateral (`SettingsSidebarController`).
- **Safety / Fix:** El temporizador de retorno a Inicio (`HomeAutoLaunchController`) exige confirmación positiva mediante acceso de uso (`unchanged == true`) de que la app lanzada sigue en primer plano. Sin permiso o ante un cambio de app, el retorno automático se cancela para no interrumpir al usuario mientras conduce.
- **Refactor (Ciclo de Vida Inicio):** Desacoplamiento de la gestión de la caché de preferencias en `HomeStartupTasks` durante la reanudación (`beginResumePreferences`/`endResumePreferences`), e independización de la destrucción de `HomeActivity` (`homeDestroyPrepared`) para garantizar la liberación de controladores aunque el dashboard se retire previamente. En reanudaciones diferidas (ej. marcha atrás activa), `HomeResumeCoordinator.cancelPartialResume` cancela de forma segura la reanudación parcial de multimedia y carátulas.
- **HMI:** Estandarización de todos los diálogos del launcher con `LauncherDialogBuilder` (cabecera unificada, ancho al 88% y bordes redondeados).
- **HMI:** Espaciado simétrico de 12 dp en la cuadrícula del Salpicadero Clásico y acabado carbón mate antirreflejos tintado al 4% en modo estilizado.
- **Perf:** Purga de la capa estática de bitmaps en `CircularGaugeView` (`staticLayer`), delegando el renderizado directo al motor HWUI de Android y ahorrando memoria en el heap gráfico.
- **Perf:** Eliminación del bucle de animación de gradiente en el diálogo de selección de apps para ahorrar ciclos de CPU y RAM.
- **Fix:** Inmunidad contra fugas de `Activity` en `AppIconCache` normalizando preventivamente a `applicationContext` antes de encolar decodificaciones asíncronas de iconos.
- **Fix:** Sincronización horaria multizona automática en `HomeClockFormatter.snapshot` ante cambios de huso o sincronización GPS sin recrear actividad.
- **Fix:** Refresco dinámico de colores de tema en la tarjeta de teléfono (`phoneAnimatedBackground`) sin reiniciar animaciones de llamada activa.
- **Security:** Extracción del identificador de cliente de Spotify desde el código fuente hacia `local.properties` con inyección desacoplada mediante `BuildConfig`.
- **Refactor:** Simplificación de identificadores de arranque en `AutoLaunchBootGuard` y `BootSessionPolicy` y optimización genérica del parser de caché de radares (`RadarCacheStore`).
- **Clean:** Purga de componentes legados (`AboutFragment.kt`, `fragment_about.xml`, `bg_toggle_selected.xml`, `ic_spotify_folder.xml`) y constantes por defecto en desuso de `Prefs.Default`.

---

## 🧪 Validación y Pruebas

- **Auditoría v3.8.0 (2026-11-13):** `./gradlew testDebugUnitTest --offline --console=plain` — **BUILD SUCCESSFUL; 3.005 pruebas, 0 fallos, 0 errores, 0 omitidas.**
- **49 pruebas instrumentadas sin fallos en Android 9 (API 28, Radio C4), de la validación previa; no repetidas en esta auditoría.**
- Regresiones nuevas con tiempo virtual y fixtures API 28: caducidad exacta, jitter acotado, salto NTP, STR breve con Home detenido, callbacks tardíos, binder muerto, identidad del listener y registro interrumpido. RED observado antes de corregir y suite completa GREEN al cerrar.
- APIs públicas, formato persistido y políticas `boot_id` conservados; sin dependencias nuevas. El crecimiento de los propietarios existentes incorpora pausa, cancelación y revalidación sin introducir otra capa; todos los ficheros de producción modificados quedan por debajo de 1.000 líneas.
- `graphify update .` completado mediante AST, sin coste de API. El extractor mantiene avisos de extracción parcial en 17 ficheros ajenos a los cambios de producción; no son errores de compilación de Kotlin.
- Cobertura de regresión completa en reposo MCU, recuperación OTA, sincronización horaria, diálogos modales y aislamiento de perfiles.
