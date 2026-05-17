<img width="1672" height="941" alt="BlackBird Design" src="https://github.com/user-attachments/assets/f3ac0e92-5acc-496c-b2c0-884274b19696" />

# 🦅 BlackBird Launcher (BL-launcher)

Un Launcher de Android integral y de alto rendimiento diseñado específicamente para radios de coche (Head Units) con hardware optimizado. 

Inspirado en las interfaces premium de automoción y Smart TV, BlackBird evoluciona de un simple selector de perfiles a un centro de control absoluto para tu vehículo. Resuelve de forma brillante el problema de compartir el coche permitiendo cargar perfiles personalizados con las aplicaciones favoritas de cada conductor de manera instantánea, todo envuelto en una estética moderna y fluida.

---

## 📸 Capturas de Pantalla (Evolución Dual)

<p align="center">
  <b>Dashboard Dual (Modo Tarjeta / Card Dashboard)</b>
</p>
<p align="center">
  <img width="873" height="491" alt="menu" src="https://github.com/user-attachments/assets/06e0e519-364f-43f8-a714-fd6f713ff772" />
</p>
<p align="center">
  <i>Estética Modern Car UI. Divide la pantalla inteligentemente (65% Mapa / 35% Multimedia) para una conducción sin distracciones.</i>
</p>

<p align="center">
  <b>Nuevo Centro de Control 2.0 (Ajustes Reales)</b>
</p>
<p align="center">
  <img width="872" height="492" alt="Admin_perfiles" src="https://github.com/user-attachments/assets/b44249fa-614c-4d7f-8d7e-8950464fdf18" />
</p>
<p align="center">
  <i>Panel avanzado con sidebar lateral interactivo, control de automatizaciones y diagnóstico de permisos en vivo.</i>
</p>

---

## ✨ Características Destacadas de la V2.4 "The Cockpit Update"

Esta versión redefine por completo la experiencia a bordo, blindando el rendimiento y la personalización:

• 🖥️ **Dashboards Duales y App Drawer Nativo:** Elige entre el diseño clásico expandido o el nuevo *Card Dashboard* (inspirado en Spotify/Modern Car UI). Además, incluye un cajón de aplicaciones propio (`AppsActivity`) rápido y ordenado alfabéticamente, eliminando dependencias externas.

• 🎨 **Motor de Temas "Themes 2.0" & Glassmorphism:** Interfaz translúcida avanzada con bordes de 1dp que simulan cristal. Cuenta con 7 perfiles de color y un sistema de **Fondo Dinámico Inteligente** (vía Palette API) que analiza la carátula de la canción actual para teñir la interfaz en tiempo real (exclusivo en el tema Dark).

• 🎵 **Espectrómetro FFT Real por Hardware:** El visualizador `RadioWaveView` se conecta de forma nativa a la sesión de audio del sistema mediante la API `Visualizer` de Android. Analiza frecuencias físicas reales para que sus 28 barras dancen al compás exacto de la música o la radio. Cuenta con un *fallback* matemático simulado si no se otorgan permisos.

• 📻 **Multimedia Inteligente con Filtro Selectivo:** Motor reescrito sobre `MediaController` nativo. Distingue automáticamente si reproduces streaming o apps de radio (ej: RockFM) para ocultar barras de progreso innecesarias, aplica un *Debounce* de 300ms para evitar parpadeos visuales en transiciones rápidas y bloquea anuncios en el motor de color.

• 📍 **Geolocalización de Alta Precisión:** Velocímetro GPS nativo por satélite en tiempo real y geocodificación proactiva cruzada entre intents nativos y la API abierta de Nominatim para traducir coordenadas a nombres de ciudades reales sin romper instalaciones antiguas.

• ⚙️ **Automatización y Centro de Control Avanzado:** Configuración ergonómica optimizada para pantallas de 720p. Permite ajustar el retorno automático a Home, el auto-lanzamiento de multimedia, sliders nativos para el modo noche programado, un RecyclerView optimizado para escaneo Wi-Fi en vivo (▂···) y una pestaña de gestión transparente de permisos críticos (Ubicación, Audio, Bluetooth).


---

## 🛠️ Stack Tecnológico & Arquitectura Modular

Para garantizar que la app sea "blindada" y no colapse en procesadores de radios asiáticas (*Kernel 4.9 / SoC AutoChips AC8257*), el núcleo se ha fragmentado en Managers estancos e hilos asíncronos:

• **Lenguaje:** Kotlin 100% con Corrutinas y Flujos asíncronos (`StateFlow / Launchers IO`).

• **Arquitectura:** Estructura desacoplada guiada por gestores dedicados (`MusicManager`, `MapManager`, `WeatherManager`, `ThemeManager`) y ViewBinding estricto.

• **Aislamiento de APIs (Lazy Loading):** Contenedores estancos exclusivos (`WindowInsetsApi30`, `GeocoderApi33`) para ocultar funciones modernas a Android 9, eliminando los temidos errores de runtime `VerifyError`.

• **Rendimiento Gráfico Optimizado:** El procesado de iconos se realiza en hilos de fondo (`Dispatchers.IO`) y el `AnimatedGradientView` se ha refinado ajustando el umbral de refresco de shader (64f) para no sobrecalentar la GPU PowerVR GE8300.

• **APIs y Librerías Nativas:** Google Maps API (con puente de seguridad en `local.properties`), Open-Meteo con caché inteligente en SharedPreferences (anti-garajes sin señal), OSMdroid, AndroidX Media, Palette API y Blurry para desenfoques.

• **Compatibilidad:** Diseñado para Android 9.0 (API 28) con soporte completo y actualizado hasta **Android 15 (API 35)**.

• **Resolución Target:** Optimizado minuciosamente para pantallas automotrices de **1024x600** y **1280x720 (720p)**.

---

## 🚀 Instalación y Uso

1. Descarga la última APK firmada desde la sección de **Releases**.
2. 
3. Instala la app en tu radio mediante una memoria USB o tu explorador de archivos preferido.
4. 
5. Presiona el botón Home de la radio y establece **BlackBird** como tu Launcher/Aplicación de inicio predeterminada de Android.
6. 
7. Entra al panel de Ajustes, otorga los permisos necesarios para exprimir el hardware y configura tus perfiles para disfrutar de la conducción inteligente.

---
Developed with 🖤 for car modding enthusiasts and daily commuters. 🚗💨
