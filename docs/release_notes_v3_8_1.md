versionCode: 65

# BlackBird Launcher v3.8.1 — Pre-release

> **Fecha**: 2026-12-28

> [!NOTE]
> **Canal pre-release.** Entrega preliminar de la serie **v3.8.1**, enfocada en consumo instantáneo/medio en Citroën C4 Raise (`> 30 km/h` con respaldo OBD `010D`), diagnósticos OBD-II (`0101`/`0121`/`0123`/`0160`/`017A`/`017C`), marcha estimada, tacómetro amortiguado, reducción de *jank* en Classic minimal, ecualizador de radio, estabilidad de Spotify frente a proxies OEM y mejoras de ciclo de vida y rendimiento de Home.

---

## 🚀 Novedades principales

### 🚘 CANBus y consumo
- **Consumo instantáneo filtrado por velocidad (`> 30 km/h`):** `InstantConsumptionPolicy.forDisplay()` oculta lecturas cuando la velocidad es `<= 30 km/h` o no está disponible, usando la misma cadena `CAN ?: OBD ?: GPS` para consumo instantáneo y media acumulada (`CarTelemetryManager`). `CONSUMPTION_RESOLUTION` conserva la lectura `raw` junto con `displayFiltered`.
- **Alarmas PSA sin fallos por slots nulos:** `JancarCanAlarmDecoder` omite entradas `Parcelable` nulas sin descartar alertas válidas.
- **Scripts de telemetría:** `scripts/analyze-fuel-telemetry.py` alineado al umbral `> 30 km/h` y nuevo analizador CAN PSA.

### 🔌 OBD2, FAP/DPF, marchas y autoconexión
- **Presión de rail (`0123`) y velocidad en vivo (`010D`):** sustituido `0111` (mariposa diésel fija al `100%`) por presión de rail en bar en Classic minimal. Tras un primer timeout o `IOException`, `0123` realiza como máximo un reintento a los `30 s` (`2 → 1 → 3`) para evitar bucles de desconexión.
- **Estimación de marcha:** nuevo `ObdGearEstimator` calibrado para el C4 II HDi de 5 marchas con confirmación de 2 muestras consecutivas.
- **Autoconexión persistente:** reintento cada `15 s` durante 3 minutos (12 intentos, incluyendo `BLUETOOTH_UNAVAILABLE`) y después cada `60 s`.
- **FAP / DPF (C4 B7):** extraído `C4FapDecoder` con validación de `21FE` dentro de `10C0`, longitud ISO-TP dinámica de 12 bits (`>= 29 B` de datos en `21CB8001` con rollover SN en `ObdHexDecoder`), reutilización del transporte OBD vivo en **Leer FAP** manual (`LIVE`/`READING_FAP`) con `ObdTrace` sincronizado y propagación real de errores (`Result<Unit>`), trazas `OBD_FAP` restauradas en grabación automática y visualización de valores crudos `22D5xx` en Ajustes.
- **Diagnóstico `0101`/`0121` y corte de `0142`:** lectura única por sesión multi-ECU y respaldo automático a `ATRV`.

### 🏎️ Classic OBD y rendimiento gráfico
- **Tacómetro amortiguado:** `TachoDynamics` pasa a física amortiguada crítica sin sobreoscilación ni saltos bruscos, con límite de `20 fps` (`50 ms`) en Classic minimal, reconstrucción selectiva de *shaders* y umbral `1f` consistente en `AngularTachoView`.
- **Reducción de *jank* en Classic minimal:** superficies de tarjetas pre-mezcladas opacas sobre el fondo minimal, *glows* (`neon`/`thermal`/`metal`) desactivados en `minimal`, `RadioWaveView` opaco sin degradado cuando `!isThermalGlowEnabled` y `postOnAnimationDelayed` en `RadioWaveView`/`MiniEqualizerView`.
- **Batería con respaldo OBD:** `HomeClassicDashboardController` reutiliza `resolveBatteryVoltage()` (`0142` / `ATRV`).

### 🎵 Música, radio y auto-launch tras STR
- **Ecualizador de radio:** `ClassicMusicPanelLayout` coloca `radioWaveView` a la derecha del álbum en modo radio panorámico/compacto evitando recortes y solapes; `RadioWaveView` pausa la captura cuando tiene tamaño `0×0`.
- **Fondo dinámico según fuente en Classic:** `musicAnimatedBackground` mantiene `alpha = 0.72` para Spotify y apps de música, y usa `alpha = 1f` opaco en radio.
- **Spotify y STR:** protección frente a proxies OEM (`com.jancar.services`) y rearmado de auto-launch tras `ACC_OFF → ACC_ON`.
- **Vinilo, fondo y mini ecualizador:** `HomeVinylController` usa `postOnAnimationDelayed` con guardas `isAttachedToWindow`, `wasStarted` y reentrancia; `HomeMusicBackdropController` comparte `lifecycleScope`, añade flag `destroyed` y elimina estado redundante de transición; `MiniEqualizerView` alinea la fase de sus fotogramas.

### 🏠 Home, Performance y rendimiento
- **Transiciones de pantalla:** Home mantiene el vinilo, el fondo y los indicadores activos durante la apertura de Ajustes, Aplicaciones y apps externas. Al quedar cubierto, pausa la presentación y recupera su estado al volver. Las ventanas múltiples conservan su gestión específica.
- **Ajustes:** ventana opaca para que Android gestione la cobertura de Home.
- **FAP en Performance:** se limpia la lectura al pausar y se recupera la muestra vigente al reanudar, evitando mostrar datos obsoletos.
- **Reproducción al ocultar Home:** se conserva el salto pendiente y se suspenden las actualizaciones visuales. Si el salto se rechaza mientras Home está oculto, se limpia sin redibujar y se recupera la posición informada al volver.
- **Iconos de música:** el plazo de reintento empieza en el momento real del fallo. Los reintentos visuales se aplazan mientras Home está oculto.
- **FFT en silencio:** las amplitudes de las barras se calculan cuando la captura supera el filtro de energía, evitando trabajo innecesario en silencio.
- **Animaciones y gráficos:** se comparte la observación de la escala de animación, se reutilizan shaders y se reducen actualizaciones redundantes de texto, vinilo y fondo. Se evita invalidar el ecualizador oculto.
- **Efectos visuales:** Canvas aplica modo e intensidad juntos, el mini ecualizador actualiza sus barras a la cadencia programada y los indicadores de Performance omiten el halo metálico en WARM y HOT. Minimalista deshabilita el control de colores cálidos conservando la preferencia.
- **Recuperación de radio:** se eliminan reevaluaciones duplicadas al salir de marcha atrás y despertar por ACC en Home y Card Freeform. Se conserva la liberación explícita de captura al apagar.
- **Diagnósticos y `PerfProbe`:** `sampleInFlight` con orden estricto de locks (`sessionLock -> closeLock`) para evitar bloqueos de `exportExecutor` si un tick posterior se cuelga; `WeakReference<Window>` y guarda `DESTROYED` en `attachFrames()`; `Locale.US` en informes; `@Volatile var failure` en `PerformanceRuntimeJournal`; helper `failedExportResult()` y parser de `/proc/stat` sin `Regex` en `CpuThreadSampler`.
- **Observación OBD unificada en Home:** `HomeActivity.observeDashboardObd()` centraliza la suscripción de FAP y estado OBD para Performance y Classic.
- **Ajustes y temas:** corregida la restauración de texto al pasar de Claro a Oscuro en `SettingsHierarchyStyler`; `SettingsTabHostController.touchAncestorTabs()` evita que el LRU expulse la pestaña padre visible al ciclar subpestañas de Pantalla; `SettingsObdController` cachea etiquetas de adaptador sin nombre para evitar IPC Binder en el hilo principal y aplica `applyObdIcon()` tras el contraste.
- **Observadores, tareas periódicas y velocímetro Classic:** observadores síncronos en Home pasan de `collectLatest` a `collect`; `HomePeriodicTasksController` usa un único `launchWhileAwake()` sensible a `powerAwake`/`powerRevision`; `HomeMapFusionController.cancelTick()` evita `removeCallbacks` redundantes; `HomeStatusIconsController` actualiza la marca de tiempo al iniciar; y `ClassicSpeedometerView` omite movimientos subpíxel y reutiliza la proyección de los ticks mayores de brújula.
- **LEDs físicos de botones (Jancar AC8257):** `ThemeManager.updatePhysicalButtonsColor()` deja de usar los broadcasts inexistentes y escribe directamente `global_ledlight` en `content://com.jancar.settings.provider/settings` (modo `MANUAL = 2`, con `insert` + `update` si falta la fila para notificar al `ContentObserver` de `JANCAR IVI SERVICES`).
- **OBD CAN/DTC/Eolys y exportación:** unificado el parseo `ATH1` en `ObdCanReply`, añadidas sondas `ObdDtc` y `C4EolysProbe` (con estado `UNVALIDATED` fail-closed), `SettingsObdDiagnostic`, exportación SAF fuera de `DispatcherProvider.storage`, caché `deviceIconState` en ráfagas BLE y `accessibilityLiveRegion="polite"` en `obdProbeDetail`.
- **Cajón de apps y dock:** nuevo `DispatcherProvider.iconLoader` (`limitedParallelism(2)`), `AppIconCache` con `allocationByteCount / 1024`, downscale y caché negativa, `launchMode="singleTop"` + `|uiMode`, estado Error/Reintentar, `PAYLOAD_STYLE`, `Collator` y `contentDescription` específico en los 6 botones del dock y celdas de apps.
- **Ajustes (seguridad, fugas, Wi-Fi/GPS y accesibilidad):** guardia/confirmación en OTA y `btnExit`, aviso en `DrivingActionGuard` para `UNKNOWN`, `btnPreviewPhoneCard` solo en `BuildConfig.DEBUG`, `FLAG_KEEP_SCREEN_ON` en `onResume()`, cierre de fugas (`SettingsImageController`, `SettingsGpsController`, `SettingsAndroidTweaksController`), cabecera Wi-Fi compactada y chequeo de Ubicación en API 28, `windowSoftInputMode="adjustPan|stateHidden"` y `flagNoExtractUi` en GPS, `observeTelemetry()` combinado, `_SC_CLK_TCK` + `resourceSampler` `by lazy`, polling automático solo en `MODO_OSCURO == "auto"` y contraste ON/OFF mejorado en `SwitchCompat`/`SeekBar`.

---

## 🛠️ Detalles técnicos

<details>
<summary>Ver commits incluidos y verificación</summary>

### Commits incluidos (desde `v3.8.0`)
- `4b328e4b` — `refactor(canbus): extract alarm decoder and harden CAN diagnostics`
- `17e07b24` — `fix(obd): harden telemetry, multi-ECU scale decoding, and adapter parsing`
- `1df55b36` — `fix(settings): fix OBD button width, permission styling, and test isolation`
- `d4e4de04` — `fix(scripts): tighten fuel telemetry validation and add PSA CAN analyzer`
- `20719b1c` — `fix(canbus): enable L/100km units for fallback C4 Raise profile`
- `22c7450a` — `fix(obd): skip repeated invalid PIDs, add 0101/0121 MIL, and capture 0160`
- `e0ceb12c` — `fix(home): fall back to OBD voltage in Classic minimal dashboard`
- `3b5f98b7` — `fix(music): keep preferred app over OEM proxies and re-arm auto-launch on STR`
- `5633e8a5` — `fix(canbus): scope alarm logging to session token and fix CanCallbackGenerationTest`
- `f3eedb64` — `fix(obd): tighten ISO-TP framing, strict scale decoding, and adapter cache`
- `cd20c84a` — `fix(settings): prompt remaining permissions and polish OBD FAP card layout`
- `a1846daf` — `fix(canbus): dedupe alarms per session token and retry rejected logs`
- `e0333eb6` — `fix(startup): persist stable boot id on wake after cold start`
- `673b5977` — `feat(obd): promote MAF live, skip 015C oil, tighten ISO-TP and idle polling`
- `66193b7d` — `feat(home): add Classic OBD tachometer, swipeable motor page, and harden AngularTachoView`
- `cb986f71` — `fix(canbus): gate instant fuel display above 30 km/h and handle null alarm slots`
- `17af01c9` — `feat(obd): add rail pressure, gear estimator, UDS/DPF probes, and auto-connect retries`
- `2fa048bb` — `feat(home): smooth tacho needle, show OBD gear/rail pressure, and cut Classic jank`
- `b44b8999` — `fix(music): fix Classic radio equalizer layout, capture, and opaque background`

- `3c2b16fb` — `fix(home): preserve media operations across visibility changes`
- `8ce160d7` — `perf(home): streamline graphics and restore valid FAP readings`
- `23979cbf` — `perf(home): streamline visual effects and thermal rendering`
- `0cafdbf9` — `fix(home): deduplicate radio recovery after reverse and ACC wake`
- `4a07d812` — `fix(home,obd,settings,diagnostics): apply 3-round EGM audit hardening and cleanup`
- `09611f64` — `fix(obd): harden C4 FAP BR2/UDS probe, classic transport, and diagnostic recording`
- `5b9b1a14` — `fix(weather): tighten cache decoding, GPS admission, and network resilience`
- `9cf7be1e` — `fix(maps,music,bluetooth): harden map lifecycle, album art scaling, and BT generation`
- `ffa00e7f` — `refactor(obd): extract C4FapDecoder, validate C0 identity, and share live FAP transport`
- `0f53a7fa` — `perf(home,views): streamline observers, periodic tasks, and speedometer rendering`
- `d4db58e8` — `chore(release): bump versionCode to 65`
- `9a119182` — `fix(theme): write Jancar AC8257 panel LED color via SettingsProvider`
- `2353ca34` — `refactor(obd): unify CAN reply parsing, add DTC/Eolys probes, and harden diagnostics`
- `4c5ef7dc` — `perf(apps,dock): add dedicated icon loader, downscale cache, and harden drawer a11y`
- `9777a3bd` — `fix(settings): harden driving safety, lifecycle leaks, Wi-Fi/GPS UX, and a11y contrast`

### Verificación
- **Transiciones:** 3.633 pruebas unitarias y 28 instrumentadas en el emulador RADIO_C4 superadas. Se verificaron también los botones de Spotify, Brave y Teléfono y el retorno con Atrás. La fluidez en la radio física queda pendiente de medición.
- **Última verificación:** `3.633/3.633` pruebas unitarias de debug (`testDebugUnitTest`), `compileDebugAndroidTestKotlin` limpio y `12/12` en `scripts/test_benchmark_music.py`. Todos los archivos de producción modificados quedan por debajo de 1 000 líneas (`PerfProbe.kt`: 981, `HomeActivity.kt`: 980).
- **Cambios de efectos y radio:** 557 pruebas JVM y 26 instrumentadas de efectos superadas. La recuperación de radio se verificó con 114 pruebas dirigidas, incluido el cableado de Home y Card Freeform. La validación en radio física con ACC y audio real sigue pendiente.
- **Python:** `43/43` OK (`test_analyze_fuel_telemetry.py`).
- **Suite Android completa:** 3.613 pruebas unitarias de debug sin fallos. La validación en radio física con ACC y audio real sigue pendiente.
- **Android:** `testDebugUnitTest` verde en `hardware.canbus.*`, `hardware.obd.*`, `ui.home.dashboard.*`, `ui.home.music.*`, `ui.home.theme.*` y `ui.views.*` (`ObdProbeTest` y `HomeClassicMinimalTest` re-ejecutados tras el ajuste de regresión: `BUILD SUCCESSFUL`).

</details>
