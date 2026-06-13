# radio_problem — Widget de música muestra "Bluetooth" / "JANCAR IVI Services" en vez de "Radio"

| | |
|---|---|
| **Autor** | Claude (Anthropic) — rol Android senior |
| **Fecha** | 2026-06-12 |
| **Evidencia** | Observación en radio real + fuentes OEM descompiladas (`RADIO ANDROID/EXPORTS/JANCAR IVI SERVICES`) |
| **Estado** | Implementado. `:app:assembleDebug` + `:app:testDebugUnitTest` → BUILD SUCCESSFUL |

---

## TL;DR

La radio FM nativa (`com.jancar.radio`) **no publica MediaSession propia**. Su audio se surfacea a
través de sesiones *proxy* de otros paquetes del OEM. El launcher detecta "qué suena" leyendo
`MediaSessionManager.getActiveSessions()` y mostraba la etiqueta de ese paquete proxy →
**"JANCAR IVI Services"** (`com.jancar.services`) o **"Bluetooth"** (`com.jancar.bluetooth`).
La solución usa la señal **determinista** del head unit, `IMedia.getActiveMedia()`
(`RADIO=1`, `A2DP=7`, …), para saber realmente qué fuente está activa y mostrar **"Radio"**.

---

## 1. Síntoma

Al abrir la app de radio nativa de la radio china y volver al home del launcher, el widget de música:
- muestra **"Bluetooth"** en lugar de **"Radio"**, y
- a veces muestra **"JANCAR IVI Services"**.

## 2. Causa raíz

El launcher resuelve la reproducción actual con `MediaSessionManager.getActiveSessions()` y muestra
el **label del paquete** dueño de esa sesión (`MusicState.appName`).

En este head unit, la radio FM **no expone una MediaSession propia**. El audio se publica mediante
sesiones proxy de otros paquetes (verificado en `JANCAR IVI SERVICES/sources/com/jancar/services/media`):

- `com.jancar.services` → `MediaService` levanta una `JancarMediaSession` con tag
  `"SecondaryJanCarMediaSession"` (+ `ThirdPartyMediaSession`). Su label es **"JANCAR IVI Services"**.
- `com.jancar.bluetooth` → label **"Bluetooth"**.
- `com.jancar.music` → label **"Música Bluetooth"**.

Como la sesión activa pertenece a uno de esos paquetes (nunca a `com.jancar.radio`), el widget
enseña su nombre. La observación del usuario ("Bluetooth" / "JANCAR IVI Services") **es exactamente
el label de esos paquetes**, lo que confirma el diagnóstico.

### Por qué la protección previa no bastaba

`MusicManager` ya tenía una salvaguarda (`nativeBluetoothSourcePackages = {bluetooth, music}`), pero:

1. **`com.jancar.services` no estaba en el set** → el caso "JANCAR IVI Services" nunca se reconocía.
2. La protección solo se activaba si `paquetePreferido` **ya** era un paquete de radio nativa, lo
   cual solo ocurre si lanzas la radio **desde el tile del launcher**. Si abres la app de radio del
   OEM directamente, `paquetePreferido` no es radio, y la lógica `FIX-PKG-PREF` incluso lo
   sobrescribe con el paquete proxy al detectar reproducción → se muestra "Bluetooth".
3. La heurística de `RadioMetadataDetector` (regex de frecuencia / `" - "`) **falla** con el RDS del
   OEM (p.ej. título "Rock FM"), así que el fallback genérico tampoco lo clasifica como radio.

## 3. La señal determinista del OEM

El head unit expone la fuente de audio activa de forma exacta:

- Servicio: `com.jancar.services` / `com.jancar.services.media.MediaService`
  (acción `com.jancar.services.action.media`).
- Interfaz Binder: `com.jancar.services.media.IMedia`.
- Método: **`getActiveMedia()` → transacción `7`** (sin args; respuesta = `readException()` + `readInt()`).
- El int es un `IVIMedia.Source`: **`RADIO=1`**, `A2DP=7` (BT music), `MUSIC=0`, `AUX=5`, `NONE=-1`, etc.

Es el mismo patrón de cliente Binder pasivo de solo lectura que ya usa `JancarCarServiceClient`.

## 4. Solución implementada

### 4.1 Cliente pasivo nuevo — `JancarMediaSourceClient.kt`
`hardware/canbus/JancarMediaSourceClient.kt`. Un `object` proceso-scoped que:
- bindea el `MediaService` del OEM,
- sondea `getActiveMedia()` (~1 s) y al cambiar de sesión (`captureSnapshot()`),
- expone `source: StateFlow<Int>` y `val isRadioActive: Boolean` (= `source == RADIO`).
- No escribe, no registra callbacks, no controla la reproducción.

Arranca en `BlackBirdApplication` junto a `JancarCanBusClient` / `JancarCarServiceClient`.

### 4.2 Catálogo — `JancarAppCatalog.kt`
Nuevo set `oemProxySourcePackages = {com.jancar.services, com.jancar.bluetooth, com.jancar.music}`
y helper `isOemProxySourcePackage()`.

### 4.3 `MusicManager.kt`
Cuando `getActiveMedia()` reporta **RADIO** *y* la sesión activa pertenece a un paquete proxy/radio
nativa, ahora:
- **Etiqueta el widget como "Radio"** (`nombreFuente()` sustituye al label del proxy en todas las
  rutas de publicación).
- Lo trata como **perfil de radio** (`perfilEfectivo`) → skip/seek actúan como cambio de emisora.
- Resuelve el **tile/dock** a la app de radio (`getPaqueteActivo`) y reporta `esRadioActiva`.
- Se **refresca en caliente** al cambiar la fuente (observa el `StateFlow` de la fuente, invalida la
  caché de perfil y re-publica).

```kotlin
private fun fuenteEsRadioNativa(packageName: String?): Boolean =
    JancarMediaSourceClient.isRadioActive &&
        (JancarAppCatalog.isNativeRadioPackage(packageName) ||
            JancarAppCatalog.isOemProxySourcePackage(packageName))

private fun nombreFuente(packageName: String): String =
    if (fuenteEsRadioNativa(packageName)) "Radio" else obtenerNombreApp(packageName)
```

## 5. Por qué es seguro (no confunde BT con radio)

El discriminador es el **valor de fuente del propio OEM**, no una heurística de metadata. Si lo que
suena es Bluetooth A2DP real, `getActiveMedia()` devuelve `A2DP=7` (no `RADIO`), así que el reetiquetado
**no se dispara**. Además solo se aplica a paquetes proxy/radio del OEM: apps de terceros (Spotify,
Rock FM…) tienen su propia sesión y label correcto, intactos.

## 6. Archivos tocados

- **Nuevo:** `hardware/canbus/JancarMediaSourceClient.kt`
- **Modificado:** `BlackBirdApplication.kt` (arranque del cliente)
- **Modificado:** `hardware/apps/JancarAppCatalog.kt` (`oemProxySourcePackages` + `isOemProxySourcePackage`)
- **Modificado:** `features/music/MusicManager.kt` (`fuenteEsRadioNativa`, `nombreFuente`,
  `observarFuenteNativa`, y `perfilEfectivo` / `esRadioActiva` / `getPaqueteActivo` ahora source-aware)

## 7. Verificación

- `sh ./gradlew :app:assembleDebug :app:testDebugUnitTest` → **BUILD SUCCESSFUL**.
- En radio: abrir la radio nativa → volver al home del launcher. El widget debe mostrar **"Radio"**
  (no "Bluetooth" ni "JANCAR IVI Services"); el dock debe resolver a la app de radio; skip = emisora.
- El cliente registra `IMEDIA_ACTIVE_SOURCE source=…` en el log CAN, útil para confirmar la fuente real.

## 8. Revisión Codex — resolución (2026-06-12)

Codex revisó la primera versión y señaló 4 huecos. Verificados contra el código y resueltos:

| # | Hallazgo Codex | Veredicto | Acción |
|---|---|---|---|
| 1 | `FIX-PKG-PREF` podía persistir un proxy (`com.jancar.bluetooth`/`services`/`music`) como `paquetePreferido` cuando sonaba la radio → al parar, el dock/estado mostraba "Bluetooth". | **Válido** | Nuevo `paquetePersistibleParaSesion()`: si `fuenteEsRadioNativa`, normaliza al paquete de radio nativa (o no persiste si no hay radio instalable). Fuentes reales (BT music/terceros) se persisten igual que antes. |
| 2 | `seleccionarSesionActiva()` filtraba la sesión proxy que ahora **sí** necesitamos como soporte de estado de la radio. | **Válido** | `protegerRadioNativa` ahora exige además `!JancarMediaSourceClient.isRadioActive`: con radio activa no se filtra el proxy, se selecciona y se reetiqueta como "Radio". |
| 3 | Rama `tieneCancionReal` de `publicarEstadoRadio()` seguía usando `obtenerNombreApp(packageName)`. | **Válido** (un caso se me escapó) | Cambiado a `nombreFuente(packageName)`. |
| 4 | `siguienteEmisora()/emisoraAnterior()` hacían `return` sin controller, perdiendo el cambio de emisora. | **Válido (menor)** | Si no hay controller pero `isRadioActive`, se envía `FM_SEEK` (helper `enviarFmSeek`). Además, la radio-vía-proxy ahora usa `GENERIC_NATIVE_RADIO_PROFILE` (`usaSkipParaEmisora=false`) → se controla por `FM_SEEK` igual que la app de radio real, no por `skipToNext` sobre la sesión proxy. |

Desviación deliberada respecto al parche de Codex: su helper devolvía `null` para *cualquier*
paquete proxy fuera de radio, lo que dejaría de fijar el dock al usar Bluetooth A2DP real. Mantengo
el comportamiento previo para fuentes reales (solo intervengo el caso radio) para no romper BT music.

`:app:assembleDebug` + `:app:testDebugUnitTest` → **BUILD SUCCESSFUL** tras los 4 cambios.

## 9. Pendiente / no verificado

El usuario mencionó también que "se para" al entrar al home. No se ha podido reproducir/confirmar si
es la reproducción o el widget lo que se congela. Si persiste tras este build, capturar una sesión de
log CAN durante el fallo (ahora incluye `IMEDIA_ACTIVE_SOURCE`) para trazarlo.
