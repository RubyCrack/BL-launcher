# Validación pendiente del mapa en la radio

## Resultado verificable hasta ahora

La auditoría de código aplicó ocho bloques documentados en [auditoria-mapa-rendimiento-2026-10-23.md](auditoria-mapa-rendimiento-2026-10-23.md). La última ejecución conjunta terminó correctamente: 2.480 unitarias y 75 instrumentadas Android 9, sin fallos/errores/omisiones; APK Debug y Kotlin Release correctos. No se ha hecho commit ni instalado este APK en la radio durante esta revisión.

| Requisito | Evidencia actual | Límite |
| --- | --- | --- |
| Consultar relaciones antes de editar | Consultas/explain Graphify, actualizaciones AST tras cada bloque | 11 archivos mantienen advertencias previas de extracción parcial; no se asume cobertura completa del grafo |
| Eliminar trabajo de animación vacío | MapMarkerMotionControllerTest, RED/GREEN | No mide el renderer |
| Evitar lifecycle SDK duplicado | MapSurfaceLifecycleRuntimeTest, tres casos Android 9 | MapView contador |
| Muestreo de entorno fuera de Main y cancelación | HomeMapEnvironmentRuntimeTest y SettingsMapActionRuntimeTest | Consultas nativas ya iniciadas pueden terminar después de cancelar |
| Mantener evidencia fatal y modelar pendiente sin Boolean? dispersos | MapDiagnosticsStateTest, políticas de fallback, arranque y Ajustes | Red potencial de Android no equivale a conectividad real de Maps |
| Aplicar sólo estilos efectivos confirmados | MapSurfaceRuntimeTest: caché, ABA, fallo, reemplazo y callback inmediato | Assets reales; renderer simulado |
| Probar comportamiento y propiedad de callbacks | Eliminado MapSurfaceControllerContractTest textual; pruebas runtime y dos RED por mutación de identidad | Sigue habiendo otros contratos textuales históricos fuera de esta sustitución concreta |
| Eliminar espera de Looper al arrancar assets | Executor FIFO y pruebas de orden/prioridad/Main/release | No se midieron milisegundos de arranque físico |
| Compartir iconos coincidentes y reciclar | Dos RED con tres decodes/bitmap huérfano; cuatro nuevos casos de loader y reemplazo real de Surface | No explica por sí solo el PSS histórico |
| Re-revisión final y compilación | Revisiones independientes sin bloqueos; /tmp/review-map-icon-green.log; XML de resultados | Los tests no prueban 60 FPS ni refrigeración pasiva |
| Mejorar y verificar el rendimiento real del mapa | Pendiente | Sin radio conectada, sin /Volumes/RADIO/canPerf y sin trazas del APK actual |

No se declara logrado el objetivo físico de rendimiento. El último requisito continúa sin evidencia.

## Captura usando lo que ya existe

No hace falta añadir otro logger. SettingsCanLogController conecta el botón «INICIAR CAN + RENDIMIENTO» a CombinedDiagnosticRecording.start(context). «DETENER Y GUARDAR» solicita el cierre/exportación; debe esperarse su resultado antes de la siguiente sesión. El destino aparece en la propia pantalla. El diagnóstico se exporta desde el apartado de diagnóstico existente.

Conservar el APK/revisión exacta, perfil, dashboard, resolución, brillo, tema, animaciones, nivel térmico, red y estado de caché al comparar. Las cifras antiguas de Card/Classic son evidencia de otra revisión; no sirven como resultado de este APK. No confundir la primera carga de tiles con un mapa ya calentado. Para una comparación de cambio de código, usar ejecuciones equivalentes antes/después en el mismo dashboard; Classic es además un control de ventana sin mapa, no una prueba causal que aisle al SDK.

| Sesión | Contenido | Qué resolvería |
| --- | --- | --- |
| Classic, 2 min | Home estable y trayectos normales por el dock | Control sin mapa y latencia general de navegación |
| Card parado, 2 min | Esperar carga confirmada; sin gestos | Jank persistente sin seguimiento ni cámara activa |
| Card con seguimiento, 2 min | Recorrido comparable, mismas condiciones | Relación entre entradas, escrituras del marcador/cámara y jank |
| Card con gestos, 1 min | Gestos registrados de forma separada | Coste de cámara manual frente a seguimiento |
| Card con radares | Recorrido equivalente, anotar ripple/overlay | Correlación de ripple/marcadores con frames largos |
| Ocultación/reanudación | Entrar/salir de apartados y señales de ciclo de vida producidas normalmente por el vehículo | Trabajo de mapa durante pausa y recuperación posterior |

Los tiempos son ventanas propuestas para reunir muestras, no umbrales de éxito. Repetir condiciones comparables, sin generar comandos CAN ni alterar las calibraciones de cámara, posición o radares. Una grabación combinada añade I/O: mantener el mismo modo en ambos lados de la comparación. Si se necesita aislar su coste, el ciclo individual CAN → FPS de la pantalla para/exporta CAN antes de iniciar FPS; no asumir que ambos modos tienen el mismo overhead.

## Interpretación de los archivos

- `PerformanceFrameReport` exporta `MEASUREMENT_WINDOW`, `WINDOW_PERCENTILES`, `RENDER_STAGES`, `WORST_FRAME` y frames por sección de Home. Comparar ventanas y secciones equivalentes; no usar `SINCE_PROCESS_START` como si fuera exclusivo de la sesión actual.
- `avgCommandIssueMs` es duración de emisión de comandos; `avgSwapBuffersMs` y `avgGpuApprox` no son medidas directas de ejecución GPU. `FRAME_CALLBACK_REPORTS_DROPPED` cuenta informes ausentes, no frames del compositor. `dropped` es una estimación de presupuestos excedidos.
- La sección de ventana incluye mapa, música y fondo que se dibujan juntos. Un frame de Card no es una medición exclusiva del mapa. Para atribución del renderer/composición puede hacer falta una traza física adicional si los contadores no explican el coste.
- `PerformanceRuntimeReport` añade `MAP_WORK`, PSS/heap/native/GC, CPU de hilos y contexto térmico. `cpuJ` son jiffies, no porcentaje de CPU en API 28. `n/a` no es cero; conservar sensor y edad de la lectura térmica.
- `MAP_WORK` declara `counterScope=map_instance_totals`: calcular tasas como diferencia de contadores dividida por diferencia de `observedAtMs`, únicamente entre muestras del mismo `mapToken`. Un nuevo token reinicia contadores; no sumar ni restar a través de instancias. Revisar `attached`, `resumed`, `calm`, `autoCenterPaused` y `rippleActive` antes de interpretar las escrituras.
- En pausa no deben continuar escrituras de animación/cámara/ripple al SDK; las entradas GPS y el procesamiento headless de seguridad pueden continuar. No exigir que se detenga la fusión que también necesita Classic.
- Conservar el journal completo y todos los archivos exportados, no sólo el resumen de muestras retenidas ni una captura de pantalla del contador de FPS.

## Impedimento actual

En la comprobación de cierre, `adb devices -l` no devuelve dispositivos y `ls /Volumes/RADIO/canPerf` confirma que el volumen no existe. No hay acceso al AC8257 ni archivos nuevos con los que ejecutar las sesiones anteriores. No se sustituye esta validación por el emulador. No se proponen más cambios de frecuencia, renderer o composición sin evidencia física que los justifique.
