# Auditoría de notificaciones y navegación — 2026-10-22

Revisión Thermo-Nuclear; correcciones con Ponytail. Alcance: `NotificationReceiver`, inventario y leases de notificaciones, `NavigationNotificationCoordinator`, presentación del banner de Home y liberación del diálogo de selección de aplicaciones.

## P2 — El límite de texto se aplicaba después de materializar el contenido completo

`boundedNavigationPayloadText` convertía primero todo el `CharSequence` a `String` y después conservaba sus primeros 512 caracteres UTF-16. Para fuentes como un `StringBuilder` o texto con formato, se podía materializar contenido que nunca iba a llegar al parser.

**Corregido:** se obtiene primero el prefijo con `take(512)` y después su representación de texto. La misma función continúa acotando título, texto, subtexto y texto expandido. Se conservan null, contenido vacío, cadenas cortas, límite exacto y significado del prefijo UTF-16.

**Prueba de regresión:** una secuencia sintética larga permite obtener el prefijo, pero rechaza la conversión completa. Falla en la implementación original y pasa con el cambio. El límite acota el texto entregado al parser; no limita el tamaño del Bundle recibido ni garantiza las asignaciones internas de cualquier implementación externa de CharSequence.

## P2 — La recencia se representaba con estado y objetos redundantes

Cada notificación válida generaba un `Candidate` con clave, estado y contador incremental. La clave ya estaba en el mapa; el contador mantenía otra representación del orden de actualizaciones. Seleccionar un respaldo requería buscar el máximo del contador. Además, la retirada explícita y el caso `NotNavigation` tenían implementaciones iguales, y existían parámetros que nunca variaban o nunca se leían.

**Resuelto:** un `LinkedHashMap` de clave a estado representa el orden de actualización. Reinsertar una clave existente la convierte en el último candidato. Una única función privada mantiene esa regla en la inicialización y las actualizaciones. Se eliminan la clase `Candidate`, `nextUpdateOrder`, la ruta duplicada de retirada, el parámetro horario no utilizado de inicialización y el parámetro `cancelExpiry` que siempre era verdadero en la selección de respaldo.

Se mantienen la prioridad inicial Maps/Waze y el desempate por fecha/clave; en ejecución sigue ganando la última actualización válida. El nuevo caso de caracterización comprueba la actualización de una clave antigua, seguida de retirada o mensaje malformado del propietario, y verifica tanto el estado promovido como la identidad del nuevo propietario. Pasa con el algoritmo anterior y con el refactor.

El cambio de producción elimina **29 líneas netas** entre dos archivos, sin nuevas clases ni dependencias. Todos los consumidores del método de inicialización se han actualizado.

## Límites que conserva la arquitectura

- El plazo absoluto de gracia permanece en 15 segundos; los mensajes malformados repetidos no lo amplían.
- Los leases del servicio y el inventario atómico siguen impidiendo que una instancia antigua modifique el estado de una conexión nueva.
- Se conservan la cancelación del temporizador, la reconciliación al encender pantalla y el rechazo de conexiones tardías tras destruir el servicio.
- Las entradas públicas del coordinador siguen sincronizadas. La retirada desde `NotNavigation` reutiliza la misma operación sincronizada y reentrante.
- El banner de Home ya tiene presentación pura y una frontera explícita para soltar vistas; el diálogo libera su adapter al descartarse. Esta revisión no justifica otra capa o una división adicional de esas piezas.

## Verificación

- Antes del cambio: 125 pruebas de navegación/notificaciones; únicamente falla el nuevo caso que detecta materialización completa.
- `:app:testDebugUnitTest`: **2460 pruebas**, cero fallos, errores u omisiones.
- `:app:assembleDebug`: correcto.
- `:app:connectedDebugAndroidTest`: **9 pruebas** en emulador RADIO_C4/Android 9: callback tardío del servicio destruido y ciclo de vida/recreación de Home.
- `git diff --check`: correcto.

No se han realizado pruebas nuevas en la radio física ni mediciones de jank, PSS o latencia. No se atribuye una mejora de FPS a esta simplificación.
