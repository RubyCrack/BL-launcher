# Auditoría de Classic — BL-LAUNCHER

Fecha: 23 de octubre de 2026. Base inspeccionada: `master`, HEAD `2ab5421a`.
Alcance: auditoría y propuesta; sin cambios en código, recursos ni pruebas.

## Dictamen

Classic tiene una base razonable: políticas pequeñas con tests JVM, objetos de dibujo reutilizados, muestreo de conectividad en IO, audio en un hilo dedicado y defensas frente a resultados de sesiones anteriores. Una reescritura no está justificada.

La prioridad es corregir la validez del GPS y del rumbo, garantizar el tacto y el encaje compacto, y sustituir la falsa confianza de los contratos basados en texto fuente. El presupuesto térmico de la vista también tiene una abertura demostrable: limita dos animadores por separado, no las solicitudes de dibujo del instrumento completo. No hay medición que permita afirmar pausas de GC, pérdida de FPS o fugas en el AC8257.

| ID | Prioridad | Hallazgo | Evidencia |
|---|---|---|---|
| C01 | P1 | Ajustes y volumen no alcanzan 64 dp; el dock no cabe íntegro a 480 dp de alto | Dimensiones y suma geométrica |
| C02 | P2 | La fila GPS puede conservar calidad excelente después de caducar el fix | Cadena de expiración y muestreo |
| C03 | P2 | La cinta presenta norte inicial o un rumbo antiguo sin estado de indisponibilidad | Estado inicial y llamadores |
| C04 | P2 | La tipografía del dial no respeta fontScale; la N tiene contraste insuficiente | Fórmulas de tamaño y cálculo de color |
| C05 | P2 | Dos límites térmicos independientes y setters que los eluden | Rutas de invalidación |
| C06 | P2 | Contratos de texto fuente y huecos en pruebas de integración | Tests y matriz existente |
| C07 | P3 | La política de compassTape es superficial; la validez de velocidad se deduce del texto | Separación actual de responsabilidades |
| C08 | P3 | Dos campos derivados sin consumidor funcional | Búsqueda de consumidores |

P1: corregir antes de dar por cumplido el requisito HMI. P2: defecto funcional o brecha de verificación relevante. P3: simplificación localizada; no bloquea por sí sola. No se detectó un P0.

## Hallazgos y cambio mínimo

### C01 · P1 · Tacto y encaje vertical incompatibles con el objetivo compacto

**Evidencia.** [dimens.xml:13](/Users/administrador/StudioProjects/BL-launcher/app/src/main/res/values/dimens.xml:13) fija `classic_dock_button` en 56 dp. [Ajustes:66](/Users/administrador/StudioProjects/BL-launcher/app/src/main/res/layout/layout_classic_vertical_dock.xml:66) consume ese tamaño. [Volumen:535](/Users/administrador/StudioProjects/BL-launcher/app/src/main/res/layout/activity_home.xml:535) define ambos botones de volumen en 48×48 dp y el SeekBar en 48 dp de alto. No se encontró ampliación de sus hitboxes mediante TouchDelegate.

El dock contiene ocho botones, seis márgenes de 16 dp y 14 dp inferiores: `8×56 + 6×16 + 14 = 558 dp`. Con los 24 dp exteriores de la pantalla necesita 582 dp. A 800×480 con density=1 solo dispone de 456 dp; un LinearLayout con peso no convierte ese exceso en desplazamiento. La posición exacta del recorte requiere Android, pero la incompatibilidad de las alturas es directa. El problema depende de los dp útiles, no solo de los píxeles físicos.

**Impacto.** Ajustes y volumen incumplen el mínimo de 64 dp solicitado; en compacto parte del dock puede quedar fuera de la región visible/táctil. Aumentar únicamente el token a 64 empeora el desbordamiento.

**Cambio mínimo.** Resolver juntos geometría y tamaño: mantener Ajustes accesible en una zona fija y permitir desplazamiento del tramo de acciones secundarias con el ScrollView de Android, conservando sus acciones. Dar a volumen 64 dp de área efectiva y suficiente altura real en la tarjeta; ajustar su etiqueta/espaciado o la división vertical, sin reducir el dial. No hace falta un nuevo sistema de controles. Si existe otra distribución aprobada del producto, puede sustituir a ese desplazamiento, pero debe satisfacer los mismos límites.

**Prueba.** Medir/layout dinámico a 800×480 y 1024×600, density explícita y fontScale 1/1,3: áreas efectivas ≥64 dp para Ajustes y volumen, sin superposición; Ajustes visible y clicable; todas las acciones del dock alcanzables. Esta prueba requiere Android, no inspección XML en JVM. Las invariantes numéricas de una política de tamaños, si se extrae para C04, sí pueden probarse en JVM.

### C02 · P2 · connectivityState publica calidad GPS que ya no es actual

**Evidencia.** [sampleGpsRow:119](/Users/administrador/StudioProjects/BL-launcher/app/src/main/java/com/ruben/launcherruby/ui/home/dashboard/HomeClassicConnectivityController.kt:119) combina el último `GnssSignalSnapshot` con `health.lastGpsAccuracyM`, sin comprobar frescura. [La expiración:388](/Users/administrador/StudioProjects/BL-launcher/app/src/main/java/com/ruben/launcherruby/ui/home/map/HomeLocationStatusController.kt:388) invalida velocidad y publica `HomeGpsStatus.STALE`, pero no sustituye el snapshot GNSS. [HomeActivity:224](/Users/administrador/StudioProjects/BL-launcher/app/src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt:224) dirige ese estado al mapa, no a Classic.

**Escenario.** Último snapshot `LOCKED`, siete satélites y precisión de 5 m; cesan las ubicaciones y los callbacks GNSS. Al caducar el fix, la fila Classic puede continuar mostrando «Excelente | 7 sat | 5 m», revalidándolo visualmente cada tres segundos. Si llega un snapshot nuevo que indique pérdida, sí se corrige: el defecto es la ausencia de eventos posteriores.

**Cambio mínimo.** Propagar el estado de frescura GPS ya existente hasta Classic. Resolver etiqueta, nivel, satélites y precisión juntos en una función pura dentro de la política actual; reunir allí [gpsLabel:26](/Users/administrador/StudioProjects/BL-launcher/app/src/main/java/com/ruben/launcherruby/ui/home/dashboard/ClassicConnectivityState.kt:26) y [gpsLevel:182](/Users/administrador/StudioProjects/BL-launcher/app/src/main/java/com/ruben/launcherruby/ui/home/dashboard/HomeClassicConnectivityController.kt:182). Un fix no vigente no puede producir calidad buena/excelente ni metros actuales. No añadir otro temporizador ni una segunda fuente de verdad de caducidad.

**Pruebas JVM.** Tabla de estados FRESH/STALE/WAITING/DISABLED/INACTIVE contra calidad/precisión; `LOCKED+5m+STALE` no muestra precisión ni satélites; recuperación FRESH restaura la fila; precisión negativa/no finita se degrada de forma segura. Integración Android: expirar un fix sin callbacks nuevos y observar la fila real.

### C03 · P2 · compassTape no distingue rumbo válido de rumbo ausente

**Evidencia.** [La vista:120](/Users/administrador/StudioProjects/BL-launcher/app/src/main/java/com/ruben/launcherruby/ui/views/ClassicSpeedometerView.kt:120) inicializa el rumbo a 0°. [setBearing:261](/Users/administrador/StudioProjects/BL-launcher/app/src/main/java/com/ruben/launcherruby/ui/views/ClassicSpeedometerView.kt:261) ignora null y valores no finitos. [El único encaminamiento:700](/Users/administrador/StudioProjects/BL-launcher/app/src/main/java/com/ruben/launcherruby/ui/home/dashboard/HomeDashboardCoordinator.kt:700) solo actualiza Classic si `location.hasBearing()`. [La limpieza GPS:366](/Users/administrador/StudioProjects/BL-launcher/app/src/main/java/com/ruben/launcherruby/ui/home/map/HomeLocationStatusController.kt:366) borra velocidad y GNSS, no el rumbo.

**Impacto.** Arranque sin muestra equivale visualmente a norte; tras perder el rumbo o caducar el fix, una dirección anterior sigue pareciendo actual. Pausar y reanudar no prueba que ese rumbo haya sido renovado.

**Cambio mínimo.** Usar un rumbo nullable canónico: null significa indisponible y 0° es norte válido. Enviar ausencia cuando una ubicación no tenga bearing y cuando caduque/se retire la sesión GPS. Ocultar/neutralizar cinta y puntero direccional al faltar dato y cancelar su animador. Preservar el último valor numérico interno solo si sirve para interpolar la siguiente muestra, sin presentarlo como vigente.

**Pruebas JVM.** Arranque sin dato; 90°→ausencia; caducidad→recuperación; 359°→1° y 1°→359° por el camino corto; umbral de cambio sobre delta circular, incluidos 359,9°→0,1°. Integración: cinta ausente sin fix y sin bearing, sin animación residual al pausar/cambiar dashboard. No hace falta una jerarquía de estados para representar un Float nullable.

### C04 · P2 · La cinta es demasiado tenue y el texto del Canvas no escala con accesibilidad

**Evidencia de tamaño.** [onSizeChanged:383](/Users/administrador/StudioProjects/BL-launcher/app/src/main/java/com/ruben/launcherruby/ui/views/ClassicSpeedometerView.kt:383) asigna tamaños directamente como fracción del radio en píxeles: cinta `0,052R`, norte `0,065R`, velocidad `0,28R`. No hay mínimo en sp ni uso de scaledDensity. Con un radio ilustrativo de 150 px son 7,8 px, 9,75 px y 42 px; es un ejemplo de las fórmulas, no una medición de pantalla. Aumentar fontScale de 1 a 1,3 deja esos textos iguales, aunque sí crecen los TextViews circundantes.

**Evidencia de contraste.** [drawCompassTape:455](/Users/administrador/StudioProjects/BL-launcher/app/src/main/java/com/ruben/launcherruby/ui/views/ClassicSpeedometerView.kt:455) usa el acento para N con alpha máximo 220/255 y lo atenúa hacia los bordes. [ClassicSpeedThemeStyleResolver:13](/Users/administrador/StudioProjects/BL-launcher/app/src/main/java/com/ruben/launcherruby/ui/home/dashboard/ClassicSpeedThemeStyleResolver.kt:13) conserva ese acento y oscurece el fondo. Cálculo sRGB sobre los extremos del gradiente Standard, con N en el cénit (su mejor alpha):

| Tema | Fondo inicial / final | N compuesta, contraste inicial / final | Digital blanco, inicial / final |
|---|---|---|---|
| Light | #142F7A / #0A183D | 2,21:1 / 2,97:1 | 12,23:1 / 17,34:1 |
| Dark | #7A1831 / #3D0C18 | 2,58:1 / 3,83:1 | 10,49:1 / 16,61:1 |

Fórmula usada: composición de canales `round(fg×alpha + bg×(1-alpha))`; luminancia relativa sRGB y `(Lmayor+0,05)/(Lmenor+0,05)`. Son cálculos del diseño Standard, no píxeles capturados ni mediciones de reflejos. Enhanced añade otra composición que debe probarse aparte. La guía HMI del proyecto pide 4,5:1 para texto; el digital blanco pasa en estos casos y no necesita recolorearse. El color de la N falla incluso antes de su atenuación periférica.

**Cambio mínimo.** Asignar legibilidad mínima en sp al dato de velocidad y al rumbo útil, respetando el espacio disponible; reducir primero detalle secundario si no cabe. Mantener la velocidad como foco dominante. Separar color decorativo de color de lectura: N y etiquetas útiles deben alcanzar contraste efectivo, después de alpha y overlays. Extender la política de estilo existente, sin copiar a ciegas el umbral de MusicPanelContrastPolicy, cuyo fondo máximo pertenece a música. Mantener ticks periféricos tenues si no transportan el rumbo principal.

**Pruebas.** JVM: cálculo de tamaños con density/scaledDensity explícitos, jerarquía y límites; tabla de contraste con las nueve paletas registradas y composición Standard/Enhanced. Android: bounds/texto real a 800×480 y 1024×600, fontScale 1/1,3, sin recorte en 0/99/180/214 y mph. La regla de dos segundos requiere evaluación humana en la radio; un test de píxeles no la certifica.

### C05 · P2 · ThermalRenderBudget no limita el instrumento como conjunto

**Evidencia.** [Listener de velocidad:249](/Users/administrador/StudioProjects/BL-launcher/app/src/main/java/com/ruben/launcherruby/ui/views/ClassicSpeedometerView.kt:249) y [listener de rumbo:285](/Users/administrador/StudioProjects/BL-launcher/app/src/main/java/com/ruben/launcherruby/ui/views/ClassicSpeedometerView.kt:285) usan relojes distintos. Ambos modifican el valor renderizado antes de consultar su intervalo y ambos fuerzan invalidación al terminar. Además [setSpeed:209](/Users/administrador/StudioProjects/BL-launcher/app/src/main/java/com/ruben/launcherruby/ui/views/ClassicSpeedometerView.kt:209) invalida fuera del límite.

**Demostración del contrato.** Dos productores que individualmente admiten cada 34 ms pueden hacerlo en `0,34,68…` y `17,51,85…`. El instrumento acepta una solicitud cada 17 ms aunque cada productor respete 33 ms. Android puede agrupar invalidaciones en un vsync: esto demuestra ausencia de garantía conjunta, no que la radio dibuje siempre a 60 FPS. Los callbacks de ValueAnimator también siguen la cadencia del sistema aunque se descarten invalidaciones.

**Cambio mínimo.** Una única admisión de frame por vista, reutilizando [FrameIntervalGate](/Users/administrador/StudioProjects/BL-launcher/app/src/main/java/com/ruben/launcherruby/ui/common/FrameIntervalGate.kt:3) y, si hace falta una entrega diferida del último valor, [ViewFrameScheduler](/Users/administrador/StudioProjects/BL-launcher/app/src/main/java/com/ruben/launcherruby/ui/common/ViewFrameScheduler.kt:7). Ampliar solo el intervalo actualizable del scheduler si es necesario. Todos los productores solicitan dibujo al mismo punto. No crear un motor nuevo ni una caché de bitmaps. HOT debe seguir mostrando valores nuevos sin animación; el throttling no puede congelar la lectura crítica.

**Pruebas JVM.** Productores entrelazados, ráfagas, 33/50 ms, reloj que retrocede y cambio de intervalo; última muestra pendiente entregada. Android: ambos animadores activos, pausa, detach, cambio Classic/Card/Performance y HOT; ninguna entrega decorativa tras ocultación y última velocidad visible. Medir callbacks y dibujos por separado.

### C06 · P2 · Suite verde con contratos frágiles y cobertura que no alcanza el cableado

**Evidencia.** [ClassicSpeedometerViewContractTest:9](/Users/administrador/StudioProjects/BL-launcher/app/src/test/java/com/ruben/launcherruby/ui/home/dashboard/ClassicSpeedometerViewContractTest.kt:9) lee Kotlin y comprueba `contains`, posiciones y regex. Su comprobación de asignaciones solo mira el cuerpo textual de onDraw; no observaría una asignación trasladada a drawCompassTape. [HomeClassicDashboardControllerContractTest:9](/Users/administrador/StudioProjects/BL-launcher/app/src/test/java/com/ruben/launcherruby/ui/home/dashboard/HomeClassicDashboardControllerContractTest.kt:9) busca llamadas escritas, sin ejecutarlas. [HomeClassicLayoutContractTest:155](/Users/administrador/StudioProjects/BL-launcher/app/src/test/java/com/ruben/launcherruby/ui/home/dashboard/HomeClassicLayoutContractTest.kt:155) acepta 48 dp para volumen.

Recuento: 8 de los 21 archivos JVM de dashboard leen fuentes/recursos, y contienen 47 tests. Los cuatro contratos específicos de Classic reúnen 26. No son 47 fallos: son pruebas de estructura que no demuestran el comportamiento exigido. [ClassicCompassTapeResolverTest:10](/Users/administrador/StudioProjects/BL-launcher/app/src/test/java/com/ruben/launcherruby/ui/home/dashboard/ClassicCompassTapeResolverTest.kt:10) contiene un único test de delta, sin validez, proyección, FOV ni frescura.

[HomeClassicConnectivityControllerTest:15](/Users/administrador/StudioProjects/BL-launcher/app/src/test/java/com/ruben/launcherruby/ui/home/dashboard/HomeClassicConnectivityControllerTest.kt:15) sí prueba comportamiento real del gate, pero no construye el controlador. No prueba que el muestreo real se ejecute en IO ni que el controlador descarte una publicación posterior al stop. [ClassicLayoutPresentationTest:76](/Users/administrador/StudioProjects/BL-launcher/app/src/androidTest/java/com/ruben/launcherruby/ui/home/dashboard/ClassicLayoutPresentationTest.kt:76) cubre 1024×600 y 1280×720, no 800×480; tampoco exige los 64 dp de Ajustes/volumen ni verifica el tamaño del texto Canvas.

**Cambio mínimo.** Sustituir contratos a medida que se blinda cada comportamiento: JVM para política pura, Android para Canvas/layout/lifecycle. Reutilizar las fixtures instrumentadas existentes. Para muestreo lento basta un parámetro de función en el constructor interno del controlador, con valor productivo por defecto, si no basta una fixture Android; no crear otra interface. JUnit ya está instalado: no añadir Kotest/MockK/Kover para satisfacer una preferencia nominal de herramientas.

**Pruebas dinámicas de integración.** Bloquear una muestra, stop→start, liberar el resultado antiguo: cero publicaciones antiguas, sin solapamiento y una nueva muestra de la generación vigente. Cancelar el scope de lifecycle y comprobar que no aparece otra cadencia. Mantener las pruebas reales de audio y de visibilidad ya existentes. No borrar tests de texto hasta que exista su sustituto; eliminar después los contratos de representación, no trasladarlos a otras cadenas.

### C07 · P3 · Una seam de compassTape demasiado superficial y semántica dependiente del display

**Evidencia.** [ClassicCompassTapeResolver:32](/Users/administrador/StudioProjects/BL-launcher/app/src/main/java/com/ruben/launcherruby/ui/home/dashboard/ClassicCompassTapeResolver.kt:32) calcula solo delta circular; [withCompassProjection:410](/Users/administrador/StudioProjects/BL-launcher/app/src/main/java/com/ruben/launcherruby/ui/views/ClassicSpeedometerView.kt:410) conserva FOV, ángulo, alpha y trigonometría en View; setBearing conserva normalización, deadband y trayectoria. La interface del module puro no abarca las decisiones reales de compassTape. Por otro lado [la animación:206](/Users/administrador/StudioProjects/BL-launcher/app/src/main/java/com/ruben/launcherruby/ui/views/ClassicSpeedometerView.kt:206) y [accesibilidad:299](/Users/administrador/StudioProjects/BL-launcher/app/src/main/java/com/ruben/launcherruby/ui/views/ClassicSpeedometerView.kt:299) infieren disponibilidad comparando displayText con `--`.

**Cambio mínimo.** Profundizar el module existente al corregir C03/C04: normalización, delta, visibilidad y alpha puros; Canvas conserva Paint/Path y coordenadas de dibujo. La disponibilidad debe proceder del dato, no de su representación textual. No introducir familias de interfaces ni retornar un objeto o lista nuevo por tick/frame: usar primitivas y buffers ya existentes. La función inline actual no necesita una asignación de lambda por invocación.

**Deletion test.** Borrar el resolver y devolver su delta a View empeora locality y elimina la prueba JVM; no conviene. Moverle decisiones puras que hoy están repartidas aumenta depth y leverage sin una seam nueva. Para speedSource, el coordinator actual ya tiene una interface pequeña y tests dinámicos: conservarlo.

`ClassicSpeedometerState` tampoco está totalmente aislado por fuentes: llama a HomeTelemetryFormatter, cuyo archivo importa Android, CarTelemetryManager y LauncherEventBus. Su función formatSpeed es aritmética y los tests JVM pasan, pero extraerla a un source set JVM independiente arrastraría ese archivo Android. Solo separar el cálculo compartido si ese aislamiento se convierte en requisito ejecutable; no crear otro formatter paralelo para Classic.

**Pruebas JVM.** FOV ±90°, alpha continuo y acotado, normalización negativa/múltiples vueltas, delta circular y ausencia; cero válido frente a null/negativo; unidad mph sin alterar la fracción física de aguja. Preservar los contratos existentes de 180 km/h y lectura digital sin clamp superior.

### C08 · P3 · Estado derivado que nadie consume

**Evidencia.** [MediaVolumeState:8](/Users/administrador/StudioProjects/BL-launcher/app/src/main/java/com/ruben/launcherruby/ui/home/dashboard/MediaVolumeState.kt:8) calcula percent para cada read/set; solo lo consulta su test. [ClassicSpeedometerState:7](/Users/administrador/StudioProjects/BL-launcher/app/src/main/java/com/ruben/launcherruby/ui/home/dashboard/ClassicSpeedometerState.kt:7) conserva needleSpeedKmh; producción consume displayText y needleFraction, y solo los tests leen needleSpeedKmh.

**Cambio mínimo.** Si el alcance es exclusivamente esta app, eliminar esos campos y sus cálculos redundantes; mantener el clamp de volumen y calcular la fracción de aguja desde el valor local. Antes de hacerlo comprobar cualquier consumidor externo/publicación de biblioteca: las clases son públicas, aunque este proyecto es una app y no se encontró uso funcional interno. No inventar consumidores para justificar su permanencia. Es una limpieza menor, no una mejora de FPS acreditada.

**Prueba.** Mantener límites current/maximum, null/negativo/0/180/>180 y unidades. Comprobar la fracción y texto finales, sin sustituir un test de campo redundante por otro igual.

## Rendimiento: ruta caliente frente a trabajo ocasional

| Ruta | Observación concreta | Actuación |
|---|---|---|
| onDraw del dial | Paint, Path, RectF, arrays y etiquetas se conservan; sin formatos ni listas nuevos en esa ruta | Conservar; no atribuir GC a estos objetos |
| Cinta por dibujo | Recorre 36 ticks y 12 marcadores; trigonometría solo para el FOV visible; lambdas inline | Coste CPU acotado; medir antes de añadir tablas/cachés |
| Retarget de aguja/rumbo | Crea ValueAnimator, arrays vararg, interpolador/listener al cambiar la muestra | Asignaciones por evento, no por onDraw; cuantificar tasa real antes de reutilizar animadores |
| Muestreo Classic | Construye filas/listas/strings cada 3 s en IO; render solo de filas distintas | Mantener; no es un hot path de 30 FPS |
| ClassicMusicPanelLayout.onMeasure | Ajusta visibilidad, texto y LayoutParams; puede medir dos veces; crea pares/lista temporal en línea 67 | Coste de layout, no de cada frame del Canvas. Perfilar si hay relayout frecuente; no extraer un motor de layout sin evidencia |
| Tema | Triple/estilo/gradiente al cambiar colores; guard previo evita recrear drawables en reaplicaciones iguales | Mantener guard y tests runtime existentes |

No se detectó creación directa de Paint/Path/RectF por frame ni animación infinita propia del dial. No se tomó un perfil de heap, GC, jank ni temperatura. Ningún valor de latencia o consumo en AC8257 está certificado por esta auditoría.

## Coroutines, lifecycle e integración: lo que se conserva

- No aparece GlobalScope en los archivos Classic/controladores de dashboard revisados. La conectividad usa el scope proporcionado por Home, withContext(IO) para muestreo y cancelación del job periódico al parar.
- [ClassicConnectivitySamplingGate:22](/Users/administrador/StudioProjects/BL-launcher/app/src/main/java/com/ruben/launcherruby/ui/home/dashboard/HomeClassicConnectivityPolicy.kt:22) agrupa refrescos y usa generaciones para rechazar resultados viejos. Una lectura Binder síncrona iniciada puede terminar tras stop: no es por sí misma una fuga ni se cancela por añadir repeatOnLifecycle. No romper su serialización con cancel/relaunch indiscriminado.
- [HomeMediaVolumeController:85](/Users/administrador/StudioProjects/BL-launcher/app/src/main/java/com/ruben/launcherruby/ui/home/dashboard/HomeMediaVolumeController.kt:85) realiza IPC en HandlerThread, agrupa sets absolutos y conserva el orden de ajustes relativos; stop invalida generaciones y retira callbacks, release libera listeners y termina el hilo. MediaVolumeAccess tiene producción y fake de pruebas: su seam está justificada.
- [HomeClassicDashboardController:248](/Users/administrador/StudioProjects/BL-launcher/app/src/main/java/com/ruben/launcherruby/ui/home/dashboard/HomeClassicDashboardController.kt:248) detiene movimiento, volumen y conectividad al pausar/destruir. La vista también cancela por visibilidad, ventana y detach. InstrumentMotionVisibilityTest y ClassicRuntimeRegressionTest contienen verificaciones dinámicas relevantes; no se ejecutaron sin dispositivo.
- El mapeo puro de unas pocas fracciones o etiquetas es trabajo breve. Enviar cada operación trivial a Default agregaría coordinación sin resolver un bloqueo demostrado. Audio y consultas de servicios sí pertenecen fuera de Main.
- speedSource conserva fallback GPS e invalida muestras ausentes; needleMotion ya es una política JVM. No fusionar ambos en un gestor genérico ni propagar telemetryState completo hasta Canvas.
- ClassicSettingsNavigator tiene fallback de destino específico a ajustes generales y manejo de ActivityNotFoundException/SecurityException. Su resolver de handlers tiene tests de comportamiento. No se identificó motivo para reemplazarlo.

## Tamaño y arquitectura

Recuento físico actual: ClassicSpeedometerView 585 líneas; HomeClassicDashboardController 271; conectividad 213; HomeMediaVolumeController 167; ClassicMusicPanelLayout 113; HomeDashboardCoordinator 777. Los restantes modelos/políticas Classic están entre 18 y 112. Ninguno supera 1.000.

`activity_home.xml` tiene **998 líneas**. Ya está al borde del límite: cualquier parche debe conservar ≤1.000. Si el arreglo HMI requiere crecer, extraer una sección visual cohesiva a un layout incluido y actualizar sus accesos ViewBinding y fixtures en el mismo cambio. No dividir políticas de 18–56 líneas solo para cumplir una métrica. No se encontraron GLOSSARY.md ni docs/adr; no hay decisiones de esos archivos que reinterpretar. La skill auxiliar codebase-design no estaba instalada en las ubicaciones consultadas; se aplicó la guía improve-codebase-architecture disponible sin instalar dependencias.

## Plan quirúrgico, por entregas verificables

| Paso | Superficie completa | Prueba que precede al cambio | Condición de salida |
|---|---|---|---|
| 1. Validez GPS/rumbo | Output de HomeTelemetryCoordinator en HomeActivity, HomeDashboardCoordinator, controlador Classic, conectividad/política y vista; reutilizar expiración HomeLocationStatusController | JVM para fila fresca/caducada y rumbo ausente; transición Android de expiración | C02/C03 corregidos, sin duplicar temporizadores ni mostrar norte supuesto |
| 2. Tacto y compacto | Dock, dimensiones, área de volumen y restricciones de activity_home; accesos ViewBinding/fixtures si se extrae layout | Layout dinámico 800×480 y 1024×600, densidades explícitas, fontScale 1/1,3 | Ajustes/volumen ≥64 dp, sin solapamientos y todas las acciones alcanzables; XML ≤1.000 líneas |
| 3. Lectura y compassTape | Resolver existente, estilos existentes y Canvas; recursos solo si se necesitan mínimos tipográficos | JVM de proyección, tamaño y contraste efectivo; Android de clipping | C04/C07 resueltos, velocidad dominante y contraste de texto ≥4,5:1; sin asignaciones nuevas por marcador/frame |
| 4. Un presupuesto de dibujo | ClassicSpeedometerView y scheduler/gate existentes; no cambiar productores de telemetría para ocultar el fallo | JVM con productores entrelazados; runtime de HOT/visibilidad | C05 resuelto para solicitudes propias; latest value visible y tareas canceladas al ocultar |
| 5. Cobertura real | Los cuatro contratos específicos Classic, pruebas del gate y fixtures instrumentadas existentes | Sustitutos dinámicos antes de borrar contratos de fuente | C06 cubierto sin dependencia nueva; cobertura de integración explícita |
| 6. Deleción pequeña opcional | MediaVolumeState/ClassicSpeedometerState y todos sus tests/constructores | Casos de límites/ausencia/unidad actuales | C08 eliminado sin cambiar comportamiento; ningún campo nuevo de compensación |

Los pasos 1–5 son el alcance necesario para cerrar los hallazgos principales. El paso 6 se hace solo dentro del mismo módulo si sigue siendo una eliminación neta. No abrir una migración de arquitectura, nuevos repositorios, factories, wrappers ni una biblioteca de rendering. Al modificar código se ejecutará `graphify update .`, según AGENTS.md; en esta auditoría no se modificó código y no fue necesario regenerarlo.

## Verificación realizada y límites

1. Graphify consultado antes de seguir relaciones; la consulta general quedó truncada y se acotó a ClassicSpeedometerView. Los hallazgos se contrastaron con archivos y llamadores actuales, no se dedujeron de aristas ausentes.
2. `./gradlew :app:testDebugUnitTest --rerun --console=plain`: **BUILD SUCCESSFUL**, tarea de tests realmente ejecutada. XML de resultados: **425 suites, 2.480 tests, 0 failures, 0 errors, 0 skipped**.
3. `./gradlew assembleDebug assembleDebugAndroidTest --console=plain`: **BUILD SUCCESSFUL**, artefactos al día (UP-TO-DATE). Esto valida el estado de compilación incremental, no una reconstrucción limpia ni la ejecución de pruebas Android.
4. Cálculos independientes de empaquetado vertical, contraste sRGB y ejemplo de dos admisiones desfasadas. Inspección de una preview Light ya incluida en assets como referencia visual histórica, sin tratarla como captura del estado actual.
5. ADB consultado por ruta del SDK: **ningún dispositivo conectado**. No se ejecutó connectedDebugAndroidTest ni pruebas en radio.

La suite verde incluye contratos de texto y no certifica la ergonomía, los 30 FPS o la ausencia de fugas en sesiones largas. Quedan pendientes: inspección física Light/Dark/Enhanced a resolución y density reales, medición de mirada, perfil de frames/asignaciones/GC, y prueba de cambios repetidos Classic↔Card↔Performance con GPS y audio reales. Estas comprobaciones son necesarias para validar una implementación posterior, no razones para añadir optimizaciones especulativas ahora.
