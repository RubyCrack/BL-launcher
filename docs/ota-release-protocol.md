# Publicación de actualizaciones OTA

El código de BL-LAUNCHER permanece en el repositorio privado. El repositorio público
`RubyCrack/BL-launcher-releases` distribuye únicamente el APK de cada release. Los
archivos «Source code» que GitHub añade automáticamente corresponden a ese repositorio
de distribución, no al código privado de la app.

Para publicar una actualización compatible con la pestaña **Sistema > Actualización**:

1. Incrementar `versionCode` en `app/build.gradle.kts`. Mantener el mismo
   `applicationId` y firmar el APK con la misma clave que la versión instalada.
2. Crear una release **estable** (no draft ni prerelease) en el repositorio público.
   La etiqueta puede ser `v3.7.6` y debe corresponder a `versionName`.
3. Añadir a la descripción una línea independiente `versionCode: 56`, seguida de
   las notas de cambios. Adjuntar **un único APK** de hasta 250 MiB. No hace falta
   `update.json`: el cliente lee `releases/latest` y el SHA-256 del asset publicado
   por la API de GitHub.
4. Verificar que la API pública de la release devuelve `assets[].digest` con
   `sha256:<64 dígitos hexadecimales>`. Sin ese campo, la app no descarga el APK.

La app comprueba bajo demanda. La descarga usa almacenamiento privado, reanuda un
archivo parcial mediante HTTP Range y comprueba tamaño, SHA-256, package name,
`versionCode` y certificado antes de ofrecer **Instalar**. Android muestra su diálogo
oficial. La app no instala en segundo plano ni comprueba automáticamente al arrancar.

Una comprobación conserva el APK anterior hasta que se verifica y guarda su reemplazo.
Antes de la primera petición del APK se guardan los metadatos de la release en almacenamiento
privado. Al reabrir la pestaña después de cerrar el proceso, una descarga con esos metadatos
se restaura sin consultar GitHub: si está incompleta aparece **Pausada**, con su progreso, y
**Reanudar** solicita solamente los bytes pendientes mediante HTTP Range. Si el corte ocurrió
antes del primer byte, se restaura pausada al 0 %. Reanudar requiere conexión al servidor del
APK; recuperar el estado local no requiere red.

Si quedó un `.part` completo con metadatos, la reapertura revalida tamaño, SHA-256, paquete,
versión y firma antes de promoverlo a `.apk` listo para instalar. Los parciales incompletos
nunca se ofrecen al instalador. Los archivos antiguos sin metadatos necesitan una nueva
comprobación en GitHub; un `.part` completo se verifica al pulsar **Descargar** y puede
aprovecharse sin repetir su transferencia.
Asimismo, cualquier archivo temporal de metadatos `.json.tmp` interrumpido se recupera como `.json`, y la
escritura de metadatos fuerza la sincronización física del directorio padre en flash eMMC (`Os.fsync(directory)`).
Al abrir la pestaña, se eliminan los archivos de versiones ya instaladas y los archivos
huérfanos sin metadatos válidos abandonados durante más de 24 horas. Los archivos `.apk` y `.part` con
metadatos válidos de versiones posteriores se conservan intactos para su restauración local fuera de línea.

Las releases anteriores sin `versionCode` solo se reconocen como antiguas cuando su
etiqueta estable de tres números es inferior a la versión ya instalada. Para cualquier
release nueva faltante o ambigua, la comprobación muestra un error y no descarga.

Antes de usarlo como vía principal, probar en la radio Android 9: permiso «Instalar
apps desconocidas», instalador OEM, firma de la APK real, descarga con corte de red
y reanudación después de reiniciar el proceso. Conservar instalación manual como
respaldo hasta completar esta prueba.
