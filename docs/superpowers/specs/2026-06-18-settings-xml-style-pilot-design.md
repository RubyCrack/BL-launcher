# Diseño: estilos XML comunes para Settings

## Objetivo

Crear una base visual reutilizable para Settings y validarla únicamente en `tab_features_music.xml`. El piloto reducirá atributos duplicados, normalizará objetivos táctiles y conservará el aspecto y comportamiento existentes.

## Recursos nuevos

### `res/values/dimens.xml`

Se añadirán tokens exclusivos de Settings:

- Espaciado pequeño: 8dp.
- Espaciado normal: 16dp.
- Altura mínima de tarjeta: 64dp.
- Objetivo táctil de icono informativo: 48dp.
- Altura de control segmentado: 56dp.
- Ancho actual de opción segmentada: 100dp.
- Texto de título de fila: 18sp.
- Texto de opción: 16sp.

Los nombres llevarán prefijo `settings_` para evitar colisiones y dejar claro su alcance.

### `res/values/styles.xml`

Se crearán estilos para:

- Fila o tarjeta de ajuste.
- Título principal de una fila.
- Botón informativo de 48dp.
- Contenedor segmentado de 56dp.
- Opción de control segmentado.

Los estilos reutilizarán los drawables existentes (`bg_toggle_container`, `bg_segmented_control`, `bg_segment_item`) y Montserrat. No se crearán sombras, blur ni capas adicionales.

## Piloto en Música

`tab_features_music.xml` migrará sus ocho bloques actuales al patrón común:

- Auto Resume.
- Fondo dinámico.
- Canvas de canción.
- Intensidad Canvas.
- Efecto vinilo.
- Widget de música.
- Ondas de radio.
- Estilo de progreso.

Cambios visibles:

- Botones informativos de 44dp a 48dp.
- Controles segmentados de 50dp a 56dp.
- Tarjetas con padding y separación uniformes.
- Texto de las opciones centrado sin padding tipográfico extra.
- Se mantendrá el texto principal a 18sp y las opciones a 16sp.

## Compatibilidad

- Se conservarán todos los IDs actuales para no modificar ViewBinding.
- `SettingsMusicController` y sus listeners no cambiarán.
- Los estados seleccionado, deshabilitado y dependiente de Fondo dinámico continuarán actualizándose mediante `updateButtonState`.
- `SettingsUiStyler` seguirá aplicando contraste Light/dark después de inflar el tab.
- No se migrará ningún otro tab en esta tanda.

## Verificación

- Compilar `:app:assembleDebug`.
- Ejecutar `:app:testDebugUnitTest`.
- Comprobar Light y un tema oscuro.
- Comprobar los ocho bloques del tab Música.
- Verificar opciones de dos y tres segmentos.
- Verificar que Intensidad Canvas se deshabilita cuando corresponde.
- Confirmar que ningún objetivo táctil queda por debajo de 48dp.
