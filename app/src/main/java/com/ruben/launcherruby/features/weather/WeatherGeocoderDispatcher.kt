package com.ruben.launcherruby.features.weather

import com.ruben.launcherruby.core.concurrent.IsolatedBlockingCallExecutor

internal object WeatherGeocoderDispatcher {
    private val executor = IsolatedBlockingCallExecutor("WeatherGeocoder")

    suspend fun <T> run(timeoutMs: Long, block: () -> T): T? = executor.run(timeoutMs, block = block)
}
