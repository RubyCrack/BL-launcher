# Auditoría de GPS, conectividad y XML de Home — 2026-10-22

Revisión Thermo-Nuclear; cambios acotados con Ponytail. El alcance de esta continuación es `HomeLocationStatusController`, sus consumidores en Home y los tres XML de dashboard. No sustituye ni vuelve a evaluar los cambios anteriores de Ajustes y mapas que siguen en el árbol de trabajo.

## Hallazgos y resolución

### P2 — La sesión GPS era propietaria de las vistas y del sondeo de conectividad

`HomeLocationStatusController` combinaba registro y baja de proveedores/GNSS, caducidad y diagnóstico de fixes con referencias a iconos, un renderer Cruise, un observador de ciclo de vida y un trabajo asíncrono que consultaba Bluetooth/Wi-Fi/GPS. Vincular iconos inicializaba también el controlador GPS y, a través de su composición, la fusión del mapa.

**Resuelto:** `HomeTelemetryCoordinator` posee por separado la sesión GPS y `HomeStatusIconsController`. Vincular iconos ya no inicializa la sesión GPS ni la fusión. GPS conserva los límites de reintento, filtros de antigüedad, callbacks inertes, fallback de proveedor y limpieza tolerante a fallos OEM. La conectividad conserva IO fuera de Main, una sola consulta en curso, solicitudes coalescidas y rechazo de resultados tras rebind, STOP o detach. Los eventos GPS notifican cuándo refrescar la presentación; no conocen sus vistas ni sus servicios de conectividad.

Se elimina también `lastFixQuality`: la calidad procede de `lastGnssSignal.quality`. El sampler la captura en Main antes de entrar en IO; desaparece el campo duplicado y su acceso compartido con el worker. La instantánea de señal se actualiza antes de notificar a sus consumidores.

El controlador GPS pasa de **702 a 551 líneas**. El controlador de conectividad tiene **168 líneas**: la extracción no se presenta como una reducción neta de líneas del conjunto. La ganancia es separar la propiedad de recursos y eliminar estado duplicado.

### P2 — Dos lecturas del proveedor GPS en una misma muestra

Con permiso de ubicación, icono GPS y renderer Cruise activos, la ruta original consultaba `LocationManager.isProviderEnabled(GPS_PROVIDER)` desde el cálculo del color y desde el estado Cruise. Además del trabajo duplicado, ambos consumidores podían recibir observaciones de momentos distintos.

**Resuelto:** un único resultado alimenta ambos consumidores. El color mantiene la comprobación del permiso de ubicación; Cruise conserva el significado anterior de proveedor habilitado. Si solo existe icono GPS y falta el permiso, no se consulta el proveedor. Bluetooth sin consumidores GPS/Cruise tampoco consulta ubicación.

**Prueba de regresión:** ejecutada contra las dos clases originales, `gpsIconAndCruiseShareOneProviderRead` falla con `expected:<1> but was:<2>`; con la corrección pasa. Es evidencia de una lectura eliminada, no de milisegundos o FPS recuperados.

## XML: resultado de la auditoría

| Layout | Líneas | Nodos de vistas declarados | Profundidad máxima |
| --- | ---: | ---: | ---: |
| `activity_home.xml` | 998 | 101 | 8 |
| `activity_home_card.xml` | 997 | 103 | 8 |
| `activity_home_performance.xml` | 1016 | 75 | 5 |

Conteo estático del XML: incluye guidelines y ViewStub; excluye los nodos `<include>` y no expande sus layouts ni las vistas internas creadas por Android/Material. No representa el número real de vistas en ejecución ni mide coste de renderizado.

No se modifica la jerarquía: los contenedores de un solo hijo inspeccionados cumplen funciones de tarjeta, recorte, disposición o espacio reservado. Los docks ya se reutilizan mediante includes y Card ya carga el mapa con ViewStub. Las diferencias de tipos y disposición entre dashboards son intencionadas. No se ha demostrado un contenedor redundante cuya eliminación preserve la presentación.

Dividir estos XML por longitud o crear un layout universal trasladaría complejidad a bindings y condicionales. No constituye una mejora demostrada de rendimiento. La profundidad y el tamaño quedan como puntos de inspección si una traza futura identifica medición, layout o composición como cuello de botella.

## Verificación

- Línea base: pruebas unitarias de ubicación y telemetría correctas antes del refactor.
- Regresión de doble lectura comprobada contra las clases originales y corregidas.
- `:app:testDebugUnitTest`: **2460 pruebas**, cero fallos, errores u omisiones.
- `:app:assembleDebug`: correcto.
- Android 9/API 28, emulador RADIO_C4: **28 pruebas** de iconos, permisos, Binder lento, rebind/STOP/resume, GPS/GNSS, limpieza de telemetría, Cruise y recreación de Home.
- `git diff --check`: correcto.
- `graphify update .`: grafo de código actualizado; conserva 11 avisos previos de extracción parcial del parser Kotlin, sin errores de compilación.

Las pruebas de limpieza comprueban también que un fallo al parar la fusión no impide publicar el estado GPS terminal ni liberar las vistas y el observador de conectividad. La limpieza no inicializa controladores ausentes.

## Límites

Sin pruebas nuevas en la radio física: no se han medido respuesta táctil, jank, temperatura o PSS. La tolerancia a fallos OEM existente se conserva; su comportamiento específico en la ROM Jancar sigue requiriendo validación en hardware. No se han cambiado jerarquías XML ni calibraciones del GPS.
