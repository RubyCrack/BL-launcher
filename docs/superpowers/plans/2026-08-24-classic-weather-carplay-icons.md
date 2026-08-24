# Iconos meteorologicos Classic inspirados en CarPlay

> **Para Codex:** ejecutar este plan por tareas y verificar cada una antes de integrar nada.

**Objetivo:** renovar los siete iconos de clima del dashboard Classic con vectores originales,
redondeados y semanticos, sin alterar el flujo meteorologico ni los demas dashboards.

**Arquitectura:** los colores viven dentro de las rutas de los `VectorDrawable`, porque un tinte
de `ImageView` convertiría un icono multicolor en monocromo. El controlador Classic limpia el
tinte heredado al renderizar y deja de aplicarlo al cambiar el tema. El modelo y
`WeatherIconResolver` no cambian.

**Tecnologias:** Kotlin, Android `VectorDrawable`, JUnit 4, Android Gradle Plugin.

---

### Tarea 1: Fijar los contratos de presentacion del tiempo

**Archivos:**
- Modificar: `app/src/test/java/com/ruben/launcherruby/ui/home/dashboard/HomeClassicDashboardControllerContractTest.kt`
- Crear: `app/src/test/java/com/ruben/launcherruby/features/weather/ClassicWeatherIconResourceTest.kt`

1. Escribir un contrato que falle mientras `applyThemeColors` asigne `imageTintList` al icono
   meteorologico y que exija limpiar el tinte al actualizar el tiempo.
2. Escribir una prueba de recursos que compruebe que los siete vectores existen, conservan el
   viewport de 24 x 24 y contienen los colores semanticos esperados.
3. Ejecutar las pruebas nuevas y confirmar el fallo inicial.

### Tarea 2: Redibujar la familia de vectores y eliminar el tinte incompatible

**Archivos:**
- Modificar: `app/src/main/java/com/ruben/launcherruby/ui/home/dashboard/HomeClassicDashboardController.kt`
- Modificar: `app/src/main/res/drawable/ic_weather_sunny.xml`
- Modificar: `app/src/main/res/drawable/ic_weather_partly_cloudy.xml`
- Modificar: `app/src/main/res/drawable/ic_weather_cloudy.xml`
- Modificar: `app/src/main/res/drawable/ic_weather_fog.xml`
- Modificar: `app/src/main/res/drawable/ic_weather_rain.xml`
- Modificar: `app/src/main/res/drawable/ic_weather_snow.xml`
- Modificar: `app/src/main/res/drawable/ic_weather_thunderstorm.xml`

1. En `renderWeather`, limpiar `imageTintList` antes de asignar el recurso para evitar tintes
   heredados de temas anteriores.
2. Retirar exclusivamente la asignacion de tinte meteorologico de `applyThemeColors`; mantener
   intactos los tintes de controles y textos Classic.
3. Reemplazar cada vector por una silueta original de relleno redondeado, con un maximo de dos
   colores de alto contraste y sin gradientes, sombras, bitmaps ni animaciones.
4. Ejecutar las pruebas de las tareas 1 y 2 hasta que pasen.

### Tarea 3: Verificacion de regresion localizada

**Archivos:** ninguno adicional.

1. Ejecutar `WeatherIconResolverTest` para confirmar que los codigos siguen seleccionando los
   mismos recursos.
2. Ejecutar las pruebas de contrato del dashboard Classic, `compileDebugKotlin` y `lintDebug`.
3. Revisar `git diff --check` y el diff final para confirmar que Card y Performance no aparecen
   modificados.
4. No generar APK, no hacer merge ni push. La revision visual final queda pendiente de la radio
   Android 9.
