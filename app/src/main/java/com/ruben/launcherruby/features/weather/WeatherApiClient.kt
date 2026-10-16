package com.ruben.launcherruby.features.weather

import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Owns only HTTP requests; cancellation follows the caller's coroutine. */
internal class WeatherApiClient(private val callFactory: Call.Factory = HTTP_CLIENT) {
    suspend fun fetch(latitude: Double, longitude: Double): WeatherFetchResult {
        require(WeatherLocationPolicy.Coordinates(latitude, longitude).isValid())
        val url = String.format(Locale.US, URL_TEMPLATE, latitude, longitude)
        val request = Request.Builder().url(url).build()
        return ejecutarConsultaAsync(request)
    }

    private suspend fun ejecutarConsultaAsync(request: Request): WeatherFetchResult =
        suspendCancellableCoroutine { continuation ->
            val call = callFactory.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    reanudarConRespuesta(continuation, response)
                }
            })
        }

    private fun reanudarConRespuesta(
        continuation: CancellableContinuation<WeatherFetchResult>,
        response: Response
    ) {
        response.use {
            val reading = if (it.isSuccessful) {
                WeatherResponseParser.parse(it)
            } else {
                null
            }
            val result = WeatherFetchResult.fromHttp(it.isSuccessful, reading)
            if (continuation.isActive) continuation.resume(result)
        }
    }

    companion object {
        private const val URL_TEMPLATE = "https://api.open-meteo.com/v1/forecast?latitude=%.6f&longitude=%.6f&current_weather=true"
        // Shared process-wide; individual managers must not close its dispatcher or pool.
        private val HTTP_CLIENT = OkHttpClient.Builder()
            .callTimeout(20, TimeUnit.SECONDS)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }
}
