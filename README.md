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

<p align="center">
  <img src="docs/images/dashboard_tarjetas.png" alt="BlackBird Launcher - Card Dashboard" width="100%" />
</p>

**BlackBird** sustituye la tosca y lenta interfaz de fábrica de tu autorradio Android por un entorno moderno, fluido y ergonómico. Diseñado desde cero para la conducción, reúne en una sola pantalla interactiva lo verdaderamente importante: **navegación en vivo, control multimedia, velocidad por GPS, alertas de radares y telemetría del vehículo**, con controles de gran formato para que nunca desvíes la atención de la carretera.

---

## ⚡ ¿Por qué BlackBird?

* 🏎️ **3 Modos de Dashboard Intercambiables:**
  * **Modo Tarjetas (Card):** Google Maps en vivo, tarjeta musical con color ambiental adaptativo, clima y widget de ruta segura.
  * **Modo Clásico (Classic):** Cuadro de instrumentos deportivo con velocímetro analógico/digital de alta escala, brújula cardinal y dock lateral.
  * **Modo Rendimiento (Performance):** 8 relojes de telemetría de motor en tiempo real (Turbo, Coolant, Load, Intake, Voltage, Oil, Throttle, MAP) y ordenador de a bordo.
* 🛡️ **Ergonomía HMI de Automoción:** Botones de gran formato pensados para accionarse en marcha sin toques erróneos. Lectura clara de información crítica en 0.5 segundos.
* 📡 **Avisos de Ruta y Radares:** Sistema de alertas visuales y sonoras superpuestas directamente en la navegación.
* 📻 **Integración Hardware Real (OEM):** Control directo del chip sintonizador de radio FM/AM físico y del módulo Bluetooth de la unidad (sin necesidad de aplicaciones intermedias ni conexión a internet).
* 🚗 **Telemetría y Bus CAN:** Lectura pasiva y segura del estado del coche (combustible, autonomía, velocidad real).
* 🎨 **Ambiente Musical Dinámico:** Extracción de color de la carátula en reproducción (Spotify, YouTube Music, Deezer, etc.) para bañar sutilmente el panel multimedia.
* 🚀 **Rendimiento Extremo en Radios Modestas:** Optimizado específicamente para procesadores como el **AC8257** y 1-2 GB de RAM. Cero fugas de memoria, arranque rápido y consumo mínimo de recursos.

---

## 📸 Galería de la Interfaz

| Modo Tarjetas (Navegación + Música) | Modo Clásico (Instrumentación + Dock) |
| :---: | :---: |
| ![Modo Tarjetas](docs/images/dashboard_tarjetas.png) | ![Modo Clásico](docs/images/dashboard_clasico.png) |
| *Google Maps nocturno, reproductor dinámico y estado de ruta* | *Velocímetro analógico, volumen rápido y conectividad* |

| Modo Rendimiento (Telemetría de Motor) | Ajustes y Personalización Profunda |
| :---: | :---: |
| ![Modo Rendimiento](docs/images/dashboard_rendimiento.png) | ![Ajustes](docs/images/settings_screen.png) |
| *8 manómetros en tiempo real y ordenador de viaje* | *Configuración de temas, pantallas, música y comportamiento* |

<p align="center">
  <b>Cajón de Aplicaciones Integrado</b><br>
  <img src="docs/images/app_drawer.png" alt="Cajón de Aplicaciones" width="85%" /><br>
  <i>Acceso limpio y ordenado a todas las aplicaciones del sistema</i>
</p>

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
3. **Instalar:** Abre el explorador de archivos de la radio, pulsa sobre el APK y concede permiso para instalar aplicaciones de orígenes desconocidos si el sistema lo solicita.
4. **Establecer como Inicio:** Pulsa el botón físico o táctil **`HOME`** de la pantalla o del volante y selecciona **BlackBird** eligiendo la opción *"Siempre"*.
5. **Permisos y Configuración:** Abre la app, concede los permisos de ubicación y notificaciones (para la detección de medios), y elige tu estilo favorito desde el panel de **Ajustes**.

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
