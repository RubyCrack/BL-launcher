# Auditoría de temas, transiciones e imágenes

## Alcance y evidencia

Revisión estática del flujo de Ajustes y Home, consulta inicial de Graphify e inspección visual de las tres miniaturas WEBP actuales. Aplicadas las cuatro skills solicitadas: Thermo-Nuclear, Ponytail, Kotlin Coroutines & Flows y Kotlin Testing; diseño visual contrastado con Automotive HMI Design.

No se ha modificado código de producto ni sustituido imágenes en esta revisión. No se han ejecutado compilaciones ni pruebas en la radio.

## Hallazgos confirmados

1. **El selector Claro / Oscuro / Auto no modifica la presentación.** `SettingsThemeMotionController.bind()` escribe `MODO_OSCURO` y actualiza los botones. La búsqueda de la clave y de su literal en las fuentes no encuentra ningún consumidor visual. Los colores se resuelven con `UI_THEME`; `HomePrefsCache.refresh()` también lee esta otra clave. No se debe añadir animación a una preferencia que no llega a la presentación.
2. **Cambiar el tema visual recrea Ajustes después de aplicar sus colores.** `SettingsThemeController.aplicarCambioTema()` ya llama a `ThemeManager.applyTheme()` y al callback `applySettingsVisualTheme()`, pero después invoca `activity.recreate()`. Hay trabajo duplicado y se destruyen los controles recién actualizados. La recreación está confirmada en código; su coste y cualquier parpadeo en hardware quedan sin medir. `SettingsTabHostController.refreshThemeIfChanged()` ya tiene una ruta para restilar las pestañas conservadas.
3. **La prueba del modo claro comprueba almacenamiento, no el resultado visible.** `SettingsEntryWorkTest` verifica que se guarda `MODO_OSCURO`; `SettingsDisplayDelegationContractTest` verifica texto fuente de esa escritura. Ambas pueden pasar aunque el aspecto no cambie. La regresión debe comprobar colores reales y selección de controles, además de persistencia por perfil.
4. **La ausencia de interpolación en el degradado es deliberada.** `AnimatedGradientView.setColores()` documenta la retirada de una transición de 600 ms que reconstruía shaders. No se ha medido ese coste en esta revisión. Volver a interpolar el shader por fotograma contradice la decisión existente y exige evidencia nueva.

## Diseño propuesto para una intervención pequeña

- Aclarar la relación entre el selector de modo y los nueve temas antes de crear otra política. Claro y Oscuro deben terminar en la misma ruta que aplica el tema. Para Auto falta definir la fuente: modo del sistema o programación del vehículo; no deben confundirse automáticamente con la regulación nocturna del mapa/brillo.
- Reutilizar la actualización visual existente. Sustituir la recreación por una aplicación completa en la misma Activity solo cuando se pruebe que títulos, chips, controles, pestañas conservadas y recursos específicos se actualizan en ambas direcciones. Mantener posición de desplazamiento y valores todavía sin guardar.
- Probar un fundido breve de aproximadamente 180 ms sobre superficies decorativas. Texto y datos críticos deben permanecer legibles. No capturar bitmaps completos de la pantalla ni reconstruir shaders en cada frame. Respetar transiciones OFF, animaciones del sistema desactivadas y restricciones de movimiento pertinentes.
- Cancelar o reemplazar cualquier transición anterior al pulsar de nuevo. El estado persistido debe ser inmediato; ningún callback de animación debe decidir qué tema se guarda. No hacen falta Flow, un scope global ni un servicio para animar una vista.
- Actualizar las miniaturas con capturas reales del diseño final, conservando su escala de decodificación actual. No presentar una imagen generada como captura real de la aplicación.

## Imágenes interiores: dato pendiente

El usuario confirma que quiere cambiar tanto miniaturas como imágenes interiores. Las fuentes inspeccionadas no contienen una fotografía decorativa fija común a los tres dashboards: hay carátulas musicales, fondo personalizable y otros recursos funcionales. Se ha pedido identificar la imagen interior y el aspecto deseado antes de reemplazarla. Una carátula o un fondo personal del perfil no debe sustituirse por una interpretación arbitraria.

## Pruebas de aceptación para la implementación

- Claro → Oscuro → Claro y cambio entre temas coloreados: cambia el aspecto real, selección correcta y misma instancia de Ajustes cuando no cambie la configuración Android.
- PAPA y RUBEN mantienen preferencias independientes; reinicio y recreación legítima conservan la selección.
- Cambio con una pestaña conservada y al volver a Home: mismos colores finales, sin controles con la paleta anterior.
- Pulsaciones rápidas y cierre de pantalla durante el fundido: termina el último tema y no queda ninguna vista retenida o semitransparente.
- Transiciones OFF y animaciones Android desactivadas: actualización inmediata y ningún animador pendiente.
- Inspección visual a 1280 × 720 mdpi con Light y Dark, en Classic, Card y Performance. Miniaturas acordes al diseño final.

## Límites

La revisión demuestra rutas de código y una carencia de cobertura visual; no demuestra jank, fugas ni ganancias de latencia en el AC8257. La apariencia final de las nuevas imágenes y la semántica de Auto requieren concretarse antes de implementar ese diseño.
