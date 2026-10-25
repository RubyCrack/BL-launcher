# Ajustes GPS: consulta de ubicación y ciclo de vida — 2026-10-22

Auditoría Thermo-Nuclear con Kotlin Coroutines & Flows y Kotlin Testing; implementación Ponytail full. Navegación inicial mediante Graphify.

## Hecho contrastado

El botón «Obtener ubicación actual» llamaba sincrónicamente a `LocationManager.getLastKnownLocation()` en Main. La prueba instrumentada usa el LocationManager real de Android 9, sustituyendo únicamente su IPC por un backend controlado, y falló porque la consulta se ejecutaba en el Looper principal.

Eso introduce trabajo bloqueante en el hilo de interacción. No se ha medido su duración en la radio ni se atribuye a este botón toda la lentitud comunicada al abrir Ajustes.

## Corrección

- La obtención del servicio y las lecturas GPS/red se ejecutan en `DispatcherProvider.io`. La publicación y los mensajes permanecen en Main.
- `onShow()` devuelve la tarea al `SettingsTabHostController` existente. `repeatOnLifecycle(RESUMED)` limita las acciones al periodo activo; cambiar de pestaña, pausar o destruir la Activity cancela sus consultas hijas.
- Las pulsaciones repetidas comparten la petición activa, sin lanzar consultas duplicadas.
- Se conserva GPS como primera opción y red como respaldo. Hay un punto de cancelación entre ambas lecturas.
- Si el usuario edita las coordenadas durante la consulta, el resultado no reemplaza esos campos. «Guardar» cancela la consulta antes de validar y persistir la edición actual.
- Se conservan permisos, aviso por antigüedad, validación de coordenadas, precisión de almacenamiento y aislamiento por perfil. La cancelación no se convierte en un mensaje de error de permisos.

La preparación estática del formulario sigue en `bind()`, ejecutada al inflar la vista. La activación de los botones se renueva en `onShow()`, de modo que volver a una pestaña en caché no reinicializa sus campos. No se crea otro repositorio, scope de aplicación ni protocolo de generaciones.

## Pruebas

Nueve pruebas nuevas comprueban:

1. IPC fuera de Main y prioridad GPS.
2. Respaldo por red cuando GPS no tiene muestra.
3. Una consulta ante pulsaciones repetidas y conservación de la edición manual.
4. Cancelación al dejar la pestaña, omisión del respaldo tras cancelar y funcionamiento al volver a su vista en caché.
5. Descarte del resultado al detener la Activity y reactivación del botón al regresar.
6. Ausencia de consulta sin permiso.
7. Guardado durante una consulta, sin sobrescribir los campos ni los valores persistidos.
8. Revocación del permiso durante la consulta y reintento posterior.
9. Ausencia de muestra en ambos proveedores.

El fixture utiliza el propietario real de pestañas y preferencias aisladas, y restaura el contexto de la Activity. El reemplazo de IPC no modifica el servicio global de ubicación ni concede permisos al dispositivo.

La validación detectó además una prueba anterior de Card que esperaba habilitado el zoom dinámico con GPS maestro desactivado. Contradecía tanto el controlador sin modificar como `SettingsSectionAuditTest`. Se ha corregido para activar GPS antes de probar el zoom y volver a desactivarlo antes de comprobar la independencia de la superficie Card.

Resultado final:

- **2.466 pruebas unitarias**, sin fallos, errores ni omisiones.
- **20 pruebas instrumentadas correctas**, Android 9 / RADIO_C4: consulta de ubicación, auditoría de secciones y superficie del mapa Card.
- `assembleDebug`, `compileReleaseKotlin` y `git diff --check` correctos. No se ha generado un APK release.
- Registro: `/tmp/settings-gps-final.log`; reproducción inicial: `/tmp/settings-gps-baseline.log`.
- `graphify update .` completado: 12.952 nodos, con los once avisos anteriores del extractor.

Se mantiene JUnit y la infraestructura instalada; no se añaden bibliotecas de pruebas ni dependencias de producción.

## Límites

Una llamada Binder síncrona ya iniciada puede terminar aunque su coroutine esté cancelada; el resultado se descarta y no actualiza la pestaña abandonada. No se ha probado el GPS físico del AC8257 ni se han medido tiempos de respuesta en la radio.
