versionCode: 56

# BlackBird Launcher v3.7.6 «Jazz» — Pre-release

> [!NOTE]
> Versión preliminar centrada en mejorar la estabilidad, reducir trabajo gráfico innecesario y facilitar el acceso a la música desde el launcher.
>
> Incluye un salpicadero Clásico más legible, playlists y cola de Spotify, mejoras del mapa y diagnóstico combinado CAN + rendimiento. El rendimiento final en la radio y la exactitud del consumo instantáneo siguen pendientes de validación en conducción real.

## ✨ Novedades principales

- Spotify integrado: conexión de cuenta, selección de playlists y consulta de la cola desde el launcher.
- Clásico renovado: reloj centrado y ampliado, tarjeta meteorológica independiente y panel de autonomía y consumo.
- Rediseño multimedia en Card y Classic: metadatos situados bajo la carátula en Card, carátula y tipografías ampliadas en Classic, y fondo con paleta estática.
- Menos trabajo gráfico innecesario: suspensión de animaciones y actualizaciones en superficies ocultas o inactivas.
- Mapa configurable: opción para desactivar el mapa en Card y comparar su impacto en el rendimiento.
- Zoom dinámico beta: elección entre zoom adaptativo y seguimiento con zoom fijo y cámara plana.
- Diagnóstico CAN + rendimiento: grabación conjunta para correlacionar eventos del vehículo con el comportamiento del launcher.

## 🎵 Spotify, música y radio

### Spotify

- **Added:** Conexión de cuenta mediante OAuth 2.0 PKCE, con recepción de la autorización en un servidor local temporal.
- **Security:** Tokens de acceso y refresco cifrados por perfil mediante Android Keystore.
- **Added:** Explorador de playlists en cuadrícula de carpetas, con desplazamiento y carga paginada.
- **Added:** Panel de cola con canción actual, próximas canciones, actualización manual y salto a la siguiente.
- **Optimized:** Consultas bajo demanda al abrir el panel, cambiar de pestaña, actualizar o completar un salto, evitando el sondeo periódico de playlists y cola.
- **Refactored:** Consulta de biblioteca y cola separada de MusicManager, con responsabilidades propias de datos, estado y presentación.
- **Improved:** Presentación adaptada a Card y Classic, con iconos tematizados, fuente Inter, filas numeradas y controles táctiles de al menos 48 dp.
- **Improved:** Navegación mediante pestañas superiores, bloque diferenciado para la canción actual y acciones con icono y texto.
- **Improved:** Botones con mayor separación y margen interior para evitar que sus iconos queden pegados al borde.
- **Fixed:** La fuente Inter se conserva al cambiar entre Playlists y Cola.
- **Fixed:** El botón Siguiente deja de utilizar un estado de selección propio de una pestaña.
- **Fixed:** Protección frente a pulsaciones repetidas y respuestas recibidas después de cerrar el panel.
- **Fixed:** Un fallo al consultar la cola después de un salto aceptado no provoca que se repita el salto.
- **Diagnostics:** Identificación de datos anteriores mediante el estado «Última lectura» cuando falla la actualización.

### Reproducción y presentación

- **Added:** Opción de fondo con paleta estática de carátula en Ajustes → Funciones → Música, permitiendo proyectar los acentos cromáticos del álbum sin animaciones ni sobrecoste de GPU.
- **Improved:** Reorganización ergonómica del panel musical en Card (`CardMusicPanelLayout`), situando el título, artista y pista siguiente limpiamente debajo de la carátula.
- **Improved:** Escalado ergonómico de la tarjeta musical en Classic: carátula ampliada a 84 dp, título a 27 sp, artista a 18 sp, pista siguiente a 16 sp, selector de app a 54 dp y ondas de radio a 52 dp.
- **Fixed:** Suavizado del fondo de carátula (`MusicBackdropSoftBlur`) sin bandas de contraste ni halo parásito, sustituyendo el procesado complejo por un filtro ligero y eficiente.
- **Fixed:** Las ondas del sintonizador de radio respetan la política de movimiento ambiental y las compuertas térmicas del SoC.
- **Fixed:** Separación ergonómica entre la pista siguiente y la barra de progreso en Classic para prevenir pulsaciones accidentales al buscar en la canción.
- **Fixed:** Mejoras del relevo entre sesiones multimedia, especialmente al pasar de VRadio a Spotify.
- **Added:** Reconocimiento de VRadio como fuente de radio online.
- **Improved:** Controles de emisora más grandes y ecualizador mejor colocado en Card y Classic.
- **Improved:** Iconografía de Spotify adaptada a los nueve temas visuales del launcher.
- **Fixed:** Escalado de iconos del dock para reducir recortes y deformaciones.
- **Added:** Política de contraste para controles musicales sobre fondos derivados de la carátula.
- **Optimized:** Actualización exclusiva de la variante de progreso musical visible.
- **Optimized:** Detención de la tarea de progreso cuando no existe una línea temporal válida.
- **Fixed:** Mejor gestión de solicitudes de paleta y rechazo de resultados correspondientes a una carátula anterior.
- **Fixed:** Liberación de referencias a la carátula anterior al finalizar su transición.
- **Fixed:** Pausa de animaciones musicales cuando su superficie queda oculta.
- **Refactored:** Separación de responsabilidades de perfiles de fuente, espera de auto-reanudación y publicación de la siguiente pista.

## 🧭 Salpicadero Clásico e instrumentación

- **Improved:** Reloj superior centrado y de mayor tamaño.
- **Added:** Tarjeta meteorológica independiente.
- **Improved:** Franja inferior organizada en tarjetas de conectividad/vehículo, meteorología y ruta segura.
- **Improved:** Temperatura e icono meteorológico ampliados, acompañados de ciudad, estado atmosférico y origen de los datos.
- **Improved:** Escalado de la tarjeta musical integrada, con carátula, controles, ondas y textos agrandados para lectura cómoda y sin distracciones.
- **Added:** Panel de autonomía y consumo instantáneo junto a los indicadores de conectividad.
- **Added:** Información contextual sobre el origen y la disponibilidad del consumo.
- **Fixed:** El mini ecualizador respeta la configuración de movimiento y el presupuesto térmico.
- **Fixed:** La temperatura numérica continúa actualizándose durante el estado de sobrecalentamiento.
- **Optimized:** Aplicación de políticas de movimiento únicamente cuando cambia la decisión, evitando reconfiguraciones ante cada muestra CAN.
- **Optimized:** Reducción de asignaciones temporales en la proyección de la brújula.
- **Improved:** Respuesta amortiguada de la aguja del velocímetro, conservando la actualización inmediata de la lectura digital.

## 🗺️ Mapa, GPS y rendimiento gráfico

- **Added:** Conmutador del mapa en Card para realizar comparativas con y sin su superficie gráfica.
- **Added:** Panel alternativo con velocidad e indicadores de estado cuando se desactiva el mapa en Card.
- **Added:** Perfil de seguimiento con zoom fijo a nivel 17 y cámara plana (`tilt=0°`).
- **Added:** Zoom dinámico opcional en fase beta.
- **Optimized:** Mejor coordinación de las actualizaciones de cámara y marcador de posición.
- **Fixed:** Suspensión de interpolaciones cuando el mapa está pausado o no es visible.
- **Fixed:** Suspensión del pulso de radar cuando corresponde por pausa, marcha atrás o política térmica.
- **Fixed:** Aplicación del presupuesto térmico activo al crear el mapa de forma diferida.
- **Optimized:** Uso de coordenadas primitivas en el seguimiento de cámara, evitando retener objetos Location completos.
- **Fixed:** Mejor limpieza de animadores y escuchadores al destruir la cámara.
- **Refactored:** Separación de la política de consulta de caché de radares.
- **Removed:** Retirada de mecanismos heredados de radares y búsqueda de destinos sin uso.
- **Diagnostics:** Contadores de actualizaciones de cámara, marcador y animadores de pulso.

Estas modificaciones reducen determinadas fuentes de trabajo innecesario. No constituyen una garantía de FPS: su efecto debe medirse en cada radio.

## 🚗 CAN, autonomía y consumo

- **Refactored:** Lectura del consumo decodificado en L/100 km para el perfil Raise PSA compatible, sin la conversión experimental anterior por velocidad.
- **Refactored:** Separación explícita de fuente, disponibilidad y estado de validación del consumo.
- **Fixed:** Tratamiento de valores negativos y centinelas de dato no disponible.
- **Fixed:** Descarte de muestras caducadas, inválidas o sin una unidad reconocida.
- **Fixed:** Conservación de lecturas válidas constantes cuando siguen llegando tramas recientes con el mismo valor.
- **Added:** Indicador `≈` para consumos pendientes de validación física y presentación de `—` cuando no existe una muestra válida.
- **Diagnostics:** Registro de unidad, origen, antigüedad y continuidad de las muestras de combustible.

> [!IMPORTANT]
> La autonomía ha sido contrastada con el cuadro del vehículo utilizado en las pruebas.
>
> La exactitud física del consumo instantáneo todavía no se ha contrastado con una referencia externa. La identificación de la unidad no equivale a una validación de su precisión.

## 📊 Diagnósticos y rendimiento

- **Added:** Grabación combinada CAN + rendimiento bajo un identificador común de sesión.
- **Refactored:** Gestión de inicio, parada y transiciones de grabación separada de las actividades.
- **Added:** Controles en Ajustes para iniciar y detener sesiones combinadas.
- **Diagnostics:** Muestreo de uso de CPU por hilo y registro de información térmica.
- **Diagnostics:** Estimaciones de fases de renderizado para investigar cuellos de botella.
- **Diagnostics:** Contadores de trabajo del mapa integrados en los registros de rendimiento y CAN.
- **Diagnostics:** Medición de colas, eventos perdidos y tiempos de escritura del registrador.
- **Diagnostics:** Registro del dashboard activo y de los ajustes gráficos relevantes para comparar sesiones.
- **Diagnostics:** Identificación de la fuente utilizada para obtener la temperatura del sistema.

## 🌤️ Meteorología y conectividad

- **Improved:** Publicación meteorológica en dos fases: temperatura e icono disponibles antes de terminar la resolución de la ciudad.
- **Fixed:** Conservación del nombre de la ciudad durante refrescos de la misma zona.
- **Fixed:** Un fallo del geocoder no invalida una muestra meteorológica reciente.
- **Fixed:** Protección frente a callbacks CAN retrasados que podrían sobrescribir el estado meteorológico actual.
- **Fixed:** Actualización del distintivo de origen al cambiar entre datos vivos y cacheados.
- **Refactored:** Separación del transporte HTTP, el análisis de respuestas y el mapeo de datos meteorológicos a la interfaz.
- **Refactored:** Presentación meteorológica de Card gestionada desde su controlador de dashboard.

## 💊 Auto-reanudación

- **Refactored:** Separación del temporizador y sus estados respecto al servicio de ventana.
- **Improved:** Presentación temática de la cuenta atrás, con estados y acciones más claros.
- **Improved:** Diferenciación entre «Volviendo al inicio…» y «Retorno pausado».
- **Added:** Acciones «Permanecer» y «Volver ahora», con descripciones de accesibilidad.
- **Fixed:** Prioridad del modo manual frente al retorno general.
- **Fixed:** Cancelación del overlay al volver a Home o destruir su actividad.
- **Fixed:** Rechazo de callbacks pertenecientes a sesiones anteriores.
- **Fixed:** Corrección de un cierre inesperado relacionado con el tema del overlay.

## 🏠 Estabilidad y arquitectura

- **Refactored:** Contrato común de presentación y ciclo de vida para los dashboards.
- **Refactored:** Separación de tareas periódicas de reloj, calendario, vigilancia térmica y refresco de instrumentos respecto a HomeActivity.
- **Refactored:** Mayor encapsulación del inflado y renderizado de cada dashboard.
- **Optimized:** Reducción de actualizaciones redundantes de textos, colores, transparencias y estados visuales.
- **Optimized:** Deduplicación de actualizaciones de la tarjeta de llamadas.
- **Fixed:** Mejor cancelación de tareas y animaciones al pausar, ocultar o destruir sus consumidores.
- **Fixed:** Mejor orden de aplicación del tema y de la paleta de la carátula al reanudar Home.
- **Fixed:** Registro del dashboard inflado en el contexto de diagnóstico.

## 🎨 Gráficos, memoria y recursos

- **Fixed:** Eliminación del halo luminoso en la punta de la aguja del tacómetro angular (`AngularTachoView`) cuando los efectos de neón están desactivados.
- **Fixed:** Mejor contabilidad de memoria de la caché de iconos, incluyendo pesos mínimos y protección frente a desbordamientos.
- **Fixed:** Rechazo de cargas de fondos de pantalla que ya no corresponden a la solicitud vigente.
- **Fixed:** Suspensión de animaciones de instrumentos ocultos o detenidos.
- **Fixed:** Continuidad de fase en las ondas simuladas de radio.
- **Optimized:** Omisión de regeneraciones de shaders cuando su estado visual no cambia.
- **Refactored:** Limpieza de código y recursos sin uso.
- **Removed:** Retirada de wrappers, adaptadores y mecanismos heredados que ya no participan en los flujos actuales.

## ⚙️ Ajustes y notificaciones

- **Added:** Tarjeta de cuenta Spotify en Ajustes → Funciones → Música, con acciones para conectar, probar la conexión y desconectar.
- **Improved:** Reorganización y clarificación de los efectos visuales del salpicadero en Ajustes → Pantalla y Ajustes → Salpicadero, acotando qué efectos aplican a Card, Classic y Performance.
- **Improved:** Controles de cuenta amplios y logotipo adaptado al tema.
- **Fixed:** Protección de la conexión de cuenta para realizarla con el vehículo detenido.
- **Optimized:** Actualización de información de salud únicamente en la subpestaña visible.
- **Fixed:** Protección del receptor de notificaciones frente a conexiones tardías durante su destrucción.
- **Diagnostics:** Clasificación de la retención de NotificationListenerWrapper observada en Android 9.

La clasificación de LeakCanary ayuda a interpretar esa retención del sistema; no elimina por sí misma el leak.

## 🧪 Validación realizada

- **2173 pruebas unitarias:** 0 fallos y 0 errores en la última ejecución.
- Compilación verificada de la aplicación debug y del APK de pruebas.
- **18 ejecuciones instrumentadas del panel Spotify en Android 9**, cubriendo:
  - Card y Classic.
  - Nueve temas visuales.
  - Resoluciones de 800×480, 1024×600 y 1280×720.
  - Tipografía, contraste y dimensiones táctiles.
  - Navegación entre playlists y cola.
  - Consultas bajo demanda, pulsaciones repetidas y cierre del panel.

Estas pruebas no sustituyen la validación completa en la radio ni representan un porcentaje de cobertura del proyecto.

## ⚠️ Límites de esta versión preliminar

- El consumo instantáneo continúa pendiente de validación física.
- El zoom dinámico es experimental.
- La cola permite consultar y pasar a la siguiente canción; no permite reordenar ni eliminar canciones.
- La reproducción de playlists actúa sobre el dispositivo Spotify activo de la cuenta.
- La información de playlists y cola se actualiza bajo demanda.
- No se garantiza una cadencia concreta de FPS ni la ausencia de tirones en todos los dispositivos.

## 🚘 Pruebas recomendadas en la radio

1. Comparar Card y Classic con los mismos ajustes gráficos.
2. Registrar una sesión CAN + rendimiento con el mapa activado y otra con el mapa desactivado.
3. Comprobar el cambio VRadio → Spotify y la actualización de título, artista y portada.
4. Probar playlists, cola y reconexión después de perder cobertura.
5. Revisar el comportamiento tras pausas, cambios de perfil y sesiones prolongadas con temperatura elevada.
