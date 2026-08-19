package com.ruben.launcherruby.features.weather

import com.ruben.launcherruby.R
import org.junit.Assert.assertEquals
import org.junit.Test

class WeatherIconResolverTest {

    @Test
    fun mapsSunnyCodeToSunnyDrawable() {
        assertEquals(R.drawable.ic_weather_sunny, WeatherIconResolver.iconResDeWeathercode(0))
    }

    @Test
    fun mapsCloudyCodesToCloudyOrPartlyCloudyDrawables() {
        assertEquals(R.drawable.ic_weather_partly_cloudy, WeatherIconResolver.iconResDeWeathercode(1))
        assertEquals(R.drawable.ic_weather_partly_cloudy, WeatherIconResolver.iconResDeWeathercode(2))
        assertEquals(R.drawable.ic_weather_partly_cloudy, WeatherIconResolver.iconResDeWeathercode(3))
    }

    @Test
    fun mapsFogCodesToFogDrawable() {
        assertEquals(R.drawable.ic_weather_fog, WeatherIconResolver.iconResDeWeathercode(45))
        assertEquals(R.drawable.ic_weather_fog, WeatherIconResolver.iconResDeWeathercode(48))
    }

    @Test
    fun mapsRainCodesToRainDrawable() {
        assertEquals(R.drawable.ic_weather_rain, WeatherIconResolver.iconResDeWeathercode(51))
        assertEquals(R.drawable.ic_weather_rain, WeatherIconResolver.iconResDeWeathercode(61))
        assertEquals(R.drawable.ic_weather_rain, WeatherIconResolver.iconResDeWeathercode(80))
    }

    @Test
    fun mapsSnowCodesToSnowDrawable() {
        assertEquals(R.drawable.ic_weather_snow, WeatherIconResolver.iconResDeWeathercode(71))
        assertEquals(R.drawable.ic_weather_snow, WeatherIconResolver.iconResDeWeathercode(73))
        assertEquals(R.drawable.ic_weather_snow, WeatherIconResolver.iconResDeWeathercode(75))
    }

    @Test
    fun mapsThunderstormCodesToThunderstormDrawable() {
        assertEquals(R.drawable.ic_weather_thunderstorm, WeatherIconResolver.iconResDeWeathercode(95))
        assertEquals(R.drawable.ic_weather_thunderstorm, WeatherIconResolver.iconResDeWeathercode(96))
        assertEquals(R.drawable.ic_weather_thunderstorm, WeatherIconResolver.iconResDeWeathercode(99))
    }

    @Test
    fun mapsUnknownCodeToCloudyFallback() {
        assertEquals(R.drawable.ic_weather_cloudy, WeatherIconResolver.iconResDeWeathercode(999))
        assertEquals(R.drawable.ic_weather_cloudy, WeatherIconResolver.iconResDeWeathercode(-1))
    }
}
