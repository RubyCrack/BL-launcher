package com.ruben.launcherruby.features.weather

import android.util.JsonReader
import android.util.JsonToken
import android.util.Log
import com.ruben.launcherruby.core.net.awaitResponse
import com.ruben.launcherruby.core.net.boundedInputStream
import kotlinx.coroutines.CancellationException
import okhttp3.Call
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.InputStreamReader
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.roundToLong

/** Client-side BigDataCloud lookup; callers supply only a recent device GPS fix. */
internal class WeatherWebGeocoder(private val calls: Call.Factory = HTTP_CLIENT) {
    suspend fun resolve(latitude: Double, longitude: Double): String? {
        require(WeatherLocationPolicy.Coordinates(latitude, longitude).isValid())
        val coarseLat = roundToCell(latitude)
        val coarseLon = roundToCell(longitude)
        val url = ENDPOINT.toHttpUrl().newBuilder()
            .addQueryParameter("latitude", coarseLat.toString())
            .addQueryParameter("longitude", coarseLon.toString())
            .addQueryParameter("localityLanguage", Locale.getDefault().language)
            .build()
        val request = Request.Builder().url(url)
            .header("User-Agent", "BlackBirdLauncher/Android").build()
        return try {
            calls.newCall(request).awaitResponse { response ->
                if (!response.isSuccessful) return@awaitResponse null
                response.body?.boundedInputStream(MAX_RESPONSE_BYTES)?.let { stream ->
                    JsonReader(InputStreamReader(stream, Charsets.UTF_8)).use { reader ->
                        var city: String? = null
                        var locality: String? = null
                        reader.beginObject()
                        while (reader.hasNext()) {
                            when (reader.nextName()) {
                                "city" -> city = reader.cityName()
                                "localityName" -> locality = reader.cityName()
                                else -> reader.skipValue()
                            }
                        }
                        reader.endObject()
                        (city ?: locality)?.take(120)
                    }
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w(TAG, "Reverse geocoding failed (${error.javaClass.simpleName})")
            null
        }
    }

    private fun JsonReader.cityName(): String? {
        if (peek() != JsonToken.STRING) { skipValue(); return null }
        return nextString().trim().takeIf { it.isNotEmpty() }
    }

    private fun roundToCell(value: Double): Double {
        val rounded = (value * 100.0).roundToLong() / 100.0
        return if (rounded == 0.0) 0.0 else rounded
    }

    companion object {
        private const val TAG = "WeatherWebGeocoder"
        private const val MAX_RESPONSE_BYTES = 64L * 1024L
        private const val ENDPOINT = "https://api.bigdatacloud.net/data/reverse-geocode-client"
        private val HTTP_CLIENT: OkHttpClient = WeatherApiClient.sharedHttpClient().newBuilder()
            .callTimeout(5, TimeUnit.SECONDS)
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(3, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .build()
    }
}
