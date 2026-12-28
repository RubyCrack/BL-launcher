versionCode: 65

# BlackBird Launcher v3.8.1 — Pre-release

> **Fecha**: 2026-12-28

> [!NOTE]
> **Canal pre-release.** Entrega preliminar de la serie **v3.8.1** centrada en diagnósticos OBD-II / C4 (FAP, DTC, Eolys, rail y marcha estimada), consumo filtrado (`> 30 km/h`), fluidez de Classic minimal y Home, seguridad en marcha en Ajustes, accesibilidad del cajón de aplicaciones/dock y LEDs físicos en radios Jancar AC8257.

---

## Resumen rápido

- **OBD2 y C4:** parseo CAN `ATH1` unificado, sondas DTC y Eolys, presión de rail (`0123`), marcha estimada y lectura manual de FAP compartiendo el transporte en vivo.
- **Consumo y CANBus:** consumo instantáneo visible solo `> 30 km/h` con la misma cadena `CAN ?: OBD ?: GPS` y manejo seguro de alarmas PSA con slots nulos.
- **Ajustes y seguridad:** confirmación/guardia en marcha para OTA y `btnExit`, aviso en estado `UNKNOWN`, `btnPreviewPhoneCard` solo en debug, `FLAG_KEEP_SCREEN_ON` al volver, corrección de fugas y mejoras de Wi-Fi/GPS.
- **Cajón de apps y dock:** carga de iconos en dispatcher dedicado, caché con downscale y negativos, `singleTop`, estado Error/Reintentar y etiquetas de accesibilidad en dock y celdas.
- **Rendimiento y audio:** tacómetro amortiguado, menos *jank* en Classic minimal, ecualizador de radio corregido, estabilidad de Spotify frente a proxies OEM y control directo de LEDs Jancar.

---

## Novedades y mejoras por área

### 🚘 CANBus y consumo
- **Consumo filtrado por velocidad (`> 30 km/h`):** `InstantConsumptionPolicy.forDisplay()` oculta el consumo instantáneo cuando la velocidad es `<= 30 km/h` o no está disponible, usando `CAN ?: OBD ?: GPS` tanto para el instantáneo como para la media (`CarTelemetryManager`). `CONSUMPTION_RESOLUTION` conserva el valor `raw` junto con `displayFiltered`.
- **Alarmas PSA:** `JancarCanAlarmDecoder` omite entradas `Parcelable` nulas sin descartar alertas válidas.
- **Scripts:** `scripts/analyze-fuel-telemetry.py` alineado al umbral `> 30 km/h` y nuevo analizador CAN PSA.

### 🔌 OBD2, FAP/DPF, DTC y Eolys
- **Parseo CAN y sondas C4:** unificado el parseo `ATH1` en `ObdCanReply`; añadidas sondas `ObdDtc` y `C4EolysProbe` (con estado `UNVALIDATED` *fail-closed*) y `SettingsObdDiagnostic`.
- **Presión de rail (`0123`) y velocidad (`010D`):** sustituye `0111` en Classic minimal; ante timeout/`IOException`, `0123` reintenta como máximo una vez a los `30 s` (`2 → 1 → 3`).
- **Marcha estimada:** nuevo `ObdGearEstimator` calibrado para C4 II HDi de 5 marchas con confirmación de 2 muestras.
- **FAP / DPF (C4 B7):** extraído `C4FapDecoder` con validación `21FE` en `10C0`, longitud ISO-TP dinámica de 12 bits (`>= 29 B` en `21CB8001` con rollover SN en `ObdHexDecoder`), reutilización del transporte vivo en **Leer FAP**, trazas `OBD_FAP` en grabación automática y valores crudos `22D5xx` en Ajustes.
- **Exportación y UX OBD:** exportación SAF fuera de `DispatcherProvider.storage`, caché `deviceIconState` para evitar `applyObdIcon()` repetido en ráfagas BLE y `accessibilityLiveRegion="polite"` en `obdProbeDetail`.
- **Autoconexión y `0101`/`0121`:** reintento cada `15 s` durante 3 min (12 intentos, incluido `BLUETOOTH_UNAVAILABLE`) y luego cada `60 s`; lectura única multi-ECU de `0101`/`0121` y respaldo de `0142` a `ATRV`.

### 🏎️ Classic OBD, Performance y efectos
- **Tacómetro amortiguado:** `TachoDynamics` con física amortiguada crítica, límite de `20 fps` (`50 ms`) en Classic minimal, reconstrucción selectiva de *shaders* y umbral `1f` consistente en `AngularTachoView`.
- **Classic minimal sin *jank*:** tarjetas pre-mezcladas opacas, *glows* (`neon`/`thermal`/`metal`) desactivados en `minimal`, `RadioWaveView` opaco sin degradado cuando `!isThermalGlowEnabled` y `postOnAnimationDelayed` en `RadioWaveView`/`MiniEqualizerView`.
- **Performance y efectos:** se limpia la lectura FAP al pausar y se recupera al reanudar; Canvas aplica modo e intensidad juntos; indicadores sin halo metálico en `WARM`/`HOT`; batería con `resolveBatteryVoltage()` (`0142` / `ATRV`).

### 🎵 Música, radio y Spotify
- **Ecualizador de radio:** `ClassicMusicPanelLayout` ubica `radioWaveView` a la derecha del álbum evitando recortes/solapes; `RadioWaveView` pausa captura con tamaño `0×0` y el fondo en Classic es opaco (`alpha = 1f`) en radio y `0.72` en apps de música.
- **Spotify y STR:** protección frente a proxies OEM (`com.jancar.services`) y rearmado de auto-launch tras `ACC_OFF → ACC_ON`.
- **Reproducción y recuperación:** `HomeVinylController` usa `postOnAnimationDelayed` con guardas de ciclo de vida; `HomeMusicBackdropController` comparte `lifecycleScope`; FFT omitida en silencio; eliminadas reevaluaciones duplicadas de radio tras marcha atrás y despertar por ACC.

### 📱 Cajón de aplicaciones y dock
- **Iconos y caché:** nuevo `DispatcherProvider.iconLoader` (`limitedParallelism(2)`); `AppIconCache` mide tamaño real con `allocationByteCount / 1024`, reescala iconos grandes y cachea fallos negativos.
- **Fluidez y estabilidad:** `launchMode="singleTop"` + `|uiMode`, estado Error con botón Reintentar, `PAYLOAD_STYLE` en `AppsAdapter`, `loadLabel` aislado con `runCatching`, ordenación `Collator` y `touchMotionEnabled` cacheado en `onResume()`.
- **Accesibilidad:** `contentDescription` específico en los 6 botones de `layout_bottom_dock.xml`, rol `Button` y acción de pulsación larga en celdas de apps, `accessibilityHeading` y mejoras de espaciado/scroll.

### ⚙️ Ajustes, seguridad en marcha y accesibilidad
- **Seguridad:** confirmación y `DrivingActionGuard` en instalación OTA y `btnExit`; aviso explícito cuando el estado de conducción es `UNKNOWN`; `btnPreviewPhoneCard` visible solo en `BuildConfig.DEBUG`.
- **Ciclo de vida y fugas:** `FLAG_KEEP_SCREEN_ON` aplicado en `SettingsActivity.onResume()`; cierre de diálogos y limpieza en `SettingsGpsController`, `SettingsImageController` (sin ciclo `WeakHashMap` ni retención de `wallpaperMutex`), `SettingsAndroidTweaksController` (`unbind()`) y guardas `isFinishing || isDestroyed` en popups de música.
- **Wi-Fi y GPS:** cabecera Wi-Fi compactada para `listaRedes` y chequeo de Ubicación/permiso en API 28; `windowSoftInputMode="adjustPan|stateHidden"`, `flagNoExtractUi`, `hint`, `labelFor` y normalización `,` → `.` en GPS.
- **Avanzado y apariencia:** `observeTelemetry()` combina `health` + CAN + CarService + MCU; `SettingsResourceSampler` usa `_SC_CLK_TCK` y `by lazy`; polling automático de tema activo solo en `MODO_OSCURO == "auto"`; contraste ON/OFF mejorado en `SwitchCompat`/`SeekBar`; avatar de Perfil sensible al tema y `contentDescription` en los 6 switches de Movimiento.

### 🏠 Home, transiciones y hardware Jancar
- **Transiciones y observadores:** Home conserva vinilo, fondo e indicadores durante aperturas de Ajustes, Aplicaciones y apps externas; Ajustes usa ventana opaca; observadores síncronos migrados de `collectLatest` a `collect`; `HomePeriodicTasksController` usa un único `launchWhileAwake()`.
- **Diagnósticos y `PerfProbe`:** `sampleInFlight` con orden estricto de locks (`sessionLock -> closeLock`), `WeakReference<Window>`, `Locale.US`, parser `/proc/stat` sin `Regex` y `@Volatile var failure` en `PerformanceRuntimeJournal`.
- **LEDs físicos (Jancar AC8257):** `ThemeManager.updatePhysicalButtonsColor()` escribe `global_ledlight` en `content://com.jancar.settings.provider/settings` (modo `MANUAL = 2`, con `insert` + `update` si falta la fila).

---

## 🛠️ Detalles técnicos

<details>
<summary>Ver commits incluidos (desde v3.8.0) y verificación</summary>

### Commits incluidos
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
- **Última batería dirigida (OBD, Ajustes, Cajón, Home):** `1.792` pruebas ejecutadas (`3` contratos restaurados y re-verificados en verde); único fallo restante: `SettingsPalettePolicyTest` (`ThemeManager.<clinit>` / `Uri.parse not mocked`), preexistente y ajeno a estos cambios.
- **Suite previa completa y emulador:** `3.633/3.633` pruebas unitarias de debug, `28` instrumentadas en RADIO_C4, `12/12` en `scripts/test_benchmark_music.py` y `43/43` en `test_analyze_fuel_telemetry.py`.
- **Pendiente:** validación en radio Android 9 física (`1024×600` / `800×480 hdpi`, PowerVR GE8300, ACC/audio real y ELM327/BLE en coche).

</details>
