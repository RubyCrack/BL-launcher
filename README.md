<p align="center">
  <img src="docs/images/blackbird_design.png" alt="BlackBird Design" width="100%" />
</p>

# BlackBird Launcher
### *Entorno de inicio automotriz de alto rendimiento para sistemas de infoentretenimiento Android*

<p align="center">
  <a href="https://github.com/RubyCrack/BL-launcher/releases/latest">
    <img src="https://img.shields.io/badge/Release-v3.8.0-007ACC?style=flat-square&logo=android&logoColor=white" alt="Versión 3.8.0" />
  </a>
  <img src="https://img.shields.io/badge/Platform-Android%209.0%2B%20(API%2028)-3DDC84?style=flat-square&logo=android&logoColor=white" alt="Android 9.0+" />
  <img src="https://img.shields.io/badge/Target_Hardware-AC8257%20%2F%20Jancar-C23B22?style=flat-square" alt="Hardware Objetivo" />
  <img src="https://img.shields.io/badge/Language-Kotlin%201.9-7F52FF?style=flat-square&logo=kotlin&logoColor=white" alt="Kotlin" />
  <a href="LICENSE">
    <img src="https://img.shields.io/badge/License-GPLv3-blue.svg?style=flat-square" alt="Licencia GPLv3" />
  </a>
  <a href="docs/PRIVACY.md">
    <img src="https://img.shields.io/badge/Privacy-Documentada-green.svg?style=flat-square" alt="Información de privacidad" />
  </a>
</p>

---

## Visión General

**BlackBird Launcher** es un entorno de inicio optimizado y de bajo consumo diseñado específicamente para sistemas de infoentretenimiento (*Head Units*) basados en Android 9+. Construido bajo los principios de diseño de interfaces persona-máquina (**HMI automotriz**), prioriza la mínima distracción al volante, baja latencia en la interacción táctil sin bloqueos en el hilo principal y un control directo de la capa de hardware del vehículo: **decodificación pasiva de bus CAN, control de sintonizador físico FM/AM y enlace Bluetooth nativo**.

El sistema sustituye las interfaces genéricas de fábrica por un entorno unificado con gestión multiusuario, instrumentación reactiva con cadencia visual acotada (30 FPS), cartografía vectorial estabilizada, avisos de cinemómetros sin mapa activo, telemetría del vehículo y actualizador OTA integrado.

> [!NOTE]
> **Perfil de vehículo específico en OBD y CAN:** el panel OBD de **Clásico Minimalista** y el perfil de consumo CAN están calibrados específicamente para un **Citroën C4 II (B7, 2010–2018) HDi** de 5 marchas, utilizando el protocolo CAN **Raise PSA** (`睿志诚_标致雪铁龙车系_串口通信协议_拆V2.08.016.pdf`). Por ejemplo, en Classic OBD se sustituye la posición de mariposa (`0111`, propia de motores gasolina y fija al 100 % en este diésel) por la presión de rail (`0123`), la marcha estimada (`ObdGearEstimator`) usa las relaciones medidas de esta caja de 5 velocidades y la sonda FAP apunta a ECUs PSA/C4 II (B7). En otros vehículos las lecturas estándar OBD-II siguen funcionando, pero la marcha estimada, la sonda FAP y la selección de métricas del panel Classic pueden no coincidir.

---

## Pilares de Arquitectura e Ingeniería

### 1. Gestión Multiusuario y Arranque Determinado
* **Perfiles Aislados:** Cada conductor dispone de preferencias persistidas independientemente (fuentes de medios, emisoras de radio, estilo de instrumentación, disposición de widgets y mapeo de aplicaciones).
* **Arranque Secuencial Rápido (`MainActivity`):** Pasarela pura de selección de perfil sin cargas de red ni geocodificadores bloqueantes. Incluye temporizador configurable para inicio automático sin intervención táctil.
* **Sincronización Atómica en Reanudación (`HomeResumeCoordinator`):** Resuelve condiciones de carrera al alternar entre aplicaciones y sincroniza perfiles en memoria y disco antes de activar controladores pesados.

| Selección de Perfil (`MainActivity`) | Administración de Conductores (`AdminActivity`) |
| :---: | :---: |
| ![Selección de Perfil](docs/images/screen_main_profiles.png) | ![Administración de Perfiles](docs/images/screen_admin_profiles.png) |
| *Visualización de reloj, clima, velocímetro y cuenta atrás de inicio* | *Gestión de conductores, asignación de launcher por usuario y auto-arranque* |

---

### 2. Salpicaderos Especializados de Conducción
BlackBird incorpora tres interfaces principales de conducción alternables en caliente, además del nuevo modo **Clásico Minimalista**:

| Salpicadero por Tarjetas (*Card Dashboard*) | Navegación Externa (*Freeform* en Tarjetas) |
| :---: | :---: |
| ![Modo Tarjetas](docs/images/dashboard_tarjetas.png) | ![Modo Freeform](docs/images/dashboard_tarjetas_freeform.png) |
| *Cartografía vectorial oscura adaptada al tema, icono Citroën C4 II, carátula dinámica y radar en ruta* | *Navegación externa en ventana flotante Freeform acoplada al salpicadero conservando música, clima y dock* |

| Clásico Normal | Clásico Estilizado | Clásico Minimalista (sin OBD) |
| :---: | :---: | :---: |
| ![Clásico Normal](docs/images/dashboard_clasico_normal.png) | ![Clásico Estilizado](docs/images/dashboard_clasico_estilizado.png) | ![Clásico Minimalista](docs/images/dashboard_clasico.png) |
| *Acabado equilibrado clásico con barra de volumen y tarjetas inferiores* | *Tinte ambiental sutil y bordes acentuados adaptados al tema activo* | *Superficies homogéneas y limpias sin bloque OBD activo* |

| Rendimiento (*Estilizado*) | Rendimiento (*Minimalista*) |
| :---: | :---: |
| ![Modo Rendimiento](docs/images/dashboard_rendimiento.png) | ![Modo Rendimiento Minimalista](docs/images/dashboard_rendimiento_minimalista.png) |
| *Telemetría de motor en tiempo real vía OBD2 directo (ELM327 BLE/Clásico) y sonda FAP Citroën C4 II junto al ordenador de a bordo* | *Vista minimalista con diales monocromáticos unificados al acento del tema activo* |

---

### 3. Detección Universal de Cinemómetros (`Headless Radar Runtime`)
* **Independencia del Motor Gráfico:** La detección opera mediante un runtime desacoplado (`RadarRuntimeController`) unificado para todos los salpicaderos, procesando coordenadas, rumbo y relevancia angular sin requerir una vista de mapa activa ni consumir memoria de vídeo (VRAM).
* **Semántica Estricta (`SafeRouteView`):** Máquina de estados tipada que distingue formalmente entre ausencia de datos (`UNAVAILABLE`), búsqueda activa (`SEARCHING`), datos en caché (`STALE_CACHE`) y zona despejada (`READY`), eliminando falsos positivos de vía libre.
* **Optimización de Red y Particionado:** Consulta geográfica optimizada a nodos físicos de OpenStreetMap a 10 km con reducción del 70% en transferencia de datos y latencia inferior a 0,6 segundos, indexados mediante celdas espaciales de 0.01°.
* **Parseo Plano en Streaming con Cota de Memoria (4 MB):** Analizador sintáctico no recursivo basado en `JsonReader` con fuente delimitada por bytes (`ForwardingSource`), protegiendo la memoria RAM contra respuestas masivas y eliminando riesgos de desbordamiento de pila (*StackOverflow*).
* **Resiliencia en Ruta:** Retención automática de datos de zona ante pérdidas de cobertura, deduplicación atómica de entregas y aviso inmediato ante pérdida de señal GPS (>15s).

---

### 4. Integración Directa de Hardware Automotriz (OEM)
* **Bus CAN Pasivo:** Monitorización pasiva y segura del estado del vehículo (nivel de combustible, odómetro, autonomía y velocidad satelital sincronizada).
* **Aislamiento Transaccional de Energía MCU (`powerRevision`):** Sincronización estricta con el ciclo de alimentación de la placa base (`JancarMcuEventMonitor`). Ante un corte de contacto o entrada en reposo profundo (*deep sleep*), se abortan de forma inmediata llamadas Binder zombi de radio y órdenes de reproducción pendientes, erradicando auto-arranques fantasma de Spotify o radio al volver a encender el coche.
* **Control Físico de Radio FM/AM:** Comunicación por IPC con el sintonizador analógico de la placa base (`JancarRadioClient`), prescindiendo de transmisiones de datos por red.
* **Sincronización de Iluminación de Consola:** Control en tiempo real del bus de iluminación para sincronizar la tonalidad de la botonera física de la consola con la paleta activa.
* **Prioridad Absoluta en Marcha Atrás:** Detección síncrona de marcha atrás en el microcontrolador (`JancarMcuEventMonitor`), suprimiendo el renderizado de mapas y efectos gráficos para priorizar la fluidez de la cámara de aparcamiento.

---

### 5. Ingeniería de Rendimiento Realista y Presupuesto Térmico

En el desarrollo de software para automoción, prometer «60 FPS constantes» en hardware embebido comercial no solo es poco realista, sino contraproducente para la estabilidad del vehículo. Las radios de coche (*Head Units*) basadas en plataformas como **MediaTek AC8257** operan en condiciones especialmente exigentes:
* **Entorno térmico pasivo:** Chasis metálico empotrado en el salpicadero sin ventilación activa, donde el silicio opera habitualmente entre **70 °C y 84 °C**.
* **Limitaciones de silicio y memoria:** Cuatro núcleos Cortex-A53 a 2.0 GHz, GPU **PowerVR Rogue GE8300** de fillrate modesto y **2 GB de memoria RAM** compartida.
* **Concurrencia de servicios críticos:** El launcher coexiste con aplicaciones de navegación intensivas (Google Maps o Waze consumiendo 400–600 MB y rasterizado 3D continuo), streaming de audio (Spotify), servicios de telefonía Bluetooth y daemons de bus CAN.

Bajo este escenario, forzar un refresco continuo de 60 FPS en efectos visuales satura el bus gráfico y acelera el *thermal throttling* del kernel (que reduce la frecuencia de la CPU a 800 MHz o menos), provocando congelaciones reales de 1 a 2 segundos en la interfaz y riesgo de cierre de aplicaciones por memoria (*Low Memory Killer*).

Por ello, la ingeniería de BlackBird Launcher prioriza la **estabilidad operativa, la predictibilidad y la seguridad térmica** mediante las siguientes decisiones de diseño:

* **Presupuesto Objetivo de 30 FPS en Instrumentación y Efectos:**
  Tanto la instrumentación analógica (`ClassicSpeedometerView`, `AngularTachoView`) como las animaciones continuas (rotación de vinilo en `HomeVinylController` y shaders en `AnimatedGradientView`) limitan deliberadamente su tasa de refresco a **30 fotogramas por segundo (~33 ms/frame)**. Este límite reduce a la mitad el consumo de GPU y la generación de calor respecto a un objetivo de 60 FPS, reservando ancho de banda suficiente para que Google Maps y la cámara de marcha atrás operen con total solvencia.
* **Interpolación Cinemática por Delta de Tiempo (`Time-Delta LERP`):**
  Las agujas e indicadores calculan su posición en función del tiempo real transcurrido (`deltaTime`) y no del número de frames renderizados. Ante picos transitorios de carga en el sistema (por ejemplo, recálculos de ruta o carga de texturas de mapa donde el framerate pueda fluctuar a 20–25 FPS), la aguja mantiene su calibración física y su movimiento amortiguado sin dar saltos bruscos ni perder sincronía con la telemetría del vehículo.
* **Mitigación Térmica Dinámica en Tres Fases (`ThermalLevel`):**
  El sistema monitoriza activamente la temperatura del SoC y ajusta la carga gráfica en tiempo real:
  * **NORMAL (<75 °C):** Salpicaderos y efectos operan a su cadencia estándar de 30 FPS.
  * **WARM (75 °C – 82 °C):** Reducción de la cadencia de efectos decorativos a 20 FPS (50 ms) y simplificación de elementos secundarios como el mini ecualizador (`MiniEqualizerMotionPolicy`).
  * **HOT (>82 °C):** Suspensión completa de rotaciones decorativas y fondos de shader; los instrumentos pasan a refresco estático bajo demanda (exclusivamente ante variación de lectura), protegiendo la radio contra el apagado térmico de emergencia.
* **Aislamiento de Capas Gráficas y Fondo Estático:**
  El fondo del escritorio principal utiliza un tapiz estático optimizado en lugar de un gradiente animado a pantalla completa. El shader dinámico de color se aísla únicamente al contenedor del reproductor musical cuando hay reproducción activa. Asimismo, la carátula de vinilo gira sobre una capa de hardware dedicada (`LAYER_TYPE_HARDWARE`), evitando invalidaciones y pasadas de layout completas de la ventana (`requestLayout`).
* **Política Estricta "Zero Ghost Work":**
  Ningún bucle de animación ni hilo de renderizado se ejecuta fuera de pantalla. Si el launcher pasa a segundo plano, si se abre el cajón de aplicaciones o si un panel cubre a otro, las animaciones se pausan de forma síncrona.
* **Prioridad Incondicional de Marcha Atrás:**
  Al engranar la marcha atrás, el monitor del microcontrolador (`JancarMcuEventMonitor`) suspende de inmediato el redibujado de la interfaz para ceder el 100% de los recursos de GPU y bus de memoria al flujo de vídeo de la cámara trasera.
* **Zero Allocations en Bucles Calientes (Prevención de GC Jank):**
  Se han erradicado las instanciaciones efímeras de objetos en los bucles de telemetría, brújula y satélites GPS, operando con tipos escalares primitivos para minimizar las pausas del recolector de basura (*Garbage Collector*).
* **Gestión de Memoria y Resguardo del Navegador:**
  Consumo en reposo contenido (<80–90 MB) mediante reutilización de bitmaps (`inBitmap`) y decodificación acotada (`inSampleSize`), evitando que el *Low Memory Killer* (LMK) de Android cierre la aplicación de navegación en ruta.
* **Scroll Ágil sin Bloqueos de I/O:**
  Caché de paleta de temas y recursos en memoria para garantizar desplazamientos ágiles en listas y ajustes sin lecturas a disco bloqueantes en el hilo principal.

---

### 6. Actualizaciones OTA Integradas en la App (`OtaUpdater`)
* **Gestión Directa en Pantalla:** Comprobación, descarga reanudable con soporte de cabeceras HTTP `Range` e instalación guiada de nuevas versiones directamente desde **Ajustes ➔ Sistema ➔ Actualización** sin depender de memorias USB.
* **Recuperación Fuera de Línea de Descargas Incompletas:** Persistencia anticipada de metadatos (`<sha256>.json`) con `fsync` antes de solicitar el primer byte. Si el vehículo entra en suspensión a mitad de descarga, el estado se restaura en frío como pausado al porcentaje real, permitiendo reanudar por rango sin requerir acceso a internet ni consultar GitHub al encender el coche en garajes subterráneos.
* **Canales Seleccionables (Estable vs. Beta):** Selector táctil que permite optar por versiones definitivas oficiales o probar compilaciones preliminares de forma segura.
* **Seguridad Criptográfica:** Verificación estricta de suma SHA-256 contrastada contra la API de GitHub Releases, comprobación de firma APK y coincidencia de `versionCode` antes de ofrecer la instalación.

---

## Ajustes y Ergonomía HMI

El diseño de la interfaz adopta los principios de claridad y baja distracción inspirados en CarPlay:

* **Tipografía Moderna Inter:** Migración integral a la familia tipográfica **Inter** (Regular, Medium, Bold) en todos los salpicaderos, widgets y menús, garantizando lectura nítida a gran distancia y con ángulos de visión exigentes.
* **Superficies Neutras y Radios de 16dp:** Tarjetas con esquinas redondeadas uniformes a 16dp (`bg_settings_card.xml`, `bg_toggle_container.xml`, `bg_zoom_btn.xml`), eliminando anidamientos visuales innecesarios.
* **Elevación de Contraste Diurno:** Texto secundario elevado a `#CCFFFFFF` (80% blanco) y optimización de contraste en seekbars, interruptores y botones de acción en modo claro.
* **Esquemas Cromáticos y Estilos:** Nueve identidades cromáticas completas (incluyendo **Sport Red**, **Cyber Purple**, **Sky Glass**, **Rose Dusk**, **Emerald Night**, **Arctic Drive** y **Midnight Drive**) y tres estilos visuales (**Clásico**, **Estilizado** y **Glassmorphism**), con soporte de tema **Claro** real y mapas vectoriales JSON dedicados.
* **Seguridad HMI en Datos de Conducción:** El velocímetro digital (`txtVelocidad`, `txtKmh`) queda protegido contra el tinte rojo en el tema Sport Red, manteniéndose en blanco puro para reservar el color rojo exclusivamente a alertas críticas.
* **Acabado Gráfico Realzado («Glassmorphism Lite»):** Acabado visual satinado de alta gama con acento dinámico de carátula seguro (WCAG AA) y preservación de tonos térmicos del clima.

| Configuración de Salpicadero | Paletas Cromáticas y Modos |
| :---: | :---: |
| ![Ajustes de Inicio](docs/images/settings_screen.png) | ![Temas Visuales](docs/images/settings_tema.png) |
| *Selección de estilo visual, calidad gráfica y salpicaderos* | *Esquemas cromáticos adaptativos, temas diurnos y nocturnos* |

| Sincronización LED de Botonera | Mapeo de Acciones Rápidas |
| :---: | :---: |
| ![Iluminación LED](docs/images/settings_iluminacion.png) | ![Mapeo de Aplicaciones](docs/images/settings_funciones.png) |
| *Control por tramas de iluminación física del salpicadero* | *Asignación de accesos directos para navegación (Waze/Maps), llamadas y multimedia* |

<p align="center">
  <b>Estilos Visuales en Tiempo Real (<i>Ajustes ➔ Gráficos ➔ Efectos</i>)</b><br>
  <img src="docs/images/settings_efectos.png" alt="Efectos y Estilos Visuales" width="85%" /><br>
  <i>Vista previa en vivo para alternar entre los estilos Normal, Estilizado y Minimalista en los tres salpicaderos</i>
</p>

<p align="center">
  <b>Cajón de Aplicaciones con Identidad Canónica (64 bits)</b><br>
  <img src="docs/images/app_drawer.png" alt="Cajón de Aplicaciones" width="85%" /><br>
  <i>Resolución inequívoca de aplicaciones del sistema OEM que comparten paquete mediante hashes combinados de componente</i>
</p>

---

## Matriz de Compatibilidad de Plataforma

| Capa / Componente | Nivel de Soporte | Especificaciones Técnicas |
| :--- | :---: | :--- |
| **Sistema Operativo** | **Nativo** | Android 9.0 (API 28) hasta Android 14 (API 34, `targetSdk 35`). |
| **Plataforma SoC** | **Nativo** | MediaTek AC8257 / Autochips / Jancar. |
| **Arquitectura CPU** | **Nativo** | ARM64 (aarch64) y ARMv7 (armeabi-v7a). |
| **Radio FM/AM Física** | **Soportado** | Sintonizador analógico integrado vía interfaz IPC Binder. |
| **Bluetooth Manos Libres** | **Soportado** | Stack de audio y llamadas OEM con anonimización de diagnósticos. |
| **Bus CAN Nativo** | **Soportado** | Decodificador CAN compatible con emisión estructurada. |
| **Servicios de Cartografía** | **Soportado** | Google Maps SDK con soporte de estilos vectoriales personalizados diurnos/nocturnos. |
| **Posicionamiento GNSS** | **Nativo** | Fusión sensorial satelital con auto-recuperación de proveedores y filtro EMA. |
| **Telemetría OBD-II directa** | **Opcional** | Conexión directa con adaptadores ELM327 (Bluetooth Classic / BLE) sin depender de Torque. El panel Classic OBD (`0123` presión de rail en lugar de `0111` mariposa, marcha estimada de 5 velocidades y sonda FAP) está calibrado específicamente para **Citroën C4 II (B7, 2010–2018) HDi** con protocolo CAN **Raise PSA**. |
| **Navegación Flotante (Freeform)** | **Opcional** | Ventana flotante integrada para Waze / Google Maps en modo Card conservando el dock y los paneles laterales. |

---

## Privacidad y Seguridad de Datos

BlackBird Launcher aplica políticas estrictas de privacidad por diseño en entornos automotrices:
* **Minimización de ubicación en diagnósticos:** El registro CAN omite coordenadas GPS absolutas. La caché local de radares conserva hasta cuatro centros de consulta; consulta la [información de privacidad](docs/PRIVACY.md).
* **Ofuscación de Identificadores:** El número de bastidor (VIN) se procesa exclusivamente como indicador booleano de presencia. Los nombres de agenda, números de teléfono y direcciones MAC de Bluetooth se anonimizan en trazas del sistema.
* **Operación 100% Desconectada:** El velocímetro por satélite, la radio analógica, la reproducción local y la telemetría operan de forma autónoma sin requerir conectividad de datos activa.

---

## Entorno de Desarrollo y Verificación

El proyecto sigue una metodología de desarrollo dirigida por contratos (*Contract-Driven Development*), verificando la estabilidad de cada componente mediante **3.504 pruebas unitarias** en JVM más pruebas instrumentadas en Android 9 (API 28).

### Configuración local de claves (`local.properties`)

El repositorio compila directamente sin credenciales embebidas. Para habilitar el mapa vectorial (Google Maps SDK) y la integración de cuenta de Spotify en compilaciones locales, añade tus propias claves al archivo `local.properties` en la raíz del proyecto (ignorado por Git):

```properties
sdk.dir=/ruta/a/tu/Android/sdk
MAPS_API_KEY=tu_clave_de_google_maps
SPOTIFY_CLIENT_ID=tu_client_id_de_spotify
```

Si se omiten `MAPS_API_KEY` o `SPOTIFY_CLIENT_ID`, el proyecto compila con cadenas vacías y ambas integraciones quedan deshabilitadas de forma segura en tiempo de ejecución.

```bash
# Compilación de la variante de desarrollo
./gradlew assembleDebug

# Ejecución de la suite completa de pruebas unitarias y de contrato
./gradlew testDebugUnitTest

# Verificación de compilación de código fuente Kotlin
./gradlew compileDebugKotlin
```

---

## Documentación Técnica

Para información detallada sobre la arquitectura interna, modelos de memoria, protocolos de bus CAN y directrices de ingeniería:
* [Arquitectura y Guías Técnicas](docs/README.md)
* [Notas Técnicas de la Versión v3.8.0 (Estable)](docs/release_notes_v3_8_0.md)
* [Notas Técnicas de la Versión v3.7.7 (Oficial)](docs/release_notes_v3_7_7.md)

---

## Licencia y Términos Legales

El uso, distribución y desarrollo de BlackBird Launcher se rigen por los siguientes acuerdos y normativas:

* **Licencia de Código Abierto:** Distribuido bajo los términos de la [GNU General Public License v3.0 (GPLv3)](LICENSE).
* **Información de privacidad:** Datos locales, diagnósticos y servicios externos descritos en [docs/PRIVACY.md](docs/PRIVACY.md). La app no incluye analítica ni publicidad propia; los SDK y servicios externos tienen sus propias prácticas.
* **Aviso de Uso y Seguridad Vial:** Advertencias de conducción, límites de la velocidad mostrada y avisos de radares en [docs/TERMS.md](docs/TERMS.md).
* **Atribuciones y Licencias de Terceros:** Reconocimiento de datos comunitarios © OpenStreetMap (ODbL), Open-Meteo, tipografía Inter (SIL OFL) de Rasmus Andersson, alias de compatibilidad Montserrat y librerías en [docs/ATTRIBUTIONS.md](docs/ATTRIBUTIONS.md).
* **Política de Seguridad:** Directrices para el reporte responsable de vulnerabilidades en [SECURITY.md](SECURITY.md).
