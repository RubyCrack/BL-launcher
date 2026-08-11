# SPACING & TOUCH SYSTEM — BL-LAUNCHER
### Márgenes · Tamaños táctiles · Grid · Densidades

---

## [0. FILOSOFÍA DE ESPACIADO]

En un HMI automotriz, el espacio no es decorativo — es seguridad.
Un elemento demasiado pequeño o demasiado junto a otro provoca toques erróneos
mientras se conduce, lo que es un riesgo real.

Reglas base:
- **Nunca por debajo de los mínimos táctiles**, aunque el diseño "quede más limpio".
- **Preferir menos elementos con más espacio** que muchos elementos apretados.
- **Márgenes generosos** — en Head Units la pantalla suele tener bezel físico, el área útil es menor de lo que parece.

---

## [1. TOKENS DE DIMENSIÓN — res/values/dimens.xml]

Estos tokens son el objetivo para componentes nuevos o refactors dedicados.
En cambios pequeños sobre layouts existentes, puedes mantener valores `dp`
locales si migrarlos aumenta el riesgo o el alcance. No uses esta guía como
excusa para reescribir XML completo sin necesidad.

```xml
<!-- ════════════════════════════════════════ -->
<!-- ESPACIADO BASE                          -->
<!-- ════════════════════════════════════════ -->

<!-- Unidad mínima de espaciado -->
<dimen name="space_xs">4dp</dimen>

<!-- Espaciado pequeño: entre ícono y label, entre chips -->
<dimen name="space_sm">8dp</dimen>

<!-- Espaciado estándar: padding interno de tarjetas, entre elementos de lista -->
<dimen name="space_md">16dp</dimen>

<!-- Espaciado grande: margen de pantalla, entre secciones -->
<dimen name="space_lg">24dp</dimen>

<!-- Espaciado extra grande: separación entre bloques principales -->
<dimen name="space_xl">32dp</dimen>

<!-- Espaciado máximo: margen lateral en landscape, padding superior/inferior de pantalla -->
<dimen name="space_xxl">48dp</dimen>


<!-- ════════════════════════════════════════ -->
<!-- TÁCTIL — TAMAÑOS MÍNIMOS               -->
<!-- ════════════════════════════════════════ -->

<!-- Mínimo absoluto — solo para controles secundarios poco usados -->
<!-- Nunca uses esto para acciones frecuentes -->
<dimen name="touch_min">48dp</dimen>

<!-- Botón estándar — acciones de interfaz normales -->
<dimen name="touch_standard">64dp</dimen>

<!-- Botón de acción principal — play/pause, llamar, confirmar -->
<dimen name="touch_large">80dp</dimen>

<!-- Botón de navegación principal — home, back, menú, apps -->
<dimen name="touch_nav">96dp</dimen>

<!-- Botón hero — acción única en pantalla, máxima prioridad -->
<dimen name="touch_hero">120dp</dimen>


<!-- ════════════════════════════════════════ -->
<!-- MÁRGENES DE PANTALLA                   -->
<!-- ════════════════════════════════════════ -->

<!-- Margen lateral de contenido — portrait -->
<dimen name="screen_margin_horizontal">16dp</dimen>

<!-- Margen lateral de contenido — landscape (Head Units suelen ser landscape) -->
<dimen name="screen_margin_horizontal_land">24dp</dimen>

<!-- Margen superior de contenido (bajo status bar si existe) -->
<dimen name="screen_margin_top">12dp</dimen>

<!-- Margen inferior de contenido (sobre nav bar si existe) -->
<dimen name="screen_margin_bottom">12dp</dimen>


<!-- ════════════════════════════════════════ -->
<!-- COMPONENTES ESPECÍFICOS                -->
<!-- ════════════════════════════════════════ -->

<!-- Altura de barra de navegación inferior (si existe) -->
<dimen name="nav_bar_height">72dp</dimen>

<!-- Altura de barra de estado superior (si existe) -->
<dimen name="status_bar_height">48dp</dimen>

<!-- Altura de ítem de lista estándar -->
<dimen name="list_item_height">72dp</dimen>

<!-- Altura de ítem de lista compacto (ajustes) -->
<dimen name="list_item_height_compact">56dp</dimen>

<!-- Tamaño de ícono en barra de navegación -->
<dimen name="icon_nav">32dp</dimen>

<!-- Tamaño de ícono estándar en interfaz -->
<dimen name="icon_md">24dp</dimen>

<!-- Tamaño de ícono pequeño (indicadores de estado) -->
<dimen name="icon_sm">16dp</dimen>

<!-- Tamaño de ícono grande (pantalla de apps, accesos directos) -->
<dimen name="icon_lg">48dp</dimen>

<!-- Radio de esquinas para tarjetas y botones -->
<dimen name="corner_radius_sm">4dp</dimen>
<dimen name="corner_radius_md">8dp</dimen>
<dimen name="corner_radius_lg">12dp</dimen>

<!-- Grosor de bordes y separadores -->
<dimen name="stroke_width">1dp</dimen>
<dimen name="stroke_width_thick">2dp</dimen>

<!-- Elevación de tarjetas (usar con moderación — coste GPU) -->
<!-- Máximo 2dp — sombras grandes saturan la PowerVR GE8300 -->
<dimen name="elevation_card">2dp</dimen>
<dimen name="elevation_dialog">4dp</dimen>
```

---

## [2. GRID DEL SISTEMA]

Las Head Units suelen tener resoluciones entre 800x480 y 1280x720.
Diseña para **1024x600** como resolución de referencia (landscape).

### Áreas funcionales en landscape 1024x600

```
┌─────────────────────────────────────────┐
│  STATUS BAR  (altura: 48dp)             │  ← hora, iconos de estado
├──────────────┬──────────────────────────┤
│              │                          │
│  NAV PANEL   │    CONTENT AREA          │
│  (200dp)     │    (flex)                │  ← zona principal
│              │                          │
│  navegación  │    pantalla activa       │
│  principal   │                          │
│              │                          │
├──────────────┴──────────────────────────┤
│  BOTTOM BAR (altura: 72dp) — opcional   │  ← controles de media / accesos rápidos
└─────────────────────────────────────────┘
```

### Reglas del grid
- En pantallas de conducción, el Nav Panel lateral no debe tener más de 5
  elementos visibles.
- En Settings puede haber más secciones si están en sidebar y el contenido está
  bien agrupado.
- El Content Area es la única zona que varía entre pantallas.
- El Status Bar y Bottom Bar son fijos y no se redescriben en cada pantalla.
- En pantallas de conducción activa (velocímetro), oculta el Nav Panel para maximizar el Content Area.

---

## [3. ZONAS TÁCTILES — DISTANCIAS MÍNIMAS]

La distancia entre dos elementos táctiles debe ser suficiente para evitar toques accidentales:

| Situación | Distancia mínima entre bordes |
|---|---|
| Botones de acción principal | 16dp |
| Botones en barra de navegación | 8dp (el tamaño ya los separa) |
| Ítems de lista | 0dp (separados por altura, no por margen) |
| Botones flotantes sobre contenido | 24dp desde el borde de pantalla |

---

## [4. DENSIDADES Y RESOLUCIONES OBJETIVO]

Los Head Units Android de gama baja suelen tener densidades entre mdpi y hdpi.

```
mdpi  → 160 dpi → 1dp = 1px
hdpi  → 240 dpi → 1dp = 1.5px
xhdpi → 320 dpi → 1dp = 2px
```

Diseña siempre en dp/sp. Nunca en px.

Para recursos gráficos (iconos, drawables):
- Incluye versiones `mdpi`, `hdpi` y `xhdpi` como mínimo.
- Si el hardware es conocido (resolución fija del Head Unit), puedes incluir solo esa densidad.
- Para iconos vectoriales (`res/drawable/`), una sola versión cubre todas las densidades.

**Preferencia:** usa siempre vectores (`VectorDrawable`) cuando sea posible.
Son más ligeros en APK, escalan sin pérdida y no requieren múltiples carpetas de densidad.

---

## [5. EJEMPLOS DE APLICACIÓN]

### Botón de acción estándar
```xml
<Button
    android:layout_width="@dimen/touch_standard"
    android:layout_height="@dimen/touch_standard"
    android:padding="@dimen/space_md"
    style="@style/Button.Primary" />
```

### Ítem de lista
```xml
<ConstraintLayout
    android:layout_width="match_parent"
    android:layout_height="@dimen/list_item_height"
    android:paddingStart="@dimen/screen_margin_horizontal"
    android:paddingEnd="@dimen/screen_margin_horizontal" />
```

### Pantalla con margen estándar
```xml
<ConstraintLayout
    android:layout_width="match_parent"
    android:layout_height="match_parent"
    android:paddingStart="@dimen/screen_margin_horizontal_land"
    android:paddingEnd="@dimen/screen_margin_horizontal_land"
    android:paddingTop="@dimen/screen_margin_top"
    android:paddingBottom="@dimen/screen_margin_bottom" />
```
