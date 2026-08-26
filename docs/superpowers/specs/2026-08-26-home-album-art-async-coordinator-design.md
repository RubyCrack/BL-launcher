# Coordinador asincrono de caratulas del Home

## Objetivo

Reducir la complejidad de `HomeAlbumArtController` centralizando la propiedad y cancelacion de los trabajos asincronos que compiten por el contenido visible de la caratula. La extraccion debe conservar exactamente el comportamiento visual actual y reforzar el rechazo de resultados obsoletos en radios lentas.

Esta fase incluye:

- lectura y escritura del snapshot de caratula;
- carga del icono de la aplicacion de radio;
- temporizador de fallback al placeholder;
- cancelacion asociada al ciclo de vida y a memoria.

Quedan fuera el blur, Palette, fondos, crossfade, vinilo, colores, tiempos visibles y cualquier cambio de layout.

## Enfoque elegido

Se introducira un coordinador unico y especifico, `HomeAlbumArtAsyncCoordinator`. No sera un registro generico de `Job` ni se dividiran las operaciones en varios controladores pequenos. Las cuatro operaciones forman una sola frontera porque pueden competir por el mismo destino visual y necesitan reglas de precedencia coherentes.

`HomeAlbumArtController` continuara siendo el orquestador de publicaciones y el propietario del renderizado. El coordinador solo ejecutara trabajo, administrara su vigencia y entregara resultados mediante callbacks tipados.

## Responsabilidades

### HomeAlbumArtController

- Interpretar `MusicArtworkPublication` y decidir si corresponde caratula real, snapshot, radio o fallback.
- Mantener `HomeAlbumArtHandoffState`, las reglas de transicion y el estado de presentacion visible.
- Renderizar bitmaps, drawables y placeholder.
- Aplicar crossfade, blur, Palette, fondos, tema y estado del vinilo.
- Invalidar trabajo incompatible cuando cambia la fuente o llega una caratula real.

### HomeAlbumArtAsyncCoordinator

- Ser el unico propietario de los trabajos de lectura, escritura, radio y fallback.
- Cancelar y sustituir solicitudes incompatibles.
- Asociar cada lectura, carga de icono y temporizador con una identidad de solicitud monotona.
- Comprobar vigencia antes de entregar un resultado al controlador.
- Ejecutar lectura y escritura con el dispatcher adecuado sin acceder a vistas.
- Exponer operaciones de ciclo de vida con semantica concreta, no una cancelacion generica ambigua.

### Estado puro existente

`HomeAlbumArtHandoffState`, `HomeAlbumArtFallbackLifecycleState` y `HomeAlbumArtSnapshotWriteState` se conservaran como reglas puras. Podran pasar a ser dependencias del coordinador cuando esto reduzca estado duplicado, pero no se reescribiran sus reglas en esta fase.

## Flujo de datos

### Snapshot

1. El controlador calcula `AlbumArtSnapshotKey` y solicita una lectura.
2. El coordinador invalida la lectura anterior y crea un ticket nuevo.
3. `AlbumArtSnapshotStore` realiza la lectura fuera del renderizado.
4. El resultado solo se entrega si el ticket sigue activo y el controlador confirma que la publicacion correspondiente sigue vigente.
5. Si el resultado queda obsoleto, el bitmap recuperado se recicla cuando sea seguro hacerlo.
6. La llegada de caratula real cancela e invalida cualquier lectura pendiente antes de persistir el nuevo snapshot.

Las escrituras conservaran la deduplicacion por clave, identidad y generacion del bitmap. Cancelar una escritura sustituida no debe permitir que su finalizacion marque como completada una reserva posterior.

### Icono de radio

1. El controlador solicita el icono con paquete, clave y token de publicacion.
2. El coordinador reutiliza `AppIconCache` y evita repetir una carga activa equivalente.
3. Una carga anterior se invalida al cambiar clave, paquete, perfil o modo de presentacion.
4. El drawable solo se entrega si su ticket y token siguen vigentes.
5. Un resultado nulo sigue produciendo el placeholder musical actual a traves del renderizador existente.

### Fallback

1. El controlador calcula el plazo mediante `HomeAlbumArtFallbackLifecycleState` y pide programarlo.
2. El coordinador sustituye el temporizador anterior y conserva una identidad de solicitud.
3. Al vencer, solicita al controlador una ultima validacion: actividad viva, ciclo de vida reanudado, publicacion vigente y ausencia de una caratula pausada que deba mantenerse.
4. Solo entonces entrega el evento de fallback.

No se modificaran los valores de espera definidos por `AlbumArtSnapshotPolicy` ni el comportamiento que mantiene una caratula visible durante una pausa.

## Reglas de precedencia

- La caratula real invalida lectura de snapshot, icono de radio y fallback pendientes.
- El modo radio invalida lectura de snapshot y fallback.
- El modo musica invalida cualquier carga de icono de radio pendiente.
- Una nueva clave de perfil o paquete invalida los resultados asociados a la clave anterior.
- Una repeticion identica de publicacion no reinicia trabajos ni plazos sin necesidad.
- Ningun callback puede renderizar despues de `onDestroy`.

## Ciclo de vida y memoria

- `onPause`: pausa la entrega del fallback y cancela su temporizador. Las lecturas o escrituras seguras pueden terminar, pero sus callbacks siguen sujetos a vigencia.
- `onResume`: rearma el plazo restante segun `HomeAlbumArtFallbackLifecycleState`; no reinicia automaticamente snapshots o iconos ya invalidados.
- `onTrimMemory`: cancela lectura y escritura de snapshots y limpia la deduplicacion de escritura, conservando el comportamiento actual.
- `onLowMemory`: no cambia las responsabilidades del coordinador en esta fase; la liberacion de blur y Palette permanece fuera.
- `onDestroy`: invalida tickets, cancela todos los trabajos y elimina referencias a callbacks pendientes.

## Errores y seguridad

Los fallos de lectura, escritura o carga de icono no bloquearan el hilo principal ni propagaran excepciones a la actividad. Una lectura fallida se tratara como ausencia de snapshot, una escritura fallida liberara su reserva para permitir un reintento posterior y un icono ausente conservara el fallback actual.

El coordinador no retendra `Activity`, `View`, `HomeViews` ni bitmaps completados mas alla de la vida de su solicitud. El contexto necesario para almacenamiento e iconos sera siempre `applicationContext`.

## Pruebas

Se desarrollara primero mediante tests unitarios del coordinador y de sus estados:

- una nueva lectura invalida el resultado de la anterior;
- una caratula real impide entregar un snapshot tardio;
- el cambio rapido entre musica y radio rechaza iconos obsoletos;
- una solicitud de radio equivalente no duplica la carga;
- pausa y reanudacion preservan el plazo absoluto del fallback;
- una caratula pausada permanece visible;
- `onTrimMemory` cancela snapshots y permite escrituras futuras;
- `onDestroy` rechaza cualquier entrega posterior;
- una escritura cancelada o fallida no completa una reserva mas reciente.

Los tests de contrato que hoy buscan nombres privados de `Job` se actualizaran para comprobar la delegacion al coordinador. La verificacion final ejecutara los tests especificos, `testDebugUnitTest`, `lintDebug` y `git diff --check`. No se generara APK.

## Criterios de aceptacion

- `HomeAlbumArtController` deja de poseer los trabajos de snapshot, radio y fallback.
- Toda entrega asincrona esta protegida contra resultados obsoletos y destruccion.
- No cambian recursos, layouts, animaciones, colores, delays ni apariencia.
- Se mantienen las reglas actuales para pausa, cambio de perfil y alternancia radio/musica.
- La suite completa y Android Lint finalizan correctamente.
