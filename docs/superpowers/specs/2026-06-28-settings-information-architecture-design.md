# Reorganizacion de Settings

Fecha: 2026-06-28
Estado: pendiente de revision escrita

## Objetivo

Reorganizar Settings para que cada ajuste tenga una ubicacion predecible, separar las herramientas tecnicas de los ajustes cotidianos y unificar toda la interfaz visible en espanol. La presentacion seguira el patron compacto del apartado Musica: filas uniformes, titulo a la izquierda, ayuda opcional y control a la derecha.

## Problemas actuales

- `Features`, `Theme`, `Display` y `General` mezclan apariencia, comportamiento, hardware y diagnostico.
- La interfaz combina ingles y espanol.
- GPS vive dentro de Display aunque configura ubicacion, mapas, radares y velocidad.
- Health contiene estado, fuentes de telemetria, registros y pruebas en una sola pantalla muy larga.
- Auto Return aparece en General de Features y en Automation usando la misma preferencia; ambas vistas pueden mostrar niveles distintos y el interruptor reduce `1m` a `30s`.
- Cellular ocupa una pestana aunque el equipo no ofrece soporte SIM.
- Las cabeceras y estados seleccionados no siguen un unico patron visual.

## Arquitectura de informacion

El lateral conservara seis destinos para no aumentar su densidad:

### Apariencia

- **Inicio**: estilo Classic/Card/Performance, panel de tacometro o ruta segura y slots de la tarjeta de musica.
- **Tema**: color o tema visual y modo claro, oscuro o automatico.
- **Pantalla**: brillo manual/automatico, nivel, mantener encendida y modo noche con horario.
- **Fondos**: wallpaper y splash screen dentro de una misma pestana con bloques diferenciados.
- **Efectos**: nivel de movimiento, opciones personalizadas y efectos WOW del dashboard.
- **Iluminacion**: modo y color de los LED fisicos.

### Funciones

- **Musica**: Auto Resume, fondo dinamico, canvas, vinilo, widget, ondas y estilo de progreso.
- **Aplicaciones**: widget Android y aplicaciones predeterminadas de navegacion, telefono y busqueda.
- **Automatizacion**: un unico control Auto Return de tres estados, inicio inteligente de aplicaciones y proteccion termica.
- **Conduccion**: asistente de conductor, interfaz adaptativa por velocidad, formato horario y unidades de distancia y temperatura.
- **Ubicacion**: GPS, estilo de mapa, radares, fusion GPS+CAN, velocimetro, intervalo y coordenadas de respaldo.

### Conexiones

- **Wi-Fi**: estado, activacion y redes disponibles.
- **Radio**: acceso a los ajustes OEM compatibles o un estado no disponible claro.
- No se mostrara Cellular mientras no exista una funcion compatible.

### Usuario

- Perfil activo y fotografia.
- Cambio directo al otro perfil.
- Volver al selector de perfiles.
- Administrar perfiles.

### Sistema

- **Permisos**: estado y acceso a cada permiso necesario.
- **Actualizacion**: version instalada y comprobacion de releases.
- **Informacion**: dispositivo, modelo, firmware, Android, version de la app y resumen de errores.
- **Acciones**: ajustes Android, salir, reiniciar y restablecer configuracion. Las acciones destructivas conservaran confirmacion.

### Avanzado

- **Estado**: resumen de perfil, app, sistema, almacenamiento, permisos y alertas.
- **Telemetria**: fuente activa y estados AutoAI CAN, ICar, Torque, MCU, GPS y Bluetooth.
- **Registros**: selector Ninguno/CAN/FPS, estado de Performance, inicio automatico, destino y acciones de guardar/exportar.
- **Diagnostico**: estado de Maps, Weather, memoria y temperatura; exportacion completa; pruebas de mapa, Phone Card y modo de radio.

La separacion de Avanzado es solo de presentacion y navegacion. No se modificaran los protocolos CAN, los clientes Jancar, la recopilacion de Performance ni sus preferencias.

## Navegacion y estado

- Al abrir Settings se mostrara **Apariencia > Inicio**.
- Se conservaran la ultima seccion y pestana durante recreaciones de la Activity.
- Los identificadores antiguos guardados se traduciran a su destino nuevo; un identificador desconocido volvera a Apariencia > Inicio.
- El lateral mostrara siempre las seis categorias y Volver.
- Las pestanas internas podran desplazarse horizontalmente, sin reducir sus objetivos tactiles.
- Cambiar de pestana cancelara collectors y trabajos de la vista anterior igual que ahora.

## Patron visual

- Reutilizar `Widget.BL.Settings.Row`, `Text.BL.Settings.RowTitle`, `Widget.BL.Settings.InfoButton`, `Widget.BL.Settings.SegmentedControl` y `Widget.BL.Settings.SegmentOption`.
- Altura tactil minima de 48dp; 56-64dp para filas y acciones habituales.
- Texto activo de al menos 14sp y Montserrat donde ya forma parte de Settings.
- Una fila representa una decision. Las descripciones solo apareceran cuando aclaren una consecuencia real.
- Los controles binarios usaran el mismo patron OFF/ON; los modos excluyentes usaran controles segmentados.
- Los botones de accion mantendran el estilo comun y no imitaran selectores.
- El estado seleccionado usara el acento del tema con contraste valido en Light y en temas oscuros.
- No se anidaran tarjetas ni se introduciran sombras, blur o animaciones continuas nuevas.
- Toda cadena visible de Settings estara en espanol y se definira como recurso de texto cuando sea tocada por la reorganizacion.

## Cambios estructurales

- Mantener XML, ViewBinding y los controladores especializados existentes.
- Reducir `SettingsActivity` a coordinacion de navegacion y ciclo de vida; el binding de cada dominio seguira en su controlador.
- Crear una definicion central de destinos y pestanas para evitar mapas y cadenas dispersas.
- Dividir el actual `tab_general_health.xml` en vistas de Estado, Telemetria, Registros y Diagnostico.
- Consolidar Auto Return en la pestana Automatizacion con los valores `Nunca`, `30 s` y `1 min`, conservando `Prefs.Key.AUTO_LAUNCH_RETURN`.
- Eliminar solo la presentacion duplicada y la pestana Cellular vacia; no borrar preferencias ni compatibilidad interna.

## Estados especiales y errores

- Una funcion OEM ausente se mostrara como no disponible, sin dejar una pantalla vacia.
- Los fallos de permisos, Wi-Fi, exportacion o lectura de diagnostico conservaran mensajes breves y accionables.
- Las pantallas avanzadas no iniciaran por si solas registros ni pruebas al entrar.
- La salida de una pestana avanzada detendra sus actualizaciones visuales, pero no una sesion de registro iniciada expresamente por el usuario.
- Las acciones destructivas y el Thermal Watchdog conservaran sus dialogos de confirmacion y su limpieza en `onDestroy`.

## Compatibilidad

- No cambiar claves ni valores de preferencias existentes.
- Mantener preferencias independientes para PAPA y RUBEN.
- Mantener la exclusion mutua de CAN y FPS y el destino de exportacion configurado.
- Mantener el comportamiento de Classic, Card y Performance.
- Mantener el funcionamiento de Spotify, Deezer y radio nativa; esta tarea solo mueve sus controles.

## Verificacion

- Pruebas JVM para la resolucion de destinos nuevos, migracion de rutas antiguas y fallback seguro.
- Prueba de que cada ajuste conocido pertenece a un unico destino visible.
- Prueba especifica de Auto Return para `Nunca`, `30 s` y `1 min` sin conversion implicita.
- Compilacion de unit tests y APK debug.
- Revision visual a 1024x600 y 1280x720 en Light y un tema oscuro.
- Comprobar objetivos tactiles, textos largos, scroll horizontal de pestanas y ausencia de solapamientos.
- Recorrido manual de ambos perfiles y de todas las acciones de Avanzado.

## Fuera de alcance

- Cambiar el comportamiento funcional de preferencias, GPS, musica, CAN o Performance.
- Crear soporte celular.
- Redisenar dashboards o widgets de Home.
- Incorporar busqueda de ajustes, nuevas funciones o un sistema de plugins.
