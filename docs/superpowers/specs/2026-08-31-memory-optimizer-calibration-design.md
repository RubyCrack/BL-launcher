# Calibracion del optimizador de memoria

## Objetivo

Hacer que el optimizador envie solicitudes de detencion a aplicaciones de usuario realmente elegibles en radios Android 9, manteniendo las protecciones de seguridad existentes. La prueba debe permitir comprobar en hardware si `killBackgroundProcesses` libera memoria de forma util antes de integrar el comportamiento en `master`.

## Alcance

- Anadir las opciones de inactividad `1m`, `5m`, `15m`, `30m`, `1h`, `2h` y `4h`.
- Usar `5m` como valor predeterminado para instalaciones o preferencias sin valor valido en esta rama experimental.
- Dejar de excluir una aplicacion solo porque declare servicios cuando el descubrimiento sea `LIMITED_COMPATIBILITY`.
- Conservar sin cambios las exclusiones por paquete protegido, notificacion activa, paquete OEM/sistema, aplicacion deshabilitada y uso reciente.
- Conservar la comprobacion de proceso exclusivamente cacheado en `STRICT_PROCESS`.
- Revalidar uso, notificaciones y paquetes protegidos inmediatamente antes de cada solicitud.
- No generar APK como parte de la verificacion automatizada.

## Protecciones obligatorias

Nunca se solicitara la detencion del launcher, reproductor actual o preferido, navegador configurado, aplicacion telefonica, buscador, aplicaciones de autoarranque, paquete de memoria Jancar ni paquetes OEM catalogados. Las notificaciones activas siguen siendo una barrera adicional para navegacion, audio, llamadas y otros trabajos visibles.

## Semantica del resultado

`ActivityManager.killBackgroundProcesses` no devuelve confirmacion de cierre. El resultado seguira hablando de solicitudes de detencion y mostrara memoria disponible antes y despues; no afirmara que un paquete se cerro si Android no ofrece esa confirmacion.

La diferencia de RAM medida tras la espera es orientativa. Un valor de cero no convierte una solicitud valida en error, porque Android puede no tener el proceso cargado, reiniciarlo o ajustar caches simultaneamente.

## Estrategia de pruebas

1. Actualizar primero los tests de inactividad para exigir `1m`, `5m` y el nuevo valor predeterminado.
2. Anadir un test que demuestre que una aplicacion de usuario antigua con servicios declarados es candidata en `LIMITED_COMPATIBILITY`.
3. Mantener y ampliar los tests que impiden solicitudes para aplicaciones protegidas, con notificaciones, recientes, OEM o de sistema.
4. Verificar la revalidacion dinamica antes de cada solicitud.
5. Ejecutar los tests unitarios de memoria y `compileDebugKotlin`; no ejecutar `assembleDebug`.

## Validacion en la radio

1. Abrir varias aplicaciones normales y volver al launcher.
2. Esperar al menos cinco minutos con la opcion predeterminada, o un minuto con la opcion agresiva.
3. Pulsar el optimizador y comprobar el modo de descubrimiento, candidatos y solicitudes enviadas.
4. Comparar memoria disponible antes y despues y volver a abrir las aplicaciones para comprobar si sus procesos se reinician.
5. Confirmar que musica, navegacion, llamadas, CAN/Jancar y el launcher permanecen operativos.

## Criterio de integracion

La rama solo se fusionara si envia solicitudes a aplicaciones de usuario razonables en la radio y no interrumpe ninguna categoria protegida. Si envia solicitudes pero no cambia procesos ni memoria, el siguiente paso sera investigar las restricciones del firmware/OEM en lugar de relajar mas filtros.
