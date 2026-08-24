# Iconos meteorologicos Classic inspirados en CarPlay

## Objetivo

Reemplazar los siete vectores meteorologicos del dashboard Classic por una familia original,
redondeada y de lectura inmediata inspirada en el lenguaje visual de CarPlay. No se copian
assets, rutas ni recursos de Apple.

El resultado debe comunicar la condicion meteorologica a primera vista en una radio Android 9,
sin cambiar la estructura del widget, su tamano visible de 38dp ni su comportamiento de datos.

## Alcance

- Redibujar los recursos existentes `ic_weather_*` como `VectorDrawable` originales de 24 x 24.
- Mantener el mapeo actual de `WeatherIconResolver` y sus codigos meteorologicos.
- Mantener `imgWeatherIcon` a 38dp y la opacidad actual para datos antiguos.
- Retirar el tinte global del tema exclusivamente para el icono del widget Classic.
- Definir los colores semanticos en las rutas de cada `VectorDrawable` y limpiar el tinte
  global desde el controlador Classic.

No se modifica el widget Card o Performance, el modelo de datos, las preferencias, la red,
la cache meteorologica ni se introducen bitmaps, animaciones o nuevos trabajos asincronos.

## Lenguaje visual

- Siluetas compactas, redondeadas y con predominio de relleno sobre lineas finas.
- Maximo dos colores por icono y sin sombras, degradados ni animacion.
- Nube en blanco azulado para conservar contraste sobre las tarjetas Classic oscuras.
- Detalle semantico en color: sol amarillo, lluvia azul, rayo ambar, niebla gris azulado y
  nieve azul hielo.
- El icono se reconoce por forma incluso en escala de grises; el color refuerza, no sustituye,
  la condicion.

## Mapeo de color

| Recurso | Condicion | Colores |
| --- | --- | --- |
| `ic_weather_sunny` | Despejado | Sol amarillo calido |
| `ic_weather_partly_cloudy` | Parcialmente nublado | Sol amarillo y nube blanco azulada |
| `ic_weather_cloudy` | Nublado o desconocido | Nube blanco azulada |
| `ic_weather_fog` | Niebla | Gris azulado y lineas suaves |
| `ic_weather_rain` | Lluvia y llovizna | Nube blanco azulada y gotas azul frio |
| `ic_weather_snow` | Nieve | Nube blanco azulada y copos azul hielo |
| `ic_weather_thunderstorm` | Tormenta | Nube blanco azulada y rayo ambar |

Los valores exactos se declaran en las rutas de los vectores con contraste suficiente sobre
`classic_card`; no se derivan del color de acento del tema.

## Renderizado y estados

`HomeClassicDashboardController.renderWeather` seguira asignando el recurso mediante
`WeatherUiState.iconRes`. El `ImageView` no conserva ningun tinte para que las rutas
multicolor del vector se dibujen tal como fueron definidas; `applyThemeColors` tampoco
restablece el tinte meteorologico.

Para datos stale o de cache se conserva `state.staleAlpha`. La condicion meteorologica y su
color no cambian al alternar el tema, para que la lectura sea estable. Temperatura, ciudad y
demas elementos del widget siguen usando los colores del tema actual.

## Pruebas y validacion

- Pruebas JVM de los recursos: los siete vectores mantienen su color semantico y el fallback
  nublado del resolver no cambia.
- Contrato del controlador Classic: `renderWeather` aplica el recurso y limpia un tinte previo;
  `applyThemeColors` no tine ni reestablece el tinte meteorologico.
- Compilacion Kotlin y Android Lint.
- Revision manual posterior en radio Android 9: legibilidad en tema claro y en uno oscuro,
  datos cacheados, sol, lluvia, niebla, nieve y tormenta.

## Criterios de aceptacion

- Los iconos se perciben como una familia coherente, mas amable y moderna que los actuales.
- Cada condicion se distingue en menos de un segundo sin leer el texto.
- El widget Classic conserva geometria, temperatura dominante y coste grafico actual.
- Card y Performance no cambian visual ni funcionalmente.
