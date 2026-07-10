package com.ruben.launcherruby.features.weather

import kotlinx.coroutines.asCoroutineDispatcher
import java.util.concurrent.Executors

/**
 * El Geocoder de algunos equipos puede quedar bloqueado en Binder. Un solo hilo dedicado evita
 * que esa llamada consuma workers de Dispatchers.IO usados por red, preferencias o la interfaz.
 */
internal object WeatherGeocoderDispatcher {
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "WeatherGeocoder").apply { isDaemon = true }
    }

    val dispatcher = executor.asCoroutineDispatcher()
}
