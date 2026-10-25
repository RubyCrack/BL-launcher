# Auditoría de selectores de aplicaciones — 2026-10-22

Metodología: Thermo-Nuclear para revisar estructura y propiedad de recursos; Ponytail full para corregir con el menor cambio completo. Navegación inicial mediante Graphify.

## Alcance

`HomeAppFallbackController`, `HomeMusicAppSelectorController`, `SettingsAppSelectorController`, `AppSelectionAdapter` y `onAppSelectionDismissed`; llamadas desde HomeActivity, HomeDockController, HomeMediaCoordinator y SettingsActivity. Revisión de cancelación, peticiones repetidas y liberación del adaptador al cerrar el diálogo.

## Hallazgos corregidos

### P2 — Cerrar el selector alternativo no cancelaba su carga

`dismissDialogs()` cerraba la ventana y ponía `selectorPending = false`, pero la coroutine seguía activa. Si su scope seguía vivo, la carga podía terminar después del cierre y alcanzar `showSelector()`. Además, el `finally` de una petición anterior podía borrar la bandera de una petición posterior.

La solución sustituye la bandera por el `Job` real: `dismissDialogs()` lo cancela y el control de pulsaciones repetidas consulta `isActive`. Desaparecen la bandera y todo su `try/finally`. Se conservan la selección por perfil, el lanzamiento OEM y la URL alternativa.

Matiz: Home ya cancela su scope de presentación al desmontar el runtime. Este hallazgo no demuestra que ese recorrido produjera una fuga tras destruir Home; corrige el contrato de cierre del controlador sin depender de que otro propietario cancele después el scope completo.

### P2 — Música descartaba resultados sin cancelar las peticiones anteriores

`selectorRequestId` impedía publicar un resultado antiguo, pero las peticiones anteriores seguían activas al pulsar varias veces o cerrar el selector. Las pruebas reprodujeron esa ausencia de cancelación.

Ahora el controlador conserva un `Job`, cancela el anterior antes de abrir una nueva petición y lo cancela también al cerrar. Desaparecen el contador y la comparación de generaciones. La vuelta desde `withContext(IO)` respeta la cancelación antes de publicar en Main.

## Estructura conservada

- Ajustes ya cancelaba su petición pendiente mediante `selectionJob`; no necesita otro mecanismo.
- Los tres creadores de `AppSelectionAdapter` usan `onAppSelectionDismissed`, que retira el adaptador del RecyclerView. Su desconexión cancela el scope de carga de iconos; la prueba existente lo verifica.
- Los controladores tienen responsabilidades distintas y tamaños pequeños. No se introduce una jerarquía de selectores ni otro coordinador genérico para compartir unas pocas líneas de construcción visual.

## Verificación

- Antes del cambio: cuatro pruebas de Home, tres fallos por ausencia de cancelación; la lectura del inventario actual pasaba.
- Después: **2.465 pruebas unitarias**, sin fallos, errores ni omisiones.
- **16 pruebas instrumentadas**, sin fallos, en RADIO_C4 / Android 9: selectores de Home y música, cierre del adaptador, carga de iconos en Ajustes y ciclo de vida de Home.
- Se verifica cancelación al cerrar, sustitución de peticiones de música, agrupación de pulsaciones del selector alternativo, ausencia de apertura al drenar peticiones canceladas y apertura/cierre/reapertura normal.
- `assembleDebug`, `compileReleaseKotlin` y `git diff --check` correctos. No se ha generado un APK release.
- `graphify update .` completado: 12.884 nodos. Persisten once avisos anteriores del extractor AST; no son fallos de compilación Kotlin.

## Límites

La cancelación es cooperativa: una consulta síncrona a PackageManager ya iniciada, y el bloque síncrono que la contiene, pueden terminar aunque el Job esté cancelado. Se cancela la petición y su publicación, sin prometer interrupción inmediata de Binder ni medir ahorro de CPU.

No hay medición en la radio, traza nueva de LeakCanary ni prueba de reducción de latencia/PSS. Esta auditoría no atribuye el aviso de notificaciones a estos diálogos ni certifica todos los diálogos del repositorio.
