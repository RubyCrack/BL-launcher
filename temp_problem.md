# temp_problem — Temperatura exterior CANbus (revisión de PROPUESTA_CODEX)

| | |
|---|---|
| **Autor** | Claude (Anthropic) — rol Android senior |
| **Fecha** | 2026-06-12 |
| **Revisa** | `PROPUESTA_CODEX.md` |
| **Evidencia** | Logs reales (`canbus_2026-06-12_19-22-58.txt`, `diagnostic_2026-06-12_19-23-10.txt`) + fuentes OEM descompiladas (`RADIO ANDROID/EXPORTS/INFORMACION DE VEHICULO`) |
| **Build** | Pendiente (cambio propuesto, no aplicado) |

---

## TL;DR

Codex acertó el **síntoma** (76 °C contaminaba la UI del tiempo) pero falló la **causa raíz**. El `76` **no es basura**: es el valor **codificado** del canbox AutoAI, que transmite `ambient = °C_real + 40`. La decodificación correcta es `°C = valor − 40`, es decir **`76 − 40 = 36 °C`**, que coincide con los ~31 °C reales (sensor exterior frontal con calor residual). El parche de Codex (descartar por rango `−45..65`) **tira una lectura válida** y, en esta radio, deja el launcher **sin ninguna fuente CAN de temperatura exterior** (Jancar ICar = 255 = desconocido). La corrección es **decodificar `−40` y luego validar rango**.

---

## 1. Contexto y datos reales

Prueba en radio (pantalla con voltaje, coche parado, ~31 °C fuera). El log CAN muestra el campo `ambient` **estable en `76.0`** durante toda la sesión (8 callbacks idénticos), mientras casi todo lo demás es el centinela inválido `-2147483648` / `-2.14748365E9`:

```
CALLBACK_DASHBOARD ... coolant=-2.14748365E9 inlet=-2.14748365E9 ambient=76.0 ...
ICAR_SAMPLE ... outsideTempRaw=255
```

Diagnóstico: `[native_can] ambientTemp=76`, `[jancar_icar] outsideTempRaw=255`, `thermalTempC=74`.

Conclusión inmediata: `ambient=76.0` es un dato **deliberado y constante**, no ruido. Hay que interpretarlo, no descartarlo.

## 2. Dónde lo documenta el OEM (el hallazgo)

Hay **cuatro evidencias convergentes** en el firmware de fábrica:

### (a) Definición de codificación — `DashBoardInfo.setAmbientTemp()` *(prueba dura)*
`INFORMACION DE VEHICULO/sources/com/autoai/canbus/DashBoardInfo.java:197`

```java
public void setAmbientTemp(float f) {
    if (f <= -85.0f)      f = -85.0f;     // clamp inferior
    else if (f >= 175.0f) f = 175.0f;     // clamp superior
    this.ambientTemp = f + 40.0f;         // ← ALMACENA (°C_real + 40)
}
public float getAmbientTemp() { return this.ambientTemp; }   // sin conversión (línea 193)
```

El canbox **suma 40** al Celsius real antes de meterlo en el parcel, y el getter devuelve el valor crudo. Por tanto, el valor que lee el launcher = `°C_real + 40`. **Decodificar = valor − 40.** Con el clamp, `°C_real ∈ [−85, 175]` ⇒ `valor_almacenado ∈ [−45, 215]`.

### (b) Etiqueta de depuración — `CanInfoActivity.java:61`
El volcado de diagnóstico del propio OEM rotula este campo **distinto** a los otros tres de temperatura:

```
水箱/冷却液温度 °C            coolantTemp=…     ← ya en °C
机油温度 °C                  engineOilTemp=…   ← ya en °C
进气温度 °C                  inletTemp=…       ← ya en °C
环境温度 0~215:-40°~175°      ambientTemp=…     ← CODIFICADO: 0~215 ⇒ -40°~175°
```

«环境温度» = temperatura ambiente. La anotación `0~215:-40°~175°` confirma el offset (pendiente lineal `215/215 = 1` ⇒ `°C = valor − 40`).

### (c) Convención `−40` en los protocolos por marca *(corroboración)*
Múltiples protocolos calculan temperatura exterior/ambiente con el mismo offset `−40`:
- `reardisplay/HdRearDisplayProtocol.java:176` → `carInfo.outsideTemp = b4 - 40;`
- `jac/ReJacProtocolSingle.java:218` → `mOutCarTemp = byteToInt(b9) - 40.0f;`
- `base/protocol/Xxx/ReProtocol.java:298,554` → `mOutCarTemp = byteToInt(bN) - 40.0f;`
- `korea/OdKoreaProtocol.java:573`, etc.

El `−40` es la convención estándar de este stack CAN para temperatura de aire exterior.

### (d) Comprobación empírica
`76 − 40 = 36 °C` vs. ~31 °C reales. Un sensor exterior (típicamente en el paragolpes/rejilla) leyendo ~5 °C de más con el coche parado y calor residual es normal. En cambio **76 °C de aire exterior es físicamente imposible**: la decodificación convierte lo imposible en lo plausible. Eso cierra el caso.

> Nota de honestidad: las 4 evidencias son consistentes, pero el ajuste fino descansa en **un solo punto** (76→36 vs ~31). La definición `+40` del setter es autoritativa; aun así conviene la confirmación de §6.

## 3. Diagnóstico de `PROPUESTA_CODEX`

**Acierta:**
- El `76` estaba pisando la temperatura meteorológica real en `HomeActivity`. ✔
- `outsideTempRaw=255` (Jancar ICar) = desconocido. ✔
- `thermalTempC=74` es CPU/placa, no exterior. ✔
- Desacoplar la temperatura CAN del origen weather para que un valor malo no sobrescriba la API. **Buena defensa — se mantiene.** ✔

**Falla:**
- **Causa raíz:** trata el `76` como «basura / mal escalado / no fiable». Es un valor **codificado** (`°C + 40`), no basura.
- **El parche es un supresor ciego:** validar el crudo contra `−45..65 °C` simplemente descarta el `76`. En esta radio, donde Jancar ICar da `255`, eso **deshabilita por completo** la temperatura exterior CAN → el launcher depende siempre de la API weather, tirando una lectura que sí existía (~36 °C).

## 4. Corrección propuesta

Decodificar **primero** (el offset AutoAI), **luego** validar rango. Punto exacto: `JancarCanBusClient.readDashboard` (que es quien lee el parcel `DashBoardInfo` del AutoAI).

```kotlin
// El canbox AutoAI transmite ambient = (°C_real + 40), con °C_real clamp ∈ [-85,175]
// ⇒ valor_almacenado ∈ [-45,215].  Ref: DashBoardInfo.setAmbientTemp() { ambientTemp = f + 40 }.
// Decodificar = valor - 40; después validar banda exterior sensata.
private fun Float.toExteriorTemperatureInt(): Int {
    if (!isFinite() || this <= INVALID_TEMPERATURE_THRESHOLD) return UNKNOWN_INT
    val stored = toInt()
    if (stored !in AMBIENT_STORED_MIN..AMBIENT_STORED_MAX) return UNKNOWN_INT   // -45..215
    val celsius = stored - AMBIENT_TEMP_OFFSET_C                                // -40
    return celsius.takeIf { it in EXTERIOR_TEMP_MIN_C..EXTERIOR_TEMP_MAX_C } ?: UNKNOWN_INT
}

private const val AMBIENT_TEMP_OFFSET_C = 40
private const val AMBIENT_STORED_MIN = -45
private const val AMBIENT_STORED_MAX = 215
```

Resultado con los logs actuales: `76 → 36 °C`, pasa la banda `−45..65`, la UI muestra una temperatura exterior CAN **real** en lugar de nada.

**Qué se conserva de Codex (sin cambios):**
- El desacople CAN ↔ weather en `CarTelemetryManager` (que un valor malo no pise la API).
- `CarTelemetryManager.isValidExteriorTempC` como red de seguridad final sobre el Celsius **ya decodificado** (recibe 36, no 76).
- El decodificador `decodeJancarOutsideTempC` para el **otro** origen (Jancar ICar, transacción 24, formato de bits `IVICar.OutsideTemp`); es correcto y devuelve `null` aquí porque el raw es `255`. No se toca.

> Importante: son **dos formatos distintos** de temperatura exterior. (1) Dashboard nativo AutoAI → offset `+40`. (2) Jancar ICar `outsideTempRaw` → formato byte-alto/bajo con bits de unidad y medio grado. El parche de Codex aplicaba la misma banda cruda a ambos; la decodificación correcta es específica por origen.

## 5. Impacto / riesgo

- Cambio aislado a una única función de `JancarCanBusClient` (helper de solo lectura). Sin escrituras CAN/MCU.
- Si algún día un canbox enviara ambient **ya** en °C real (no debería, el setter es uniforme), un valor real como `31` se decodificaría a `−9` y la banda lo dejaría pasar como erróneo. Riesgo bajo y detectable; ver §6.

## 6. Verificación recomendada

1. **Build + tests:** `sh ./gradlew :app:assembleDebug` y `:app:testDebugUnitTest`.
2. **Confirmar el offset con un 2º punto** a temperatura claramente distinta (p. ej. mañana ~10 °C):
   - Si el log muestra `ambient ≈ 50` (`50 − 40 = 10` ✔) → offset `−40` confirmado.
   - Si muestra `ambient ≈ 10` → vendría ya en °C y habría que quitar el offset y solo validar banda.
3. **En radio:** con el parche, la UI debe mostrar ~36 °C desde CAN (no 76, no «—»), y no debe pisar weather si el valor saliera fuera de banda.

## 7. Resumen

| | PROPUESTA_CODEX | PROPUESTA_CLAUDE |
|---|---|---|
| Naturaleza del `76` | Basura / no fiable | Codificado (`°C + 40`) |
| Acción sobre `76` | Descartar (banda `−45..65` sobre el crudo) | Decodificar → `36 °C` → validar banda |
| Fuente CAN exterior en esta radio | Queda **deshabilitada** | **Operativa** (~36 °C) |
| Desacople CAN↔weather | Sí (correcto) | Se conserva |
| Jancar ICar (255) | Ignorar | Ignorar (decode de bits intacto) |
| Evidencia | Inferida de logs | `DashBoardInfo.setAmbientTemp` `+40` + etiqueta OEM + protocolos `−40` + empírico |
