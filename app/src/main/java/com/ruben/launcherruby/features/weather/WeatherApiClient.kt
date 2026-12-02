package com.ruben.launcherruby.features.weather

import com.ruben.launcherruby.core.net.LauncherHttpClients
import com.ruben.launcherruby.core.net.awaitResponse
import com.ruben.launcherruby.core.net.withClockTolerantTls
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.Locale
import java.util.concurrent.TimeUnit

/** Owns only HTTP requests; cancellation follows the caller's coroutine. */
internal class WeatherApiClient(private val callFactory: Call.Factory = HTTP_CLIENT) {
    suspend fun fetch(latitude: Double, longitude: Double): WeatherFetchResult {
        require(WeatherLocationPolicy.Coordinates(latitude, longitude).isValid())
        val url = String.format(Locale.US, URL_TEMPLATE, latitude, longitude)
        val request = Request.Builder().url(url).build()
        return callFactory.newCall(request).awaitResponse { response ->
            val reading = if (response.isSuccessful) WeatherResponseParser.parse(response) else null
            WeatherFetchResult.fromHttp(response.isSuccessful, reading)
        }
    }

    companion object {
        private const val URL_TEMPLATE = "https://api.open-meteo.com/v1/forecast?latitude=%.6f&longitude=%.6f&current_weather=true"
        // Shared process-wide; individual managers must not close its dispatcher or pool.
        private val HTTP_CLIENT = LauncherHttpClients.base.newBuilder()
            .callTimeout(20, TimeUnit.SECONDS)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(true)
            .withClockTolerantTls()
            .build()

        internal fun sharedHttpClient(): OkHttpClient = HTTP_CLIENT
    }
}
