# Cajón de aplicaciones: publicación y listas — 2026-10-22

Auditoría Thermo-Nuclear con las guías Kotlin Coroutines & Flows y Kotlin Testing. Implementación Ponytail full; navegación inicial con Graphify.

## P2 — Dos caminos publicaban el mismo inventario

`AppsActivity` observaba `AppRegistryManager.state` dentro de `repeatOnLifecycle(STARTED)`, pero también llamaba a `mostrarApps()` al terminar la carga inicial, comprobando únicamente `isFinishing`/`isDestroyed`.

La prueba instrumentada retiene una exploración del registro, abre el cajón, lo lleva a CREATED —detenido— y libera la exploración. En el código anterior el adaptador pasaba de **29 a 30 elementos estando detenido**, aunque su suscripción de UI ya estaba cancelada.

Se elimina la publicación directa del resultado. La carga actualiza el registro y su StateFlow constituye el único canal de resultados hacia la vista. Al volver a STARTED se recibe el inventario más reciente. Se conserva la presentación inmediata de la caché en onCreate.

## P2 — La Activity duplicaba la lista y calculaba sus diferencias en Main

La Activity conservaba `appsMostradas`; el adaptador mantenía otra referencia y exigía que su llamador calculase DiffUtil, sustituyese sus datos y notificase los cambios en el orden correcto. `DiffUtil.calculateDiff()` se ejecutaba en el hilo de UI.

`AppsAdapter` pasa a ser `ListAdapter` con el `AppInfo.DIFF_CALLBACK` existente. Desaparecen la lista de la Activity, `calcularDiff()`, `actualizarLista()` y las notificaciones manuales. Enlaces, IDs estables, clics y comprobaciones de iconos usan la lista publicada por el adaptador.

Se ha comprobado el código fuente de AndroidX RecyclerView 1.1.0 ya instalado: su configuración predeterminada calcula las diferencias en un ejecutor de fondo compartido. No se añade una dependencia ni un ejecutor propio. `collectLatest` pasa a `collect`: su bloque no suspende y la selección del último resultado de las diferencias pertenece a ListAdapter.

Resultado en producción: **33 líneas netas menos**, sin cambiar XML, presentación, resolución OEM, persistencia ni lanzamiento de aplicaciones.

## Pruebas

- La reproducción fallaba antes del cambio por la actualización del cajón detenido; ahora pasa y comprueba también que la actualización aparece al regresar.
- La prueba de invalidación de iconos se traslada al adaptador real, mediante su API pública y `AdapterDataObserver`; espera el commit asíncrono en vez de llamar por reflexión a `mostrarApps()`.
- Una nueva prueba envía listas sucesivas y comprueba la lista final y la identidad de dos activities del mismo paquete.
- Se sustituyen dos aserciones unitarias sobre cadenas del código anterior por estas comprobaciones del adaptador real. Se conservan las pruebas de identidad y contenido de AppInfo.
- **2.463 pruebas unitarias**, sin fallos, errores ni omisiones.
- **20 pruebas instrumentadas** correctas en RADIO_C4 / Android 9: inventario, adaptador, navegación del cajón, caché de iconos, invalidaciones y opciones OEM.
- `assembleDebug`, `compileReleaseKotlin` y `git diff --check` correctos. Registro: `/tmp/apps-inventory-final.log`.
- `graphify update .` completado, 12.903 nodos. Persisten los once avisos anteriores de extracción parcial del parser.

Se mantiene JUnit, ya utilizado por el repositorio. No se instalan Kotest, MockK, Turbine, coroutines-test ni Kover para esta intervención; no se afirma un porcentaje de cobertura.

## Límites

La prueba garantiza que una exploración que termina con el cajón detenido no envía una lista nueva a la vista hasta regresar. Una comparación ya enviada a ListAdapter antes de detenerse puede completar después; no se introduce un protocolo propio para cancelar esas tareas finitas.

No hay medición de latencia, FPS o memoria en la radio. Esta intervención no resuelve ni atribuye el cierre al cambiar a Performance: sigue pendiente de su registro real.
