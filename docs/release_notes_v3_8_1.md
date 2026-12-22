# BlackBird Launcher v3.8.1 — Pre-release

Canal Beta · versionCode 64

## Multimedia y ciclo de vida

- Home suspende las actualizaciones visuales cuando queda oculto y conserva los saltos de reproducción ya solicitados.
- Los saltos rechazados restauran la posición informada al volver a Home.
- Los iconos de aplicaciones reintentan desde el instante del fallo y aplazan el trabajo mientras Home está oculto.
- La onda de radio calcula las barras FFT cuando el filtro admite la captura.

## Instrumentación y gráficos

- Performance limpia la lectura FAP al pausar y recupera la muestra vigente al reanudar.
- Se reducen las actualizaciones redundantes de texto, vinilo y fondo animado.
- Los gradientes reutilizan shaders y las animaciones comparten la observación de escala del sistema.
- Se ajustan los presupuestos de renderizado y se evita invalidar el ecualizador oculto.

## Verificación

La suite unitaria de debug completó 3.613 pruebas sin fallos. La validación en radio física con ACC y audio real sigue pendiente.
