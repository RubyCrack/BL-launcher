<p align="center">
  <img src="docs/images/blackbird_design.png" alt="BlackBird Design" width="100%" />
</p>

# 🦅 BlackBird Launcher
### *El launcher automotriz diseñado para la pantalla Android de tu coche*

<p align="center">
  <a href="../../releases/latest">
    <img src="https://img.shields.io/badge/Descargar-APK%20v3.7.4-3DDC84?style=for-the-badge&logo=android&logoColor=white" alt="Descargar APK" />
  </a>
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Android-9.0%2B%20(API%2028)-3DDC84?logo=android&logoColor=white" alt="Android 9.0+" />
  <img src="https://img.shields.io/badge/Versi%C3%B3n-3.7.4-blue" alt="Versión 3.7.4" />
  <img src="https://img.shields.io/badge/Hardware%20Target-AC8257%20%2F%20Jancar-c23b22" alt="Hardware Objetivo" />
  <img src="https://img.shields.io/badge/Lenguaje-Kotlin-7F52FF?logo=kotlin&logoColor=white" alt="Kotlin" />
</p>

---

**BlackBird** sustituye la tosca y lenta interfaz de fábrica de tu autorradio Android por un entorno moderno, fluido y ergonómico. Diseñado desde cero para la conducción, reúne en una sola pantalla interactiva lo verdaderamente importante: **perfiles de conductor, navegación en vivo, control multimedia, velocidad por satélite, avisos de radares y telemetría del vehículo**, con controles de gran formato para que nunca desvíes la atención de la carretera.

---

## 🚦 Experiencia de Arranque: Perfiles de Conductor

Al encender el vehículo, BlackBird te da la bienvenida con una pantalla limpia donde cada conductor tiene sus preferencias, widgets, aplicaciones favoritas y posición guardadas.

| Selección de Perfil al Iniciar (`MainActivity`) | Administración de Perfiles (`AdminActivity`) |
| :---: | :---: |
| ![Selección de Perfil](docs/images/screen_main_profiles.png) | ![Administración de Perfiles](docs/images/screen_admin_profiles.png) |
| *Reloj digital de gran formato, clima, velocidad y cuenta atrás para inicio automático* | *Gestión de fotos de conductor, asignación de launcher por usuario y auto-arranque* |

* 👤 **Multiconductor:** Cambia al instante entre perfiles (ej. Perfil 1 / Rubén) con sus propias carátulas, emisoras y ajustes de mapa.
* ⏱️ **Arranque Inteligente:** Cuenta atrás automática configurable para saltar al dashboard principal sin tocar la pantalla.
* 🛠️ **Configuración Dedicada:** Panel de administración rápida para cambiar avatares, nombres y comportamiento por defecto.

---

## 🏎️ 3 Modos de Dashboard para Cada Estilo de Conducción

Elige entre tres formas distintas de visualizar tu viaje, alternables con un solo toque:

| Modo Tarjetas (Card Dashboard) | Modo Clásico (Classic Dashboard) |
| :---: | :---: |
| ![Modo Tarjetas](docs/images/dashboard_tarjetas.png) | ![Modo Clásico](docs/images/dashboard_clasico.png) |
| *Google Maps en vivo con estilo nocturno, vehículo en ruta, carátula dinámica de Spotify y estado de ruta segura* | *Instrumentación deportiva con velocímetro analógico/digital, brújula cardinal, control rápido de volumen y dock* |

<p align="center">
  <b>Modo Rendimiento (Performance Dashboard)</b><br>
  <img src="docs/images/dashboard_rendimiento.png" alt="Modo Rendimiento" width="92%" /><br>
  <i>8 relojes de telemetría de motor en tiempo real (Turbo, Coolant, Load, Intake, Voltage, Oil, Throttle, MAP) y ordenador de viaje</i>
</p>

---

## ⚙️ Ajustes y Personalización Profunda

BlackBird no es solo una cara bonita; ofrece un panel de ajustes completo adaptado para controlarse fácilmente desde el asiento del conductor:

| Estilos de Inicio y Tacómetro | Temas Visuales y Fondos Dinámicos |
| :---: | :---: |
| ![Ajustes de Inicio](docs/images/settings_screen.png) | ![Temas Visuales](docs/images/settings_tema.png) |
| *Configura el modo de inicio, paneles de música y widget de ruta segura* | *Paletas de color (Cristal celeste, Atardecer rosa, Ruta ártica, etc.) y fondos adaptativos* |

| Iluminación LED Físico vía CANbus | Mapeo de Aplicaciones y Accesos |
| :---: | :---: |
| ![Iluminación LED](docs/images/settings_iluminacion.png) | ![Mapeo de Aplicaciones](docs/images/settings_funciones.png) |
| *Sincroniza en tiempo real el color de los botones físicos de la consola con la música* | *Elige qué apps de navegación, teléfono o navegador abren los botones rápidos* |

<p align="center">
  <b>Cajón de Aplicaciones Integrado</b><br>
  <img src="docs/images/app_drawer.png" alt="Cajón de Aplicaciones" width="85%" /><br>
  <i>Acceso rápido, ordenado y limpio a todas las apps instaladas en el sistema</i>
</p>

---

## ⚡ ¿Por qué BlackBird?

* 🛡️ **Ergonomía HMI de Automoción:** Botones de gran formato pensados para accionarse en marcha sin toques erróneos. Información crítica legible en menos de 0.5 segundos a 120 km/h.
* 📡 **Avisos de Ruta y Radares:** Sistema de alertas visuales y sonoras superpuestas directamente en la navegación sin necesidad de aplicaciones secundarias abiertas.
* 📻 **Integración Hardware Real (OEM):** Control directo del chip sintonizador de radio FM/AM físico y del módulo Bluetooth de la unidad (sin necesidad de streaming de datos ni apps intermedias).
* 💡 **Hardware LED Sync:** Los LEDs físicos de la botonera de la radio se iluminan a juego con la portada del álbum en reproducción mediante tramas CAN.
* 🚗 **Telemetría y Bus CAN:** Lectura pasiva y segura del estado del vehículo (combustible, autonomía, velocidad satelital e instrumentación).
* 🚀 **Rendimiento Extremo en Radios Modestas:** Optimizado específicamente para procesadores como el **AC8257** y 1-2 GB de RAM. Cero fugas de memoria (`ContractTests`), arranque rápido en frío y mínimo uso de batería.

---

## 🚗 Compatibilidad de Hardware

| Componente | Estado | Detalles técnicos |
| :--- | :---: | :--- |
| **Android 9 / API 28** | ✅ **Nativo** | Compatible y probado en la versión base estándar de autorradios. |
| **Plataforma AC8257 / Jancar** | ✅ **Nativo** | Plataforma objetivo principal con integración de firmware completa. |
| **Radio FM/AM OEM** | ✅ **Soportado** | Control del sintonizador de radio físico integrado en la placa madre. |
| **Bluetooth OEM** | ✅ **Soportado** | Manos libres y streaming mediante el stack de audio de Jancar. |
| **Bus CAN Nativo** | ✅ **Soportado** | Lectura de estado del vehículo mediante decodificador CAN compatible. |
| **Google Maps SDK** | ✅ **Soportado** | Mapas vectoriales integrados con soporte de estilos diurnos y nocturnos. |
| **GPS / GNSS** | ✅ **Soportado** | Velocidad precisa por satélite con algoritmo de suavizado de señal. |
| **Torque / OBD-II** | ⚙️ **Opcional** | Compatible con adaptadores ELM327 Bluetooth/USB para datos de motor. |

> *Nota: En autorradios con procesadores o firmwares distintos a AC8257/Jancar (como FYT, Topway o Allwinner), BlackBird funciona perfectamente como launcher general, pero las integraciones específicas del chip de radio física o Bluetooth OEM pueden variar.*

---

## 📥 Instalación y Puesta en Marcha

1. **Descargar el APK:** Descarga la versión estable más reciente desde [Releases](../../releases/latest).
2. **Copiar a la Radio:** Pasa el archivo `.apk` a un pendrive USB o descárgalo directamente desde el navegador de la radio.
3. **Instalar:** Abre el explorador de archivos de la radio, pulsa sobre el APK y autoriza la instalación si el sistema lo solicita.
4. **Establecer como Inicio:** Pulsa el botón físico o táctil **`HOME`** de la pantalla o del volante y selecciona **BlackBird** eligiendo la opción *"Siempre"*.
5. **Permisos y Configuración:** Abre la app, concede los permisos de ubicación y notificaciones (para la detección multimedia), y elige tu estilo favorito desde el panel de **Ajustes**.

---

## ❓ Preguntas Frecuentes (FAQ)

<details>
<summary><b>¿Funciona con los mandos en el volante?</b></summary>
Sí. El botón físico o resistivo de <code>HOME</code> del volante te devolverá inmediatamente a BlackBird Launcher. Además, los controles de volumen y salto de pista interactúan sin problema con el reproductor multimedia integrado.
</details>

<details>
<summary><b>¿Necesita conexión a Internet continua?</b></summary>
No. BlackBird funciona 100% desconectado: el velocímetro por satélite, la radio FM física, la música local (USB/SD), el Bluetooth y la telemetría del coche no requieren datos móviles. La conexión solo se utiliza para actualizar el tráfico/mapas en línea y los datos del tiempo.
</details>

<details>
<summary><b>¿Qué reproductores multimedia son compatibles?</b></summary>
Detecta automáticamente la sesión multimedia activa de Android: Spotify, YouTube Music, Deezer, Amazon Music, reproductores locales (VLC, Poweramp) y la radio nativa del coche.
</details>

<details>
<summary><b>¿Sustituye a Android Auto o Apple CarPlay (Zlink/TLink)?</b></summary>
BlackBird convive a la perfección con ellos. Puedes tener BlackBird como tu interfaz principal de arranque y saltar a tu app de CarPlay/Android Auto con un solo toque desde el cajón de aplicaciones o mediante accesos directos.
</details>

---

## 🛠️ Para Desarrolladores

El proyecto cuenta con documentación técnica detallada sobre arquitectura interna, políticas de gestión de memoria, pruebas de contrato e ingeniería inversa de hardware en [docs/README.md](docs/README.md).

* **Compilación de desarrollo:** `./gradlew assembleDebug`
* **Ejecución de tests de contrato:** `./gradlew testDebugUnitTest`

---

## 📄 Soporte y Reportes

Si encuentras un problema o quieres proponer una mejora, abre un [Issue](../../issues) indicando:
* Modelo de autorradio y versión de Android.
* Chipset / Procesador (ej. AC8257).
* Versión de BlackBird instalada.
* Pasos para reproducir el comportamiento.
