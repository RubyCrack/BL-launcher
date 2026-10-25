# Transiciones hacia Performance — 2026-10-22

## Evidencia

El usuario comunica cierre o reinicio al pasar de Card o Classic a Performance, con un APK recién compilado. No hay una excepción ni un registro del proceso afectado disponible localmente. `/Volumes/RADIO/canPerf` no está montado y ADB solo muestra el emulador.

Se ha revisado con Thermo-Nuclear y Ponytail el recorrido `SettingsThemeController` → preferencias de perfil → `HomeResumeCoordinator` → `HomeActivity.recreate()` → inflación/restauración del nuevo dashboard.

## Resultado del código existente

- `HomeMapSurfacePolicy.requiresRecreation()` contempla Performance y detecta el cambio desde Card o Classic.
- El dashboard guardado identifica el layout realmente inflado, mediante `activeDashboard.dashboardType`, no el valor nuevo de preferencias.
- `HomeActivity.onRestoreInstanceState()` solo llama a `super` cuando el dashboard guardado coincide con el actual. La protección ya incluye Performance y no necesita una excepción específica para ese modo.
- El estado de mapa solo se entrega al controlador cuando corresponde al mismo dashboard y la nueva superficie requiere mapa. Performance no lo requiere.

Estos hechos no permiten concluir que el cierre comunicado sea otra restauración cruzada de vistas. No se ha añadido un `try/catch`, una segunda excepción para Performance ni se ha desactivado globalmente la restauración.

## Hueco corregido en las pruebas

`HomeActivityLifecycleRuntimeTest` verificaba recreación dentro de los tres modos y las transiciones Card ↔ Classic. Faltaban las cuatro transiciones que implican Performance.

Se añaden siete casos:

1. Card → Performance.
2. Classic → Performance.
3. Performance → Card.
4. Performance → Classic.
5. Card con mapa habilitado → Performance, comprobando que no recibe su bundle.
6. Card → SettingsActivity → Performance.
7. Classic → SettingsActivity → Performance.

Los dos últimos abren y cierran una SettingsActivity real; cambian la preferencia usada por el selector y dejan que el `onResume` de Home provoque la recreación automáticamente. Esperan a que termine todo el arranque antes de abrir Ajustes y después de entrar en Performance. No pulsan visualmente la tarjeta de selección.

Se comprueban también destrucción de propietarios anteriores, conservación del MusicManager del ViewModel durante la recreación y liberación final. La prueba existente de restauración verifica que se rechazan bundles de cualquier otro dashboard.

## Verificación

**15 pruebas instrumentadas, todas correctas**, en RADIO_C4 / Android 9. Registro final: `/tmp/performance-transition-final.log`. Compilación del APK y de las pruebas correcta; `git diff --check` correcto. Solo se han modificado pruebas y documentación en esta intervención.

El primer intento de instalación coincidió con el arranque incompleto del emulador (`Can't find service: package`). Se repitió tras comprobar `sys.boot_completed=1`; las ejecuciones posteriores terminaron correctamente.

## Pendiente para diagnosticar la radio

El fallo comunicado **no está reproducido ni se da por corregido**. El emulador no reproduce la RAM, GPU, firmware OEM ni telemetría del AC8257. En el caso con mapa habilitado se inspecciona su frontera de estado antes de iniciar el renderizador externo; no se prueba un Google Maps ya activo.

Se necesita el registro del cierre correspondiente al cambio a Performance: Ajustes → General → Acerca de → Errores de la app → Exportar. La excepción y sus `Caused by` permiten localizar la siguiente corrección. Si no existe registro, se necesitará logcat del proceso/sistema para investigar una terminación sin excepción Java; esa posibilidad aún es una hipótesis.
