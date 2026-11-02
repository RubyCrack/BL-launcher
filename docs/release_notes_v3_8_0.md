versionCode: 58

# BlackBird Launcher v3.8.0 — Pre-release (Beta)

> [!NOTE]
> **Canal Beta.** Entrega preliminar de la serie **v3.8.0**. Consolida la fiabilidad ante ciclos de reposo profundo de la MCU, el actualizador OTA autónomo fuera de línea, la estandarización ergonómica de diálogos HMI y el aislamiento atómico de perfiles y fondos.
>
> Validada con **2.833 pruebas unitarias (0 fallos)** y **49 pruebas instrumentadas en Android 9 (API 28)** sobre autorradio real.

---

## 🚀 Novedades y Mejoras (Changelog)

### 🔄 Actualizador OTA y Sistema
- **Feat:** Preparación y descarga en segundo plano tras el arranque (`switchPrepareUpdates`) con notificaciones de estado y progreso persistentes.
- **Feat:** Reanudación offline por HTTP Range y restauración atómica en pausa tras cortes de contacto.
- **Safety:** Verificación de vehículo detenido (`DrivingActionGuard`) y ciclo de vida de actividad (`RESUMED`) antes de iniciar la instalación del APK.
- **Fix:** Retención de descargas parciales ante fallos de E/S transitorios en metadatos, evitando limpiezas prematuras de caché.

### ⚡ Energía MCU, Reposo y Multimedia
- **Fix:** Aislamiento de sesiones de audio por revisión de potencia (`powerRevision`), eliminando reanudaciones y reproducciones fantasma al encender el coche.
- **Fix:** Transacciones Binder de radio OEM protegidas contra llamadas durante la suspensión del sistema.
- **Feat:** Página local moderna de autenticación OAuth para Spotify con paleta oscura y retorno asistido.
- **Visual:** Viñeta ovalada al 47% para fundir portadas de música con la tarjeta sin cortes rectangulares duros.

### 🏎️ Salpicadero de Rendimiento y Telemetría
- **HMI:** Botón dedicado de reinicio de viaje parcial (`btnResetTripPerf`) de 48 dp con diálogo modal de confirmación, evitando toques accidentales en marcha.
- **Feat:** Soporte de unidades imperiales dinámicas (`DIST · mi`, `MEDIA · mph`) sin alterar los totales acumulados en kilómetros.
- **HMI:** Tipografía de unidades ampliada a 12 sp para lectura clara de un vistazo en pantallas de 1024×600.
- **Fix:** Expiración desacoplada de temperatura exterior CAN si el sensor deja de emitir, conmutando al proveedor meteorológico de respaldo.

### ⚙️ Ajustes y Personalización
- **Feat:** Restablecimiento atómico a fondo por defecto (`restoreDefaultWallpaper`) con cadenas vacías en preferencias para suprimir herencias globales legadas.
- **Refactor:** Desacoplamiento modular de la gestión de fondos desde `SettingsThemeController` hacia `SettingsImageController`, reduciendo dependencias de 8 a 5.
- **Feat:** Selector de aplicaciones con estados de carga (`Cargando apps…`), reintento ante errores de consulta y preservación de la selección previa.
- **Feat:** Resumen dinámico del orden de inicio automático de apps (`txtAutoStartSummary`) en la pestaña de automatización.
- **Fix:** Watchdog de 10 segundos en escaneo Wi-Fi y botón de 64 dp para abrir la configuración nativa de Android si no hay respuesta del sistema.
- **Fix:** Detección de denegación permanente de permisos en tiempo de ejecución con redirección a los ajustes del sistema.

### 🛡️ Ergonomía HMI y Calidad del Código
- **HMI:** Estandarización de todos los diálogos del launcher con `LauncherDialogBuilder` (cabecera unificada, ancho al 88% y bordes redondeados).
- **Perf:** Eliminación del bucle de animación de fondo en el diálogo de selección de apps para ahorrar ciclos de CPU y RAM.
- **Fix:** Sincronización horaria multizona automática en `HomeClockFormatter.snapshot` ante cambios de huso o sincronización GPS.
- **Perf:** Parseo plano con `JsonReader` y límite de 4 MB en streaming de radares Overpass para prevenir desbordamientos de memoria.
- **Clean:** Purga de componentes legados (`AboutFragment.kt`, `fragment_about.xml`, `bg_toggle_selected.xml`) y constantes por defecto en desuso de `Prefs.Default`.

---

## 🧪 Validación y Pruebas

- **2.833 pruebas unitarias superadas (0 fallos, 0 errores, 0 omitidas).**
- **49 pruebas instrumentadas sin fallos en Android 9 (API 28, Radio C4).**
- Cobertura de regresión completa en reposo MCU, recuperación OTA, sincronización horaria, diálogos modales y aislamiento de perfiles.
