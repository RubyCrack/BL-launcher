# Controlador de presentación de modos musicales del Home

## Objetivo

Reducir responsabilidades de `HomeActivity` extrayendo la presentación compartida de shuffle, repeat y progreso musical sin cambiar comportamiento, diseño, listeners ni comandos de reproducción.

## Alcance

Se creará `HomeMusicModeControlsController` en `ui/home/music`. El controlador recibirá las vistas musicales compartidas y expondrá dos operaciones:

- Renderizar shuffle y repeat a partir del estado musical, si la fuente activa es radio, si la presentación es Classic y el color de acento actual.
- Aplicar el color de acento a las barras de progreso lineal, de bloques y circular, conservando la pista con un 20 % de opacidad.

`HomeActivity` seguirá siendo responsable de:

- Los listeners y comandos de los botones shuffle y repeat.
- Obtener el estado de `MusicManager` y consultar si la fuente activa es radio.
- Resolver el color del tema actual.
- Indicar si el dashboard activo es Classic.

No se modifican layouts, recursos gráficos, preferencias, `MusicManager`, el orden de publicación de estado ni las reglas de `MusicModeControlsPolicy`.

## Arquitectura

El controlador tendrá un puerto de vistas pequeño para evitar depender de toda la actividad o de todos los bindings. La implementación Android adaptará las vistas actuales de `HomeViews`:

- Botón shuffle.
- Botón repeat.
- Progreso lineal.
- Progreso por bloques.
- Progreso circular.

La política pura existente seguirá decidiendo la presentación de Classic. Card y Performance conservarán su regla actual: mostrar cada modo únicamente cuando la sesión indique soporte.

El controlador decidirá los iconos de repeat normal y repeat-one según el dashboard, aplicará visibilidad, estado habilitado, alpha y tintes. No almacenará estado musical ni iniciará trabajo asíncrono.

## Flujo de datos

1. `HomeMusicStateCoordinator` entrega un nuevo `MusicState` a `HomeActivity`.
2. Home consulta `musicManager.esRadioActiva()`, el dashboard activo y el acento actual.
3. Home delega el renderizado al nuevo controlador.
4. Cuando cambia el tema o la carátula aplica un acento, Home delega la actualización de progreso al mismo controlador.

El controlador solo muta vistas en el hilo principal y no realiza consultas de preferencias, paquetes o sesiones multimedia.

## Compatibilidad visual

- Classic mantiene los iconos `ic_classic_repeat` e `ic_classic_repeat_one`.
- Card y Performance mantienen `ic_repeat` e `ic_repeat_one`.
- Radio oculta shuffle y repeat.
- Spotify mantiene visibles ambos modos aunque alguno no esté habilitado por la sesión.
- Los modos no soportados conservan alpha `0.45f`.
- El estado inactivo conserva el tinte blanco al 50 % (`0x80FFFFFF`).
- La pista de progreso conserva el acento al 20 % (`alpha = 51`).

## Ciclo de vida y errores

El controlador no registra callbacks ni conserva referencias fuera del ciclo de vida de `HomeActivity`. Las vistas ausentes en un dashboard se tratarán como opcionales y producirán un no-op, igual que ahora.

## Verificación

- Tests unitarios del controlador con un puerto de vistas falso para shuffle, repeat e iconos por dashboard.
- Tests del color de progreso y su pista al 20 %.
- Actualización de los tests de contrato que actualmente exigen estas funciones dentro de `HomeActivity`.
- Suite completa `testDebugUnitTest`, `lintDebug` y `git diff --check`.

## Fuera de alcance

- Cambiar la interacción o posición de botones.
- Unificar controles con el widget de radio.
- Añadir modos musicales nuevos.
- Modificar la gestión de sesiones o los comandos de reproducción.
- Optimizar el arranque de Home.
