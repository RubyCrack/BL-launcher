versionCode: 61

# BlackBird Launcher v3.8.0 — Pre-release (Beta)

> [!NOTE]
> **Canal Beta.** Entrega preliminar de la serie **v3.8.0**. Resume las novedades principales para el usuario y las mejoras clave de rendimiento, estabilidad MCU (STR), mapa Freeform, OBD2 y Spotify.

---

## 🚀 Novedades Principales

### 🗺️ Mapa, Navegación Freeform y GPS
- **Ventana flotante Freeform (`Card`):** Con el mapa interno desactivado, permite lanzar Waze o Google Maps anclados al área izquierda de navegación sin tapar el dock ni el resto del salpicadero.
- **Limpieza visual y ahorro real:** En modo Freeform oculta bordes, brújula y escudo anti-destello; cuando el mapa interno está desactivado, detiene por completo la fusión GPS y las consultas/caché de radares.
- **GPS estable en multiventana:** Mantiene el velocímetro y GNSS activos cuando la app externa toma el foco (`onPause`), evitando lecturas `--`.
- **Seguimiento fluido y bajo consumo:** Animación suave de cámara, *dead-reckoning* en túneles (máx. 12 s), estilo nocturno automático corregido bajo tema Claro y respaldo meteorológico sin bucles sin red.

### 🏎️ Tacómetro y Salpicadero Performance
- **Tacómetro rediseñado:** Suavizado continuo de aguja, *Peak Hold* (1,1 s), marcas cada 250 RPM, tipografía tabular y escalonamiento térmico (30 / 20 / 0 FPS según temperatura y reposo).
- **OBD2 en vivo y FAP (Citroën C4 II):** Sondeo directo de adaptadores ELM327 (BLE y Classic SPP) para alimentar los 9 indicadores y tarjeta FAP en Performance (retirada la integración externa de Torque).
- **Unidades y seguridad:** Soporte imperial (`mi` / `mph`), reinicio de viaje con confirmación táctil, velocidad GPS en `Performance` y barrido de bienvenida bloqueado si el coche está en movimiento.

### 🎵 Multimedia, Spotify y Radio OEM
- **Spotify:** Nuevo servidor loopback OAuth oscuro, explorador de biblioteca más estable, aislamiento de tokens por perfil y menor consumo de memoria en carátulas.
- **Reproducción y Radio:** Supresión de música de fondo durante llamadas Bluetooth o radio OEM, detección mejorada de emisoras genéricas y desacoplamiento total entre el fondo de tema y la carátula.

### 🔄 Actualizador OTA, Ajustes y Estabilidad
- **OTA offline:** Descarga en segundo plano, reanudación por *HTTP Range* tras cortes de contacto, reserva previa de 128 MiB e instalación directa al verificar SHA-256.
- **HMI y Ajustes:** Auditoría visual en las 6 pestañas (tamaños táctiles, contraste en tema Claro y `LauncherDialogBuilder`), exportación segura de logs a USB/SAF y protección contra toques dobles en el cajón de apps.
- **MCU y reposo (STR):** Endurecimiento completo ante `ACC_OFF` para detener animadores, sondeos y servicios OEM sin fugas ni estados fantasma al despertar.

---

<details>
<summary><b>🛠️ Resumen técnico (para desarrolladores)</b></summary>

- **Freeform y ciclo de vida de mapa:** `FreeformMapWindowLauncher` usa `WINDOWING_MODE_FREEFORM` + `FLAG_ACTIVITY_REORDER_TO_FRONT` y debounce de 700 ms. `HomeMapSurfacePolicy.CardMapMode` gobierna `HomeCardDashboardController`, `HomeTelemetryCoordinator` detiene `HomeMapFusionController` y `RadarRuntimeController.pausePendingWork()` cuando el mapa no es requerido, y `HomeMapPresentationController.pauseTransientWork()` cancela inflados en marcha atrás.
- **Telemetría de rendimiento:** `FrameSectionPolicy` y `FrameMetricsLogger` separan `dashboard_freeform` de `dashboard` en informes y diagnósticos (`DiagnosticGraphicsContext`, `LauncherDiagnostics`).
- **MCU / IPC / eMMC:** Invalidación por generación `powerRevision`, `DispatcherProvider` por proceso OEM, `ServiceReconnectController` con retroceso acotado, `AppErrorLog` en streaming y escritura atómica con `fd.sync()` en exportaciones SAF/USB.
- **OBD2 / Spotify / Red:** `BleObdTransport` con verificación CCCD `0x2902`, `ObdDiscovery` en `ioDispatcher`, `SpotifyLoopbackCallbackServer` con `SO_REUSEADDR` y `ClockTolerantTrustManager` compartido para Radar y Clima.

</details>

---

## 🧪 Validación y Pruebas

- **Pruebas unitarias (`testDebugUnitTest`):** **BUILD SUCCESSFUL — 0 fallos** tras los últimos cambios.
- **Pruebas instrumentadas (`connectedDebugAndroidTest`, AVD `RADIO_C4` API 28):** **695 pruebas (0 fallos)** en ejecución previa; `compileDebugAndroidTestKotlin` verificado sin errores.
- **Validación en hardware:** Pendiente de prueba final en autorradio físico (STR, audio OEM y OBD2).
