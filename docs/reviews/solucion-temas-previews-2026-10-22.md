# Temas y previews de dashboard — implementación y revisión

Revisión posterior: [auditoría final y correcciones de ciclo de vida, Auto y perfiles](auditoria-final-temas-previews-2026-10-22.md).

## Resultado

- Las tres miniaturas de Ajustes representan el tema y el estilo elegidos.
- «Calidad gráfica» pasa a «Estilo visual», con opciones **Normal / Estilizado**. Las claves persistidas `standard` / `enhanced` se conservan.
- Una preview mayor muestra el dashboard seleccionado y cambia al elegir estilo.
- Se incluyen 54 imágenes WEBP: tres dashboards × nueve temas × dos estilos. Ocupan **656.068 bytes** en total.
- Las imágenes proceden de los layouts y estilizador reales, con datos de ejemplo y sin sesiones de música ni telemetría. Card muestra el mapa desactivado; la interfaz lo indica explícitamente. Los ejemplos no reproducen el fondo personal, la carátula actual ni todas las opciones secundarias del usuario.

## Temas y modo automático

El selector Claro/Oscuro anterior solo guardaba una preferencia sin consumidor visual. Ahora ambos botones y los nueve temas terminan en `SettingsThemeController`, que actualiza la clave canónica `UI_THEME` y restila Ajustes en la misma Activity. Se elimina `recreate()` de esta ruta.

Auto sigue el horario nocturno del vehículo, conforme a la elección del usuario: Dark en el intervalo nocturno y Light fuera de él. La regla existente se comparte desde `core/theme/NightModePolicy`, conservando sus pruebas de límites y sin duplicar el cálculo. El horario se revisa cada 30 segundos mientras Ajustes está RESUMED, y mediante el reloj existente de Home. El refresco de preferencias de Home también sincroniza el resultado al regresar.

Elegir un tema manual desactiva Auto, incluso cuando procedía de preferencias globales antiguas. Las preferencias siguen siendo independientes para PAPA y RUBEN. La configuración de regulación nocturna del mapa y brillo conserva su funcionamiento.

## Fundido de 300 ms y recursos

El cambio de tema en Ajustes desvanece una superficie de fondo durante **300 ms**. Los controles y textos se actualizan inmediatamente; no se captura toda la jerarquía ni se reconstruye un shader por fotograma. Una nueva selección termina el fundido anterior; al detener la Activity se retira la superficie transitoria.

Las previews utilizan `TransitionDrawable` durante los mismos 300 ms. Se retira la imagen anterior al completar el fundido y se evita encadenar transiciones anidadas. Se respetan transiciones OFF y animaciones Android desactivadas.

La carga y decodificación discurren en IO, dentro de jobs ligados a la vista y al ciclo de vida. `collectLatest` cancela las peticiones sustituidas. Al ocultar la vista o perder RESUMED se liberan sus imágenes. Las pestañas conservadas no mantienen bitmaps ni colectores activos. Un cambio de dashboard no recarga las tres miniaturas si sus ejemplos siguen siendo los mismos.

Las miniaturas se decodifican a 320 × 180; la preview grande, a 640 × 360. No se ejecuta otro dashboard ni otro mapa dentro de Ajustes.

## Pruebas y evidencia

RED reproducido antes de la corrección: `SettingsEntryWorkTest` esperaba Light después de pulsar Claro, pero seguía almacenado Dark. Registro: `/tmp/theme-preview-red.log`.

Gate final, `/tmp/theme-previews-acceptance.log`:

- **2.465 tests unitarios**, cero fallos, errores u omisiones.
- **37 tests instrumentados** en Android 9 / RADIO_C4, todos correctos. Incluyen presentación de Ajustes, las 54 imágenes, diferencias reales de píxeles entre estilos y entre Light/Dark, perfiles, preferencias antiguas, pulsaciones sucesivas, retirada y reapertura de previews, y las transiciones de Home que involucran Performance.
- `testDebugUnitTest`, `assembleDebug`, `compileReleaseKotlin` y `connectedDebugAndroidTest`: BUILD SUCCESSFUL.
- `git diff --check`: correcto.

Las comprobaciones de comportamiento sustituyen el antiguo test que solo imponía la escritura textual de `MODO_OSCURO`. Se conserva JUnit y la infraestructura instalada; no se añaden Kotest, MockK, Turbine ni Kover.

Inspección visual de vistas reales a 1280 × 720, incluyendo Light, Dark, selección Normal/Estilizado y selector con tema Cyber Purple:

- [Dark, Normal](temas-previews-2026-10-22/preview-card-dark-normal.png)
- [Dark, Estilizado](temas-previews-2026-10-22/preview-card-dark-styled.png)
- [Light, Normal](temas-previews-2026-10-22/preview-card-light-normal.png)
- [Selector de dashboards](temas-previews-2026-10-22/preview-selector-cyber-purple.png)

`DashboardPreviewCaptureTest` permite regenerar las 54 imágenes desde las vistas reales, con densidad mdpi y fuente 1.0 fijadas. La captura se ejecuta ahora en JVM con renderizado nativo de Robolectric (API 28) y exporta a `app/build/outputs/dashboard-previews/`.

## Revisión Thermo-Nuclear

La simplificación central es eliminar la recreación y la ruta de tema sin efecto. Se reutiliza el estilizado de pestañas conservadas y se comparte la regla nocturna existente. La carga de ejemplos queda en un componente de presentación de 124 líneas; el controlador de temas sigue siendo cohesivo y muy inferior a 1.000 líneas.

No se han añadido dependencias, un renderer paralelo, servicios, scopes globales ni opciones futuras. Se revisaron cancelación antes de publicar, propiedad de bitmaps, persistencia por perfil y referencias a vistas ocultas. No quedan bloqueantes conocidos en el alcance revisado.

Graphify actualizado mediante AST: **13.010 nodos**. Persisten los 11 avisos previos de extracción parcial del parser; no son errores del compilador Kotlin. No se ha realizado enriquecimiento semántico de pago.

## Límites

No se ha probado en la radio AC8257 ni medido FPS, temperatura o consumo. La duración configurada es de 300 ms; su fluidez en el hardware real sigue pendiente. El cierre de Performance observado previamente en la radio no se considera resuelto por estas pruebas de emulador.


Actualización 2026-10-29: la captura se ejecuta ahora como prueba JVM con renderizado nativo de Robolectric (API28), sin radio conectada: `./gradlew testDebugUnitTest --tests "*DashboardPreviewCaptureTest"`. Genera las 54 imágenes en `app/build/outputs/dashboard-previews/`; copiar el contenido a `app/src/main/assets/dashboard-previews/` después de revisar el resultado.
