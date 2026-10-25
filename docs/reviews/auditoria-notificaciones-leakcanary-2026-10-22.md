# Revisión de completitud y retenciones de notificaciones — 2026-10-22

Auditoría Thermo-Nuclear; modificaciones con Ponytail. Se contrastaron los informes anteriores con el código y se revisaron las referencias del servicio, temporizadores, receptor de pantalla, leases, clasificador de LeakCanary y persistencia/exportación de trazas.

## Completitud de las intervenciones anteriores

No se han encontrado correcciones acordadas que se hayan dejado sin implementar por capacidad del modelo. La comprobación se refiere a los hallazgos de los informes anteriores, no a una certificación exhaustiva de todo el repositorio.

| Intervención | Estado comprobado en código |
| --- | --- |
| Restauración Card/Classic | Identidad guardada del dashboard, barrera de restauración y estado de mapa condicionado a compatibilidad. |
| Cámara y marcadores | Cambios de cadencia y retirada de las consultas/callbacks redundantes presentes. La fluidez real sigue sin medirse. |
| Ajustes monolíticos | Páginas y bindings independientes; Telemetría consume estados existentes, sin recopilación general de Diagnóstico. |
| Propiedad de Home | Preparación de destrucción idempotente y presentación seleccionada como propietaria de binding/raíz/identidad. |
| GPS y conectividad | Controladores separados y una sola lectura del proveedor GPS para icono/Cruise. |
| Tema nocturno | Retirados el circuito de luces sin efecto y la selección duplicada de modo. |
| Memoria | Agregación nativa del uso y reutilización de MemoryEvaluationContext. |
| Navegación | Prefijo de texto limitado antes de convertirlo y orden de candidatos representado por el mapa. |

Los candidatos que no justificaron una modificación —división adicional de XML, HomeAlbumArtController y rediseño del estilizador gráfico— se dejaron explícitamente como tales. No son implementaciones prometidas y abandonadas. Los límites pendientes son validación en hardware y evidencia de fallos concretos.

## Evidencia disponible sobre LeakCanary

- Existe desde antes de esta pasada un clasificador local para Android 9 que describe una raíz nativa reteniendo `NotificationListenerWrapper` tras destruir el servicio. Esa descripción y el historial del código son evidencia de una investigación previa; no sustituyen su traza original.
- `/Volumes/RADIO` no está montado. No se han encontrado trazas reales `leak_*.txt` o heaps de la radio en las ubicaciones del proyecto y temporales revisadas. El diagnóstico antiguo localizado no contiene una traza de este aviso.
- `NotificationReceiver` no mantiene una instancia global del servicio: publica un inventario inmutable mediante leases. La limpieza cancela su temporizador y desregistra su receptor.
- El código AOSP de Android 9 declara el wrapper como clase interna del servicio y `onDestroy` delega en la desconexión. Esto permite explicar el camino wrapper → servicio si una raíz externa retiene el wrapper; no demuestra que esa sea la causa del aviso actual. [Fuente AOSP API 28](https://raw.githubusercontent.com/aosp-mirror/platform_frameworks_base/android-9.0.0_r1/core/java/android/service/notification/NotificationListenerService.java).

Para atribuir una fuga hace falta el camino desde su GC root hasta el objeto retenido, como explica la [guía de LeakCanary](https://square.github.io/leakcanary/fundamentals-fixing-a-memory-leak/). No se ha aplicado reflexión sobre campos del framework ni un desregistro adicional al destruir el servicio como supuesto arreglo de esa raíz desconocida.

## P2 — Clasificación de fugas demasiado amplia

**Hecho reproducido:** el matcher anterior clasificaba el campo `NotificationListenerWrapper.this$0` como fuga de librería en cualquier camino de retención de API 28. Un heap sintético cuya raíz era una caché estática de aplicación también aparecía como fuga de librería, pese a no tener raíz JNI.

**Corregido:** se utiliza `NativeGlobalVariablePattern` para esa clase en API 28. Desaparece la clasificación general del campo externo. Se conserva `LibraryLeakReferenceMatcher`, no un matcher que ignore referencias: la retención nativa sigue analizándose y mostrándose. Fuera de API 28 no se añade el patrón.

**Prueba con Shark 2.14 real**, escribiendo y analizando tres heaps sintéticos:

1. Raíz JNI global → wrapper → servicio: una fuga de librería y cero de aplicación.
2. Raíz estática de aplicación → wrapper → servicio: una fuga de aplicación y cero de librería.
3. Ambos caminos presentes: se conserva como fuga de aplicación.

El segundo caso falla con el matcher original y pasa con el corregido. Este cambio hace más precisa la clasificación; **no elimina la referencia nativa ni demuestra que la retención de la radio esté corregida**.

## P2 — Lectura completa de trazas antes de truncarlas

`LeakTraceStore.buildReportSection` leía cada archivo completo antes de conservar sus primeros 30.000 caracteres. El límite del informe no limitaba la memoria temporal de lectura.

**Corregido:** lectura por bloques de tamaño fijo, conservando únicamente el prefijo configurado. Se sigue recorriendo el contenido para mantener el número exacto de caracteres omitidos del informe. Se preservan UTF-8/UTF-16, orden y retención de archivos, marca de archivo ilegible y cierre del reader ante errores. No se desactiva la captura ni la exportación de fugas.

Una prueba genera un millón de caracteres desde un Reader sin materializar la fuente completa y verifica el prefijo y el contador de omisiones. Otras comprobaciones cubren límite cero, texto vacío, Unicode y los contratos anteriores de persistencia y truncado. Es una corrección de memoria temporal; no se presenta como solución de una fuga persistente.

## Propiedad del servicio comprobada en Android 9

Se amplía `NotificationReceiverDestroyedCallbackTest` con recursos reales de Android:

- Un aviso válido seguido de uno incompleto encola la expiración. Se registra también el receptor de pantalla; al destruir, la cola del Handler dedicado queda vacía, el registro se libera y desaparecen lease y deadline. Un segundo intento de desregistro debe lanzar `IllegalArgumentException`: se comprueba el registro real, además del flag interno.
- Tras sustituir al propietario del inventario, destruir el servicio antiguo y ejecutar manualmente sus callbacks retenidos no altera la navegación del nuevo.
- Se conserva la comprobación de conexión tardía tras destruir.

Estas pruebas comprueban la limpieza de los recursos que posee la aplicación. No son una afirmación de recolección del objeto por GC ni una reproducción del Binder/ROM de la radio.

## Validación

- `:app:testDebugUnitTest`: **2465 pruebas**, cero fallos, errores u omisiones.
- `:app:assembleDebug` y `:app:compileReleaseKotlin`: correctos. La clasificación específica permanece en debug; release sigue usando su instalador sin LeakCanary.
- `:app:connectedDebugAndroidTest`: **11 pruebas** en Android 9/API 28: tres de notificaciones y ocho de ciclo de vida/recreación de Home.
- `git diff --check`: correcto.

No hay una medición nueva en la radio ni una traza real del aviso recordado. Cuando esté disponible, la exportación diagnóstica ya adjunta la sección `[leaks]`; su GC root, camino de referencias y versión de ROM permitirán decidir si queda una fuga propia o una retención del framework.
