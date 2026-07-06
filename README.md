<p align="center">
  <img width="1672" height="941" alt="BlackBird Design" src="https://github.com/user-attachments/assets/f3ac0e92-5acc-496c-b2c0-884274b19696" />
</p>

# 🦅 BlackBird Launcher (BL-Launcher)

<p align="center">
  <img src="https://img.shields.io/badge/Android-9.0%2B-3DDC84?logo=android&logoColor=white" alt="Android 9.0+"/>
  <img src="https://img.shields.io/badge/Kotlin-100%25-7F52FF?logo=kotlin&logoColor=white" alt="Kotlin 100%"/>
  <img src="https://img.shields.io/badge/Architecture-Zero_Leaks-blue" alt="Architecture Zero Leaks"/>
  <img src="https://img.shields.io/badge/Hardware-AC8257-red" alt="Target Hardware"/>
</p>

**El centro de control definitivo para tu vehículo.** Diseñado específicamente para radios de coche (Head Units) asiáticas con recursos limitados, BlackBird no es solo un launcher; es una reinvención total de la experiencia a bordo.

Inspirado en las interfaces de automoción de ultra gama (*Glassmorphism, Modern Car UI*), BlackBird resuelve el problema de compartir el coche mediante **perfiles personalizados de un solo toque**. Cada conductor tiene sus propias apps, ajustes y automatizaciones listas al instante, todo bajo un diseño asombrosamente fluido que desafía las limitaciones del hardware.

---

## 📸 Interfaz y Diseño
> 🚧 **Nota:** *Estamos preparando las nuevas capturas oficiales de la versión 3.6.8. ¡Vuelve pronto para ver el nuevo Card Dashboard en acción!*

---

## 🚀 Novedades de la V3.6.8: *The Performance & Architecture Update*

Esta actualización monumental se centra en lo que no se ve pero se siente: **estabilidad de roca, respuesta instantánea y telemetría avanzada.**

### 🏎️ **Motor Multimedia "Optimista"**
¿Cansado del lag del Bluetooth del coche? Hemos rediseñado la interacción:
- **Play/Pause Instantáneo:** La interfaz reacciona al toque antes de que el coche responda, eliminando visualmente cualquier latencia.
- **`PlaybackPositionEstimator`:** Interpolación local de la barra de progreso. Suave a 60fps sin saturar la comunicación con el vehículo.
- **Protección Anticolapso:** El nuevo `ActionThrottleGate` evita que ráfagas de botones bloqueen los lentos servicios OEM.

### 🛡️ **Arquitectura "Zero Leaks" & Defensa Térmica**
Conducir 8 horas bajo el sol abrasador ya no congelará tu pantalla:
- **Home Thermal Budget Controller:** BlackBird monitorea la temperatura del SoC en tiempo real. Si detecta un sobrecalentamiento inminente, apaga los efectos pesados (*throttling gráfico dinámico*) para mantener la fluidez y evitar el temido cuelgue del sistema.
- **Manejo de Memoria Inquebrantable:** Tras auditorías extremas, se ha garantizado la eliminación total de *memory leaks*. Las corrutinas asíncronas, los listeners y las cachés de iconos se destruyen milimétricamente al cerrar vistas.

### 🎛️ **Diagnóstico Directo del Vehículo (Jancar OEM)**
- **Extracción Nativa de Telemetría:** Gracias al nuevo `JancarSystemClient`, ahora puedes solicitar al firmware de la radio un *OEM Logcat* completo y extraerlo a tu USB para analizar qué hace el coche a bajo nivel.
- Aislamiento total de los submódulos `jancar`, logrando que la interfaz de usuario sea puramente agnóstica al hardware subyacente.

### ⚡ **El Asistente de Tweaks de Android**
- Un asistente paso a paso, bellamente integrado en los Ajustes Avanzados, que te guiará para modificar las opciones ocultas del sistema (Opciones de Desarrollador), liberando RAM y forzando la aceleración de GPU para resucitar por completo la fluidez de radios antiguas.

---

## 🛠️ Stack Tecnológico "A Prueba de Balas"

Para sobrevivir y brillar en un SoC *AutoChips AC8257 (1GB/2GB RAM)* bajo un obsoleto Kernel 4.9, la tecnología debe ser quirúrgica:

- **Core:** 100% Kotlin apoyado masivamente en Corrutinas y flujos reactivos `StateFlow`. Sin hilos bloqueados, nunca.
- **Rendimiento UI:** Motor de **Glassmorphism** (*Blurry / Palette API*) refinado en el componente `AnimatedGradientView`. Procesa los desenfoques y la extracción de colores de las carátulas musicales siempre en `Dispatchers.IO`, limitando el refresco de shaders para proteger la frágil GPU *PowerVR*.
- **Contención de Errores (Lazy Loading):** Uso de *wrappers* estancos (ej. `WindowInsetsApi30`) aislando funciones modernas que, de cargarse nativamente en Android 9, causarían fatalidades tipo `VerifyError`.
- **Diagnóstico Post-mortem:** Integración con almacenes de telemetría asíncronos (`LeakTraceStore`, `CpuThreadSampler`) para detectar micro-congelaciones sin penalizar el rendimiento del preciado Main Thread de la UI.

---

## 📦 Guía de Instalación

1. **Descarga** la última APK estable desde la pestaña de **Releases** de este repositorio.
2. **Cópiala** a un pendrive USB e instálala en tu radio mediante tu gestor de archivos favorito.
3. Presiona el botón "HOME" físico o táctil del vehículo y selecciona **BlackBird** como tu Launcher predeterminado (Pulsa "Siempre").
4. **Optimiza:** Ve a Ajustes > *Avanzado* > **Asistente de Tweaks de Android** y aplica estrictamente las recomendaciones.
5. ¡Configura tu perfil, automatizaciones, esquema de colores y apps para dominar el asfalto!

---

<p align="center">
  <i>Developed with 🖤 for car modding enthusiasts and daily commuters. 🚗💨</i>
</p>
