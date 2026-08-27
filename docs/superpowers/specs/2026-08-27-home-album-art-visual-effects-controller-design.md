# Controlador de efectos visuales de caratula del Home

## Objetivo

Reducir la complejidad de `HomeAlbumArtController` extrayendo la propiedad de los trabajos de aura y Palette, su vigencia, su cache y su ciclo de vida. La extraccion debe conservar exactamente el resultado visual y el coste nominal del procesamiento actual en Android 9.

Esta fase incluye:

- generacion asincrona del aura mediante `BlurUtils.createGlassmorphismAura`;
- extraccion asincrona de `HomePaletteExtractor.Result`;
- cache de un unico resultado Palette por identidad de bitmap;
- invalidacion de resultados obsoletos;
- cancelacion y limpieza en pausa, memoria y destruccion.

Quedan fuera el backdrop de album, crossfade, renderizado de caratula o radio, temas, canvas, LEDs, colores, preferencias, layouts y cualquier ajuste de intensidad o frecuencia.

## Enfoque elegido

Se introducira un unico `HomeAlbumArtVisualEffectsController`. Aura y Palette comparten bitmap, reglas de vigencia y ciclo de vida, por lo que una frontera conjunta evita duplicar tickets y cancelaciones. No se ampliara `HomeAlbumArtAsyncCoordinator`, que seguira dedicado a snapshot, icono de radio y fallback.

El nuevo controlador ejecutara y validara trabajo, pero no escribira en `HomeViews`. Entregara resultados mediante callbacks; `HomeAlbumArtController` conservara la aplicacion de drawables, colores, tema, canvas, barra de progreso, onda de radio y LEDs.

## Responsabilidades

### HomeAlbumArtVisualEffectsController

- Ser el unico propietario de `blurJob` y `paletteJob`.
- Crear una identidad estable con `System.identityHashCode(bitmap)` y `bitmap.generationId`.
- Invalidar el ticket anterior antes de cancelar o sustituir un trabajo.
- Ejecutar aura y Palette en `DispatcherProvider.default`.
- Entregar callbacks en `DispatcherProvider.mainImmediate` solo si el ticket sigue vigente, el componente no esta destruido y el consumidor confirma que puede recibirlo.
- Conservar exactamente un resultado Palette cacheado.
- Exponer cancelaciones y eventos de ciclo de vida con semantica explicita.

### HomeAlbumArtController

- Decidir si los efectos estan permitidos segun lifecycle, modo de fondo y preferencias.
- Solicitar aura o Palette al nuevo controlador.
- Aplicar el bitmap de aura a `albumGlowView`.
- Aplicar `HomePaletteExtractor.Result` a fondo animado, progreso, onda y LEDs.
- Limpiar las vistas y restaurar el tema cuando no correspondan efectos.
- Mantener `dynamicMusicPaletteApplied`, porque expresa estado de presentacion consumido por `isMusicCanvasActivo`.

### HomeMusicBackdropController

Continuara gestionando el fondo de album y sus propios recursos. Esta fase no movera ni unificara su pipeline con el aura o Palette.

### HomeMusicBlurResourceOwner

Conservara la coordinacion entre backdrop y liberacion global de blur. Sus callbacks de aura y Palette se sustituiran por una unica delegacion al lifecycle del nuevo controlador. Sera la unica autoridad que llame a `BlurUtils.releaseAsync`, siempre despues de cancelar backdrop y efectos visuales.

## Identidad y vigencia

La identidad visual reutilizara el tipo existente del pipeline de backdrop para no duplicar conceptos:

```kotlin
data class ArtworkIdentity(
    val bitmapIdentity: Int,
    val generationId: Int
)
```

Cada solicitud de aura o Palette obtendra un ticket monotono independiente. La identidad sirve para cache y deduplicacion; el ticket determina si un callback puede entregarse.

Una solicitud nueva debe invalidar primero el ticket anterior y despues cancelar su `Job`. Esto protege frente a productores que terminen sin observar inmediatamente la cancelacion.

## Aura

El controlador solo iniciara aura cuando `HomeAlbumArtController` determine que:

- la presentacion permite trabajo decorativo;
- los efectos decorativos estan permitidos;
- el fondo esta en `Prefs.BG_MODE_MUSIC`;
- `prefsCache.motion.glow` esta activo.

El algoritmo, dispatcher y bitmap de entrada no cambiaran. Si aura no corresponde, el consumidor limpiara `albumGlowView` exactamente como ahora.

Un aura obsoleta no se entregara y nunca reemplazara el aura vigente. No se reciclara el bitmap descartado: `BlurUtils` reutiliza dos buffers globales y uno puede seguir visible en un `ImageView`; `BlurUtils.releaseAsync` es la unica autoridad de liberacion.

## Palette y cache

La extraccion seguira usando `HomePaletteExtractor.extract(bitmap)`, que conserva muestra `64x64`, luminancia minima `0.4` y factor dim `0.4f`.

La cache almacenara solo:

- identidad del bitmap;
- ultimo `HomePaletteExtractor.Result` valido.

Una solicitud para la misma identidad devolvera el resultado cacheado sin lanzar otro trabajo. Una identidad distinta sustituira el trabajo pendiente. La entrega seguira condicionada a que la publicacion admita Palette y la presentacion permita trabajo decorativo.

El controlador visual no interpretara `MusicManager.MusicState`, preferencias ni estilos; recibira una funcion `canDeliver` para la validacion final.

## Ciclo de vida y memoria

- `onPause`: invalida y cancela aura y Palette pendientes, pero conserva la cache Palette para reanudacion rapida.
- `onResume`: no inicia trabajo automaticamente; `HomeAlbumArtController` reenvia el bitmap visible mediante su flujo actual.
- `onTrimMemory`: invalida y cancela trabajos y limpia la cache Palette. El propietario global solicita despues la liberacion de blur.
- `onLowMemory`: aplica la misma limpieza de efectos y cache que `onTrimMemory`; el propietario global mantiene una unica llamada de liberacion.
- `onDestroy`: marca destruccion, invalida tickets, cancela trabajos, limpia cache y elimina callbacks pendientes. El propietario global libera blur despues de cancelar backdrop y efectos.

Ningun callback puede alcanzar vistas despues de `onDestroy`.

## Errores y recursos

Los fallos de blur o Palette se trataran como ausencia de resultado y no alcanzaran la actividad. `CancellationException` se relanzara para mantener cancelacion estructurada.

El nuevo controlador no retendra `Activity`, `View`, `HomeViews`, preferencias ni estados musicales. Podra conservar temporalmente el bitmap capturado por un `Job` solo durante la solicitud activa. Los resultados de aura rechazados se descartaran sin reciclar porque pertenecen al doble buffer compartido de `BlurUtils`.

## Pruebas

Se desarrollara mediante tests unitarios de estado y coordinacion sin nuevas dependencias:

- una identidad nueva invalida tickets anteriores de aura y Palette;
- una finalizacion tardia no entrega resultados;
- Palette cacheada evita repetir extraccion para la misma identidad;
- una identidad distinta inicia nueva extraccion;
- `onPause` cancela trabajo y conserva cache;
- `onTrimMemory` y `onLowMemory` limpian cache, y el propietario global libera una sola vez despues de cancelar productores;
- `onDestroy` impide callbacks y nuevas solicitudes;
- `CancellationException` no se convierte en un resultado normal.

Los contratos de integracion verificaran que `HomeAlbumArtController` ya no posee `blurJob`, `paletteJob`, claves ni resultados de cache Palette, y que sigue siendo el unico responsable de aplicar resultados a vistas.

La verificacion final ejecutara tests especificos, `testDebugUnitTest`, `lintDebug`, `git diff --check` y `graphify update .`. No se generara APK.

## Criterios de aceptacion

- `HomeAlbumArtController` deja de poseer Jobs y cache del pipeline visual.
- Aura y Palette rechazan resultados obsoletos antes de tocar vistas.
- La cache conserva exactamente un resultado Palette y sobrevive a pausa, no a memoria o destruccion.
- Se conserva el orden de cancelacion y liberacion de recursos.
- No cambian algoritmos, constantes, dispatchers, preferencias ni presentacion visual.
- Suite completa y Android Lint finalizan correctamente.
