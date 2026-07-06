# Asistente de tweaks de rendimiento Android

## Objetivo

Añadir a BL-LAUNCHER un asistente paso a paso que ayude a configurar opciones de desarrollador
seguras para la radio Android 9. La aplicación no modificará ajustes globales: mostrará el valor
recomendado y abrirá las Opciones de desarrollador para que el usuario haga cada cambio.

El asistente debe mejorar la fluidez percibida y reducir actividad innecesaria sin comprometer la
radio nativa, Bluetooth, CAN, navegación ni los servicios Jancar.

## Ubicación y navegación

- Añadir la pestaña `Tweaks Android` dentro de `Ajustes > Avanzado`.
- La pantalla usará el estilo de tarjetas y controles existente en Ajustes.
- El control principal será un asistente secuencial, no una lista de interruptores que aparenten
  modificar Android automáticamente.
- Un botón grande `ABRIR OPCIONES DE DESARROLLADOR` lanzará
  `Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS`.
- Si la ROM no admite esa acción, se abrirán los ajustes generales mediante
  `Settings.ACTION_SETTINGS` y se informará al usuario de que debe buscar `Opciones de
  desarrollador`.

## Flujo del asistente

Cada paso mostrará:

- Nombre exacto o aproximado del ajuste, contemplando traducciones distintas de la ROM.
- Valor recomendado.
- Beneficio esperado.
- Riesgo o condición de uso.
- Acción `Abrir ajustes`.
- Casilla manual `Hecho` para avanzar.

El encabezado mostrará el progreso, por ejemplo `Paso 2 de 5`. Al volver desde Ajustes de Android,
el asistente conservará el paso actual. El progreso será global porque estas opciones afectan a todo
el dispositivo, no a un perfil PAPA/RUBEN concreto.

La pantalla ofrecerá `Revisar desde el principio` y una sección de restauración. Marcar un paso como
hecho solo registra que el usuario lo revisó; no afirma que BL-LAUNCHER haya cambiado o verificado el
valor.

## Pasos recomendados

### 1. Escalas de animación

Configurar estos tres valores en `0.5x`:

- Escala de animación de ventana.
- Escala de transición-animación.
- Escala de duración de animador.

No se recomendará `0x`: elimina animaciones necesarias para comprender transiciones y estados. El
launcher podrá leer las escalas actuales para mostrarlas como información, pero no dependerá de esa
lectura para completar el paso.

### 2. Limitación de escaneo Wi-Fi

Mantener activada `Limitación de escaneo Wi-Fi` cuando la opción exista. Reduce escaneos repetidos
en segundo plano. Algunas ROM Android 9 pueden no mostrarla; el usuario podrá marcar el paso como
`No disponible`.

### 3. Servicios en ejecución

Abrir `Servicios en ejecución` para detectar aplicaciones de terceros que consuman RAM de forma
continua. La guía permitirá detener temporalmente solo aplicaciones prescindibles y advertirá que
un servicio puede reiniciarse.

No deben detenerse ni restringirse:

- BL-LAUNCHER.
- Jancar IVI Services y otros componentes `com.jancar.*`.
- Aplicaciones de radio, Bluetooth, música OEM y CAN.
- Launcher/Home OEM mientras BL-LAUNCHER todavía dependa de sus servicios.
- Google Maps, servicios de ubicación o la aplicación de navegación activa.

### 4. Comprobación de procesos en segundo plano

Revisar `Comprobación en segundo plano` si la ROM la ofrece. Solo se desactivará para aplicaciones
de terceros que el usuario reconoce y no necesita durante la conducción. No se recomendará una lista
automática por nombre de paquete porque cambia entre instalaciones y puede cortar funciones OEM.

### 5. Opciones que deben permanecer desactivadas o sin modificar

La última etapa será una comprobación protectora:

- `No conservar actividades`: desactivado.
- `Límite de procesos en segundo plano`: límite estándar.
- `Forzar 4x MSAA`: desactivado.
- `Desactivar superposiciones HW`: desactivado.
- `Forzar renderizado GPU`: sin forzar; BL-LAUNCHER ya solicita aceleración por hardware.
- Perfilado, límites visuales, actualizaciones de superficie y depuración GPU: desactivados salvo
  durante una prueba diagnóstica puntual.

Estas opciones no se presentarán como optimizaciones: pueden aumentar carga térmica/GPU, provocar
jank o cerrar los servicios responsables de audio y telemetría.

## Restauración recomendada

La sección `Restaurar configuración` mostrará el estado conservador:

- Tres escalas en `0.5x`.
- Límite de procesos en `Límite estándar`.
- `No conservar actividades`, `Forzar 4x MSAA`, `Desactivar superposiciones HW` y depuraciones
  visuales desactivados.
- Rehabilitar la actividad en segundo plano de cualquier aplicación OEM o de navegación restringida
  accidentalmente.

La restauración también será guiada; BL-LAUNCHER no escribirá ajustes protegidos.

## Arquitectura

- `AndroidTweaksGuidePolicy`: modelo puro con pasos, categoría, recomendación y advertencias.
- `SettingsAndroidTweaksController`: navegación del asistente, persistencia del progreso y apertura
  segura de intents del sistema.
- `tab_advanced_android_tweaks.xml`: vista del asistente con una sola tarjeta operativa visible por
  paso, progreso estable y controles de al menos 48 dp.
- Nuevas claves globales en `Prefs` para paso actual y pasos revisados. No usar
  `ProfilePrefsManager` para estos datos.
- `SettingsNavigationPolicy` y `section_advanced.xml`: nueva ruta `advanced/tweaks`.

La política no dependerá de Android y tendrá tests unitarios. El controlador concentrará el acceso a
`Settings.Global` y los intents, manteniendo `SettingsActivity` como coordinador de ciclo de vida.

## Lectura de estado

BL-LAUNCHER podrá leer y mostrar las tres escalas mediante `Settings.Global`, igual que ya hace
`PerfProbe`. Un valor legible se etiquetará como `Detectado: 0.5x`; un fallo o bloqueo de la ROM se
mostrará como `No se puede comprobar`.

No se intentará inferir el resto de ajustes mediante APIs privadas, comandos shell o reflexión. La
casilla manual seguirá siendo la fuente de progreso.

## Errores y compatibilidad

- Capturar `ActivityNotFoundException` y otros fallos al abrir ajustes.
- Ofrecer el fallback a Ajustes generales.
- Permitir `No disponible` en opciones ausentes de la ROM.
- No solicitar `WRITE_SECURE_SETTINGS`, root ni ADB.
- No ejecutar comandos, matar procesos ni cambiar límites en nombre del usuario.

## Pruebas

- Tests unitarios de orden, contenido y restauración de `AndroidTweaksGuidePolicy`.
- Tests de normalización y representación de las escalas detectadas.
- Tests de navegación para aceptar la nueva ruta `advanced/tweaks`.
- Compilación, tests unitarios y Android Lint.
- Verificación manual en la radio: apertura de Opciones de desarrollador, retorno al mismo paso,
  fallback de intent y legibilidad en un tema claro y uno oscuro.

## Fuera de alcance

- Aplicar ajustes protegidos automáticamente.
- Conceder permisos mediante ADB.
- Desinstalar, deshabilitar o detener aplicaciones automáticamente.
- Prometer mejoras cuantificadas sin comparar registros de rendimiento antes y después.
