package com.ruben.launcherruby.features.weather

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ClassicWeatherIconResourceTest {
    @Test
    fun classicWeatherVectorsKeepTheirSemanticColors() {
        val expectedColors = mapOf(
            "ic_weather_sunny.xml" to listOf("#FFFFC94A"),
            "ic_weather_partly_cloudy.xml" to listOf("#FFFFC94A", "#FFDCEBFF"),
            "ic_weather_cloudy.xml" to listOf("#FFDCEBFF"),
            "ic_weather_fog.xml" to listOf("#FFAEBECD"),
            "ic_weather_rain.xml" to listOf("#FFDCEBFF", "#FF5BB8FF"),
            "ic_weather_snow.xml" to listOf("#FFDCEBFF", "#FF9FE5FF"),
            "ic_weather_thunderstorm.xml" to listOf("#FFDCEBFF", "#FFFFB347")
        )

        expectedColors.forEach { (fileName, colors) ->
            val vector = File("src/main/res/drawable/$fileName").readText()

            assertTrue("$fileName must remain a 24dp vector", vector.contains("android:viewportWidth=\"24\""))
            assertTrue("$fileName must remain a 24dp vector", vector.contains("android:viewportHeight=\"24\""))
            colors.forEach { color ->
                assertTrue("$fileName is missing $color", vector.contains("android:fillColor=\"$color\""))
            }
        }
    }
}
