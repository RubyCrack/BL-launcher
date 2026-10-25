# Auditoría Thermo-Nuclear del conjunto de cambios

## Alcance

Revisión del diff de temas, previews y GPS, incluyendo sus consumidores en Ajustes y Home, ámbito de preferencias, ciclo de vida, cancelación, propiedad de bitmaps, XML y pruebas. Consulta inicial mediante Graphify y lectura del código conectado al cambio. Las correcciones siguen Ponytail: infraestructura existente, sin dependencias ni mecanismos genéricos nuevos.

Se encontraron y corrigieron tres defectos que las pruebas anteriores no cubrían.

## 1. [P1] La elección Auto/manual interfería entre perfiles

**Causa:** `UI_THEME` era por perfil, pero `MODO_OSCURO` seguía clasificado como global. Seleccionar Auto en PAPA y después un tema manual en RUBEN cambiaba el modo de PAPA a `dark`. El color guardado por perfil no bastaba para garantizar independencia.

**Reproducción:** `autoAndManualThemeModesAreIndependentBetweenProfiles` falló con `expected: auto, actual: dark` en `/tmp/theme-audit-auto-red.log`.

**Corrección:** mover únicamente `MODO_OSCURO` al conjunto `PROFILED` de `PrefsScope`, junto a `UI_THEME`. El horario de inicio y fin sigue siendo global. `ProfilePrefsManager` ya proporciona compatibilidad: conserva el valor global anterior como respaldo hasta que cada perfil guarda su elección. No se borran preferencias ni se introduce una migración paralela.

**Prueba adicional:** elegir un tema explícito conserva intacto el respaldo global antiguo y solo lo sobrescribe para el perfil actual. La prueba unitaria de ámbitos protege ahora esta clasificación.

## 2. [P1] Una petición cancelada podía borrar la preview de su reemplazo

**Causa:** desmontar y volver a montar la misma vista creaba un job nuevo mientras el anterior podía seguir terminando una lectura. El `finally` anterior limpiaba incondicionalmente los mismos ImageView. Un IOException tardío también podía entrar en la limpieza de error y borrar una imagen ya publicada por el reemplazo.

**Reproducción:** dos pruebas bloquean el primer acceso real a assets, vuelven a mostrar la vista, esperan a que se publique la imagen nueva y después liberan la lectura antigua. Ambas fallaron con `An old request must not clear its replacement's image` en `/tmp/theme-audit-red.log`: una con lectura completada y otra con IOException.

**Corrección:** la limpieza final comprueba si el job sigue siendo dueño de los destinos. La desvinculación limpia inmediatamente la vista y cancela la petición; la limpieza tardía no afecta al reemplazo. La rama de error comprueba la cancelación antes de publicar nada. El job se crea con inicio LAZY para asignar su propiedad antes de que un callback del ciclo de vida pueda ejecutarse inmediatamente en Main.

Se reutiliza la identidad del Job existente, sin contadores de generación, etiquetas de recursos ni otra máquina de estados. También se elimina la búsqueda redundante entre dos listas de pares: los metadatos solicitados y sus bitmaps mantienen un único orden de publicación.

El bloqueo determinista utiliza un hook exclusivo del Activity de pruebas en `src/debug`; no añade parámetros de prueba a producción ni sustituye BitmapFactory por un mock.

## 3. [P2] Auto no se sincronizaba al entrar directamente en otras secciones

**Causa:** el temporizador de Auto se iniciaba al construir el controlador de temas, pero Ajustes solo lo construía al visitar Apariencia. Entrar directamente en Funciones conservaba el tema almacenado aunque el horario exigiera otro.

**Reproducción:** una prueba abre la SettingsActivity real directamente en Funciones → Ubicación, con Auto y un horario nocturno de todo el día. Tras configurar las preferencias mediante su API real, la ruta anterior siguió devolviendo Light en lugar de Dark: `/tmp/theme-audit-auto-red.log`.

**Corrección:** `SettingsActivity.onResume()` delega la aplicación del tema en `SettingsThemeController.applyStoredTheme()`. Esa ruta sincroniza Auto antes de aplicar colores y restilar la pantalla, y garantiza que su observación del ciclo de vida exista en todas las secciones. Se elimina la aplicación paralela desde la Activity. Una reanudación sin cambio de tema no crea otro fundido.

## Comprobaciones adicionales

- Las cargas de previews mantienen cancelación estructurada; los bitmaps no publicados se reciclan y los ya publicados se retiran con sus vistas o al completar la transición.
- Los fundidos siguen configurados a 300 ms. No se añaden capturas de pantalla a la ruta de producción, renderizadores paralelos, servicios ni scopes globales.
- El nuevo caso de GPS sale y vuelve a la pestaña antes de liberar el IPC antiguo, completa una consulta nueva y comprueba otra pulsación después de finalizar la antigua. Pasa sin modificar la implementación GPS: sus listeners y la protección contra resultados cancelados siguen funcionando.
- Las 54 imágenes conservan dimensiones y diferencias reales entre temas y estilos. Los tests de presentación mantienen la verificación de Light/Dark y texto ampliado.
- Los controladores siguen siendo cohesivos: previews, 141 líneas; temas, 332; SettingsActivity, 776. Ningún archivo de producción cruza 1.000 líneas.
- Se conserva el comportamiento de Home, restauración entre dashboards, preferencias antiguas, mapa y selección de perfil. No hay cambios nuevos de CAN/OEM.

## Gate final

Registro: `/tmp/theme-audit-final.log`.

- **2.465 tests unitarios**, cero fallos, errores u omisiones.
- **65 tests instrumentados** en Android 9 / RADIO_C4, todos correctos: entrada real de Auto, previews, GPS, presentación y geometría de Ajustes, persistencia por perfil, transiciones de Home y superficie Card.
- `testDebugUnitTest`, `assembleDebug`, `compileReleaseKotlin` y `connectedDebugAndroidTest`: BUILD SUCCESSFUL.
- `git diff --check`: correcto.
- Graphify actualizado mediante AST: **13.031 nodos**. Persisten los 11 avisos previos del parser de extracción parcial; no son errores del compilador Kotlin. Sin enriquecimiento semántico de pago.

No quedan bloqueantes conocidos en el alcance inspeccionado. El informe de [implementación original](solucion-temas-previews-2026-10-22.md) conserva las capturas y los detalles de generación de ejemplos; este documento registra las correcciones posteriores.

## Límites

No se han realizado pruebas en la radio AC8257, mediciones térmicas, FPS o trazas de LeakCanary del dispositivo real. Las pruebas demuestran estos fallos y sus correcciones en Android 9 emulado; no certifican ausencia de otras fugas ni resuelven por sí solas el cierre de Performance observado anteriormente en hardware.
