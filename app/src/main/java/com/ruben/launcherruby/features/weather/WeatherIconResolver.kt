package com.ruben.launcherruby.features.weather

import androidx.annotation.DrawableRes
import com.ruben.launcherruby.R

object WeatherIconResolver {
    @DrawableRes
    fun iconResDeWeathercode(code: Int): Int = when (code) {
        0            -> R.drawable.ic_weather_sunny
        1, 2, 3      -> R.drawable.ic_weather_partly_cloudy
        45, 48       -> R.drawable.ic_weather_fog
        51, 53, 55   -> R.drawable.ic_weather_rain
        61, 63, 65   -> R.drawable.ic_weather_rain
        71, 73, 75   -> R.drawable.ic_weather_snow
        80, 81, 82   -> R.drawable.ic_weather_rain
        95, 96, 99   -> R.drawable.ic_weather_thunderstorm
        else         -> R.drawable.ic_weather_cloudy
    }
}
