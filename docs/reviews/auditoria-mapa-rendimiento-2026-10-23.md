# Auditoría del mapa: rendimiento y propiedad del trabajo

Estado: cambios locales verificados; bloqueado el cierre de rendimiento por falta de radio/trazas del APK actual. Ámbito exclusivo del mapa; no se declara resuelto el jank de la radio.

Metodología: improve-codebase-architecture, thermo-nuclear-code-quality-review, ponytail, kotlin-testing y kotlin-coroutines-flows. Investigación antes de editar, regresión RED/GREEN y re-revisión de cada cambio.

## Evidencia disponible

- Graphify consultado primero: HomeMapPresentationController, MapSurfaceController, MapWorkDiagnostics, RadarRuntimeController y sus relaciones. El grafo no encuentra una ruta dirigida HomePeriodicTasksController → MapDiagnostics; el recorrido sí se verifica en el código del Port implementado en HomeActivity.
- Los logs físicos proporcionados anteriormente corresponden a otra revisión. `/Volumes/RADIO/canPerf/` no está disponible en esta sesión. No se atribuyen sus cifras de jank ni PSS al código actual.
- Cámara en movimiento: intervalos de 250/500 ms en MapCameraController/MapPositionController. Marcador: publicaciones de 50/200 ms; conserva entrega final exacta. No equivalen a una medición de FPS del SDK.
- GPS pendiente coalescido en MapGpsUpdateCoordinator. Mapas pausados conservan posición pero no publican al SDK. HomeMapFusionController predice cada 100 ms cuando corresponde; también alimenta la relevancia headless de radares, por lo que no debe desactivarse simplemente porque Classic no muestra mapa.
- Overlay limitado a 18 radares próximos, selección espacial por celda y diff de marcadores. La selección de seguridad headless se conserva independiente.
- XML: no se fuerza TextureView, capa hardware ni animación del layout en los módulos examinados; la viñeta de pantalla completa está GONE. Eso no demuestra el coste interno del renderer de Google Maps ni de su composición en el AC8257.
- Assets de mapa fuera de Main; guardas de entrega obsoleta y liberación de bitmaps presentes. La espera inicial de HandlerThread.looper desde Main se eliminó en el apartado 7; su coste físico previo no se midió.
- Contadores MapWorkDiagnostics de tamaño fijo, sin colas ni strings por frame.

## Cambios aplicados y re-revisados

### 1. Interpolación con recorrido cero — Strong

`MapMarkerMotionController.update`: A → B → A antes del primer frame iniciaba otra animación aunque A y el rumbo ya estuviesen dibujados. También ocurría al volver a una posición intermedia visible.

Ahora cancela el recorrido anterior, registra el destino y omite arrancar una transformación vacía. El guard precede al deadband para cubrir una nueva muestra parada. El rumbo distinto sigue animándose. No cambian Hz, umbrales, duración útil, proyección ni calibraciones.

El module mantiene su interface y aumenta su depth al resolver una solicitud ya satisfecha. No necesita seam ni adapter adicional. La locality queda en el dueño de la interpolación; el leverage elimina callbacks y contadores de arranque innecesarios para todos sus callers.

Deletion test: quitar el dueño de interpolación desplazaría su complejidad al controlador de cámara. Se conserva el module y se elimina el arranque redundante.

Prueba: dos regresiones fallan antes de corregir; tres pruebas nuevas incluyen retorno al origen en movimiento/parado, pose intermedia y rotación válida. Se reutiliza MotionHarness. No se introducen dependencias.

Re-revisión thermo final: sin hallazgos introducidos; futuros retargets, resume y detach mantienen sus invariantes.

### 2. Lifecycle SDK duplicado — Strong

`MapSurfaceController`: marcha atrás seguida de Activity.onPause podía reenviar onPause dos veces al MapView. Cámara y overlay ya deduplicaban sus propias transiciones; la superficie no.

Ahora el mismo module conserva started/resumed y envía únicamente transiciones efectivas. El estado se confirma después de la llamada SDK, conservando los reintentos ante excepción. No se añade otra interface, seam o adapter. La depth mejora sin dispersar reglas por HomeActivity y los eventos de marcha atrás; locality y leverage permanecen en la superficie.

Deletion test: eliminar esta propiedad obligaría a todos los callers a coordinar entre sí el estado del SDK. No se añade una nueva máquina de estados para secuencias que los callers no producen.

Prueba Android 9: tres regresiones RED/GREEN con MapView contador, sin renderer de Google. Secuencia de prueba duplicada: 16 llamadas → 8; mapa creado oculto: start/stop sin pause previa a resume; fallo/reintento/duplicado verificados para las cuatro transiciones.

Re-revisión thermo final: sin bloqueos. Los callers reales pausan antes de detener; fallos de arranque siguen propagándose a su limpieza.

## Validación conjunta del primer bloque

- 2.479 unitarias: cero fallos, errores u omisiones.
- 37 instrumentadas Android 9: superficie, cámara, overlay, assets, arranque fallido, Card y ciclo de vida de Home; cero fallos, errores u omisiones.
- APK Debug y compilación Kotlin Release correctos.
- git diff --check correcto.
- Graphify actualizado: 13.256 nodos y 33.219 relaciones; 11 advertencias previas de extracción parcial.
- Logs: `/tmp/review-map-render-red.log`, `/tmp/review-map-surface-red.log`, `/tmp/review-map-render-focused.log`, `/tmp/review-map-render-green.log`, `/tmp/review-map-render-graphify.log`.

### 3. Entorno del mapa fuera de Main y evidencia inmediata — Strong

MapDiagnostics separa Environment (clave, Play Services y red, leído en worker) de snapshot(Environment?), que compone inmediatamente la evidencia runtime y sus edades sin Binder. El entorno desconocido se representa mediante una muestra Environment ausente, no con éxito o fallo inventado. State concentra las decisiones en getters Boolean no anulables; usable exige una muestra con tres valores true. La re-revisión del apartado 6 sustituyó la exposición anterior de tres Boolean? independientes.

HomeMapPresentationController guarda el último Environment por instancia y posee una sola lectura IO pendiente. refreshFallback pinta primero un snapshot actual, por lo que un fallo del SDK no espera a la consulta del sistema. La entrega recompone la evidencia actual, nunca restaura un State antiguo. cancelPendingMapWork, clear y detach cancelan la lectura. No se añade caché global ni un bloqueo de consultas compartido con UI.

HomeStartupHealthController también consulta en IO. La acción Maps de Ajustes inspecciona una sola vez y resuelve sus intents fuera de Main; compactStatus solo formatea el State recibido. Pulsaciones idénticas comparten el trabajo pendiente; onPause lo cancela, incluso si el usuario vuelve antes de que termine la consulta. El exportador conserva inspect(context) fresco en su worker.

La interface del module distingue muestreo costoso y snapshot instantáneo; esa separación aumenta el depth. El reader ya constituye el seam de pruebas; no se añade otro adapter. La locality conserva la evidencia en MapDiagnostics y la propiedad del Job en su pantalla; el leverage alcanza arranque, refresco, comprobación de salud y acción de Maps.

Deletion test: eliminar MapDiagnostics duplicaría consultas y composición por pantalla. Se elimina, en cambio, compactStatus(context), que ocultaba otra inspección al formatear el resultado.

Pruebas: tres regresiones RED por lectura en Main; dos RED de coordinación de la nueva acción asíncrona de Ajustes; dos unitarias de entorno desconocido. La re-revisión encontró una excepción de muestreo que escapaba al scope de Home. Se añadió una cuarta prueba runtime RED y se corrigió conservando el entorno anterior/desconocido, registrando el fallo y propagando CancellationException. No se transforma un fallo diagnóstico en un fatal ficticio del SDK.

Re-revisión thermo final: sin bloqueos actuales. Las pruebas verifican 20 refrescos compartiendo un reader IO bloqueado, fatal inmediato durante lectura pendiente, entrega rechazada tras detach, fallo de muestreo contenido, acción Maps compartida y cancelación tras pausa/reanudación.

## Validación conjunta después del diagnóstico

- 2.481 unitarias y 42 instrumentadas Android 9: cero fallos, errores u omisiones.
- Incluye diagnóstico, arranque fallido, acción Maps, renderizado de Health, cámara, superficie y lifecycle de Home.
- APK Debug, Kotlin Release y git diff --check correctos.
- Graphify: 13.309 nodos y 33.397 relaciones; mantiene las 11 advertencias previas de extracción parcial.
- Logs: `/tmp/review-map-environment-red.log`, `/tmp/review-map-action-red.log`, `/tmp/review-map-environment-failure-red.log`, `/tmp/review-map-environment-green.log`, `/tmp/review-map-environment-graphify.log`.
- Las llamadas nativas ya iniciadas pueden terminar después de cancelar el Job; la cancelación impide publicar su resultado. Sin mediciones nuevas de FPS, PSS, temperatura o latencia en la radio.

### 4. Estilo efectivo por instancia y caché A→B→A — Strong

MapSurfaceController resuelve siempre el recurso efectivo ante cambios de tema o noche y omite la aplicación si ese recurso ya está confirmado en la instancia actual. Esto elimina las condiciones especiales de notifyLauncherThemeChanged y setNightMode: Auto nocturno sigue el tema elegido; Auto diurno conserva Light; las preferencias que resuelven el mismo recurso no repiten setMapStyle.

El recurso se confirma únicamente cuando setMapStyle devuelve true y se limpia al separar el mapa o fallar su configuración. La re-revisión encontró el caso A aplicado → B fallido → volver A: una excepción remota no permite asumir que A sigue vigente. Se añadió una regresión RED para rechazo y excepción y se invalida la confirmación justo antes de llamar al SDK. Se conserva el ahorro A → B todavía pendiente → A, porque programar una carga no invalida el estilo ya aplicado.

MapAssetLoader invalida generaciones anteriores antes de atender también el retorno por caché. Así, pedir A cacheado después de B pendiente impide que B entregue su callback y sustituya esa caché. Se mueve una línea; no aparecen nuevos contadores ni canceladores.

La interface del module Surface mantiene su depth concentrando la decisión del recurso efectivo. No se añade adapter ni seam productivo; las pruebas usan delegates SDK y recursos raw reales. La locality conserva la identidad por mapa y la generación en su loader; el leverage elimina ramas de tema/noche y escrituras SDK redundantes.

Deletion test: borrar el dueño del estilo trasladaría la coordinación a cada caller. Se conservan los módulos y se eliminan condiciones específicas mediante una sola confirmación por recurso efectivo y mapa.

Pruebas: cinco casos RED originales entre nueve instrumentados; siete casos de Surface finales y una regresión de caché A→B→A, además de los dos casos anteriores de propiedad de bitmaps. Reemplazo de mapa, fallo de attach, aplicación rechazada, excepción, restauración y deduplicación posterior cubiertos. Las fingerprints SHA256 de Parcel evitan volcar miles de bytes en un fallo de prueba.

Re-revisión thermo final independiente: hallazgo de fallo intermedio resuelto; sin bloqueos actuales. Se conservan los assets, colores y calibraciones existentes; no se verificó visualmente el renderer real.

### 5. Temporizador nativo del marcador — evaluado, conservado

MapMarkerAnimatorRuntimeTest ejecuta el ValueAnimator real de Android 9 con marcador contador y sin renderer de Maps. En la primera muestra, una animación produjo 59 callbacks: 19 escrituras de posición/18 de rumbo con intervalo de 50 ms, y 6/5 con intervalo de 200 ms. Otra muestra produjo 57 callbacks y las mismas escrituras. Ambos casos terminaron con fracción 1.0 y pose final exacta; pausa cancela el animador y resume publica el último destino.

La puerta temporal ocurre antes de interpolar, asignar objetos o escribir al SDK. Los callbacks descartados consultan reloj e intervalo. Los conteos no miden el coste CPU del SDK ni demuestran que ese trabajo pequeño sea el cuello de botella de la radio.

Se conserva ValueAnimator para mantener la semántica de la plataforma. La [documentación oficial de ValueAnimator](https://developer.android.com/reference/android/animation/ValueAnimator) indica que setFrameDelay es global y puede ignorarse bajo VSYNC; areAnimatorsEnabled contempla la desactivación del sistema. No se modifica una opción global ni se replica ese comportamiento mediante otro reloj sin una mejora medida que lo justifique.

La interface del module de interpolación ya ofrece el seam del animador. No se incorpora otro adapter o scheduler, conservando depth y locality; el leverage demostrado está en omitir animaciones vacías y limitar publicaciones, no en inventar otro temporizador. Deletion test: eliminar el animador exigiría reproducir finalización, pausa, escala del sistema y sincronización temporal.

El probe adapta su espera a escalas públicas de animación 0..10 sin alterar el ajuste global; la prueba de pausa se omite si las animaciones están desactivadas. En la ejecución final hubo cero omisiones. Re-revisión thermo: conservar la implementación está justificado; sin bloqueo actual.

## Validación conjunta después de estilos y temporizador

- 2.481 unitarias y 61 instrumentadas Android 9: cero fallos, errores u omisiones.
- Debug, Kotlin Release y git diff --check correctos.
- Graphify: 13.361 nodos y 33.549 relaciones; conserva 11 advertencias previas de extracción parcial.
- Logs: `/tmp/review-map-style-red.log`, `/tmp/review-map-style-failure-red.log`, `/tmp/review-map-style-focused.log`, `/tmp/review-map-style-green.log`, `/tmp/review-map-animator-baseline.log`, `/tmp/review-map-animator-metrics.log`, `/tmp/review-map-style-graphify.log`.
- Re-revisión del tramo restante: coalescing GPS, ticker HOLD/OFF/velocidad cero, cancelación de batches/ripple y selección de radares por celda mantienen mecanismos adecuados y pruebas existentes. La fusión alimenta también seguridad headless; no se desactiva en Classic.

### 6. Re-revisión solicitada: estado atómico y contratos observables — Strong

State conserva una única muestra Environment? junto a la evidencia runtime. Los booleanos de Environment siguen siendo no anulables: no se pueden construir estados parcialmente desconocidos. isEnvironmentPending, isApiKeyMissing, isPlayServicesUnavailable e isNetworkReportedUnavailable concentran las decisiones; playServicesStatus devuelve UNKNOWN mientras no existe muestra y usable sigue siendo false. Un fallo fatal runtime permanece visible antes de terminar la lectura. No se introduce otra jerarquía sellada ni se confunde incertidumbre con fallo conocido.

Se migraron FallbackPolicy, Health de arranque, LauncherDiagnostics, sus fixtures y la prueba de muestreo asíncrono. El exportador mantiene sus campos originales y null/UNKNOWN cuando corresponde. SettingsOperationalNoticeResolver reutiliza MapFallbackPolicy, suprimiendo su duplicación de clasificación fatal/red/oculto. No quedan comparaciones triestado fuera de State.

La interface del module concentra la semántica de la muestra y aumenta su depth. La locality queda en State; el leverage alcanza todos sus consumidores. No hace falta un adapter o seam nuevo. Deletion test: borrar el criterio canónico de State repartiría de nuevo las comparaciones; borrar la política duplicada de Ajustes concentra la decisión en la política existente.

MapSurfaceControllerContractTest, que leía el fuente como texto, se elimina completo. MapStyleRuntimeTest pasa a llamarse MapSurfaceRuntimeTest y conserva sus siete casos de estilos; añade siete pruebas de comportamiento con MapView contador y delegates SDK. Cubren Bundle de entrada/salida, low-memory y release idempotente; configuración previa a attach y loaded inmediato tras publicar icono; callbacks retenidos de mapas reemplazados/liberados y reentrada de detach; fallo previo a publicación; fallo de attach; limpieza best-effort de listeners/consumidor con reciclado del icono; entrega tardía de estilo/icono para un mapa ya separado. No se comparan strings del código fuente.

La interface de ejecución constituye el seam de prueba; el adapter simulado conserva callbacks reales de GoogleMap y recursos raw reales sin inicializar el renderer. El module bajo prueba mantiene su depth y su localidad productiva: no aparecen parámetros productivos para complacer las pruebas. Deletion test: retirar el test textual elimina acoplamiento al formato; la cobertura se conserva mediante efectos observables.

Prueba de sensibilidad: se retiraron temporalmente las cuatro guardas de identidad attachedMap === map en los callbacks. Los dos casos seleccionados fallaron por publicaciones obsoletas (listeners e icono). El archivo se restauró exactamente y ambas regresiones vuelven a pasar dentro de la ejecución conjunta. No se inventa un fallo funcional previo: este bloque conserva comportamiento y refuerza arquitectura/pruebas.

Pruebas de State recorren las ocho combinaciones conocidas y el estado pendiente; políticas de arranque/Ajustes prueban pendiente con/sin evidencia fatal. Re-revisión thermo independiente final: sin bloqueos confirmados. No hay dependencias ni cambios de calibración.

## Validación conjunta después de la re-revisión del estado y contratos

- 2.480 unitarias y 68 instrumentadas Android 9: cero fallos, errores u omisiones. El recuento unitario baja al retirar cinco comprobaciones textuales y añadir cuatro casos; la cobertura runtime aumenta en siete casos.
- APK Debug y Kotlin Release correctos; fuente restaurado después de la mutación y git diff --check correcto.
- Logs: /tmp/review-map-assets-baseline.log (10 runtime antes del cambio), /tmp/review-map-state-contract-focused.log (21 runtime y unitarias), /tmp/review-map-contract-mutation.log (2 RED intencionales), /tmp/review-map-state-contract-green.log (validación conjunta).
- Graphify actualizado: 13.382 nodos y 33.608 relaciones; conserva 11 advertencias previas de extracción parcial. Log: /tmp/review-map-state-contract-graphify.log.
- Los delegates prueban ejecución y propiedad de callbacks, no composición, GPU, térmica o FPS de Google Maps en la radio.

### 7. Arranque del worker sin esperar un Looper — Strong

MapAssetLoader utiliza Executors.newSingleThreadExecutor en lugar de HandlerThread y ensureIoHandler. La creación de la cola no arranca el hilo; execute solicita el trabajo sin esperar a que el worker prepare un Looper. El ThreadFactory conserva el nombre y fija THREAD_PRIORITY_BACKGROUND dentro del hilo antes de ejecutar la cola FIFO. Se eliminan dos campos y la función de inicialización; no se añaden dependencias ni interfaces productivas.

Se conservan generaciones, cachés síncronas y entrega mediante Handler de Main. release usa shutdown sin espera ni interrupción: las tareas pendientes comprueban su generación y las entregas ya encoladas en Main siguen reciclando bitmaps descartados. El contrato @MainThread mantiene seriales las solicitudes y release. No se añade un catch de rechazo para callers que no existen.

El module mantiene su interface y concentra su depth en cargar/poseer assets. Deletion test: retirar la inicialización del Looper elimina espera y estado incidental sin desplazar complejidad. No necesita adapter ni seam nuevo; locality y leverage se conservan para todos los callers. Una migración completa a CoroutineScope/limitedParallelism introduciría otra propiedad de cancelación y transferencias de bitmap; no mejora este cambio frente al executor estándar ya usado en el repositorio.

Pruebas existentes de ABA, bitmap con entrega pendiente y fallo del descriptor se migraron de barreras Handler/join a execute/awaitTermination fuera de Main. Dos casos nuevos verifican orden estilo/icono, decode fuera de Main con prioridad Android de segundo plano, callback en Main, cachés síncronas y reciclado; además, release retorna con worker bloqueado, las cargas pendientes se descartan y las solicitudes posteriores no se someten a la cola cerrada. MapSurfaceRuntimeTest conserva sus catorce pruebas con helpers de executor.

Validación: 19 runtime focalizados, después 2.480 unitarias y 70 instrumentadas Android 9, cero fallos/errores/omisiones. APK Debug, Kotlin Release y git diff --check correctos. Graphify actualizado: 13.379 nodos, 33.608 relaciones, 11 advertencias previas de extracción parcial. Logs: /tmp/review-map-worker-focused.log, /tmp/review-map-worker-green.log, /tmp/review-map-worker-graphify.log. Re-revisión thermo independiente final: sin defectos concretos en el diff.

No se atribuye una reducción de milisegundos a esta eliminación: la espera física no se midió. No cambia frecuencia de cámara, marcador, fusión ni radares.

### 8. Icono compartido durante cargas coincidentes — Strong

Dos regresiones Android 9 confirman el defecto previo: tres loadCarIcon antes de poder entregar en Main producían tres decodificaciones. Cada entrega sustituía cachedBitmap; release sólo reciclaba la última, dejando las anteriores fuera de la propiedad del loader. Esto prueba un defecto local de propiedad; no demuestra una fuga sostenida ni explica los MB de PSS de los logs físicos antiguos.

El loader agrupa callbacks pendientes en Main. El primer solicitante inicia la carga; los siguientes comparten ese resultado. Antes de procesar éxito o fallo, la entrega toma una copia y vacía la lista. Un fallo permite una nueva solicitud/reintento; en éxito se publican las dos cachés antes de invocar callbacks. Una solicitud reentrante usa inmediatamente esa caché. Cada callback comprueba release para no entregar a otro consumidor el bitmap reciclado desde el callback anterior. release vacía la lista, sin cancelar los posts de Main que deben reciclar un bitmap todavía no publicado. Se conserva la propagación existente de fallos del consumidor.

La interface del module no cambia; su depth ahora incluye la propiedad de una sola carga en vuelo. La localidad (locality) permanece en el dueño de assets y el leverage evita decodificación/descriptores repetidos para todos sus callers. No se añade adapter, seam, boolean de loading, Job ni caché global. Deletion test: borrar la lista perdería solicitudes legítimas o volvería a duplicar cargas; centralizar su propiedad elimina la sobrescritura de bitmaps sin dueño.

Cuatro casos nuevos en MapAssetLoaderReleaseTest cubren tres solicitudes con una identidad/cache común, reciclado de todo bitmap asignado, fallo de descriptor seguido por dos solicitudes compartidas de reintento y petición reentrante seguida de release durante el primer callback. Un caso nuevo en MapSurfaceRuntimeTest sustituye el mapa antes de la entrega: una decodificación, una entrega de icono al mapa vigente y ningún estilo al mapa obsoleto. Las guardas de identidad de Surface permanecen. El reciclado manual de emergencia del fixture se ejecuta después de las aserciones y no oculta los RED.

Validación: dos regresiones RED, 23 runtime focalizados GREEN, después 2.480 unitarias y 75 instrumentadas Android 9 sin fallos/errores/omisiones. Debug, Kotlin Release y git diff --check correctos. Graphify: 13.385 nodos y 33.629 relaciones, 11 advertencias previas de extracción parcial. Re-revisión thermo independiente final: sin bloqueos confirmados. Logs: /tmp/review-map-icon-red.log, /tmp/review-map-icon-focused.log, /tmp/review-map-icon-green.log, /tmp/review-map-icon-graphify.log.

## Trabajo pendiente de la auditoría

**Composición/renderer en hardware.** Contrastar MAP_WORK, FrameMetrics y recursos con mapa parado, seguimiento, gestos, radares y marcha atrás. Los tests con delegates o MapView contador no ejecutan el renderer real ni permiten prometer 60 FPS, reducción térmica o de PSS. La radio y /Volumes/RADIO/canPerf no están disponibles en esta sesión. No queda un defecto estático confirmado pendiente en los módulos revisados, pero falta la validación física del problema original.

No se considera terminada la auditoría de rendimiento por haber pasado estos bloques de pruebas.

## Comprobación de cierre

La matriz requisito/evidencia/límite y el procedimiento contrastado con los registradores existentes se conservan en [validacion-fisica-mapa-2026-10-23.md](validacion-fisica-mapa-2026-10-23.md). La falta de radio/trazas actuales se mantuvo en los tres últimos bloques (worker, iconos y cierre). Ahora no queda otro cambio confirmado que permita avanzar sin esa evidencia. No se marca conseguido el objetivo de rendimiento físico ni se sustituyen las mediciones por más refactors especulativos.
