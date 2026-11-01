# Correcciones: elección manual de música y temperatura CAN — 2026-11-01

## Reanudación de una app descartada

MusicAppLaunchCoordinator cancela todas las solicitudes pendientes antes de seleccionar una app en MANUAL_OPEN. MusicManager utiliza la limpieza existente del controlador de espera. Se mantienen la apertura automática y la semántica de cancelAutoResumeReturn: volver a Home no equivale a descartar una solicitud de reproducción.

Prueba nueva: A pendiente, elección manual de B con apertura correcta o fallida, reselección sin solicitudes pendientes y evaluación tardía de A sin REQUEST_PLAY. Las pruebas existentes del retorno a Home y de las dos aperturas de inicio permanecen en verde.

## Temperatura exterior CAN antigua

JancarCanBusClient fecha únicamente las muestras de temperatura exterior válidas, conservando la decodificación/calibración existente. CarTelemetryManager comprueba esa edad, en vez de tomar la edad del dashboard completo. El estado conserva el timestamp propietario nativo para que el watchdog pueda caducarlo incluso con velocidad/RPM recientes. Las temperaturas válidas recibidas por ICar o broadcasts liberan esa propiedad y no se borran al caducar una muestra nativa anterior.

Pruebas nuevas: temperatura nativa vencida con velocidad reciente, expiración por watchdog y conservación de otra fuente. Una prueba instrumentada atraviesa readDashboard con Parcel válido y luego NaN, verifica que la muestra inválida no renueva lastAmbientAtMs, simula desconexión/reconexión con un reloj inyectado y comprueba temperatura desconocida y velocidad actual. El estado desconocido utiliza la ruta existente hacia el fallback meteorológico.

## Validación

Comando: `./gradlew testDebugUnitTest assembleDebug connectedDebugAndroidTest` seleccionando CarTelemetryManagerSampleFreshnessTest, MusicManagerSourceTransitionsTest, WeatherRecoveryTest y McuPowerLifecycleTest.

Resultado final: **BUILD SUCCESSFUL**, 39 s; **2.776 pruebas unitarias sin fallos/errores/omitidas y 43 pruebas instrumentadas sin fallos en RADIO_C4/API 28**. APK debug compilado. Revisión independiente de cancelación y propiedad de la temperatura realizada; se corrigieron durante la verificación una llamada de compilación y una expectativa estructural antigua. `git diff --check` correcto. Graphify actualizado por AST (con sus avisos habituales de extracción parcial).

Se conservaron los cambios previos de Spotify, diagnóstico y diseño. No se añadieron dependencias ni comandos al vehículo. No se efectuó un ciclo físico de sueño/despertar de la radio ni se confirmó la causa del desfase de Spotify real; ese último caso conserva la traza diagnóstica de la intervención anterior.
