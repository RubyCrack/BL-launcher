# Diseño: delegación de coordinación de radares

## Objetivo

Reducir la responsabilidad de `MapManager` aislando la decisión y el ciclo de vida de
las consultas de radares, sin cambiar la consulta Overpass, el backoff, los marcadores,
la selección del radar relevante ni su presentación en `MapSafetyState`.

## Decisión

Se creará `MapRadarCoordinator` en `features.maps.radar`. Será propietario de
`RadarRepository`, del estado activo/inactivo y de la coordinación entre ubicación,
zoom, watchdog, consulta asíncrona y entrega en Main.

`RadarOverlayManager` seguirá siendo propietario del renderizado, el ancla de refresco,
los marcadores, las animaciones y la selección del radar relevante. `MapManager`
conservará el `GoogleMap`, la ubicación, la política de cámara y la publicación de
`MapSafetyState`.

## Contrato

El coordinador recibirá:

- Un `RadarRepository` y un `RadarOverlayManager`.
- Un `Handler` de Main para entregar resultados sin tocar Google Maps desde OkHttp.
- Acceso al registrador diagnóstico, sin callbacks que capturen al manager.

Expondrá:

- `setEnabled(enabled: Boolean)`, idempotente; al desactivar cancela la consulta y
  limpia marcadores y ancla.
- `queryIfNeeded(map: GoogleMap?, location: Location, latitude: Double, longitude: Double)`,
  que aplica los guards de activación, mapa, zoom, distancia, watchdog y backoff.
- `setDecorativeAnimations(enabled: Boolean)`, delegado al overlay.
- `initialize()`, que prepara el overlay.
- `release()`, idempotente; desactiva, cancela red, elimina callbacks pendientes y
  libera el overlay.
- Operaciones de solo renderizado necesarias por `MapManager`: animar radar cercano,
  obtener radar relevante y consultar el número de marcadores activos.

El coordinador no será propietario del `GoogleMap`, `MapView`, preferencias, GPS,
cámara ni `MapSafetyState`.

## Flujo

1. `MapManager.onMapReady()` inicializa el coordinador.
2. Cada ubicación aceptada llama a `queryIfNeeded()` con la posición y el zoom se
   obtiene del mapa actual.
3. El coordinador consulta al overlay si la distancia y el zoom requieren refresco.
4. Ejecuta el watchdog del repositorio y consulta únicamente si no existe petición
   activa ni backoff.
5. El callback de OkHttp publica el resultado mediante el `Handler` principal.
6. Antes de renderizar se vuelven a validar cierre, activación y mapa actual.
7. `MapManager.liberar()` llama a `release()` antes de destruir el `MapView`.

## Concurrencia y errores

- Ningún callback de OkHttp tocará Google Maps directamente.
- La petición conservará el mapa mediante `WeakReference<GoogleMap>` y nunca mediante
  una lambda o referencia a `MapManager`.
- Los callbacks pendientes quedarán invalidados mediante una generación de ciclo de
  vida, además de eliminarse del `Handler` al liberar.
- La desactivación posterior a iniciar una consulta impide entregar su resultado.
- Se mantiene sin cambios la identidad de petición y el backoff de `RadarRepository`.
- Los errores se diagnostican pero no eliminan marcadores válidos ya mostrados.
- El coordinador no captura `MapManager`; sus diagnósticos se generan internamente y
  todos sus resultados se invalidan al liberar.

## Pruebas

- Una política JVM pura verificará los motivos de descarte: desactivado, mapa ausente,
  refresco innecesario y repositorio ocupado.
- Una puerta de entrega verificará que desactivar o liberar invalida resultados tardíos.
- Se conservarán las pruebas de `RadarOverlayManager` y `RadarRepository` existentes.
- Verificación final con `testDebugUnitTest`, `assembleDebug` y `git diff --check`.
- En radio: activar/desactivar radares, desplazarse más de 8 km, cambiar zoom, recrear
  Home con una consulta en vuelo y confirmar que no aparecen marcadores duplicados.

## Fuera de alcance

- Cambiar proveedor, endpoint o formato Overpass.
- Modificar umbrales, iconos, animaciones o selección direccional.
- Añadir caché persistente de radares o funcionamiento sin conexión.
