<img width="1672" height="941" alt="BlackBird Design" src="https://github.com/user-attachments/assets/f3ac0e92-5acc-496c-b2c0-884274b19696" />

# 🦅 BlackBird Launcher (BL-launcher)

Un Launcher de Android personalizado y ultraligero diseñado específicamente para radios de coche (Head Units). 

Inspirado en las interfaces premium de Smart TV (estilo HBO/Netflix), este launcher soluciona el problema de compartir el coche permitiendo seleccionar rápidamente **"Quién está conduciendo"** para cargar las apps favoritas de cada conductor de forma automática.

---

## 📸 Capturas de Pantalla (V1.7)
<p align="center">
  ### Pantalla Principal
</p>

<p align="center">
  <img width="873" height="491" alt="menu" src="https://github.com/user-attachments/assets/06e0e519-364f-43f8-a714-fd6f713ff772" />
</p>

<p align="center">
  *El centro de control dinámico con GPS, Clima y Música integrada.*
</p>

<p align="center">
  ### Menú de Administración Pro
</p>
<p align="center">
  <img width="872" height="492" alt="Admin_perfiles" src="https://github.com/user-attachments/assets/b44249fa-614c-4d7f-8d7e-8950464fdf18" />
</p>

<p align="center">
  *Configuración rápida con buscador de ciudades inteligente y selección de launchers.*
</p>

---

## ✨ Características de la V1.7 "The Cockpit Experience"

Esta versión consolida el launcher como una herramienta de información en tiempo real:

* 🛰️ **Velocímetro GPS de Alta Precisión:** Lectura real de velocidad en km/h sincronizada con la antena del vehículo.
* 🌦️ **Clima Dinámico Pro:** Widget meteorológico que se auto-geolocaliza según la posición del coche usando la API de Open-Meteo.
* 🎵 **Control Multimedia Total:** * Botones de control directo (Anterior, Play/Pause, Siguiente).
    * **Iconos Inteligentes:** El widget detecta si suena Spotify o Deezer y cambia el logo automáticamente.
    * **Estado Visual:** El icono central cambia a un botón de "Play" cuando la música se detiene.
* 🔍 **Buscador Geográfico Nominatim:** Configuración de ubicación mediante búsqueda por nombre de ciudad, con un menú desplegable anclado lateralmente para no tapar la interfaz.
* 🚜 **Admin Compacto y Ergonómico:** Interfaz de ajustes optimizada para evitar scrolls innecesarios y facilitar el uso con guantes o en movimiento.

---

## 🛠️ Stack Tecnológico

* **Lenguaje:** Kotlin 100%
* **Arquitectura:** ViewBinding para un código seguro y eficiente.
* **APIs Externas:** * **Open-Meteo:** Datos meteorológicos sin necesidad de claves de API complejas.
    * **Nominatim (OSM):** Búsqueda de localizaciones gratuita y abierta.
* **Compatibilidad:** Desde Android 9.0 (API 28) hasta Android 14+ (Kernel de radio AutoChips AC8257).
* **Diseño:** XML Clásico con `ViewOutlineProvider` para recortes circulares dinámicos y Montserrat Font Family.
* **RECORDATORIO** Esta aplicación está optimizada para resoluciones 1024x600

---

## 🚀 Instalación y Uso

1.  Descarga la última APK desde la sección de **Releases**.
2.  Instala en tu radio mediante USB o explorador de archivos.
3.  Establece **BlackBird** como aplicación de inicio predeterminada.
4.  Configura tus perfiles en el menú inferior y ¡disfruta de la conducción!

---

Desarrollado con pasión para mejorar la experiencia de conducción diaria. 🚗💨
