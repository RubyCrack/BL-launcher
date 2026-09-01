# Controlador de presentacion de radio nativa del Home

## Objetivo

Reducir responsabilidades de `HomeActivity` extrayendo el estado y la presentacion especifica de la radio FM nativa sin caratula, sin modificar deteccion de fuente, RDS, controles multimedia, onda de audio, layouts ni animaciones.

## Enfoques considerados

1. **Controlador dedicado con puerto de vistas, recomendado.** Extrae la transicion activa/inactiva y encapsula la restauracion visual mediante un adaptador Android. Mantiene una frontera comprobable y no mezcla captura de audio.
2. **Mover solo funciones auxiliares.** Reduce algunas lineas, pero deja en `HomeActivity` el estado `fmTunerModeActive` y la coordinacion de defaults, por lo que apenas reduce acoplamiento.
3. **Fusionar con `HomeRadioWaveController`.** Centraliza todo lo relacionado con radio, pero mezcla presentacion FM con permisos, sesion de audio y animacion de `RadioWaveView`; aumenta el riesgo y el alcance.

Se aplicara el enfoque 1.

## Arquitectura

Se creara `HomeNativeRadioPresentationController` en `ui/home/music`. Su constructor principal recibira un `HomeNativeRadioPresentationViewPort`, y el constructor Android recibira `HomeViews`, la densidad de pantalla y una funcion que indique si el dashboard es Card.

El controlador expondra:

- `cacheDefaults()`: captura una sola vez la altura normal de la onda, el tamano y el typeface del titulo, y el tamano del artista.
- `render(state)`: deriva `state.esRadioNativaSinCaratula`, ignora publicaciones repetidas y aplica la transicion visual solo cuando cambia el modo.
- `isActive`: lectura sincronica del ultimo modo aplicado para las reglas existentes de caratula y glow.

El puerto tendra dos operaciones pequenas:

- `cacheDefaults()` para capturar medidas despues de resolver las vistas diferidas.
- `render(active, isCard)` para aplicar la presentacion Android.

El adaptador Android sera privado al archivo del controlador y conservara los defaults capturados. No mantendra referencias a `Activity` ni `Context`; solo recibira `HomeViews`, densidad y el proveedor booleano de Card.

## Compatibilidad visual

Al entrar o salir del modo FM nativo se conservara exactamente el comportamiento actual:

- `albumCard` e `imgAlbum` cancelan animaciones, quedan visibles y con alpha `1f`.
- El artista queda oculto solo cuando el modo FM esta activo y su texto esta vacio.
- `albumGlowView` queda oculto en FM, visible fuera de FM y con alpha `0f`.
- `AutoResizeTextView` vuelve a habilitar auto-resize.
- El titulo recupera typeface normal con estilo bold y su tamano original en pixeles.
- El artista recupera su tamano original en pixeles.
- La onda usa `52dp` en Card y `72dp` en los demas dashboards durante FM.
- Al salir de FM, la onda recupera la altura capturada; si no existe un default valido, conserva la altura actual.

No se cambian visibilidad nominal de `RadioWaveView`, reglas termicas, permisos de audio ni inicio/parada del visualizador.

## Flujo de datos

1. `finishDeferredViewBindings()` llama una vez a `cacheDefaults()` cuando las vistas musicales ya estan disponibles.
2. `HomeMusicStateCoordinator` conserva su callback `updateNativeRadio`.
3. `HomeActivity` reenvia el `MusicState` al controlador.
4. El controlador compara el nuevo modo con `isActive`; si no cambia, no toca vistas.
5. `HomeAlbumArtController` y la regla de glow consultan `nativeRadioPresentationController.isActive` en lugar del campo de la actividad.

## Ciclo de vida y errores

El controlador no registra listeners, callbacks de ciclo de vida, coroutines ni handlers. Vive como propiedad lazy de `HomeActivity` y muere con ella. Todas las vistas son opcionales: una vista ausente produce un no-op, igual que el codigo actual.

`cacheDefaults()` es idempotente: solo reemplaza valores que todavia no se hayan capturado y solo acepta altura o tamanos positivos.

## Verificacion

- Tests JVM del controlador para entrada, salida y supresion de estados repetidos.
- Tests del adaptador mediante contrato de integracion para defaults, alturas `52dp`/`72dp`, tipografia, album y glow.
- Actualizacion del contrato de Home para exigir que el estado y las constantes FM ya no vivan en `HomeActivity`.
- Ejecucion de `testDebugUnitTest`, `lintDebug` y `git diff --check`.

## Fuera de alcance

- Unificar `HomeRadioWaveController`.
- Cambiar deteccion o metadatos de radio nativa.
- Modificar recursos o layouts.
- Cambiar iconos, controles de emisora o caratula de radio.
- Cambiar politicas termicas o de movimiento.
