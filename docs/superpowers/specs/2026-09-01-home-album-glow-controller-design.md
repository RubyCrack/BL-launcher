# Controlador del glow animado de caratula del Home

## Objetivo

Extraer de `HomeActivity` la propiedad, actualizacion por frame y ciclo de vida del glow animado de la caratula, conservando exactamente su aspecto, reglas de activacion y coste termico actual.

## Enfoques considerados

1. **Controlador dedicado con puerto de animacion, recomendado.** El componente posee el animador Android y el frame gate, mientras una frontera pequena permite comprobar decisiones y ciclo de vida en JVM.
2. **Integrarlo en `HomeAlbumArtController`.** Es una ubicacion tematicamente cercana, pero vuelve a ampliar un controlador de caratulas que ya fue dividido para reducir trabajos y estado visual.
3. **Extraer solo una politica pura.** Facilita tests de condiciones, pero deja `ValueAnimator`, `FrameIntervalGate` y toda la limpieza duplicada dentro de `HomeActivity`.

Se aplicara el enfoque 1.

## Arquitectura

Se creara `HomeAlbumGlowController` en `ui/home/music`. El controlador principal recibira un puerto `HomeAlbumGlowAnimatorPort` y expondra:

- `update(state, environment)`: decide entre mostrar o suprimir el glow.
- `updateFrameInterval(intervalMs)`: reenvia el presupuesto termico de frames.
- `suppress()`: cancela, reinicia la superficie y la oculta de forma idempotente.
- `onPause()`: equivale a `suppress()` para liberar la capa y parar el animador infinito.
- `onDestroy()`: cancela, limpia la capa, oculta y libera definitivamente el animador.

`Environment` sera un valor inmutable con:

- `startupMotionAllowed`
- `glowEnabled`
- `thermalHot`
- `suppressedBySpeed`
- `nativeRadioActive`
- `reverseActive`

La reproduccion se toma de `MusicState.reproduciendo`. Una politica pura `HomeAlbumGlowPolicy` devolvera true solo cuando hay reproduccion, movimiento permitido, glow habilitado, temperatura no HOT, ausencia de supresion por velocidad, radio nativa inactiva y marcha atras desactivada. Este ultimo bloqueo es duradero: una nueva emision musical no puede reactivar el glow mientras la marcha atras siga activa.

El constructor Android recibira `HomeViews` y creara un adaptador privado propietario de `ValueAnimator` y `FrameIntervalGate`. No recibira `Activity` ni `Context`.

## Compatibilidad visual y rendimiento

El adaptador Android conservara literalmente:

- Rango alpha `0.4f` a `0.9f`.
- Duracion `3000L`.
- `ValueAnimator.REVERSE` e `INFINITE`.
- Alpha inicial `0.4f` al comenzar.
- Capa `LAYER_TYPE_HARDWARE` durante la animacion.
- Restauracion a `LAYER_TYPE_NONE` al finalizar o cancelar.
- Actualizaciones de alpha limitadas por `FrameIntervalGate` y `SystemClock.uptimeMillis()`.
- Creacion perezosa de un unico animador solo si `albumGlowView` existe.
- Inicio solo cuando la vista no esta ya visible.
- Supresion con cancelacion, alpha `0f` y `View.GONE`.

`updateFrameInterval` solo aceptara los intervalos positivos proporcionados por `ThermalRenderBudget.intervalMs`. La regla que decide si existe intervalo seguira en `HomeActivity`, como ahora.

## Integracion en HomeActivity

`HomeActivity` conservara las decisiones globales y construira un `Environment` al recibir cada `MusicState`. La funcion puente `actualizarGlowAnimador` podra mantenerse para no modificar `HomeMusicStateCoordinator.Output`, pero solo delegara en el controlador.

Se sustituiran todas las escrituras directas actuales:

- Cambio de nivel termico: `updateFrameInterval`.
- Calma termica de decoraciones: `suppress`.
- `onPause`: `onPause`.
- `onDestroy`: `onDestroy`.
- Entrada en marcha atras: `suppress`.
- Movimiento deshabilitado o glow no permitido: `suppress`.

Tras la integracion, `HomeActivity` no contendra `albumGlowAnimator`, `albumGlowFrameGate`, creacion/configuracion de `ValueAnimator` ni escrituras directas de alpha/visibilidad sobre `albumGlowView` relacionadas con este efecto.

## Ciclo de vida y errores

El controlador no registra observers, listeners externos, coroutines ni handlers. El listener interno pertenece al propio `ValueAnimator` y se libera al destruir el controlador.

`suppress()` y `onPause()` son seguros aunque no exista vista o animador. `onDestroy()` deja el adaptador sin animador reutilizable; no se invocara de nuevo porque pertenece al ciclo de vida de la actividad destruida.

## Verificacion

- Tests JVM de `HomeAlbumGlowPolicy` para cada condicion de bloqueo, incluida una emision musical durante marcha atras.
- Tests JVM del controlador con puerto falso para show, suppress, intervalo, pausa y destroy.
- Contrato Android para rango, duracion, repeat, frame gate y capas.
- Contrato de integracion que prohíba propiedad directa del animador en `HomeActivity`.
- Ejecucion de `testDebugUnitTest`, `lintDebug` y `git diff --check`.

## Fuera de alcance

- Cambiar intensidad, velocidad o color del glow.
- Cambiar preferencias de movimiento o politica termica.
- Combinarlo con Palette, blur, backdrop o fondo animado.
- Modificar `HomeAlbumArtController`, layouts o recursos.
- Introducir nuevos efectos visuales.
