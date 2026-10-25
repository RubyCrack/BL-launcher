# Revisión de los cambios anteriores a temas y previews — 2026-10-22

Auditoría Thermo-Nuclear y correcciones Ponytail. Se revisaron los cambios de arranque, cajón, selectores, notificaciones, memoria, composición y ciclo de vida de Home, mapas, páginas de Ajustes y persistencia de perfiles. Se contrastaron los commits recientes y los informes anteriores con sus consumidores y pruebas; no se presupuso que una prueba anterior satisfactoria garantizara la ausencia de errores.

## Hallazgos corregidos

### P2 — El arranque conservaba un destino de retorno después de perder el foco

En `StartupAppSequence.run`, al esperar entre las dos aplicaciones de arranque se comprueba si el usuario sigue en la primera. Si había cambiado a otra aplicación, se impedía abrir la segunda, pero se devolvía el destino anterior. `HomeAutoLaunchController.schedulePostStartup` interpretaba ese resultado como un destino válido y podía mostrar la cuenta atrás sobre la nueva aplicación, o programar el retorno sin permiso de overlay.

La comprobación final de uso podía impedir el retorno automático más adelante; no evitaba la cuenta atrás indebida. No se afirma que esta ruta provocara siempre un regreso efectivo.

**Corrección:** devolver `null` al abortar la secuencia por pérdida de foco o invalidación. Es el mismo contrato que ya tenía el aborto durante la confirmación de reproducción en segundo plano. El consumidor existente descarta el retorno y el overlay sin añadir condiciones ni otro estado. Se conservan el marcado de arranque consumido, la política de una sola aplicación, la segunda aplicación válida y las confirmaciones de música.

**Prueba:** `StartupAppSequenceTest.interveningExternalAppPreventsSecondOpeningAndReturn`. Antes solo comprobaba que no se abriese la segunda aplicación; ahora también exige que no se entregue ningún destino de retorno. Falló con el código anterior y pasa con la corrección.

### P2 — Diagnóstico seguía consultando servicios del sistema en Main

`SettingsHealthStatusController.renderDiagnostics` obtenía el diagnóstico general en IO, pero después llamaba a `resolveGpsState` y `resolveBluetoothState` en Main. Sin fix GPS, la primera ruta consulta los proveedores GPS y red. La segunda consulta el adaptador Bluetooth. Esto deja operaciones de servicio síncronas en la ruta de actualización de la interfaz.

**Corrección:** resolver esos dos valores dentro del bloque IO ya existente y entregar el resultado junto al diagnóstico general. Las vistas siguen actualizándose en Main después del retorno cancelable de `withContext`. No se añaden scopes, sondeos, dependencias ni interfaces de producción para las pruebas.

**Pruebas:** `SettingsDiagnosticServicesRuntimeTest` ejecuta el controlador real desde Main en Android 9, con y sin permiso de ubicación. Intercepta el acceso a los servicios en un contexto local de la Activity, exige que ocurra fuera de Main y comprueba el renderizado de los estados sin permiso/sin Bluetooth. Ambas pruebas fallaron antes del cambio, una en `location` y otra en `bluetooth`. La fixture restaura el contexto en `finally` y no necesita hardware Bluetooth.

Esto demuestra la propiedad del hilo. No mide cuánto tarda el Binder de la radio ni prueba que fuera la causa del retraso percibido al abrir Ajustes desde Classic.

## Resultado de los demás apartados

| Apartado | Contratos revisados y comprobaciones |
| --- | --- |
| Cajón e inventario | Una publicación mediante StateFlow; suspensión del consumo al detenerse la Activity; AsyncListDiffer conserva la lista más reciente; identidad por componente e invalidación de iconos. Pruebas `AppsInventoryLifecycleTest`, `AppsLifecycleRuntimeTest` y `AppsAdapterRuntimeTest`. |
| Selectores | Cancelación del descubrimiento al cerrar, reapertura, rechazo de resultados cancelados, limpieza de diálogos y elección de componentes. Se leyeron también los consumidores de `SettingsAppSelectorController`. Pruebas de fallback, selector de música y lifecycle del diálogo. |
| Notificaciones y LeakCanary | Baja de receiver y expiración pendiente; callbacks antiguos incapaces de modificar al propietario nuevo; inventario publicado como snapshot; candidatos de navegación ordenados por actualización válida. El matcher debug continúa clasificando exclusivamente la raíz nativa del wrapper en API 28; no ignora retenciones propias de la aplicación. Se ejecutaron las pruebas instrumentadas del receptor y las pruebas unitarias de navegación, clasificación y exportación acotada. No se encontró un nuevo defecto de retención demostrable en estas rutas. |
| Memoria | Agregación de intervalos de UsageStats, historial vacío, permisos, protección de aplicaciones y reevaluación antes de solicitar limpieza. Prueba sobre el UsageStatsManager real de Android 9 y suite unitaria de políticas/optimizador. |
| Home y Performance | La presentación realmente inflada posee su identidad y la restauración; rechazo de estado entre layouts diferentes; destrucción idempotente y limpieza best-effort. Se repitieron las pruebas de recreación y transición mediante Ajustes, incluidas Performance y Card con mapa habilitado. |
| Mapa y conectividad | Retarget del marcador desde la posición renderizada; presupuesto de cámara; pausa, reversa, gestos y descarte de callbacks; una sola muestra de iconos en curso y rechazo de datos tras STOP/rebind. Se repitieron `MapCameraPauseTest`, `HomeStatusIconsRuntimeTest` y pruebas del coordinador de telemetría. No son mediciones del renderizador real de Google Maps. |
| Páginas XML de Ajustes | Bindings por página, consumo específico de Telemetría, caché y cancelación al salir, renderizado estable y estado de grabación combinada. Pruebas de entrada, secciones, salud y grabación combinada, además de contratos XML unitarios. |
| Perfiles y administración | Guardado fuera de Main, confirmación de persistencia, ausencia de guardado duplicado, conservación de ediciones durante el escaneo de launchers, protección durante conducción y rollback. Se revisaron Admin y cambio de perfil; se repitieron las pruebas de persistencia. |

No se justifican nuevas extracciones mecánicas: los dos defectos se corrigen en los propietarios existentes. Ningún archivo de producción cruza 1.000 líneas: la secuencia tiene 54 líneas y el controlador de salud, 251. Se preservan los cambios previos del árbol de trabajo.

## Evidencia de ejecución

- RED unitario: `/tmp/rereview-red-unit.log`, 10 pruebas, una falla por entregar un destino de retorno obsoleto.
- RED Android 9: `/tmp/rereview-red-runtime.log`, dos pruebas fallan por muestreo de servicios en Main.
- GREEN y compilación: `/tmp/rereview-green.log`, 2.465 pruebas unitarias sin fallos, 21 instrumentadas sin fallos, `assembleDebug` y `compileReleaseKotlin` satisfactorios.
- Regresiones de apartados anteriores: `/tmp/rereview-broad-runtime.log`, 69 pruebas instrumentadas satisfactorias.
- Servicio de overlay y persistencia: `/tmp/rereview-persistence-overlay.log`, 23 pruebas instrumentadas satisfactorias. Total de los tres lotes: **113**, sin fallos ni omisiones.
- `git diff --check` satisfactorio.
- Graphify actualizado mediante `graphify update .`, solo AST: 13.049 nodos. Mantiene 11 advertencias previas de extracción parcial del analizador; no son errores del compilador Kotlin. Android XML no está cubierto por ese analizador y se contrasta mediante fuentes y pruebas. No se ejecutó etiquetado semántico de pago.

## Límites

Esta es una revisión transversal de los apartados modificados en la conversación, no una garantía de ausencia de fallos en todo el repositorio. No se reabren aquí OTA ni integraciones ajenas a estos cambios. El informe de temas/previews permanece separado.

No hay acceso a la radio ni a sus trazas actuales. No se midieron FPS, temperatura, PSS ni latencia física. El cierre/reinicio de Performance comunicado por el usuario continúa pendiente de una traza del dispositivo: las transiciones del emulador pasan, pero eso no permite declarar solucionado ese incidente. Tampoco se reprodujo la retención nativa observada por LeakCanary en el firmware real.
