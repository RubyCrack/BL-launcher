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

> ⚠️ **Aviso Importante sobre Compatibilidad (Hardware Jancar)** <br>
> Este Launcher ha sido desarrollado y optimizado de forma nativa para unidades de radio basadas en la placa **AutoChips AC8257** (ecosistema OEM Jancar). Debido a lo cerrado que es el hardware asiático, **es muy probable que funciones específicas del vehículo (como la app de Radio FM nativa, el Bluetooth integrado o la lectura de telemetría CAN-bus) no funcionen correctamente si intentas instalar esta app en radios de otras marcas** (Joying, Teyes, PX6, etc.). BlackBird se comunicará con el sistema genérico de Android, pero carecerá de control sobre el hardware propietario que no sea Jancar.

---

## ✨ ¿Qué es BlackBird Launcher?

La mayoría de radios Android automotrices (Head Units) vienen de fábrica con interfaces lentas, poco estéticas y difíciles de usar mientras conduces. **BlackBird nace para cambiar esto radicalmente.** Transforma tu pantalla en un ecosistema premium inteligente, priorizando la ergonomía al volante, la automatización y la personalización extrema.

¿Qué lo hace único frente a otros Launchers?

- 🚘 **Perfiles de Conductor (Car-Sharing):** ¿Compartes coche? Crea distintos perfiles. Al entrar, selecciona tu avatar y el launcher cargará tus apps favoritas, tu esquema de color y tus preferencias de un solo toque.
- 🗺️ **Conducción Dividida (Card Dashboard):** Su diseño inteligente te permite tener el mapa GPS o velocímetro junto al control multimedia siempre visibles en la misma pantalla (proporción 65% / 35%), eliminando la peligrosa necesidad de saltar entre aplicaciones mientras conduces.
- 🎨 **Estética Viva y Dinámica:** Olvida los botones planos y aburridos. BlackBird usa efectos avanzados de cristal esmerilado (*Glassmorphism*) y un sistema de **Fondo Dinámico**. Extrae en tiempo real los colores de la carátula de la música que estás escuchando para teñir sutilmente toda la interfaz del coche.
- ⚙️ **Automatización de Rutinas:** ¿Harto de abrir Spotify manualmente cada vez que arrancas? Configura BlackBird para que, al encender el coche, abra automáticamente tu app de música favorita, espere unos segundos, y regrese a la pantalla principal sin que toques la pantalla.
- 📻 **Control Total (App Drawer, Radio y GPS):** Incluye su propio cajón de aplicaciones rapidísimo, un velocímetro GPS nativo por satélite de alta precisión y, a diferencia de otros launchers, soporte profundo para la Radio FM y Bluetooth nativos del ecosistema Jancar.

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

### 🎛️ **Telemetría Avanzada (OBD-II & CAN-Bus)**
- **Integración con Torque PIDs:** Soporte ampliado para recibir datos telemétricos en tiempo real a través de OBD-II (Torque). Ahora el panel principal (Gauges) muestra datos precisos de *Temperatura de Admisión (Intake)*, *Temperatura de Aceite (Oil)* y consumo instantáneo/medio de combustible.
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
