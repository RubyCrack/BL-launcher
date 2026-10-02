versionCode: 56

# BlackBird Launcher v3.7.6 (Pre-release)

> [!NOTE]
> **Versión Preliminar en Fase de Pruebas (Canal Beta):** Compilación orientada a la validación de estabilidad y rendimiento tras una exhaustiva auditoría y reducción de código muerto en la arquitectura. Incluye optimizaciones de memoria en instrumentación (brújula sin asignaciones GC), descarte de código de búsqueda heredada y desacoplamiento de sondeo de radares en cartografía, blindaje robusto en la liberación de recursos gráficos, modernización del flujo de instalación OTA e inlining de compuertas en el salpicadero Card.

---

### 🧭 Salpicadero Clásico e Instrumentación
* **Optimized:** Cero asignaciones en brújula (`ClassicCompassTapeResolver`): eliminadas las clases de datos intermedias (`VisibleItem` y `VisibleTick`) que provocaban instanciaciones continuas de objetos en memoria en cada refresco. La proyección se calcula directamente con escalares primitivos, previniendo pausas del Garbage Collector (GC) y micro-tirones (*jank*).
* **Improved:** Velocímetro analógico amortiguado: mantenimiento de la respuesta cinemática suavizada en aguja física y lecturas digitales inmediatas.

### 🗺️ Cartografía, Radares y Motor GPS
* **Refactored:** Extracción de política de sondeo de caché de radares (`RadarCacheProbePolicy`): desacoplamiento de la lógica de proximidad y sondeo de caché (`shouldProbe`, `recordHit`, `recordMiss`), eliminando la compuerta obsoleta `MapRadarDeliveryGate`.
* **Removed:** Retirada definitiva de hook heredado de radares (`MapManager.setRadaresActivos`): eliminación del método obsoleto en `MapManager` y su llamada en `SettingsGpsController`, consolidando la gestión de cinemómetros exclusivamente en el runtime headless (`RadarRuntimeController`).
* **Removed:** Eliminación de búsqueda heredada: desacoplados y eliminados los métodos obsoletos de búsqueda (`buscar()`, `limpiarBusqueda()`) y el marcador de destino en `MapManager`, aliviando la carga del gestor de mapas.
* **Optimized:** Pipeline de snapshots GPS eficiente: `GpsSnapshot` en `MapCameraController` almacena directamente coordenadas, rumbo y velocidad como tipos primitivos escalares en lugar de retener instancias completas de `Location`.
* **Fixed:** Cierre y liberación blindada (`MapCameraReleaseCleanup`): integración con `BestEffortCleanupRunner` para garantizar que la cancelación de animadores, eliminación de marcadores en mapa y desregistro de escuchadores se completen en su totalidad incluso si un paso intermedio arroja una excepción.

### 🏠 Interfaz de Inicio y Salpicadero Card
* **Optimized:** Enrutado directo en inflado y tacómetro (`HomeCardDashboardController`): supresión de compuertas intermedias (`HomeCardMapInflationGate`, `HomeCardTachoUpdateGate`), evaluando directamente el intervalo de refresco y la condición de inflado en línea para reducir sobrecarga de llamadas.
* **Fixed:** Acentos cromáticos en reanudación (`HomeActivity`): secuencia de arranque y vuelta al primer plano ajustada (`resumeAlbum()`) para aplicar los acentos del tema base antes de que el controlador de carátula restaure su paleta en caché, evitando sobreescrituras de color inesperadas.
* **Removed:** Saneamiento del widget de navegación: retirado el estado y métodos obsoletos de carga (`showLoading`) en `HomeNavigationController` y `HomeNavigationPresentation`.

### 🎵 Multimedia y Radio
* **Added:** Retorno al launcher con una ventana flotante de cinco segundos tras la reanudación automática. Un toque pausa la cuenta y deja el retorno en modo manual.
* **Fixed:** El modo manual conserva prioridad frente al retorno general de 30/60 segundos. Volver a Home o destruir su actividad cancela el overlay; los callbacks de sesiones anteriores se descartan. El retorno respeta Ajustes y recupera el temporizador anterior si no puede crear la ventana.
* **Removed:** Limpieza en gestor musical (`MusicManager`): eliminado el flujo residual `caratula` sin uso activo (la propagación de arte visual opera de manera óptima a través de `MusicArtworkPublication`).
* **Refactored:** Transporte depurado: retirados métodos redundantes (`nextStation`, `previousStation`) en `MusicTransportController` consolidando la lógica nativa de salto.

### ⚙️ Ajustes, Actualizador OTA y Sistema
* **Improved:** Modernización del instalador de paquetes OTA (`OtaUpdater`): adopción del estándar moderno `Intent.ACTION_VIEW` con tipo MIME `application/vnd.android.package-archive` y bandera `FLAG_GRANT_READ_URI_PERMISSION`, sustituyendo el antiguo `ACTION_INSTALL_PACKAGE` para una instalación asistida más robusta en Android 9+.
* **Improved:** Compatibilidad de permisos en segundo plano (`SettingsPermissionsController`): actualización a `unsafeCheckOpNoThrow` para la comprobación del acceso a estadísticas de uso (`OPSTR_GET_USAGE_STATS`).
* **Removed:** Depuración de vistas de salud del sistema (`SettingsHealthStatusController`): supresión de cabeceras colapsables y métodos sin uso (`setupCollapsibleSections`, `crearHeaderColapsable`), agilizando el diagnóstico.
* **Removed:** Limpieza de constantes de posición residuales (`Prefs.Default`): retirada de cadenas estáticas obsoletas de coordenadas.

### 🧹 Auditoría y Reducción de Código Muerto (Fases F-002 a F-020)
* **Removed:** Eliminación de componentes huérfanos: retirados controladores de velocidad y fuentes Android obsoletas (`MainSpeedController`, `AndroidSpeedLocationSource`).
* **Removed:** Supresión de wrappers innecesarios: limpieza de funciones intermedias sin llamadores en telemetría CAN, formato numérico, persistencia de preferencias de hora y almacenamiento temporal de imágenes.
* **Improved:** Calidad y verificación: reducción neta de más de 400 líneas de código y suite completa de **1.945 pruebas automatizadas superadas al 100%**.
