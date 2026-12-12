# Benchmark de música — Android 9

El objetivo es comparar el coste visual del launcher bajo condiciones iguales. El resultado del emulador no predice porcentajes de CPU ni GPU de la radio física. La CPU se expresa con un núcleo como 100%; se mide el proceso del launcher, no Spotify.

## Auditoría Thermo-Nuclear

La revisión de los scripts de Gemini y del código conectado identifica estos problemas prioritarios:

1. **Escenarios incompletos.** `music_background_style=none` se normaliza como gradiente; no apaga el fondo. Tampoco se fija el modo de movimiento, que puede activar simultáneamente el ecualizador o impedir Canvas. La prueba nueva define todas las preferencias controladas y selecciona explícitamente la fuente musical.
2. **Actualizaciones parciales y pérdida de preferencias.** El script anterior reescribe un XML por cada clave mientras la app sigue ejecutándose; ante un error de lectura construye un mapa vacío y no comprueba las escrituras. La prueba nueva detiene el launcher, valida el XML, aplica un escenario en una escritura con sustitución atómica y verifica el resultado. Conserva una copia privada y restaura el perfil y el estado play/pause en `finally`.
3. **CPU inferida de columnas y muestras sesgadas.** Los dos parsers anteriores usan distintos índices para el nombre del hilo y excluyen muestras con CPU cero. La prueba nueva utiliza deltas de `/proc`, el reloj del dispositivo y el contador agregado del proceso, conservando ceros y comprobando la identidad del proceso/hilos. Los hilos que terminan siguen incluidos en el total del proceso.
4. **Ventanas sin estabilizar.** Cuatro muestras inmediatamente después del arranque no separan carga de carátula, reproducción y animación estable. La prueba nueva calienta 30 segundos y mide 60, repite tres veces e invierte el orden en la segunda repetición. Si cambia el estado multimedia o Home deja de estar en primer plano, rechaza la ventana.
5. **Diagnóstico del giro no demostrado.** El vinilo ya tiene una sola tarea y capa hardware, y su velocidad nominal es una vuelta cada 18 segundos. El ecualizador tiene un único callback pendiente; paleta es estática y progreso avanza a 1 Hz. No procede sustituir estos propietarios o modificar el presupuesto térmico global a partir de la tabla anterior.

La simplificación consiste en sustituir el benchmark externo frágil por un único script explícito, sin incorporar controles de ensayo a la app publicada ni otro motor de animación.

La prueba Android detectó además una pérdida de reanudación del vinilo tras ocultar un ancestro. La solución final usa `AlbumArtCardView` y sus eventos de visibilidad, ventana y attach/detach; elimina el observador de layout y el sondeo `OnPreDraw`. El controlador conserva un único estado. Las regresiones cubren ocultar/mostrar sin un dibujo intermedio, pausar/destruir y no recibir avisos de visibilidad por la mera rotación.

La revisión posterior elimina también la lista y el mapa auxiliar del diff de radares: utiliza el mapa vivo de marcadores después de cancelar las publicaciones pendientes. El planificador compartido `ViewFrameScheduler` conserva el intervalo de 33 ms de tacómetro/gauge y su cancelación al ocultar o separar la vista.

El vinilo utiliza un mínimo de 50 ms por frame (20 FPS); el presupuesto térmico global no cambia. El cálculo temporal admite hasta dos intervalos para conservar la velocidad con retrasos normales del scheduler y limitar el salto tras un bloqueo largo. Las pruebas cubren velocidad, retrasos, ocultado, separación de la ventana y callbacks tardíos.

## Ejecutar

Se requiere Python 3.9+, una sesión musical cargada y el perfil seleccionado en el emulador. Cerrar otros benchmarks y no tocar la interfaz durante una ventana. Utilizar una pista larga; cambios de canción, anuncios y carga de carátulas pueden alterar el coste. El script verifica el estado de reproducción, pero no certifica que no haya cambiado la canción ni cuenta los callbacks de cada vista.

```sh
./gradlew assembleBenchmark
adb -s emulator-5554 install -r app/build/outputs/apk/benchmark/app-benchmark.apk
python3 scripts/benchmark_music.py --output /tmp/music-benchmark.json
```

La variante `benchmark` es depurable, sin minificación y sin LeakCanary. Reutiliza el stub de release y permite `run-as`; debug mantiene LeakCanary y release conserva su configuración. No publicar esta APK como release. El script inspecciona los DEX para rechazar LeakCanary y registra SHA-256 de la APK, renderer GLES, API, perfil y preferencias de cada escenario.

El directorio Kotlin del stub se configura mediante `AndroidSourceSet.kotlin`, como requiere el [Kotlin integrado de AGP 9](https://developer.android.com/build/migrate-to-built-in-kotlin).

Para obtener la matriz completa:

```sh
python3 scripts/benchmark_music.py \
  --scenarios paused off vinyl equalizer gradient palette artwork canvas block ring combo \
  --output /tmp/music-matrix.json
```

Usar `--adb /ruta/al/adb` si no está en PATH. `--warmup`, `--duration` y `--repeats` permiten una comprobación breve del script, pero una prueba corta no justifica afirmaciones de ahorro. El reloj de CPU se obtiene del vector auxiliar ELF del proceso Android y se registra en el JSON; nunca se infiere del Mac.

Comparaciones válidas:

- `equalizer` frente a `vinyl`: fondo apagado y movimiento ambiental activo en ambos. Solo se añade el efecto vinilo.
- `off` frente a `equalizer`: solo cambia la política ambiental.
- `equalizer` frente a `gradient`: el gradiente comparte la política ambiental con el ecualizador, por lo que ambos escenarios mantienen este último activado.
- `gradient` frente a `canvas`: solo se habilitan Canvas y su permiso de movimiento.
- `off` frente a `palette`, `artwork`, `block` o `ring`: presentación estable tras el calentamiento.

Los percentiles de `gfxinfo` miden duración de fotogramas renderizados, no utilización de GPU ni fluidez percibida del giro. Comparar también el número de fotogramas: una vista estática no necesita dibujar a 60 FPS.

## Conservación de datos

Solo se modifica el XML del perfil activo y se devuelve su contenido original. Una lectura fallida/corrupta aborta. La copia de recuperación reside en un directorio temporal privado, con archivo 0600; no se incorpora al JSON. Se elimina tras restaurar con éxito. Si se mata el proceso con SIGKILL, se desconecta adb o falla la restauración, conservar la ruta impresa y recuperar ese XML con la app detenida. El JSON indica `restored` y el error de la ejecución; una ventana rechazada no se presenta como CPU cero.

## Verificación

```sh
python3 -m unittest discover -s scripts -p 'test_benchmark_music.py' -v
./gradlew testDebugUnitTest assembleDebug assembleRelease
```

En la radio, utilizar la APK release y el registro conjunto CAN+Performance existente, con efectos y contexto registrados. Confirmar consumo, temperatura, fluidez del vinilo y entrada/salida de Settings; no extrapolar SwiftShader a la GPU de la radio.
