# Auditoría del optimizador de memoria de Home — 2026-10-22

Metodología Thermo-Nuclear y cambios acotados con Ponytail. Se revisaron `HomeDockController`, `HomeMemoryOptimizerController`, `HomeMemoryOptimizer`, la política de selección/inactividad y sus pruebas. Esta continuación conserva los cambios anteriores del árbol de trabajo.

## P2 — El historial podía convertir un uso reciente en cero

El backend Android convertía los intervalos de `queryUsageStats` a un mapa mediante `associate`. Si aparecían varios registros del mismo paquete, el último sobrescribía los anteriores sin combinarlos. Un intervalo posterior sin uso registrado podía eliminar una fecha reciente válida y hacer que una aplicación se clasificara como inactiva. Las revalidaciones posteriores usaban la misma conversión.

**Corregido:** se utiliza `UsageStatsManager.queryAndAggregateUsageStats` y se extrae `lastTimeUsed` del resultado. Se reutiliza la agregación de la plataforma en lugar de implementar otro acumulador. Android documenta esta API desde nivel 21 y su combinación de intervalos por paquete: [documentación oficial](https://developer.android.com/reference/android/app/usage/UsageStatsManager#queryAndAggregateUsageStats(long,%20long)).

**Prueba de regresión en Android 9:** la conversión original devuelve cero donde se esperaba un uso reciente. Tras el cambio, el `UsageStatsManager` real conserva esa fecha y la política excluye el paquete como `RECENTLY_USED`; un segundo paquete antiguo sigue siendo candidato. La prueba de historial no disponible mantiene el resultado vacío.

Los datos son sintéticos. El fixture sustituye únicamente el IPC de consulta de uso en una instancia de manager obtenida de un contexto de configuración propio; usa reflexión para preparar registros Android 9. No sustituye la agregación de Android, no solicita cierres de aplicaciones ni modifica permisos o políticas globales del emulador. La reflexión y la asignación de los registros existen solo en androidTest.

## P2 — Dos modelos del mismo contexto y una conversión innecesaria

`DiscoveryState.Ready` almacenaba modo, procesos, aplicaciones, historial, notificaciones, hora y umbral. `evaluateCandidates` volvía a copiarlos a `MemoryEvaluationContext`, que ya era el contrato de la política. La revalidación construía de nuevo ese contrato repitiendo campos estáticos de la preparación.

**Resuelto:** el resultado preparado contiene directamente `MemoryEvaluationContext`. Se elimina `evaluateCandidates`; la selección utiliza una copia con las protecciones dinámicas actuales, y la revalidación sustituye los datos que debe volver a consultar antes de cada solicitud. Desaparecen el segundo conjunto de campos y la conversión entre modelos.

Se conservan los controles de acceso de uso y notificaciones, sanidad del reloj, actividad reciente, paquetes protegidos/OEM/sistema, importancia y procesos compartidos. Las consultas repetidas que revalidan la seguridad antes de actuar no se eliminan como si fueran trabajo redundante.

Los cambios de producción se limitan a un archivo, con **29 líneas netas menos**, sin nuevas clases, dependencias ni preferencias. La interfaz consumida por Home y la política de inactividad permanecen compatibles.

## Verificación

- Línea base de las pruebas `HomeMemory*`: correcta antes de modificar producción.
- Regresión Android 9: fallo por pérdida de fecha comprobado en el código original y corregido después de sustituir la consulta.
- `:app:testDebugUnitTest`: **2458 pruebas**, cero fallos, errores u omisiones.
- `:app:assembleDebug`: correcto.
- `:app:connectedDebugAndroidTest`: **10 pruebas** en RADIO_C4/API 28: dos del backend de uso y ocho del ciclo de vida/recreación de Home.
- `git diff --check`: correcto.

Las pruebas existentes cubren revocación de permisos y cambios de reloj durante la consulta/revalidación, protección dinámica entre solicitudes, cancelación, procesos que dejan de estar cacheados e historial ilegible.

## Límites

No se han hecho pruebas nuevas en la radio física ni se han medido jank, PSS, temperatura o tiempo de respuesta. Los datos reales y peculiaridades del servicio de estadísticas de la ROM Jancar siguen pendientes de validación en hardware. No se atribuye una ganancia de FPS a este cambio.
