versionCode: 57

# BlackBird Launcher v3.7.7 — Pre-release (Beta)

> [!NOTE]
> **Canal Beta.** Novedades visuales en música y temas, junto con una nueva ronda de **estabilidad térmica y fiabilidad en el coche**: menos consumo de CPU y GPU, menos tráfico hacia los servicios del vehículo y mayor resistencia a cortes de contacto. Optimizada para el SoC MediaTek AC8257 con refrigeración pasiva.
>
> Validada con **2.699 pruebas unitarias, de contrato e integración (0 fallos)** y verificada en Android 9 (API 28) sobre autorradio real.

---

## ✨ Novedades

### 🎧 Explorador visual de Spotify
- **Biblioteca en cuadrícula** de playlists (2 columnas) con carátulas en alta resolución, cacheadas en memoria y en flash.
- **Vista detalle** con portada, título, descripción, botón de reproducir la playlist completa y lista de canciones con duración.
- **Pestaña Cola** y controles pensados para el salpicadero: filas de 64 dp, mejor contraste y geometría adaptada a pantallas compactas (800×480).

### 🎛️ Paneles musicales más grandes y fluidos
- **Clásico:** carátula más grande (112–124 dp) sin huecos verticales y línea de tiempo centrada.
- **Card:** el panel aprovecha todo el ancho del widget y oculta la fila de artista cuando está vacía.
- **Botonera ampliada:** Play/Pause de 64 dp (72 dp en pantallas grandes) y Anterior/Siguiente/Shuffle/Repeat de 52 dp.
- **Carátulas fuera del hilo de interfaz:** la conversión y escalado de portadas se traslada a un hilo de fondo (`Dispatchers.IO`), eliminando los tirones y bloqueos de 15–50 ms al cambiar de canción.
- **Entrega instantánea de metadatos:** título, artista y estado de reproducción aparecen de inmediato en pantalla sin esperar al procesamiento gráfico del bitmap.
- **Fondos de carátula acelerados por GPU:** sustitución del costoso desenfoque de software en CPU por máscaras nativas de degradado perimetral (`LinearGradient`), eliminando alocaciones de arrays de píxeles y blindando el contraste ($\ge 4.5:1$) incluso con carátulas blancas.
- **Degradado a 0 FPS en reposo:** el fondo dinámico de degradado se congela por completo a 0 FPS cuando la música está en pausa o el widget no está visible en pantalla, y coordina sus fotogramas mediante `ViewFrameScheduler` a un máximo estricto de 30 FPS en reproducción.

### 🎨 Temas sin parpadeo
- **Cambio de tema o de modo Claro/Oscuro en caliente**, con fundido de 300 ms y sin recrear la pantalla de Ajustes (adiós a los destellos blancos).
- **Selector de temas visuales centrado:** las tarjetas de muestra de temas (*Claro, Oscuro, Cristal celeste, Atardecer rosa...*) ahora alinean simétricamente texto e icono de confirmación (`Gravity.CENTER`), logrando una botonera equilibrada y de toque seguro.
- **54 previsualizaciones** de salpicaderos (3 salpicaderos × 9 temas × 2 estilos) con un peso total de 656 KB, ahora regeneradas directamente en JVM con Robolectric NATIVE graphics (`build/outputs/dashboard-previews/`).
- **Selector de Estilo Visual (Normal / Estilizado)**, que sustituye al antiguo ajuste "Calidad gráfica" y se aplica al instante. El estilo estilizado evoluciona a un **acabado mate antirreflejos**, con bordes finos de 1 dp (`#30FFFFFF`), fondos oscuros con tinte sutil (3 % de color de acento) y supresión automática de brillos neón/metal en manómetros para conducción nocturna limpia.
- **Modo oscuro independiente por perfil:** el cambio de un conductor ya no afecta al modo automático del otro.
- **Wi-Fi con tema al vuelo:** la lista de redes Wi-Fi actualiza sus colores en caliente sin parpadeos ni necesidad de forzar un reescaneo al cambiar de tema.

### 🚗 Salpicadero Clásico optimizado para pantallas compactas
- **Objetivos táctiles de 64 dp:** botones de subir/bajar volumen, barra de volumen y botones del dock vertical ampliados a un mínimo de 64 dp de área táctil efectiva para conducción segura.
- **Geometría a prueba de recortes (800×480):** desplazamiento suave con `ScrollView` nativo para las acciones secundarias del dock, manteniendo Navegación, Ajustes y Aplicaciones anclados de forma fija.
- **Tarjeta de volumen modular:** extracción a layout dedicado (`layout_classic_volume_card.xml`), reduciendo la complejidad del layout principal (`activity_home.xml` baja de 999 a 921 líneas).
- **Legibilidad y escalado accesible:** la velocidad digital se consolida como elemento principal ($\ge 2\times$ el tamaño del texto secundario), escalando limpiamente con `scaledDensity` sin desbordar el dial en 800×480 ni 1024×600.
- **Compás de alto contraste ($\ge 4.5:1$):** etiquetas de rumbo y marcador Norte en blanco opaco de máxima visibilidad en los 9 temas y ambos estilos (Normal y Estilizado), con campo de visión dinámico para evitar colisiones con la velocidad.
- **Protección de lectura digital:** recorte dinámico de la aguja analógica (`clipOutRect`) para garantizar que nunca tape los dígitos de velocidad ni las unidades al barrer el dial.
- **Presupuesto térmico unificado a 30 FPS:** velocímetro y compás coordinan todas sus solicitudes de redibujado bajo un único programador (`ViewFrameScheduler`), garantizando $\le 30$ FPS en funcionamiento normal, $\le 20$ FPS en `WARM` y entrega inmediata sin animaciones en `HOT`.
- **Alineación ergonómica y visual de consumo (Instantáneo y Media):** reestructuración de la celda de combustible en `activity_home.xml`, eliminando el salto de línea y la unidad independiente inferior en instantáneo, integrando la unidad `L/100 km` en la misma línea del valor en instantáneo y media (`— L/100 km`, `≈ 6.5 L/100 km`, `5.8 L/100 km`), con la misma simetría y legibilidad que la autonomía (`— km`).
- **Auto-escalado tipográfico sin desbordamientos:** adopción de `autoSizeTextType="uniform"` (14sp a 24sp) con tipografía `@font/inter` e `includeFontPadding="false"` en las 3 filas, garantizando que lecturas de consumo no se trunquen ni desborden en pantallas de 1024×600 ni 800×480.
- **Persistencia desacoplada de consumo medio:** nuevo acumulador `AverageConsumptionHistory` que muestrea tramos en movimiento con señal GPS, registra medias reportadas o calculadas y mantiene el último consumo medio conocido entre viajes.

### ⏱️ Retorno automático tras el autoarranque
- **Pastilla flotante de cuenta atrás** al terminar la secuencia de apps (Spotify o Navegación), configurable a 30 s, 60 s o nunca.
- Puedes pulsar **"Quedarme"** para cancelarla o volver a Home de inmediato.

### 🔌 Integración nativa de diagnóstico OBD-II
- **Pestaña dedicada en Ajustes > Conexiones**: escaneo, vinculación y gestión de adaptadores ELM327 Bluetooth SPP (`tab_connections_obd.xml`), con lista de dispositivos en tiempo real e iconos dedicados (`obd_w.png` y `obd_b.png`).
- **Integración con telemetría de vehículo y PID logger**: sincronización con `LauncherDiagnostics`, volcado defensivo de PIDs de Torque y sensores a USB y control de cuota en `CanBusDiagnosticLogger`.
- **Control de ciclo de vida seguro**: gestión de permisos Bluetooth en tiempo de ejecución, exportación segura de trazas mediante Storage Access Framework, desconexión limpia al apagar el contacto y políticas de advertencia en inicio (`HomeStartupHealthController`).

### 🛠️ Estandarización y ergonomía en Ajustes
- **Blindaje del Sidebar para salpicaderos de 480 dp:** menú central con desplazamiento vertical suave (`NestedScrollView`) manteniendo el botón de regreso (`btnVolverSettings`, 64 dp) y el título anclados fijamente en pantalla, impidiendo que las opciones inferiores o la acción de volver queden recortadas en pantallas de 800×480 dp o con aumentos en la escala de fuente.
- **Píldora animada en el mismo marco relativo:** la píldora de selección (`sidebarSelectionPill`) se desplaza junto con el contenedor scrolleable del menú, garantizando interpolaciones fluidas y alineación perfecta al seleccionar pestañas.
- **Contraste de navegación restaurado (anti-reflejos):** supresión de la doble atenuación en botones inactivos (`INACTIVE_ALPHA = 1f`), permitiendo que el color `#BBFFFFFF` asegure contrastes nítidos (7.6:1 en temas claros y 10.4:1 en oscuros) legibles bajo luz solar directa.
- **Acciones principales estandarizadas a 64 dp:** elevación canónica en los botones de cambio y gestión de perfiles (`tab_user_profile.xml`) y en las acciones de búsqueda y descarga de actualizaciones del sistema (`tab_general_update.xml`), blindados por contratos unitarios.
- **Jerarquía visual canónica en las 14 pestañas:** adopción uniforme de `Text.BL.Settings.PageTitle` para encabezados y `Text.BL.Settings.Help` para textos de soporte, garantizando tipografía `@font/inter`, espaciados homogéneos y eliminación de saltos visuales en toda la configuración.
- **Resolución asíncrona de Radio OEM:** desacople del escaneo de `PackageManager` ejecutado en segundo plano (`DispatcherProvider.storage`) y gestionado mediante corrutinas cooperativas (`Job`) ligadas al ciclo de vida de la pestaña, eliminando bloqueos de renderizado en la interfaz principal.
- **Cero textos fijos (100 % localizados):** extracción de más de 100 cadenas a `strings.xml`, abarcando todas las sub-pestañas de sección (`section_tab_*`), opciones de fondo dinámico de música (`settings_music_bg_*`) y efectos de salpicadero (`settings_effects_*`), unificando la voz y estilo del sistema.
- **Accesibilidad e interacción táctil en switches:** vinculación semántica explícita (`TextView` con `labelFor` apuntando al switch correspondiente) en `switchAutoLaunchApps`, `switchThermalWatchdog`, `switchNeonGlow`, `switchMetalGlow` y `switchThermalGlow`, eliminando asociaciones invertidas o circulares en lectores de pantalla.
- **Desacople arquitectónico de pestañas en Settings:** `SettingsTabHostController` adopta un `Context` temático nativo sin requerir un wrapper de `Activity`, eliminando dependencias artificiales y garantizando pruebas de integración e instrumentación limpias.
- **Selectores LED accesibles con tacto de 48 dp:** ampliación del área táctil para conducción segura, con etiquetas descriptivas para accesibilidad (`contentDescription`), borde de contraste y valores numéricos RGB en tiempo real.
- **Selectores de apps contextualizados:** diálogos de asignación con títulos específicos por función (*App de navegación, App de teléfono, App de búsqueda, Primera/Segunda app de inicio*) en lugar del anterior diálogo genérico, con tipografía `@font/inter` uniforme.
- **Selector de fondo de pantalla sin saltos:** área táctil expandida a toda la tarjeta (`cardWallpaperCustom`) y control de selección con `applyChoiceCardState`, evitando movimientos parásitos de layout (*layout shifts*).
- **Cajón de aplicaciones y pantalla de administración canónicas:** estandarización de `activity_apps.xml` (botón de cierre a 64 dp, tipografía `@font/inter` en títulos y celdas de cuadrícula) y `activity_admin.xml` (acciones táctiles a 64 dp y strings localizados).



---

## 🌡️ Rendimiento y térmica

- **Tope de 30 FPS** en velocímetro, tacómetro, manómetros y degradados. El velocímetro clásico se adapta a la temperatura: 30 FPS normal, 20 FPS en `WARM` y sin animaciones en `HOT`, siempre con velocidad y rumbo al instante.
- **Fondo estático** en el salpicadero principal; los shaders dinámicos quedan para el widget musical activo.
- **Vinilo a 20 FPS**, parado cuando el launcher no está visible y respetando el ajuste de animaciones ambientales.
- **Reposo real:** el predictor de posición se detiene con el coche parado, la radio inactiva ya no se sondea y la música no programa temporizadores sin reproducción.
- **Menos tráfico con el servicio del vehículo:** metadatos estáticos cada 60 s, consultas de conectividad y GPS unificadas y animación de radares a 10 FPS (-66 % de transacciones hacia Google Maps).
- **Ajustes más ligeros:** la pestaña Avanzado infla 109 vistas en vez de 412 (-73 %), y GPS, Wi-Fi y diagnóstico ya no bloquean la interfaz.
- **Volumen multimedia en segundo plano:** el control de volumen del salpicadero Clásico (barra y botones) y sus eventos de sistema se procesan en un hilo de trabajo dedicado (`home-volume`), eliminando llamadas IPC/Binder síncronas a `AudioManager` en el hilo de interfaz y evitando tirones durante el arrastre.
- **Cancelación reactiva inmediata:** la optimización de memoria en segundo plano, el muestreo de diagnósticos (CPU y PSS) y la comprobación de iconos de estado se cancelan al instante al cambiar de pantalla o pestaña, abortando consultas intermedias sin consumir batería ni procesador.
- **Concurrencia acotada por dominio (anti-starvation):** `DispatcherProvider` introduce pools de ejecución estrictamente acotados (`limitedParallelism`) para almacenamiento flash (1 hilo), cálculo y compresión (2 hilos), carátulas (1 hilo), red (2 hilos) y telemetría de vehículo (2 hilos), evitando que ráfagas de trabajo en segundo plano saturen los 4 núcleos del SoC y compitan con los 30 FPS del salpicadero y Maps.
- **Tacómetro y manómetros de Performance acoplados al ciclo de vida:** la aguja del tacómetro y los 8 indicadores analógicos auxiliares (`CircularGaugeView`) detienen por completo su dibujado y calibración (0 FPS) al pausar o destruir la pantalla (`pause` / `destroy`), reanudándose de forma sincronizada al volver a primer plano (`resume`).
- **Pausa inmediata de sensores y mapa en `onPause`:** `HomeActivity.onPause()` invoca `pauseSensorsAndMap()`, liberando de inmediato el rastreo GNSS, la brújula y el renderizado OpenGL sin demorarse hasta la detención completa de la ventana (`onStop`).
- **Aislamiento de almacenamiento en importación de imágenes:** `FileUtils.guardarImagenLocal` procesa las lecturas de ContentProviders sobre `IsolatedBlockingCallExecutor` dedicado (`ImageImport`, 2 hilos), empleando `CancellationSignal` y cierre atómico de `InputStream` ante cancelaciones o timeouts, impidiendo que proveedores externos lentos o bloqueados secuestren el pool de almacenamiento flash.

## 🗺️ Mapas y navegación

- **Marcador a 20 Hz y cámara a 4 Hz**, para aliviar el motor OpenGL de Google Maps.
- **Retargeting continuo del marcador sin recrear el animador:** interpolación fluida en tiempo delta que actualiza el destino sin cancelar ni re-instanciar el `ValueAnimator` en cada tick, reduciendo drásticamente la carga sobre el Choreographer y el hilo de interfaz.
- **Marcador sin saltos** al llegar un GPS nuevo durante una animación, porque ahora parte de la posición realmente dibujada.
- **Cámara estable:** ignora micro-giros de rumbo.
- **GPS más limpio:** se descartan los fixes repetidos, no monotónicos o de más de 15 s.
- **Reposo real del marcador en parado:** si las coordenadas y rumbo coinciden con lo ya dibujado, se cancela el animador y no se programan frames innecesarios a la cámara, ahorrando ciclos de CPU en semáforos y detenciones.
- **Cero re-renderizados OpenGL redundantes:** deduplicación estricta de estilos en Google Maps; si el tema visual o modo noche no cambian el estilo resuelto, se evita invocar a la GPU y re-parsear las capas de calles.
- **Diagnóstico y Play Services en segundo plano:** la inspección de entorno y Google Play Services se procesa en hilos IO fuera del hilo principal, eliminando micro-congelamientos de la interfaz durante el arranque de Home.
- **Idempotencia en el ciclo de vida del mapa:** control estricto de estados iniciados y reanudados en MapView, blindando la superficie gráfica frente a transiciones rápidas de pantalla.
- **Arranque a prueba de fallos:** si Google Maps falla al iniciar (Play Services, memoria), el launcher cambia a la vista de respaldo sin colgarse.
- **Caché de radares segura ante accesos simultáneos:** sincronización global en flash que evita que instancias paralelas o transiciones de salpicadero corrompan el archivo de radares.
- **Brújula y rumbo honestos en Clásico:** modelo de rumbo nullable (`Float?`); sin señal GPS o sin rumbo de marcha se ocultan la cinta y el puntero cenital, cancelando animaciones innecesarias y suprimiendo el falso Norte a 0°.
- **Validez de señal GPS en Clásico:** propagación estricta de caducidad; si el fix está inactivo o desfasado (`STALE`), la fila de conectividad oculta metros y satélites obsoletos sin mostrar un fix excelente engañoso.
- **Protección contra saltos de velocidad por desplazamiento tras cortes de señal:** `MapPositionController` limita estrictamente el intervalo admisible para inferir velocidad entre posiciones consecutivas a un máximo de 5 segundos (`MAX_INFERENCE_INTERVAL_MS`), e invalida el acumulador histórico al pausar o reanudar el mapa, evitando que un salto de posición tras recuperar cobertura en un túnel infle la velocidad o alargue indebidamente la animación del marcador.
- **Admisión atómica de fixes GPS sin desincronización:** `LauncherEventBus.updateGps` adopta un bucle de comparación y reemplazo atómico (`compareAndSet`) que valida rigurosamente la monotonicidad temporal de cada muestra, garantizando que callbacks rezagados u obsoletos no lleguen al mapa ni desencadenen consultas desfasadas al servicio meteorológico.
- **Filtro estricto de límites de velocidad en radares:** `RadarRepository` valida que las etiquetas de velocidad máxima sean números finitos y positivos dentro de rangos métricos admisibles, descartando valores espurios (`NaN`, `Infinity`, números negativos o límites ficticios) para preservar la integridad visual de las alertas.
- **Caducidad programada de frescura en radares:** `HomeTelemetryCoordinator` programa automáticamente la invalidación de la posición del radar (`scheduleRadarPositionExpiry`) según la vida útil restante del último fix GPS aceptado (`MAX_FIX_AGE_MS - edad`), revocando de inmediato la frescura (`radarPositionFresh = false`) si cesa la señal o al detener los sensores en `stopSensors()`.

## 🎵 Música

- **Salto temporal verificado:** si el reproductor rechaza el `seekTo`, la barra no avanza de forma falsa.
- **Cargador seguro de carátulas para sesiones externas (`SessionArtworkLoader`):** resolución asíncrona fuera del hilo de interfaz con política estricta de URIs (`SessionArtworkUriPolicy`), admitiendo content providers locales seguros y CDNs oficiales de Spotify con cancelación cooperativa.
- **Reenganche de sesiones** con reproductores lentos (3 reintentos) y remuestreo de metadatos al recuperar la conexión.
- **USB local OEM** como fuente propia, sin colisionar con Spotify ni otros reproductores.
- **Fondos y carátulas con protección de memoria** y paleta de acento estable al volver al launcher.
- **Liberación inmediata de carátulas canceladas:** reciclado garantizado de bitmaps decodificados en memoria nativa si la coroutine de carga se cancela antes de pintarse en pantalla.
- **Gestos de progreso musical robustos y multitáctiles:** delegación del filtro geométrico directamente a `PillProgressView.dispatchTouchEvent` en `ACTION_DOWN`, asegurando que levantar el dedo en el centro del dial o fuera del track perimetral complete o cancele limpiamente el seek sin congelar el progreso. Cualquier toque secundario (`ACTION_POINTER_DOWN`) cancela de inmediato el arrastre impidiendo saltos accidentales de posición.
- **Desacople limpio del controlador de progreso:** `HomeMusicProgressController` desacopla la dependencia de transporte recibiendo únicamente la función `seekTo`, simplificando la arquitectura y permitiendo pruebas de comportamiento directas sin mocks pesados.
- **Cancelación de paleta residual entre canciones:** `HomeAlbumArtController` cancela de forma inmediata los trabajos de extracción de color pendientes (`visualEffectsController.cancelPalette()`) al detectar un cambio de pista, garantizando que carátulas lentas en decodificarse no sobreescriban los colores de la canción entrante.
- **Retención acotada del vinilo tras pausa:** `HomeVinylController` calcula el límite temporal de deceleración de forma fija (`lastSpinUp + END_HOLD_MS`), evitando que sucesivos fotogramas de estado en pausa prolonguen el giro residual indefinidamente.
- **Fidelidad geométrica en esquinas de carátula:** `AndroidHomeVinylCard` preserva y restaura el radio de curvatura nativo definido en el layout al conmutar entre el modo vinilo y el modo rectangular, eliminando desajustes visuales fijos a 24 dp.
- **Accesibilidad y localización exhaustiva en controles musicales:** vinculación de descripciones de voz dinámicas en el botón Play/Pause (`music_play` / `music_pause`) y cadenas localizadas en los salpicaderos Clásico, Card y Performance para carátula, posición de reproducción, app y fuente de audio.

## 🚗 Telemetría y fiabilidad

- **Temperaturas bajo cero** correctas (hasta -45 °C) y **giros de volante a la izquierda** registrados.
- **Cambio de fuente de telemetría en caliente** (Auto, AutoAI, iCar, Torque) sin arrastrar métricas de la fuente anterior.
- **Servicios OEM más robustos:** los callbacks tardíos o "zombi" tras una caída del servicio ya no alteran el estado del coche, el Bluetooth ni la radio.
- **Climatización PSA Raise:** soporte de los valores `LO` / `HI`. En cajas manuales desaparecen la marcha 'P' y el consumo `0.0` fantasmas.
- **Cortes de contacto:** escritura física a flash en preferencias, perfil activo e imágenes, con reversión automática si falla.
- **OTA reanudable y a prueba de cortes:** si el `.part` ya está completo, se verifica (SHA-256 y firma, compatible con Android 9) y se instala sin volver a descargar.
- **eMMC protegida:** poda automática de volcados tras exportaciones verificadas y control de cuota en los logs CAN.
- **Restablecer ajustes seguro:** borra fotos de perfil y fondos huérfanos sin riesgo de tocar archivos ajenos.
- **Seguridad en marcha:** el cambio de perfil queda bloqueado con el vehículo en movimiento.
- **Frescura de velocidad en crucero constante:** desacoplamiento del guard de seguridad (`DrivingActionSignals`) del dirty-check visual de interfaz; la velocidad constante en autopista ya no expira tras 5 segundos ni desbloquea ajustes o diálogos de riesgo en marcha.
- **Expiración inmediata de velocidad ante silencio CAN:** temporizador estricto a 1.500 ms que invalida la lectura digital si se interrumpe la comunicación, eliminando retenciones artificiales de hasta 10 segundos.
- **Protección contra callbacks zombie en Binder:** invalidación por tokens de generación en clientes Jancar nativos y externos, rechazando transacciones asíncronas rezagadas de conexiones cerradas antes de mutar el estado o marcar la conexión como activa.
- **Recuperación automática de suscripción CAN:** gestión unificada de errores en `linkToDeath` que programa reintentos exponenciales automáticos ante caídas o fallos de registro del Binder del vehículo.
- **Validación numérica en broadcasts CAN:** filtrado de valores negativos y no finitos antes de truncar a entero, evitando que ruidos de señal (-0.5 km/h) simulen un vehículo detenido.
- **Suspensión profunda y control de energía MCU:** monitorización generacional de eventos de reposo (`Deep Sleep` / `Acc Off`) que pausa de forma coordinada el autoarranque y el ciclo de vida de conexión.
- **Fotos de perfil protegidas:** cancelación inmediata y reciclado de bitmaps de avatar al cambiar de perfil o cerrar la vista, evitando fugas en memoria nativa.
- **Acotación física y admisión estricta en telemetría Torque OBD:** `TorqueTelemetryParser` valida que el tamaño de los paquetes no exceda los 128 elementos y que los valores se encuentren dentro de los rangos estándar de codificación Mode 01 (RPM 0–16.383, velocidad y MAP 0–255, temperaturas -40 a 215 °C, carga y acelerador 0–100 %, tensión 0–65 V), admitiendo el 0 como dato válido y descartando lecturas no finitas o fuera de rango.
- **Desacople de candidatos no confirmados de combustible en Torque:** se suspende la admisión de los hashes experimentales `ff125a` y `ff125c` como consumo instantáneo y medio hasta confirmar contractualmente su escala y unidad física en hardware, delegando el consumo instantáneo de forma pura en los contratos probados de PSA Raise.
- **Aislamiento de relojes de señal por variable OBD:** actualización granular de las marcas de tiempo (`lastObdSignalTimes`, `lastObdSpeedEventMs`, `lastObdRpmEventMs`) ante cada muestra válida recibida, manteniendo la frescura de conexión sin forzar emisiones redundantes de cambio de estado en la interfaz cuando los valores numéricos se mantienen constantes.
- **Ciclo de prueba de diagnóstico OBD finito:** la verificación de enlace en Ajustes > Conexiones (`ObdProbe`) finaliza y cierra de forma ordenada el transporte Bluetooth tras identificar el comando `ATI`, suprimiendo el bucle de lectura bloqueante indefinido posterior.
- **Supresión de alertas falsas de Torque en el arranque y diagnósticos:** `LauncherDiagnostics` y `HomeStartupHealthController` condicionan las advertencias de ausencia o desconexión de Torque exclusivamente a perfiles donde la fuente de telemetría configurada sea explícitamente `torque`, evitando avisos erróneos cuando se utiliza el bus CAN nativo u OBD independiente.
- **Sincronización instantánea de avatar al volver a Home:** `HomeStartupTasks.onResume` re-renderiza explícitamente el avatar del perfil activo en el dock (`profileSwitchController.renderAvatar`), reflejando al vuelo cualquier cambio de fotografía realizado en Ajustes o Administración sin necesidad de recrear la Activity.
- **Preservación de exportación actual ante cuotas SAF y MediaStore:** `DiagnosticLogStorage` protege por identificador único (`preserveId`) el volcado recién generado contra la poda por cuota, evitando que fechas de modificación en 0 generadas por proveedores de almacenamiento del sistema borren el archivo actual.
- **Poda defensiva de trazas ante fallos de exportación:** `DiagnosticLogStorage.pruneAuxiliaryLogs` limpia y poda volcados auxiliares (`diagnostic_` y `oem_logcat_`) incluso si la exportación a almacenamiento externo falla, protegiendo la memoria flash eMMC interna del dispositivo.
- **Protección contra carreras en restablecimiento de fábrica:** `SettingsResetController` espera de forma cooperativa la cancelación de cualquier tarea activa de importación de fondos (`settingsImageController.cancelWallpaperImport()`) antes de borrar los ajustes del perfil, evitando que un fondo en tránsito reaparezca tras el reseteo.
- **Tolerancia a fallos en selector de apps y buscador:** `HomeAppFallbackController` captura `ActivityNotFoundException` y `SecurityException` al abrir URLs de contingencia, informando al conductor mediante `AlertUtils` en lugar de detener la aplicación si el sistema carece de navegador web instalado.

---

## 🛠️ Correcciones destacadas

- Parpadeo del color de acento al volver al launcher.
- Eventos de volante con valor negativo descartados y temperaturas bajo cero mostradas como desconocidas.
- Marcha 'P' y consumo `0.0` simulados en PSA Raise manual.
- Saltos erráticos de la barra de progreso al soltar sobre una pista ya terminada.
- Clics en la pista o lista equivocada en Spotify por reutilización de vistas.
- Lecturas de clima obsoletas mostradas como válidas tras recorrer más de 10 km.
- Descargas OTA completas perdidas tras un corte de alimentación.
- Congelamientos de la interfaz al restablecer ajustes, guardar perfiles en Administración o consultar GPS y Wi-Fi.
- Estado de vistas corrupto al recrear la actividad entre salpicaderos Classic, Card y Performance.
- Fugas de memoria en diálogos de selección de apps y carátulas USB.
- Pastilla de regreso mostrada sobre una app externa si la secuencia de arranque se interrumpe.
- Bloqueos momentáneos de la interfaz al deslizar la barra de volumen o recibir cambios de audio en el salpicadero Clásico.
- Desincronización de colores en la lista de redes Wi-Fi tras cambiar de tema sin recrear la Activity.
- Posible corrupción del archivo de caché de radares por accesos simultáneos en disco.
- Fuga de bitmaps en memoria nativa al cancelarse la carga de carátulas de álbumes.
- Tareas en segundo plano de diagnóstico y optimización de memoria continuando tras abandonar la pantalla.
- Fuga de bitmaps en memoria nativa o entrega tardía de fotos de perfil al cancelar la carga del avatar.
- Bloqueo momentáneo del hilo principal durante el arranque de Home al consultar Google Play Services y la red para Maps.
- Carga y re-renderizado redundante de estilos vectoriales en Google Maps ante cambios de tema sin variación efectiva.
- Animadores de interpolación ejecutándose innecesariamente sobre el marcador del mapa con el coche detenido.
- Inestabilidad en la superficie OpenGL de Google Maps por llamadas redundantes de ciclo de vida (`onResume` / `onStart`).
- Doble pulsación o lanzamiento tardío en segundo plano al pulsar la acción de mapas en Ajustes.
- Falso Norte a 0° dibujado en el salpicadero Clásico al arrancar o perder el rumbo de marcha.
- Fila de conectividad GPS en Clásico mostrando calidad «Excelente» y satélites tras caducar el fix de ubicación.
- Recorte o inaccesibilidad de botones en el dock vertical de Clásico en pantallas compactas de 800×480.
- Botones de Ajustes y de volumen por debajo de los 64 dp mínimos recomendados para salpicaderos de automóvil.
- Contraste insuficiente en el marcador Norte y marcas de rumbo del dial Clásico en temas claros y estilo estilizado.
- Falta de respuesta tipográfica a la escala de fuente de accesibilidad (`fontScale`) en el Canvas del velocímetro.
- Aguja analógica superponiéndose y ocultando la lectura numérica digital de velocidad y unidades.
- Solicitudes concurrentes de dibujado de aguja y compás que desbordaban el límite térmico conjunto de 30 FPS.
- Estado huérfano redundante de porcentaje de volumen en memoria.
- Bloqueos síncronos de la interfaz (15–50 ms) al cambiar de pista causados por la decodificación y escalado de carátulas en el hilo principal.
- Instanciación redundante de bitmaps nativos en Binder ante consultas repetidas de metadatos.
- Carga innecesaria de CPU y alocaciones masivas de arrays de píxeles por el algoritmo de desenfoque de carátulas por software.
- Solicitud de fotogramas al Choreographer en el fondo de degradado con música en pausa o widget oculto.
- Simulación de velocidad ficticia de 240 km/h durante el barrido inicial con el vehículo en marcha o marcha atrás engranada.
- Lectura de velocidad cayendo a «--» al finalizar el barrido inicial si no coincidía con una nueva emisión CAN inmediata.
- Pérdida de la app destino de retorno en el autoarranque al no disponer de permisos de acceso de uso (Usage Access).
- Lanzamiento automático de apps interrumpiendo el diálogo inicial de permisos o el asistente de bienvenida.
- Caducidad de la señal de frescura de velocidad en `DrivingActionGuard` durante conducción sostenida a velocidad constante, que permitía desbloquear acciones restringidas al combinarse con lecturas GPS a cero.
- Retención indebida de la lectura digital de velocidad durante 10 segundos tras cesar la emisión del bus CAN.
- Callbacks asíncronos rezagados de conexiones Binder anteriores reactivando el estado a `connected = true` y publicando datos obsoletos con marcas de tiempo actuales.
- Fallo silencioso y pérdida definitiva de reconexión tras una excepción `RemoteException` al registrar `linkToDeath` en el Binder CAN.
- Valores float espurios o de ruido en broadcasts (ej. -0.5 km/h) truncados a 0 e interpretados erróneamente como vehículo detenido.
- Autoarranque de aplicaciones continuando en segundo plano durante el apagado de contacto o estados de suspensión profunda de la MCU.
- Ícono temático de Spotify desincronizado con el tema visual activo del launcher al cambiar de tema en Ajustes o volver a Home.
- Barra de progreso musical en estilo Anillo bloqueando los toques a los botones Play/Pause, Anterior y Siguiente en el salpicadero Clásico, y fallo de seek al tocar el anillo perimetral.
- Congelamiento del avance musical al iniciar el arrastre en el anillo de progreso y soltar en el centro del dial o fuera del track perimetral.
- Salto errático de seek por herencia involuntaria de posición en interacciones multitáctiles sobre el anillo de progreso.
- Relación `android:labelFor` invertida en interruptores de Ajustes (`switchNeonGlow`, `switchMetalGlow`, `switchThermalGlow`, `switchAutoLaunchApps`, `switchThermalWatchdog`).
- Posible carrera de publicación asíncrona de ajustes de Radio OEM al cambiar rápidamente de pestaña o destruir la pantalla.
- Fragilidad en pruebas instrumentadas de auditoría de Ajustes por uso de stubs de Activity no adjuntos al WindowManager.
- Desalineación visual en el salpicadero Clásico donde `L/100 km` aparecía comprimido en una fila separada debajo de la raya en el consumo instantáneo, mientras la media contenía la unidad en la etiqueta del título.
- Posible bloqueo de workers de `Dispatchers.IO` por llamadas síncronas de decodificación y geocodificación de clima en equipos con latencias altas en Binder.
- Bloqueo o cuelgue del loader de carátulas de sesiones externas ante ContentProviders lentos o no responsivos, aislado ahora mediante pool dedicado con timeout cooperativo.
- Truncado y redondeo indebido en lecturas de temperatura exterior en `WeatherResponseParser`.
- Cálculo errático de rumbo GPS (`GpsBearing`) y saltos de ángulo en el compás del velocímetro.
- Salto abrupto de velocidad calculada y duración excesiva de animación en el marcador de Google Maps tras recobrar cobertura GPS tras un corte prolongado.
- Callbacks GPS antiguos o desfasados actualizando la posición en Google Maps o consultando el clima tras haberse recibido ya un fix más reciente.
- Etiquetas erróneas o no finitas en nodos de radares (`maxspeed` con NaN, Infinity o valores negativos) generando avisos con límites de velocidad inventados.
- Advertencia «Torque Pro no instalado» o «Torque sin datos» mostrada erróneamente en el arranque o en diagnósticos teniendo seleccionada otra fuente de telemetría.
- Bloqueo del puerto de comunicación en Ajustes > Conexiones durante la prueba de adaptadores ELM327 Bluetooth por lectura indefinida tras la identificación.
- Aguja del tacómetro en el salpicadero Performance continuando su animación en segundo plano con la actividad en pausa.
- Valores espurios o arrays asimétricos de PIDs de Torque mutando el estado de telemetría o alterando las marcas de frescura del vehículo.
- Bloqueo del hilo de almacenamiento flash al cancelar la importación de imágenes desde proveedores de contenido lentos o colgados.
- Persistencia errónea de posición fresca en radares tras una pérdida súbita de señal GPS.
- Paleta de colores de la canción anterior sobreescribiendo la nueva portada tras una transición rápida de pista.
- Deceleración del vinilo posponiéndose indefinidamente ante sucesivos fotogramas en pausa.
- Pérdida del radio de esquinas original de la tarjeta de carátula al alternar el modo vinilo.
- Texto de accesibilidad estático o en inglés en los controles musicales de Classic, Card y Performance.
- Avatar del perfil activo no actualizándose en el salpicadero tras cambiar de foto en Ajustes hasta recrear la pantalla.
- Borrado accidental de volcados recién exportados en SAF o MediaStore cuando el proveedor del sistema informa fecha de modificación a 0.
- Acumulación descontrolada de archivos de diagnóstico en almacenamiento interno cuando fallan las exportaciones a USB o descargas.
- Animaciones de calibración o redibujado de agujas en los manómetros de Performance continuando en segundo plano.
- Sondeo de sensores GPS continuando durante `onPause()` de Home en ventanas flotantes o multi-pantalla.
- Carrera de persistencia al restablecer ajustes donde un fondo de pantalla en proceso de copia resucitaba tras el reseteo.
- Cierre abrupto (*crash*) en Home al pulsar un acceso directo con URL externa sin tener un navegador web compatible instalado.

---

## 🧪 Validación

- **2.699 pruebas superadas (0 fallos, 0 errores, 0 omitidas).**
- Compilación limpia de la app debug y del APK de pruebas.
- Pruebas instrumentadas en Android 9 (API 28) sobre autorradio real: ciclo de vida completo de `HomeActivity` en los tres salpicaderos, recuperación OTA, persistencia de perfiles, temas y previsualizaciones.

---

## ⚠️ Límites de esta versión

- El techo de renderizado es **30 FPS** en instrumentación y **20 FPS** en el vinilo, por diseño y para proteger el procesador.
- La verificación de `seekTo` depende de que el reproductor implemente bien `MediaSession`; si ignora la orden sin error, el launcher respeta el estado informado.
- La predicción por dead-reckoning se detiene con velocidad cero. En túneles o parkings se mantiene la última posición fiable hasta recibir señal o pulsos de ruedas.
- La poda de logs aplica tras exportaciones verificadas; las sesiones CAN en curso conservan su cuota protegida.
- La exactitud del consumo instantáneo en el cuadro Clásico sigue pendiente de validación empírica en carretera.

---

## 🚘 Pruebas recomendadas en la radio

1. **Navegación activa:** con Google Maps en marcha, comprobar que el marcador avanza suave y la cámara sigue sin tirones.
2. **Parada en semáforo:** con música sonando, verificar que el uso de CPU baja al detenerse.
3. **Vinilo y visibilidad:** alternar salpicaderos y abrir otra app; sin consumo residual y con giro limpio al volver.
4. **Corte de contacto durante exportación:** iniciar una grabación CAN, quitar el contacto y comprobar al arrancar que la sesión pendiente se recupera.
5. **Reproductor lento:** abrir Spotify, cambiar de perfil y verificar que progreso y metadatos se enlazan bien.
6. **Scrubbing:** desplazar la barra rápidamente y soltar sobre una pista ya terminada; la posición no debe saltar.
7. **Explorador de Spotify:** abrir una playlist, reproducirla entera y consultar la cola; comprobar que los toques caen en la fila correcta.
8. **Cambio de tema:** alternar temas y modo Claro/Oscuro en Ajustes; sin destellos ni recarga de pantalla.
9. **Retorno automático:** lanzar la secuencia de autoarranque y probar "Quedarme" y el retorno por cuenta atrás.
10. **Almacenamiento:** acumular sesiones CAN y logcat y confirmar en Ajustes → Sistema que la poda mantiene limpia la eMMC.

---

<details>
<summary><b>🔧 Detalles técnicos (para desarrolladores)</b></summary>

### Spotify y paneles
- `SpotifyArtworkLoader`: caché LRU de 4 MB en RAM + 16 MB en flash (OkHttp Cache), decodificación `RGB_565` (-50 % de RAM frente a ARGB_8888) y máximo 2 descargas simultáneas.
- `SpotifyPopupGeometry`: alturas de cromo 224/266 dp (cola) y 156/176 dp (playlists), ancho mínimo 280 dp y scroll vertical en 800×480.
- `ClassicMusicPanelLayout` (barrera ConstraintLayout dinámica, `centeredTimeline`), `CardMusicPanelLayout` (sin límite de 46 %) y `HomeMusicTextController` (oculta filas vacías).
- `SpotifyBrowserAdapters`: binding de clics por `holder.adapterPosition`.

### Temas y Ajustes
- `activity_settings.xml`: estandarización del Sidebar y marco principal de Ajustes; botón `btnVolverSettings` elevado a 64 dp, navegación lateral vinculada a cadenas localizadas (`settings_sidebar_*`) y `contentDescription` accesible para las 6 secciones.
- `activity_admin.xml`: homogeneización de controles a 64 dp (`btnVolverAdmin`, tarjetas interactivas de avatar) y cadenas localizadas en `strings.xml`.
- `SettingsThemeController`: sin `activity.recreate()`, fundido de 300 ms con `ValueAnimator` y `view.overlay`; interacción completa en tarjeta de wallpaper (`cardWallpaperCustom`) y control de selección con `applyChoiceCardState`.
- `SettingsLedController`: selectores de color rápido ampliados a 48 dp con `contentDescription` accesible, borde de contraste e indicadores numéricos RGB en vivo.
- `SettingsAppSelectorController`: parametrización de títulos de diálogo localizados por selector (`@StringRes titleRes`), eliminando el diálogo genérico.
- `styles.xml` y layouts: definición del estilo canónico `Text.BL.Settings.Help` y migración de las 14 pestañas de configuración a `PageTitle` y `Help`, con extracción de más de 80 cadenas a `strings.xml`.
- `SettingsDashboardPreviews`: WebP en `assets/dashboard-previews/`, decodificación en `DispatcherProvider.io` (320×180 miniatura, 640×360 detalle) y comprobación de titularidad del `Job` al cancelar.
- `NightModePolicy` (`core/theme`) compartida entre Home y Ajustes; `MODO_OSCURO` movido al ámbito `PROFILED` (`PrefsScope`).
- `tab_general_health.xml` (1.165 líneas) dividido en `tab_advanced_status/telemetry/logs/diagnostics.xml`.
- `SettingsGpsController`, `SettingsHealthStatusController`, `SettingsWifiController` (`wifiHandler`, `WifiSnapshot`): IPC fuera de Main con `repeatOnLifecycle`.
- `WifiAdapter.refreshTheme()` y `SettingsActivity.applyStoredTheme()`: actualización dinámica de la paleta de colores de la lista Wi-Fi sin recreación de Activity.
- `SettingsHealthActionsController.bindMap`: resolución de Intent y diagnóstico de Maps en `DispatcherProvider.io`, compuerta contra pulsaciones dobles (`mapActionJob?.isActive`) y cancelación al pausar con `DefaultLifecycleObserver`.
- `SettingsOperationalNoticeResolver`: delegación canónica directa en `MapFallbackPolicy.resolve()` unificando la lógica de avisos operacionales sin duplicación.
- `HomeLocationStatusController`: inyección A-GPS (`force_xtra_injection`, `force_time_injection`) y liberación GNSS en segundo plano.
- `layout_classic_vertical_dock.xml`: botones a 64 dp (`classic_dock_button`), anclaje estático de navegación, ajustes y aplicaciones, y contenedor `ScrollView` (`classicDockSecondaryScroll`) para acciones secundarias en 800×480.
- `layout_classic_volume_card.xml`: tarjeta de volumen extraída como `<include>`, elevando los controles a 64 dp y reduciendo `activity_home.xml` de 999 a 921 líneas.
- `ClassicMusicPanelLayout`: ajuste de margen dinámico superior preservando 16 dp de altura visual para las ondas de radio.
- `SettingsObdController` y `strings.xml`: actualización de los estados textuales (`settings_obd_ready`, `settings_obd_identity`) para reflejar que la prueba finaliza automáticamente al identificar el adaptador.

### Rendimiento
- `ClassicSpeedometerView` + `ThermalRenderBudget`; `ViewFrameScheduler` en `AngularTachoView` y `CircularGaugeView`; `AnimatedGradientAnimationPolicy`.
- `AlbumArtCardView`, `HomeVinylController` (`MIN_FRAME_INTERVAL_MS = 50L`) y rotación sobre la vista hoja.
- `HomePerformanceDashboardController`: control explícito de `setMotionActive(true)` en `resume()` y `setMotionActive(false)` en `pause()` y `destroy()` sobre `binding.tachoViewPerformance`.
- `JancarCarServiceClient`: `METADATA_INTERVAL_MS = 60_000L`, `require(parcel.dataAvail() >= 72)`, sondeo suspendido sin observadores.
- `RadarOverlayManager`: ripple a 10 FPS (`RIPPLE_FRAME_INTERVAL_MIN_MS = 100L`); `RadarOverlayDiffPolicy` zero-copy; `RadarRuntimeController` (`SELECTION_INTERVAL_MS = 200L`).
- Unificación de `LocationManager.isProviderEnabled` (una consulta por ciclo) y eliminación del bucle `applyHeadlightTheme` en `HomeDashboardCoordinator`.
- `HomeStatusIconsController` + `HomeStatusIconsState` compartido con `HomeCruisePanelController`; `ClassicConnectivitySamplingGate` (`inFlight` / `refreshPending`); verificación de `@Volatile statusIconGeneration` entre lecturas de GPS, Bluetooth y Wi-Fi para abortar inmediatamente muestras huérfanas.
- `HomeMemoryOptimizer`, `SettingsResourceSampler` y `SettingsExternalAppMemoryReader`: funciones `suspend` con verificación estricta de `ensureActive()` y propagación de `CancellationException`.
- `MusicUpdateCoalescer` (canal `CONFLATED`, ventana de 100 ms), memoización en `HomeMusicStateCoordinator`, `HomeGraphicsQualityStyler` y `HomeClassicDashboardController`.
- `BlurOperationDispatcher` / `BlurUtils`: cola FIFO, protección frente a `OutOfMemoryError` y reciclado de bitmaps intermedios.
- `HomeMediaVolumeController`: `HandlerThread("home-volume")`, llamadas a `AudioManager` en hilo secundario, tokens de sesión y petición con `AtomicLong`, amortiguación de deslizamientos continuos y filtrado exclusivo para `STREAM_MUSIC`.
- `DispatcherProvider`: arquitectura de dispatchers acotados por dominio (`storage: 1`, `computation: 2`, `artwork: 1`, `network: 2`, `telemetry: 2`) sobre `limitedParallelism`, garantizando compatibilidad 100% con campos heredados y protegiendo al hilo principal frente a saturación de hilos y cambios de contexto.
- `DiagnosticLogStorage`: serialización en `DispatcherProvider.storage` y `@Synchronized` defensivo en `export()` contra bloqueos de E/S en la memoria eMMC.
- `SpotifyLoopbackCallbackServer`: aislamiento de `ServerSocket.accept()` en dispatcher dedicado (`CALLBACK_DISPATCHER`), impidiendo el secuestro de workers de red durante la espera de autorización OAuth.

### Mapas y GPS
- `MapCameraController` (cámara 250 ms / 500 ms en modo calmado, marcador 50 ms), `MapPositionController.shouldFollowMovingCamera` y `GoogleMapsView` con `lastRenderedPosition` (se elimina `MapMarkerAnimationEndGate`).
- `MapMarkerMotionController`: retargeting continuo del marcador mediante animador infinito (`ValueAnimator.INFINITE`), cálculo temporal en `resolveFrame` y actualización de punto de partida sin cancelar la animación en curso; supresión de interpolaciones cuando coordenadas y rumbo coinciden con lo ya renderizado.
- `MapSurfaceController`: deduplicación de estilos aplicados (`appliedStyleResId`) para evitar invocaciones redundantes a `setMapStyle`, e idempotencia en ciclo de vida (`started`, `resumed`).
- `MapDiagnostics`: desacoplamiento de `Environment` y `readEnvironment` en hilo worker `@WorkerThread`; modelo `State` con propiedades semánticas (`isApiKeyMissing`, `isPlayServicesUnavailable`, etc.).
- `MapAssetLoader`: avance de token de petición antes de entregas de estilos en caché para invalidar cargas asíncronas desfasadas.
- `GpsFixAdmissionGate` (`MAX_FIX_AGE_MS = 15 s`), ticker de `HomeMapFusionController` detenido con `speedMps == 0`, `LocationFusionAdapter` devuelve `null` en `Source.HOLD`.
- `RadarCacheStore`: sincronización global mediante cerrojo estático `storageLock` en companion y recuperación automática de archivo corrupto.
- `HomeMapPresentationController` + `BestEffortCleanupRunner`: registro de `MapManager` antes del ciclo de vida del SDK y limpieza ante excepciones; muestreo del entorno en `DispatcherProvider.io`.
- `HomeGpsStatus`: extracción del enum de ciclo de vida GPS a modelo compartido desacoplado entre Maps y salpicaderos.
- `ClassicCompassTapeResolver`: normalización de rumbo, interpolación angular por camino corto y proyección de ticks/marcadores en funciones matemáticas puras sin dependencias de Android.
- `ClassicConnectivityState`: resolución pura de la fila de conectividad GPS (`gpsRow`) condicionada por `HomeGpsStatus` y precisión finita.
- `ClassicSpeedometerTextSizes`: límites mínimos en `sp` respetando `scaledDensity` y escala de fuente del sistema (`fontScale`), garantizando dominancia de la velocidad digital ($\ge 2\times$ sobre unidades).
- `ClassicSpeedometerView`: aguja analógica recortada dinámicamente mediante `clipOutRect` alrededor de la lectura digital; compás con contraste $\ge 4.5:1$ en `#FFFFFF` en todos los temas y renderizado unificado a 30 FPS bajo `ViewFrameScheduler`.
- `MapPositionController`: incorporación de `MAX_INFERENCE_INTERVAL_MS = 5_000L` para descartar desplazamientos a través de cortes de señal como velocidad actual, y método `reset()` para reiniciar acumuladores temporales en pausas.
- `MapCameraController`: invocación defensiva de `positionController.reset()`, `headingReliabilityLatch.reset()`, `ultimoBearingEsFiable = false` y `ultimaVelocidadMps = 0f` en `pause()` y `resume()`.
- `LauncherEventBus.updateGps`: implementación de retorno booleano respaldado por bucle CAS atómico sobre `_health`, asegurando que `HomeLocationStatusController` descarte de raíz fixes no monotónicos.
- `RadarRepository.parseMaxspeedTitle`: validación defensiva de rango `converted.isFinite() && converted in 1.0..Int.MAX_VALUE.toDouble()`.
- `HomeTelemetryCoordinator`: temporizador defensivo `scheduleRadarPositionExpiry` con cancelación en `stopSensors()` y expiración basada en `GpsFixAdmissionGate.MAX_FIX_AGE_MS`.

### Música y OEM
- `HomeAlbumArtController`: invalidación preventiva con `visualEffectsController.cancelPalette()` en transiciones de pista y validación estricta de pertenencia con `hasCurrentTrackArtwork()`.
- `HomeVinylController`: limitación determinista del giro remanente mediante `lastVinylSpinUpMs` nullable y restauración del radio de curvatura real del layout (`rectangularRadius`) en `AndroidHomeVinylCard`.
- `HomeMusicUiController` y layouts: vinculación semántica de `contentDescription` accesible para controles musicales y posición de reproducción.
- `SessionArtworkLoader` y `SessionArtworkUriPolicy`: resolución segura de carátulas para sesiones activas con validación estricta de esquemas (`content:`, `android.resource:`) y dominios HTTPS oficiales de Spotify, con soporte de cancelación cooperativa.
- `MusicSessionConnectionController` (3 reintentos a 1.000 ms), `MusicSessionCallbackLeaseGate.leaseFor(owner)`, filtro `mediaCallback === this`.
- `AndroidMusicTransportBackend.seekTo` devuelve `Boolean`; `MusicPlaybackIdentity` en `HomeMusicProgressController`.
- `AlbumArtProcessor`: escalado y transformación de carátulas asíncrono en `Dispatchers.IO`, entrega desacoplada de metadatos textuales e invalidación defensiva en bloques `finally` ante cancelaciones.
- `BlurUtils`: sustitución del desenfoque software (`MusicBackdropSoftBlur`) por máscaras perimetrales de degradado lineal nativas (`drawScrim`), eliminando alocaciones de arrays y garantizando contraste $\ge 4.5:1$ en cualquier fondo.
- `AnimatedGradientView`: integración de dibujado bajo `ViewFrameScheduler`, forzando 0 FPS absolutos en pausa o con widget oculto (`setStaticPresentation`), cancelando llamadas a Choreographer y limitando la reproducción activa a $\le 30$ FPS.
- `AlbumArtSnapshotStore.read`: reciclado garantizado de bitmaps decodificados en memoria nativa en caso de cancelación de coroutine.
- `MusicManager` (1.219 → 941 líneas), `MusicStateAssembler` (127) y `MusicOptimisticPlaybackCoordinator` (88).
- `NATIVE_LOCAL` en `MediaSourceResolver` / `MusicSourceProfileResolver`; `OemLocalMusic`, `OemAlbumArtProcessor`, `JancarMediaSourceClient`.
- `JancarRadioClient` sin sondeo en inactividad; `JancarBluetoothClient` / `BluetoothConnectionResolver` (A2DP 3 y 4 = conectado); contadores generacionales (`callbackGeneration`, `generation.isCurrent(token)`, `bindingLock`) en clientes Jancar.
- `ServiceReconnectController` con retroceso exponencial y `retryDeferredClientsAfterOutage()`.

### Telemetría
- `CarTelemetryStateReducer`: `TelemetryClocks`, `FallbackSensors`, temperaturas bajo cero (`UNKNOWN_INT = Int.MIN_VALUE`).
- `CarTelemetryManager`: desacople de `DrivingActionSignals.updateVehicle` de la coalescencia visual `updateState`, asegurando el refresco de frescura de seguridad durante crucero constante; programador de expiración `scheduleSpeedExpiry` a 1.500 ms (`SPEED_MAX_AGE_MS`) para invalidar velocidad ante silencio CAN; `acceptsDriveSample`, `clearCanTelemetry` / `clearObdTelemetry` y `telemetrySourceRevision` al cambiar de fuente.
- `JancarCanBusClient`, `JancarExternCanClient` y `JancarCanBusConnectionController`: control de ciclo de vida con tokens de generación (`generation`) en `createListener` y `runIfCurrent`, descartando callbacks rezagados de sesiones cerradas; captura de `RemoteException` en `linkToDeath` con reintento programado (`scheduleReconnect`).
- `CanBroadcastTelemetryReducer`: validación previa estricta `speedFloat >= 0f && speedFloat.isFinite()` antes de cualquier cast `toInt()`; sincronización directa entre velocímetro y reloj de telemetría.
- `JancarMcuEventMonitor` y `HomeAutoLaunchController`: control de ciclo de vida y suspensión energética con `McuBroadcastPolicy`, pausando autoarranque durante estados de reposo (`Deep Sleep` / `Acc Off`) o diálogos modales activos.
- `toSteeringInt()` para el ángulo de volante; `PsaHvacSetpointCalibration.resolve()` con `Limit.LO` / `Limit.HI`.
- `CanCallbackCounter`, `CanBusDiagnosticLogger` (`queueDelayMs`, `writerCost`), con soporte de registro segregado OBD (`logObd`).
- `AverageConsumptionHistory`: almacenamiento y cálculo de medias con muestreo condicionado a velocidad en movimiento y descarte de ralentí.
- `SettingsObdController`: escaneo y vinculación Bluetooth SPP para ELM327, exportación SAF y diagnóstico en Ajustes > Conexiones.
- `IsolatedBlockingCallExecutor`: ejecutor dedicado para llamadas síncronas de geocodificación y carga de carátulas (`SessionArtworkLoader`), evitando saturación en `Dispatchers.IO`.
- `TorqueTelemetryParser`: validación de paquetes mediante `acceptsPacket` (<= 128 PIDs con paridad de arrays) y filtrado de dominio físico `acceptsValue` para PIDs Mode 01 (`RPM`, `SPEED`, `COOLANT`, `INTAKE`, `OIL`, `LOAD`, `THROTTLE`, `MAP`, `VOLTAGE`), admitiendo 0 como valor válido y excluyendo los candidatos no confirmados de consumo (`ff125a`, `ff125c`).
- `CarTelemetryManager`: seguimiento individual de marcas temporales de señales OBD (`lastObdSignalTimes`) y delegación pura de consumo instantáneo en contratos Raise PSA.
- `ObdProbe`: supresión del bucle bloqueante de lectura tras `ATI`, garantizando cierre inmediato del transporte tras la identificación.
- `LauncherDiagnostics` y `HomeStartupHealthController`: evaluación de `telemetrySource == CarTelemetryManager.SOURCE_TORQUE` antes de emitir alertas de ausencia de Torque Pro.

### Almacenamiento y persistencia
- `FileUtils.guardarImagenLocal`: desacoplamiento de llamadas bloqueantes en `IsolatedBlockingCallExecutor("ImageImport", threads = 2)`, cancelación activa con `CancellationSignal` y cierre atómico de `stream.getAndSet(null)?.close()` con borrado garantizado de archivos temporales en bloque `finally`.
- `FileUtils.sync` (`output.fd.sync()`), `DurableStringPreferences.replaceStringsSync`, `ProfilePrefsManager.setActiveProfileAndSession` (transacción única con reversión).
- `PerformanceRuntimeJournal` / `PerformanceRuntimeRetention` (máx. 10 grupos de sesión), `DiagnosticLogStorage.pruneAuxiliaryLogs`, `ensureCanCapacity`, `markVerifiedExport`.
- `OtaUpdater`: `GET_SIGNING_CERTIFICATES or GET_SIGNATURES`, promoción de `.part` completo, recuperación de `.json.tmp` y `Os.fsync(directory)`.
- `ProfilePrefsManager.clearAllSettings` con verificación de ruta canónica (contra symlinks y *directory traversal*).
- `AdminActivity`: guardado asíncrono con `lifecycle.withResumed` y bloqueo del selector durante `escanearLaunchersHome`.

### Apps, clima y arranque
- `AppsActivity` / `AppsAdapter`: estandarización visual del cajón de aplicaciones (`activity_apps.xml`), elevando el botón de cierre a 64 dp con `contentDescription`, cadenas localizadas y tipografía `@font/inter` uniforme en encabezados, estados vacíos y celdas del grid (`item_app.xml`); `ListAdapter` + `DiffUtil` asíncrono y estado único en `AppRegistryManager.state`; `AppRegistryCache` por revisiones, `AppIconCache` con `FutureTask`.
- `JancarAppCatalog.createLaunchIntent` para resolver la actividad principal lanzable.
- `WeatherManager`: `cancelAndJoin`, `Mutex` con `ActiveRequest`, marcado `stale` a más de 10 km; `WeatherWebGeocoder` (BigDataCloud) y `WeatherCityResolver`.
- `WeatherResponseParser`: validación de rango físico (-100 °C a 100 °C) y redondeo sin truncamiento para temperaturas bajo cero.
- `HomeAutoLaunchController`, `AutoResumeOverlayService`, `StartupAppSequence`: control de foco modal con `onStartupFocusChanged`, pausando el autoarranque ante diálogos de permisos o el onboarding; preservación del plan de retorno en `StartupAppSequence` ante valor desconocido de `stillInApp` (sin `PACKAGE_USAGE_STATS`).
- `HomeNeedleSweepController`: eliminación de la velocidad ficticia de 240 km/h en la lectura digital (siempre muestra velocidad real); inhibición del barrido ante velocidad > 0, marcha atrás, nivel térmico `WARM`/`HOT` o transiciones desactivadas; cancelación inmediata y restauración de telemetría real si el vehículo inicia la marcha.
- `HomeDashboardCoordinator`: restauración atómica del snapshot completo de telemetría (`rpm` y `speed`) desde `viewModel.telemetryUiState` en `onCompleted`, garantizando continuidad visual sin parpadeo a `--`.
- `HomeActivity` (651 líneas) dividida en `HomeDashboardCoordinator` (857), `HomeTelemetryCoordinator` (294), `HomeMediaCoordinator` (537), `HomeMapPresentationController` (518), `HomeStartupTasks` (251) y `HomeDockController` (179); `savedDashboardType` en `onSaveInstanceState` / `onRestoreInstanceState`.
- `HomeMemoryOptimizer`: `queryAndAggregateUsageStats`. `LeakTraceStore`: lectura en bloques de 8 KB hasta 30.000 caracteres. `NavigationNotificationCoordinator`: `LinkedHashMap` y `boundedNavigationPayloadText` (`take(512)`).
- `SettingsUserController`: `DrivingActionGuard` y cancelación al `onPause` / `onDestroy`.

### Pruebas añadidas
- **Música y Spotify:** `SpotifyArtworkLoaderTest`, `SpotifyApiClientTest`, `SpotifyPopupGeometryTest`, `SpotifyBrowserAdapterRuntimeTest`, `HomeSpotifyLibraryRenderingTest`, `MusicStateAssemblerTest`, `MusicOptimisticPlaybackCoordinatorTest`, `MusicUpdateCoalescerTest`, `MusicSessionHandoffTest`, `AlbumArtSnapshotCancellationTest`, `AlbumArtAsyncProcessingTest`, `MusicBackdropScrimTest`, `AnimatedGradientRuntimeTest`, `AnimatedGradientFrameBudgetTest`, `SessionArtworkIsolationTest`, `SessionSelectorTest`, `HomeMusicAppIconControllerTest`, `AndroidHomeVinylPortTest`, `HomeAlbumArtPublicationTest`, `HomeMusicPanelRenderingTest`, `HomeMusicUiAccessibilityTest`, `MusicBackdropRenderingTest`.
- **Temas y Ajustes:** `SettingsActivityLayoutContractTest`, `SettingsXmlHierarchyContractTest`, `AdminLayoutContractTest`, `SettingsThemePreviewRuntimeTest`, `DashboardPreviewCaptureTest`, `SettingsAutomaticThemeEntryTest`, `SettingsGpsLocationRuntimeTest`, `SettingsWifiRuntimeTest`, `SettingsWifiThemeRuntimeTest`, `SettingsResourceCancellationTest`, `SettingsMapActionRuntimeTest`, `SettingsSidebarRuntimeTest`, `SettingsConnectionsStateTest`, `SettingsOperationalNoticeResolverTest`, `SettingsObdLayoutContractTest`.
- **OEM y telemetría:** `OemConnectionGenerationTest`, `JancarCarServiceLifecycleTest`, `JancarBluetoothGenerationTest`, `TelemetrySourceSelectionTest`, `CarTelemetryStateReducerTest`, `CanBinderValidationTest`, `CarTelemetryFreshnessTest`, `CanCallbackGenerationTest`, `CanBroadcastTelemetryReducerTest`, `HomeAutoLaunchPowerTest`, `McuPowerLifecycleTest`, `JancarCanBusConnectionRecoveryTest`, `JancarMcuEventMonitorTest`, `AverageConsumptionHistoryTest`, `CanObdAdmissionTest`, `TorqueAdmissionTest`, `TorqueAdmissionIntegrationTest`, `LauncherDiagnosticsObdTest`, `HomeStartupObdWarningPolicyTest`.
- **Persistencia y OTA:** `OtaRecoveryTest`, `ProfilePersistenceRegressionTest`, `AdminPersistenceTest`, `DurableStringPreferencesTest`, `HomeProfileAvatarRuntimeTest`, `FileUtilsCancellationTest`, `HomeProfileAvatarRefreshTest`, `DispatcherProviderTest`, `PrefsScopeTest`.
- **Home y mapas:** `HomeActivityLifecycleRuntimeTest`, `HomeMapStartupFailureTest`, `HomeStatusIconsRuntimeTest`, `HomeMediaVolumeRuntimeTest`, `ClassicRuntimeRegressionTest`, `GpsFixAdmissionGateTest`, `HomeMapFusionControllerTickerTest`, `MapCameraControllerContractTest`, `MapPositionControllerTest`, `RadarSpeedTitleTest`, `ReplacementGpsPublicationTest`, `HomePerformanceDashboardLifecycleTest`, `HomeRadarPositionFreshnessTest`, `RadarCacheFileRuntimeTest`, `MapDiagnosticsStateTest`, `MapMarkerAnimatorRuntimeTest`, `MapSurfaceLifecycleRuntimeTest`, `MapSurfaceRuntimeTest`, `HomeMapEnvironmentRuntimeTest`, `ClassicGpsValidityTest`, `ClassicCompassTapeResolverTest`, `ClassicConnectivityStateTest`, `ClassicCompactTouchTest`, `ClassicCompassContrastTest`, `ClassicSpeedometerTextSizesTest`, `ClassicInstrumentReadabilityTest`, `ViewFrameSchedulerTest`, `ClassicFrameBudgetTest`, `HomeNeedleSweepControllerTest`, `HomeAutoLaunchFocusTest`, `HomeNeedleSweepRuntimeTest`, `ClassicBearingFrameTest`, `ClassicVolumeReadabilityTest`, `HomeClassicLayoutContractTest`.
- **Apps y clima:** `AppsActivityLayoutContractTest`, `AppsEmptyStateContractTest`, `AppsInventoryLifecycleTest`, `AutoResumeOverlayServiceTest`, `WeatherRecoveryTest`, `HomeMemoryOptimizerTest`, `LeakTraceStoreTest`, `NavigationPayloadTextBoundaryTest`, `WeatherBlockingCallExecutorTest`, `WeatherCacheDecoderTest`, `WeatherResponseParserTest`.

</details>