# Auditoría de estructuras monolíticas — 2026-10-22

Auditoría thermo-nuclear original y resolución de sus cuatro hallazgos. Los apartados de evidencia describen el estado anterior a la implementación.

## Resolución implementada

- Avanzado tiene cuatro layouts y bindings independientes. Estado declara 24 vistas, Telemetría 23, Registros 14 y Diagnóstico 48: 109 vistas XML al conservar las cuatro páginas, frente a las 412 posibles del formulario compartido. Se eliminaron el XML monolítico, el selector por índices y los modelos de anclas y rangos.
- Telemetría utiliza los estados existentes de MCU/CAN/ICar. Estado y Diagnóstico conservan la recopilación general en IO; Registros observa sus cinco fuentes de estado de grabación. Los controles se actualizan al volver a STARTED, y el muestreo de recursos pertenece únicamente a Diagnóstico.
- HomeDashboardCoordinator posee una preparación de destrucción idempotente que libera solo controladores existentes. La Activity conserva la coordinación de su runtime y las fases anteriores y posteriores a super; se mantiene la limpieza best-effort y la agregación de errores.
- La presentación seleccionada posee binding, raíz, identidad y sección de métricas. Se eliminaron el wrapper Binding y el tipo almacenado por separado. El fallback a Classic para preferencias desconocidas no provoca un bucle de recreación.

Validación de la implementación: `testDebugUnitTest` (2.460 pruebas), `assembleDebug` y 36 pruebas instrumentadas en Android 9, sin fallos. Cubren restauración y recreación de los tres dashboards, destrucción repetida y con errores, retorno a controles en caché, ausencia de recopilación general en Telemetría, límites de lifecycle, renderizado y grabación CAN/rendimiento. La inspección visual a 1280×720 detectó además una etiqueta de SwitchCompat blanca en tema claro; el estilizador común aplica ahora el color de texto de la paleta, con una prueba de regresión claro/oscuro. No hay medición de latencia ni temperatura en la radio física.

## Alcance y criterio

Se consultó Graphify y se inspeccionaron consumidores, bindings, ciclos de vida y pruebas existentes de Avanzado, GPS, Permisos, HomeDashboardCoordinator y sus tres layouts. Se inspeccionaron también las responsabilidades principales de SettingsActivity y HomeAlbumArtController.

El tamaño sirve para localizar candidatos. Los hallazgos requieren responsabilidades mezcladas, duplicación de estado u operaciones eliminables. Todos son P2: deuda estructural o trabajo sobrante demostrado en código; no se ha demostrado un nuevo crash ni medido latencia en hardware.

## 1. Avanzado infla y conserva formularios completos para páginas parciales

**Evidencia:** `SettingsSystemSectionController.kt:151` utiliza `tab_general_health` con claves de caché distintas para Estado, Telemetría, Registros y Diagnóstico. El XML tiene 1.165 líneas y 103 vistas declaradas; se pueden conservar cuatro copias, 412 vistas XML en total, además de los wrappers del host.

`SettingsHealthStatusController.kt:115` deduce qué mostrar por posiciones de cinco anclas y aplica rangos. `SettingsHealthSectionPolicy.kt:18` materializa esos rangos; un orden inválido devuelve null y el consumidor omite el filtrado. Las anclas actuales son válidas: 1, 9, 16, 32 y 33 sobre 35 hijos directos. No se afirma que el XML actual seleccione mal las filas.

**Consecuencia:** cada página depende de controles ajenos y del orden global del XML. Diagnóstico enlaza incluso los controles ocultos de Registros mediante `SettingsCanLogController.bind`, que también consulta la carpeta de exportación (`SettingsCanLogController.kt:119`). Las emisiones de estado vuelven a filtrar la misma jerarquía (`SettingsSystemSectionController.kt:170`).

**Code judo:** cuatro layouts y bindings de página, con las acciones de exportación y previsualización en Diagnóstico y los controles CAN/FPS en Registros. Eliminar `showOnlySection`, `directChildIndex`, los modelos de anclas/rangos y las llamadas de filtrado. Crear listeners una vez y observar únicamente los estados que necesita la página visible. Dividir el XML en includes manteniendo el mismo binding global no elimina el problema.

**Preservar y verificar:** caché y desplazamiento por pestaña; permisos API 28 y retorno de SAF; parada/exportación CAN y FPS; propiedad del registro combinado; cancelación del job al cambiar de página; monitor de recursos solo en Diagnóstico. Las pruebas existentes de renderizado, grabación combinada y ciclo de vida son puntos de partida, pero deberán migrar a los nuevos bindings.

## 2. Home tiene dos propietarios de la destrucción de sus controladores

**Evidencia:** `HomeActivity.kt:602` destruye controladores del dashboard y escribe directamente sus referencias a null. `HomeDashboardCoordinator.kt:792` mantiene otra enumeración de esos recursos y otra lista para liberar referencias. No significa que todos los callbacks se ejecuten dos veces: los null de la primera fase evitan parte de la segunda ejecución.

La Activity utiliza getters que crean controladores si faltan (`phoneCardController`, `themeMotionController`, `needleSweepController`, `performanceSafetyController` y `nightModeController`) para después destruirlos. El coordinador ya dispone de referencias opcionales que permiten liberar únicamente lo existente.

**Consecuencia:** añadir un recurso obliga a coordinar varias listas y permite crear trabajo durante la destrucción. La Activity controla detalles internos de propiedad del coordinador.

**Code judo:** el coordinador debe poseer una preparación de destrucción idempotente que utilice las referencias existentes. La Activity conserva la coordinación de su runtime y del ciclo Android, pero deja de destruir y poner a null recursos pertenecientes al dashboard. Consolidar la propiedad elimina las listas duplicadas, en lugar de extraer cada una a otro helper.

**Preservar y verificar:** orden anterior/posterior a `super.onDestroy`, cancelación de runtime y mapa, destrucción parcial durante el arranque, llamadas repetidas y limpieza best-effort aunque falle una liberación. Reutilizar las pruebas de ciclo de vida y detach de Home.

## 3. El refresco de Telemetría depende de un diagnóstico general

**Evidencia:** `SettingsHealthStatusController.kt:64` llama a `LauncherDiagnostics.collect` antes de seleccionar el bloque de renderizado. Telemetría solo consume MCU y estados de las fuentes del vehículo, pero la recopilación general construye también el resto del snapshot. `LauncherDiagnostics.kt:119` recopila almacenamiento, paquetes, permisos y pantalla cuando renueva su caché estática; su TTL es de cuatro segundos. Entrar en una página de Avanzado invalida además esa caché (`SettingsSystemSectionController.kt:157`).

**Consecuencia:** abrir o mantener Telemetría activa puede provocar recopilación de datos que esa página no utiliza. El trabajo está enviado a IO y existe caché: no se identifica como bloqueo síncrono de Main ni se cuantifica su impacto térmico.

**Code judo:** alimentar Telemetría desde los estados existentes de MCU/CAN/ICar y sus formateadores. Reservar la recopilación general para los consumidores que necesitan el diagnóstico completo. Separar los bindings sin separar estas entradas de datos conservaría trabajo sobrante.

**Preservar y verificar:** edad de las muestras, fuente seleccionada, estados de desconexión y pausa/reanudación. Una prueba con un contador de recopilaciones debería demostrar que Telemetría no solicita el snapshot general y que la exportación completa sigue solicitándolo.

## 4. La selección del dashboard está representada varias veces

**Evidencia:** `HomeDashboardCoordinator.kt` mantiene `dashboardActual`, `ui: Binding?` y `activeDashboard`. Hay despachos paralelos en `inflate:115`, `activeRoot:125`, `initViews:524` y `publishFrameMetricsSection:697`, además de conversiones para acceder a variantes concretas. La interfaz existente `HomeDashboardPresentation` ya proporciona root y operaciones comunes de presentación.

**Consecuencia:** añadir o modificar una variante requiere mantener varias representaciones de la misma elección. El tipo de binding y la presentación seleccionada pueden evolucionar por separado.

**Code judo:** reutilizar la presentación seleccionada como propietaria del binding, root e identidad del dashboard y del enlace de su shell. Mantener una selección inicial y derivar de ella el resto; retirar el wrapper Binding y los despachos que pierdan su función. Evitar una interfaz gigante de todos los widgets opcionales.

**Preservar y verificar:** identidad usada para restaurar estado, fases shell/deferred, mapa diferido de Card, métricas por sección, modo seguro de Performance y cambio de perfil. Esta intervención es más amplia y debe seguir a la consolidación de propiedad del ciclo de vida.

## Qué no se recomienda dividir por ahora

- **GPS y Permisos:** son formularios extensos, pero sus controles pertenecen a una pantalla y muestran cohesión funcional. No se ha demostrado el patrón de cuatro pantallas infladas y ocultadas.
- **Los tres XML de Home:** tienen diferencias funcionales y jerárquicas reales. El dock ya usa composición y el mapa es diferido. Una plantilla universal introduciría condiciones y riesgos de restauración que ya se han corregido.
- **HomeAlbumArtController:** su longitud requiere atención, pero ya delega carga asíncrona, paleta, fondo y propiedad de recursos. La inspección realizada no justifica otra extracción mecánica como prioridad sobre los hallazgos anteriores.

## Límites de la auditoría original

Se contaron nodos XML y se trazaron rutas de código; no se ejecutaron Gradle, instrumentación ni mediciones en la radio en esta pasada. Las pruebas existentes se leyeron como evidencia de contratos, no como una nueva ejecución satisfactoria. No se detectó que los cambios actuales hicieran cruzar a un archivo de producción el umbral de menos de 1.000 a 1.000 o más líneas. La revisión no cubre exhaustivamente todo el repositorio.
