# COLOR SYSTEM — BL-LAUNCHER
### Paleta completa día/noche · Android res/values/colors.xml

---

## [0. FILOSOFÍA DE COLOR]

La paleta está diseñada para:
- **Legibilidad en sol directo** — contraste mínimo 4.5:1 en todos los textos
- **Confort nocturno** — fondos oscuros que no deslumbren al conducir
- **Reconocimiento inmediato** — colores de alerta universalmente reconocibles
- **Eficiencia GPU** — colores sólidos sin transparencias innecesarias

Reglas de uso:
- En componentes nuevos, prefiere tokens (`@color/nombre`) o colores expuestos
  por `ThemeManager`.
- En cambios pequeños sobre layouts existentes, no migres todos los hex si eso
  aumenta el riesgo. Mantén la coherencia local y deja la migración para un
  cambio dedicado.
- Todos los hex estables de esta guía deberían vivir en `res/values/colors.xml`
  cuando se conviertan en tokens reutilizables.
- Los overrides de noche van en `res/values-night/colors.xml` si se usan
  recursos Android de noche. BL-LAUNCHER también tiene temas propios gestionados
  por `ThemeManager`.
- No inventes colores fuera de esta paleta sin actualizar este documento o
  justificarlo como color dinámico de carátula/estado del vehículo.

---

## [1. PALETA BASE — MODO DÍA]

### Fondos
```xml
<!-- res/values/colors.xml -->

<!-- Fondo principal de pantalla -->
<color name="bg_primary">#0D0D0D</color>

<!-- Fondo de tarjetas, paneles y superficies elevadas -->
<color name="bg_surface">#1A1A1A</color>

<!-- Fondo de elementos secundarios (inputs, chips) -->
<color name="bg_secondary">#242424</color>

<!-- Overlay semitransparente para modales/dialogs -->
<!-- Nota: usar con precaución, máximo 1 capa alpha activa simultánea -->
<color name="bg_overlay">#CC000000</color>

<!-- Separadores y bordes -->
<color name="bg_divider">#2E2E2E</color>
```

> **Nota de diseño:** Los fondos son oscuros incluso en modo día. En un Head Unit el conductor ve la pantalla en entornos con luz muy variable. Un fondo oscuro reduce la fatiga visual, el deslumbramiento nocturno y el consumo de energía en pantallas AMOLED/TFT de bajo coste.

### Texto
```xml
<!-- Texto principal — títulos, datos críticos, velocidad -->
<color name="text_primary">#F2F2F2</color>

<!-- Texto secundario — etiquetas, subtítulos, unidades -->
<color name="text_secondary">#A0A0A0</color>

<!-- Texto terciario — hints, placeholders -->
<color name="text_tertiary">#606060</color>

<!-- Texto desactivado — controles inactivos -->
<color name="text_disabled">#3D3D3D</color>

<!-- Texto sobre acento — texto blanco sobre botones de color -->
<color name="text_on_accent">#FFFFFF</color>

<!-- Texto sobre fondo claro (uso excepcional) -->
<color name="text_on_light">#0D0D0D</color>
```

### Acento principal
```xml
<!-- Acento primario — botón activo, foco, selección -->
<!-- Azul eléctrico: visible de día, no deslumbra de noche -->
<color name="accent_primary">#1E88E5</color>

<!-- Variante oscura del acento (pressed state) -->
<color name="accent_primary_dark">#1565C0</color>

<!-- Variante clara del acento (indicadores, chips) -->
<color name="accent_primary_light">#42A5F5</color>
```

### Alertas y estados del vehículo
```xml
<!-- Advertencia — velocidad límite próxima, temperatura alta -->
<color name="accent_warning">#FFB300</color>

<!-- Peligro / error — alerta crítica del vehículo, exceso de velocidad -->
<color name="accent_danger">#E53935</color>

<!-- Éxito / OK — sistema en buen estado, conexión activa -->
<color name="accent_success">#43A047</color>

<!-- Información neutral -->
<color name="accent_info">#039BE5</color>
```

### Indicadores específicos del vehículo
```xml
<!-- RPM — aguja de motor -->
<color name="vehicle_rpm">#1E88E5</color>

<!-- RPM zona roja — zona de sobrevolución -->
<color name="vehicle_rpm_redline">#E53935</color>

<!-- Velocidad — display numérico principal -->
<color name="vehicle_speed">#F2F2F2</color>

<!-- Temperatura motor — fría -->
<color name="vehicle_temp_cold">#42A5F5</color>

<!-- Temperatura motor — normal -->
<color name="vehicle_temp_normal">#43A047</color>

<!-- Temperatura motor — alta -->
<color name="vehicle_temp_hot">#E53935</color>

<!-- Combustible — nivel normal -->
<color name="vehicle_fuel_normal">#43A047</color>

<!-- Combustible — nivel bajo -->
<color name="vehicle_fuel_low">#FFB300</color>

<!-- Combustible — nivel crítico -->
<color name="vehicle_fuel_critical">#E53935</color>

<!-- Indicadores de puertas / estado -->
<color name="vehicle_door_open">#FFB300</color>
<color name="vehicle_door_closed">#43A047</color>
```

### Íconos
```xml
<!-- Ícono activo / seleccionado -->
<color name="icon_active">#F2F2F2</color>

<!-- Ícono inactivo / no seleccionado -->
<color name="icon_inactive">#606060</color>

<!-- Ícono de acento (destacado) -->
<color name="icon_accent">#1E88E5</color>

<!-- Ícono de alerta -->
<color name="icon_warning">#FFB300</color>

<!-- Ícono de peligro -->
<color name="icon_danger">#E53935</color>
```

---

## [2. PALETA — MODO NOCHE]

Los overrides de noche van en `res/values-night/colors.xml`.
Android aplica estos valores automáticamente cuando el sistema está en modo oscuro
o cuando se activa manualmente el modo noche del vehículo.

```xml
<!-- res/values-night/colors.xml -->

<!-- Fondos aún más oscuros — reduce deslumbramiento nocturno -->
<color name="bg_primary">#080808</color>
<color name="bg_surface">#111111</color>
<color name="bg_secondary">#181818</color>
<color name="bg_divider">#222222</color>

<!-- Texto ligeramente atenuado — menos contraste agresivo de noche -->
<color name="text_primary">#D9D9D9</color>
<color name="text_secondary">#888888</color>
<color name="text_tertiary">#505050</color>

<!-- Acento atenuado de noche — evita el deslumbramiento azul -->
<color name="accent_primary">#1565C0</color>
<color name="accent_primary_light">#1E88E5</color>

<!-- Alertas atenuadas de noche — mantienen urgencia sin deslumbrar -->
<color name="accent_warning">#E65100</color>
<color name="accent_danger">#C62828</color>
```

> **Por qué el modo noche atenúa los azules:** La luz azul intensa de noche afecta más a la visión adaptada a la oscuridad. Atenuar el acento azul mantiene la identidad visual sin comprometer la visión periférica del conductor.

---

## [3. COLORES PROHIBIDOS EN ESTE PROYECTO]

```
❌ Blanco puro (#FFFFFF) como fondo — deslumbra de noche
❌ Negro puro (#000000) como texto sobre fondo oscuro — usa #F2F2F2
❌ Rojo (#FF0000) para decoración — reservado exclusivamente para peligro crítico
❌ Verde (#00FF00) saturado — reservado para estados OK del vehículo
❌ Cualquier color con alpha <80% en texto — ilegible en sol directo
❌ Gradients de más de 2 colores — coste GPU innecesario
❌ Gradients en vistas que se redibujan >10 veces/segundo
```

---

## [4. CONTRASTES MÍNIMOS — VERIFICACIÓN OBLIGATORIA]

Antes de aprobar cualquier combinación texto/fondo, verifica:

| Combinación | Contraste mínimo | Uso |
|---|---|---|
| text_primary sobre bg_primary | ≥ 7:1 | Datos críticos (velocidad, RPM) |
| text_primary sobre bg_surface | ≥ 7:1 | Texto de interfaz |
| text_secondary sobre bg_primary | ≥ 4.5:1 | Etiquetas secundarias |
| text_on_accent sobre accent_primary | ≥ 4.5:1 | Texto en botones |
| accent_warning sobre bg_primary | ≥ 4.5:1 | Alertas visibles de día |
| accent_danger sobre bg_primary | ≥ 4.5:1 | Alertas críticas |

> Si no puedes verificar el ratio de contraste, usa [WebAIM Contrast Checker](https://webaim.org/resources/contrastchecker/) con los hex de esta guía.

---

## [5. CÓMO IMPLEMENTAR EN ANDROID]

### res/values/colors.xml (estructura completa)
Copia todos los colores de la Sección [1] en este archivo.
No añadas colores sueltos en otros archivos — centraliza aquí.

### res/values-night/colors.xml
Solo incluye los overrides de la Sección [2].
No repitas los colores que no cambian entre modo día y noche.

### Uso en XML de layout
```xml
<!-- Preferido en componentes nuevos -->
android:background="@color/bg_surface"
android:textColor="@color/text_primary"

<!-- Aceptable solo en cambio pequeño sobre layout existente si evita una
     migración amplia de bajo valor -->
android:background="#1A1A1A"
android:textColor="#F2F2F2"
```

### Uso en Kotlin / Custom View
```kotlin
// Preferido — resuelve el color respetando recursos/tema
val color = ContextCompat.getColor(context, R.color.accent_primary)

// En BL-LAUNCHER, para temas runtime usa ThemeManager cuando aplique
val themeColor = ThemeManager.getThemeColors(themeName).accent
```
