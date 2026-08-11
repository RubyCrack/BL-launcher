# TYPOGRAPHY SYSTEM — BL-LAUNCHER
### Escala tipográfica · Familias · Estilos Android

---

## [0. FILOSOFÍA TIPOGRÁFICA]

La tipografía de un HMI automotriz tiene una sola misión:
**que el conductor lea el dato correcto en menos de 1.5 segundos.**

Reglas base:
- **Menos es más** — máximo 3 tamaños distintos en una misma pantalla.
- **Sin adornos** — nada de cursivas, nada de decoraciones, nada de efectos de texto.
- **Jerarquía clara** — el dato más importante debe verse al doble de tamaño que el secundario.
- **Sin fuentes descargadas de red** — solo fuentes del sistema o incluidas en el APK.

---

## [1. FAMILIA TIPOGRÁFICA]

### Fuente principal: Roboto / sistema Android
Roboto es la fuente del sistema en Android 9. No requiere descarga, no añade peso al APK, el sistema la renderiza de forma optimizada.

```xml
<!-- En styles.xml, no declares fontFamily si usas Roboto — es el default -->
<!-- Solo declara cuando necesites un peso específico -->
android:fontFamily="sans-serif"          <!-- Roboto Regular -->
android:fontFamily="sans-serif-medium"   <!-- Roboto Medium -->
android:fontFamily="sans-serif-condensed" <!-- Roboto Condensed — para datos numéricos -->
```

### Fuente para datos numéricos: Roboto Condensed
Para velocidad, RPM, temperatura y cualquier dato numérico grande, usa Roboto Condensed.
Es más estrecha y permite mostrar números grandes sin ocupar todo el ancho.

```xml
android:fontFamily="sans-serif-condensed"
```

### Fuente existente en BL-LAUNCHER: Montserrat
El proyecto ya usa Montserrat en Settings, perfiles y algunos labels de marca.
No la sustituyas de forma masiva por Roboto. Mantén Montserrat cuando:
- El componente ya pertenece a Settings/perfiles.
- El texto es una etiqueta o botón no crítico de conducción.
- Cambiar la fuente crearía inconsistencia visual.

Usa Roboto/sans-serif-condensed para datos numéricos críticos, gauges, velocidad,
RPM y lecturas que deban cambiar rápido sin saltos visuales.

### Fuentes prohibidas en este proyecto
```
❌ Fuentes descargadas via DownloadableFonts (requieren red, latencia variable)
❌ Fuentes custom en assets/ >500KB (impacto en RAM y tiempo de carga)
❌ Fuentes con serif (Times, Georgia) — difíciles de leer a golpe de vista
❌ Fuentes monospace para UI general (solo aceptables en consola/debug)
❌ Más de 2 familias tipográficas simultáneas en la misma pantalla
```

---

## [2. ESCALA TIPOGRÁFICA — SP EXACTOS]

En componentes nuevos, prefiere tokens en `res/values/dimens.xml`.
En cambios pequeños sobre layouts existentes, puedes mantener valores `sp`
locales si migrarlos aumenta el riesgo o el alcance.

```xml
<!-- res/values/dimens.xml — sección tipográfica -->

<!-- XS: etiquetas mínimas, unidades de medida junto a datos grandes -->
<!-- Solo lectura, nunca para texto interactivo -->
<dimen name="text_xs">12sp</dimen>

<!-- SM: texto secundario, subtítulos, hints, timestamps -->
<dimen name="text_sm">14sp</dimen>

<!-- MD: texto de interfaz estándar, labels de botones, menús -->
<dimen name="text_md">16sp</dimen>

<!-- LG: datos de conducción importantes, nombre de fuente de audio -->
<dimen name="text_lg">20sp</dimen>

<!-- XL: velocidad actual, temperatura, hora -->
<dimen name="text_xl">28sp</dimen>

<!-- XXL: dato único en pantalla completa, display de velocidad principal -->
<dimen name="text_xxl">40sp</dimen>

<!-- HERO: solo para el número central del velocímetro digital -->
<dimen name="text_hero">64sp</dimen>
```

### Cuándo usar cada tamaño

| Token | Uso correcto | Uso incorrecto |
|---|---|---|
| `text_xs` | Unidad "km/h" junto a número grande, etiqueta de eje en gráfica | Texto que el usuario debe leer activamente |
| `text_sm` | Nombre de artista bajo el título de canción, hint en buscador | Alertas o datos de conducción |
| `text_md` | Nombre de app en launcher, label de botón, ítem de menú | Dato de velocidad o RPM |
| `text_lg` | Temperatura exterior, hora, porcentaje de batería | Etiquetas decorativas |
| `text_xl` | Velocidad en widget pequeño, temperatura del motor | Texto de párrafo largo |
| `text_xxl` | Velocidad en pantalla principal, altitud | Cualquier texto secundario |
| `text_hero` | Único número en pantalla de velocímetro | Cualquier otra cosa |

---

## [3. PESOS TIPOGRÁFICOS]

Usa el mínimo de pesos posible para no saturar la memoria de fuentes:

```xml
<!-- Normal — la inmensa mayoría del texto -->
android:textStyle="normal"

<!-- Medium (negrita suave) — etiquetas de botón activo, dato destacado -->
android:fontFamily="sans-serif-medium"

<!-- Bold — solo alertas críticas y un único elemento destacado por pantalla -->
android:textStyle="bold"
```

**Regla:** máximo 2 pesos distintos en una misma pantalla.

---

## [4. ESTILOS PREDEFINIDOS — res/values/styles.xml]

Define estos estilos base y úsalos en todos los layouts.
Esto evita duplicar atributos y facilita cambios globales.

```xml
<!-- res/values/styles.xml -->

<!-- Dato crítico de conducción: velocidad, RPM display -->
<style name="Text.DriveData.Hero">
    <item name="android:fontFamily">sans-serif-condensed</item>
    <item name="android:textSize">@dimen/text_hero</item>
    <item name="android:textColor">@color/text_primary</item>
    <item name="android:textStyle">normal</item>
    <item name="android:includeFontPadding">false</item>
</style>

<!-- Dato principal: velocidad secundaria, temperatura -->
<style name="Text.DriveData.Large">
    <item name="android:fontFamily">sans-serif-condensed</item>
    <item name="android:textSize">@dimen/text_xxl</item>
    <item name="android:textColor">@color/text_primary</item>
    <item name="android:textStyle">normal</item>
    <item name="android:includeFontPadding">false</item>
</style>

<!-- Unidades junto a dato grande: "km/h", "°C", "rpm" -->
<style name="Text.DriveData.Unit">
    <item name="android:fontFamily">sans-serif</item>
    <item name="android:textSize">@dimen/text_sm</item>
    <item name="android:textColor">@color/text_secondary</item>
    <item name="android:textStyle">normal</item>
    <item name="android:includeFontPadding">false</item>
</style>

<!-- Label de botón estándar -->
<style name="Text.Button">
    <item name="android:fontFamily">sans-serif-medium</item>
    <item name="android:textSize">@dimen/text_md</item>
    <item name="android:textColor">@color/text_on_accent</item>
    <item name="android:textAllCaps">false</item>
    <item name="android:textStyle">normal</item>
</style>

<!-- Texto de interfaz general: menús, listas -->
<style name="Text.Body">
    <item name="android:fontFamily">sans-serif</item>
    <item name="android:textSize">@dimen/text_md</item>
    <item name="android:textColor">@color/text_primary</item>
    <item name="android:textStyle">normal</item>
    <item name="android:lineSpacingMultiplier">1.2</item>
</style>

<!-- Texto secundario: subtítulos, metadatos -->
<style name="Text.Caption">
    <item name="android:fontFamily">sans-serif</item>
    <item name="android:textSize">@dimen/text_sm</item>
    <item name="android:textColor">@color/text_secondary</item>
    <item name="android:textStyle">normal</item>
</style>

<!-- Alerta crítica -->
<style name="Text.Alert">
    <item name="android:fontFamily">sans-serif-medium</item>
    <item name="android:textSize">@dimen/text_lg</item>
    <item name="android:textColor">@color/accent_danger</item>
    <item name="android:textStyle">normal</item>
</style>
```

---

## [5. REGLAS DE RENDERIZADO]

### includeFontPadding
Siempre `false` para datos numéricos y displays de velocidad/RPM.
El padding por defecto descentra los números visualmente.

```xml
android:includeFontPadding="false"
```

### lineSpacingMultiplier
Usa `1.2` para texto de más de una línea (listas, descripciones).
No lo apliques a datos numéricos de una sola línea.

### textAllCaps
Evita `textAllCaps` automático en textos largos. Las mayúsculas cortas pueden
ser aceptables para labels de botones o nombres de perfil ya existentes
(`PERFIL 1`, `PERFIL 2`, `ADMIN. PERFILES`) si caben bien y mantienen identidad visual.

### ellipsize
Para textos que pueden ser largos (nombre de canción, dirección GPS):
```xml
android:ellipsize="end"
android:maxLines="1"
android:singleLine="false"
```
Nunca uses `android:singleLine="true"` — está deprecado desde API 16.

### Alineación de texto en displays de datos
- Números: `android:gravity="center"` o `android:gravity="end"` según diseño.
- Nunca `gravity="start"` para velocidad o RPM — crea saltos visuales al cambiar de cifra.

---

## [6. ACCESIBILIDAD Y ESCALA DE TEXTO]

Android permite al usuario aumentar el tamaño de texto del sistema.
En un Head Unit esto generalmente está bloqueado por el fabricante,
pero diseña asumiendo que puede ocurrir:

- Usa `sp` siempre para texto (respeta la escala del sistema).
- Usa `dp` para dimensiones que no son texto (iconos, márgenes, botones).
- Nunca mezcles `sp` para dimensiones no textuales.
- Comprueba que los layouts no rompen con un factor de escala de 1.3x.
