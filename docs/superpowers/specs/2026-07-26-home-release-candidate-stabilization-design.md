# Estabilizacion de Home como candidato de prueba

**Fecha:** 2026-07-26
**Estado:** Diseno aprobado

## Objetivo

Cerrar el bloque reciente de arranque, perfiles y musica como candidato estable
antes de anadir nuevas funciones. La fase debe aumentar la evidencia automatica
disponible sin depender de la radio, pruebas instrumentadas ni generacion de APK,
y corregir unicamente defectos demostrados dentro de este alcance.

## Enfoque

Se usaran pruebas JVM con escenarios que encadenen las politicas reales ya
extraidas. No se introducira Robolectric ni una segunda arquitectura paralela
solo para tests. Cuando una frontera Android impida probar comportamiento real,
se extraera la parte independiente de Android y el adaptador existente la
consumira.

El trabajo cubre cuatro garantias:

1. Los cambios de ciclo de vida, perfil y fuente invalidan resultados antiguos.
2. Una pausa, reanudacion o repeticion de metadata no reinicia transiciones ni
   plazos visuales.
3. La caratula persistente sobrevive a recreaciones, reemplaza archivos de forma
   segura y elimina snapshots corruptos, caducados y temporales huerfanos.
4. Las tareas pendientes no publican resultados despues de quedar obsoletas o
   destruirse su propietario.

## Escenarios integrados

Una suite JVM de candidato de prueba recorrera secuencias completas sobre las
politicas de produccion:

- Arranque frio, entrega retrasada de caratula y recreacion de Home.
- Cambio rapido de perfil con una lectura del perfil anterior en curso.
- Cambio Spotify-radio-Bluetooth y rechazo de publicaciones antiguas.
- Cambio de cancion con `real -> null -> real`.
- Pausa y reanudacion sin rearmar el plazo ni repetir la animacion semantica.
- Destruccion y recreacion durante las etapas aplazadas del arranque.

Las pruebas afirmaran resultados observables de las politicas, no llamadas a
mocks. Los escenarios complementan, pero no sustituyen, las pruebas unitarias
pequenas existentes.

## Persistencia verificable

La transaccion de archivos se separara del codec Android de `Bitmap`. Un
componente JVM generico, privado al subsistema de artwork, sera responsable de:

- Resolver nombres mediante `AlbumArtSnapshotFilePolicy`.
- Barrer snapshots caducados y temporales huerfanos tanto al leer como al
  escribir.
- Conservar el snapshot anterior si la codificacion del reemplazo falla.
- Publicar un reemplazo desde un temporal del mismo directorio mediante move con
  reemplazo; se intentara movimiento atomico y se degradara a move normal en el
  mismo sistema de archivos si no esta soportado.
- Eliminar un snapshot si el codec no puede decodificarlo.

`AlbumArtSnapshotStore` mantendra el `Mutex` global y `DispatcherProvider.io`, y
aportara el codec Android. No habra acceso a disco ni compresion en Main.

## Escrituras y memoria

`HomeAlbumArtSnapshotWriteState` distinguira entre escritura en curso y ultima
escritura confirmada. Una escritura identica se deduplicara mientras este en
curso o haya terminado correctamente, pero podra reintentarse tras fallo o
cancelacion. Una finalizacion antigua nunca podra borrar el estado de una
operacion mas reciente.

El dimensionado se expresara mediante una politica pura. Ningun snapshot
superara 512 px por lado ni el coste teorico de `512 * 512 * 2` bytes en
`RGB_565`. El codec evitara crear una segunda copia cuando el bitmap decodificado
ya cumpla tamano y configuracion; cuando cree una copia, reciclara solo la
instancia intermedia que posee.

## Ciclo de vida

Se mantendran los propietarios actuales:

- `HomeStagedStartupController` cancela callbacks al pausar, parar o destruir.
- `HomeAlbumArtController` invalida por token los resultados de otra fuente o
  perfil y cancela jobs propios en `onDestroy`.
- `HomeActivity` sigue delegando `onPause`, `onDestroy` y presion de memoria.

Se anadiran contratos estaticos solo para enlaces de ciclo de vida que no pueden
ejecutarse en JVM sin framework. No se convertiran detalles internos o posiciones
de lineas en contratos.

## Compatibilidad Android 9

- Sin APIs posteriores a 28.
- Sin dependencias nuevas.
- Sin caches adicionales en memoria.
- Sin nuevos loops, handlers o animaciones.
- Sin cambios de layout, colores, textos o navegacion.

## Verificacion

La fase termina solo si pasan:

- Pruebas enfocadas de escenarios, artwork, perfiles y arranque.
- Suite completa `testDebugUnitTest`.
- `compileDebugKotlin` y `compileDebugUnitTestKotlin`.
- Android Lint.
- Guard de concurrencia, auditoria rapida y `git diff --check`.

No se ejecutara `assembleDebug` ni se generara una APK.

## Fuera de alcance

- Validar tiempos, memoria real o Binder en la radio.
- Cambiar seleccion de `MediaSession`, telemetria OEM o auto-launch.
- Redisenar Home o Settings.
- Resolver los avisos preexistentes de archivos grandes o APIs compatibles con
  Android 9 que no esten relacionados con esta estabilizacion.
