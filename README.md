# 🦅 BlackBird Launcher

<p align="center">
  <img src="https://img.shields.io/badge/Android-9.0%2B-3DDC84?logo=android&logoColor=white" alt="Android 9.0+" />
  <img src="https://img.shields.io/badge/version-3.7.1-1f2937" alt="Versión 3.7.1" />
  <img src="https://img.shields.io/badge/hardware-AC8257%20%2F%20Jancar-c23b22" alt="Objetivo AC8257 / Jancar" />
</p>

**BlackBird es un launcher para la pantalla Android de tu coche, pensado para mantener a mano lo importante: conducción, navegación, música y estado del vehículo.** Su interfaz prioriza la lectura rápida y los controles grandes para que puedas configurarla a tu manera antes de ponerte en marcha.

Está probado en unidades AC8257 con ecosistema Jancar. En otras radios Android puede funcionar como launcher, pero las funciones que dependen del fabricante no están garantizadas.

## Showcase

La galería promocional se conserva en [`docs/images/`](docs/images/). Las capturas se producen en un emulador de alta resolución con datos ficticios: sirven para mostrar la interfaz, no para representar lecturas reales de un vehículo.

La galería incluye estos seis recorridos:

- **Card Dashboard:** navegación, velocidad y controles multimedia en una sola vista.
- **Classic Dashboard:** instrumentación de gran formato para una consulta rápida.
- **Fondo musical:** portada y ambiente visual durante la reproducción.
- **Cajón de aplicaciones:** acceso ordenado a las aplicaciones instaladas y del equipo.
- **Perfiles y rutinas:** preferencias por conductor y acciones al iniciar.
- **Diagnóstico:** estado de conexiones, permisos y fuentes de datos.

## Qué ofrece BlackBird

### Dashboard

Elige entre una vista de tarjetas para combinar información o un cuadro de instrumentos clásico. Ambas ponen la velocidad, el contenido multimedia y los datos disponibles del vehículo en una pantalla preparada para consultar de un vistazo.

### Navegación y alertas

Consulta el estado de la ubicación, la velocidad por GPS/GNSS y las indicaciones de Google Maps cuando estén disponibles. BlackBird también puede mostrar avisos de navegación y alertas de ruta para mantener el contexto sin abandonar la pantalla principal.

### Media

Controla tu música desde el inicio, con información de reproducción y un fondo inspirado en la carátula. En una unidad compatible, también puede convivir con las fuentes multimedia, la radio y el Bluetooth originales.

### Personalización y rutinas

Configura perfiles de conductor, aplicaciones favoritas, colores y la disposición que te resulte más cómoda. Las rutinas permiten abrir una aplicación elegida al arrancar y volver después a BlackBird para empezar cada trayecto con menos pasos.

### Integración con el vehículo

En el hardware compatible, BlackBird aprovecha la radio, el Bluetooth y la telemetría nativos. Muestra el estado que reciba del vehículo y ofrece diagnóstico para comprobar qué fuentes están conectadas. La información disponible depende del coche, la radio y su firmware.

## Compatibilidad

| Elemento | Estado | Notas |
| --- | --- | --- |
| Android 9 / API 28 | Probado | Versión mínima de Android para la aplicación. |
| AC8257 / Jancar | Probado | Plataforma objetivo y entorno en el que se ha validado la integración del equipo. |
| Radio OEM | Disponible | Disponible en el ecosistema Jancar compatible; en otros fabricantes no está garantizada. |
| Bluetooth OEM | Disponible | Disponible en el ecosistema Jancar compatible; en otros fabricantes no está garantizado. |
| CAN nativo | Disponible | Requiere una unidad Jancar compatible y un vehículo que publique esos datos. |
| Google Maps | Opcional | Requiere que Google Maps esté instalado, configurado y con sus permisos concedidos. |
| GPS / GNSS | Disponible | Requiere que la radio disponga de ubicación funcional y que se concedan los permisos necesarios. |
| Torque / OBD-II | Opcional | Requiere Torque y un adaptador OBD-II compatibles; los datos dependen del vehículo. |

Las integraciones OEM distintas de AC8257/Jancar son **No garantizado**: pueden variar entre fabricantes, versiones de firmware y configuraciones del vehículo.

## Instalación y actualizaciones

1. Descarga la APK estable más reciente desde [Releases](../../releases).
2. Copia el archivo a la unidad Android e instálalo desde el gestor de archivos. Autoriza instalaciones desde esa fuente si Android lo solicita.
3. Pulsa `HOME` y selecciona BlackBird como aplicación de inicio predeterminada.
4. Abre BlackBird, concede los permisos que necesites y elige tu diseño, aplicaciones y preferencias.

Para actualizar, instala una versión posterior sobre la existente. Conserva una copia de tus ajustes antes de cambios importantes y descarga las APK únicamente desde las publicaciones oficiales del repositorio.

## Documentación

La documentación para desarrollo, compilación, hardware y registros de diseño está reunida en [docs/README.md](docs/README.md). Si quieres investigar una integración concreta, revisa primero sus límites de hardware y los requisitos de privacidad antes de compartir registros.

## Soporte

Para informar de un problema o proponer una mejora, abre un [issue](../../issues) con el modelo de radio, firmware, versión de Android, versión de BlackBird y pasos para reproducirlo. No incluyas datos personales, ubicaciones ni registros sin anonimizar.

Si la incidencia afecta a radio OEM, Bluetooth o CAN, indica también si tu unidad es AC8257/Jancar; en otros equipos esa integración no está garantizada.
