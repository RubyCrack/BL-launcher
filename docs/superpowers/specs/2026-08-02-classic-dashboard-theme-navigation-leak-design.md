# Classic Dashboard Theme, Navigation And Listener Leak Design

## Objetivo

Refinar el dashboard Classic restaurando el progreso musical anterior, aumentando el espaciado del dock, tematizando el fondo del velocímetro y convirtiendo las filas de conectividad en accesos seguros a Ajustes. En paralelo, corregir y verificar la acumulación de instancias de `NotificationReceiver` detectada por LeakCanary.

## Alcance

- Solo el dashboard Classic cambia visualmente.
- Card y Performance conservan su presentación y comportamiento.
- Los estilos de progreso `line`, `block` y `ring` siguen disponibles.
- El fondo del velocímetro depende exclusivamente del tema seleccionado.
- Las filas completas de Bluetooth, Wi-Fi y GPS son pulsables.
- La investigación del listener no debe ocultar retenciones mediante exclusiones de LeakCanary.

## Progreso Musical

Se revierte el contraste añadido en la iteración anterior:

- Eliminar la cápsula negra `musicProgressContrastBase` y su drawable.
- Retirar `MusicProgressContrastResolver` y su aplicación exclusiva de Classic.
- Restaurar el color activo recibido de tema o carátula.
- Restaurar el track al mismo color con 20% de opacidad.
- Aplicar el mismo comportamiento anterior a línea, bloque y anillo.

No se modifican el seek táctil, los tiempos ni el cálculo de posición.

## Dock Vertical

El grupo `classicDockPrimaryActions` mantiene sus botones de 56dp centrados verticalmente. Los cinco márgenes entre Navegación, Música, Teléfono, Web, Ajustes y Optimizador pasan de 8dp a 16dp. Aplicaciones permanece anclado al borde inferior con la separación exterior existente.

Este cambio conserva objetivos táctiles de 56dp y evita reducir los iconos para ganar espacio.

## Velocímetro Temático

### Presentación

`classicSpeedCard` recibe un `GradientDrawable` estático de dos colores al aplicar el tema:

- Temas oscuros ya coloreados: `primary` a `secondary`.
- Temas neutros o claros: colores derivados y oscurecidos desde el acento para diferenciar la tarjeta y mantener texto blanco legible.
- Orientación diagonal suave para aproximarse a la tarjeta de referencia sin competir con la escala.
- Radio idéntico a `classic_card_radius` y sin animación.

La aguja continúa usando `ThemeColors.accent` mediante `ClassicSpeedometerView.setAccentColor()`. El fondo y la aguja se actualizan en la misma operación de tema. La paleta dinámica de la carátula no afecta al instrumento.

### Arquitectura

Un resolver Kotlin puro transforma `ThemeColors` en los dos colores del degradado. `HomeClassicDashboardController` es propietario de aplicar el drawable a su binding. No se añade un `AnimatedGradientView`, evitando shader adicional, overdraw y ciclo de animación en hardware de gama baja.

## Accesos De Conectividad

`rowBluetooth`, `rowWifi` y `rowGps` serán `clickable` y `focusable`, con feedback visual mediante el selector del tema. La fila completa conserva una altura efectiva superior a 48dp.

Los destinos son:

- Bluetooth: `Settings.ACTION_BLUETOOTH_SETTINGS`.
- Wi-Fi: `Settings.ACTION_WIFI_SETTINGS`.
- GPS: `Settings.ACTION_LOCATION_SOURCE_SETTINGS`.

Un navegador aislado intenta primero la pantalla específica. Si la ROM no puede resolverla o `startActivity()` falla, abre `Settings.ACTION_SETTINGS`. Si tampoco existe, consume el fallo sin cerrar el launcher. Los listeners se enlazan desde el controlador Classic y se eliminan en `destroy()`.

## NotificationReceiver Y LeakCanary

### Evidencia

LeakCanary muestra instancias destruidas retenidas desde una raíz JNI a través de `NotificationListenerService.NotificationListenerWrapper.this$0`. El servicio no está retenido por `ActivityThread`.

El código actual llama a `requestUnbind()` dentro de `onDestroy()`. La API de Android exige que esa operación se realice después de `onListenerConnected()`, mientras el listener está conectado. La implementación AOSP de `NotificationListenerService.onDestroy()` ya llama a `onListenerDisconnected()` antes de delegar al `Service` base.

### Hipótesis Y Cambio

La llamada tardía de `requestUnbind()` puede solicitar una segunda transición cuando el sistema ya está destruyendo el servicio, provocando ciclos repetidos de wrapper en Android 9 u otras ROM. Se eliminará esa llamada de `onDestroy()` y se mantendrá únicamente la limpieza de estado propio antes de `super.onDestroy()`.

No se usará reflexión para romper `this$0`, no se moverá el servicio a otro proceso y no se añadirá una exclusión de LeakCanary. Esas alternativas ocultan el síntoma, dependen de detalles privados o rompen el estado compartido de navegación y música.

### Verificación

- Prueba de contrato: `onDestroy()` limpia estado y no llama a `requestUnbind()`.
- Pruebas existentes de parser, navegación y acceso a notificaciones.
- Build debug con LeakCanary.
- Repetición controlada de recreaciones/desconexiones del listener y comparación del número de instancias retenidas.
- Si una única instancia permanece retenida por JNI tras el periodo de observación, se documentará como retención del framework/OEM; no se declarará resuelta sin evidencia.

## Pruebas Y QA

- Contratos XML para ausencia de cápsula, track anterior y dock a 16dp.
- Pruebas puras del resolver de colores, incluyendo `Light` y un tema oscuro.
- Contratos de propiedad: solo Classic aplica el fondo del instrumento.
- Pruebas del navegador de Ajustes para destino específico, fallback y fallo total.
- Prueba del ciclo de vida de `NotificationReceiver`.
- `testDebugUnitTest assembleDebug`.
- Captura 1280x720 en un tema oscuro y en `Light`.
- Comprobación manual de las tres filas y retorno correcto al launcher.

## Criterios De Aceptación

- El progreso vuelve visualmente al estado anterior a la cápsula negra.
- El dock mantiene Aplicaciones abajo y 16dp entre las seis acciones centrales.
- Cada tema produce un fondo de velocímetro distinto, estable y legible; la aguja coincide con su acento.
- Cada fila abre su ajuste específico o Ajustes generales como fallback.
- Card, Performance y la paleta musical no alteran el velocímetro Classic.
- No se acumulan nuevas instancias destruidas de `NotificationReceiver` por nuestra transición de ciclo de vida durante la prueba controlada.
