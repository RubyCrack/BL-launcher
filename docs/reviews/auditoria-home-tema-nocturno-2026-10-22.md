# Auditoría de tema y movimiento de Home — 2026-10-22

Revisión Thermo-Nuclear y corrección con Ponytail. Alcance: `HomeThemeMotionController`, `AndroidHomeThemeMotionPort`, `HomeGraphicsQualityStyler` y el modo nocturno compuesto desde `HomeDashboardCoordinator`. Se conservan los cambios anteriores del árbol de trabajo.

## P2 — Circuito de luces sin efecto, ejecutado desde telemetría

La única construcción de producción de `HomeNightModeController` inyectaba `applyHeadlightTheme` con un cuerpo vacío: los faros/DRL ya estaban desacoplados intencionadamente del tema. Pese a ello, `renderTelemetryState` convertía `lightsMask` a un booleano nullable y lo enviaba a `onLightsChanged`. Ese método filtraba modos forzados, comparaba y almacenaba `lastLights`, y finalmente llamaba al callback vacío.

**Resuelto:** se eliminan la conexión desde telemetría, el callback, el método, el campo y su limpieza. No se modifica la adquisición de CAN, sus datos de luces ni sus otros consumidores. Se conserva explícitamente la independencia entre faros/DRL y modo nocturno.

## P2 — Dos selectores de modo, uno sin consumidores reales de esos modos

`HomeNightModeController.resolveNight` ya seleccionaba `on`, `off`, `gps` y horario. Su único uso de `HomeNightModePolicy.isNight` pasaba siempre `mode = "auto"` y `solarNight = null`; el segundo selector completo solo se ejercitaba directamente desde pruebas.

**Resuelto:** el controlador conserva la decisión de modo y la evaluación diferida de sus proveedores. La política expone directamente el cálculo horario puro que ya contenía. Desaparece el selector duplicado y sus parámetros ficticios. Se mantienen la hora inicial inclusiva, la final exclusiva, el cruce de medianoche, horas iguales como noche completa y la normalización al intervalo 0–23.

El cambio de producción elimina **29 líneas netas**, sin añadir clases ni dependencias. Los tests de callbacks obsoletos se sustituyen por caracterización del controlador real: modos forzados, horario y modo desconocido sin cálculo solar, fallback cuando falta el resultado solar y limpieza de la posición solar. Se conserva la prueba de reaplicación tras inflar el mapa y la comprobación de que no se leen proveedores horarios innecesarios.

## Resto de la revisión

No se fuerza una división de `HomeGraphicsQualityStyler`: sus rutas Classic/Card/Performance representan estructuras diferentes y ya separa la política de color en otro objeto. Se detecta cálculo repetido de colores entre composición y estilo, pero esta revisión no demuestra una ganancia que compense ampliar su contrato y modificar todos los renderizadores.

`HomeThemeMotionController` mantiene una frontera comprobada entre políticas y efectos Android, con pruebas de arranque, pausa, destrucción, marcha atrás y restricciones térmicas. No se introduce otra capa de despacho ni se altera su comportamiento visual.

## Verificación

- Caracterización de modo nocturno y movimiento ejecutada antes del cambio: correcta.
- `:app:testDebugUnitTest`: **2458 pruebas**, sin fallos, errores u omisiones. La reducción de dos casos respecto a la pasada anterior corresponde a sustituir pruebas de decisiones duplicadas/obsoletas por los casos del controlador real y del cálculo horario.
- `:app:assembleDebug`: correcto.
- `:app:connectedDebugAndroidTest`: **12 pruebas** en emulador Android 9/API 28; ciclo de vida/recreación de Home, destrucción de los tres dashboards y estilo gráfico.
- `git diff --check`: correcto.

Sin validación nueva en la radio física. No se atribuye una mejora de FPS, temperatura o respuesta táctil a esta eliminación de código. Los XML, preferencias y calibraciones de hardware conservan su comportamiento.
