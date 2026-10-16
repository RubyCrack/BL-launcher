package com.ruben.launcherruby.features.weather

import android.util.JsonReader
import android.util.JsonToken
import kotlinx.coroutines.CancellationException
import okhttp3.Call
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.Locale
import java.util.concurrent.TimeUnit

/** Client-side BigDataCloud lookup; callers supply only a recent device GPS fix. */
internal class WeatherWebGeocoder(private val calls: Call.Factory = HTTP_CLIENT) {
    suspend fun resolve(latitude: Double, longitude: Double): String? {
        require(WeatherLocationPolicy.Coordinates(latitude, longitude).isValid())
        val url = ENDPOINT.toHttpUrl().newBuilder()
            .addQueryParameter("latitude", latitude.toString())
            .addQueryParameter("longitude", longitude.toString())
            .addQueryParameter("localityLanguage", Locale.getDefault().language)
            .build()
        val request = Request.Builder().url(url)
            .header("User-Agent", "BlackBirdLauncher/Android").build()
        return try {
            calls.newCall(request).awaitWeatherResponse { response ->
                if (!response.isSuccessful) return@awaitWeatherResponse null
                response.body?.charStream()?.let { stream ->
                    JsonReader(stream).use { reader ->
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
        } catch (_: Exception) {
            null
        }
    }

    private fun JsonReader.cityName(): String? {
        if (peek() != JsonToken.STRING) { skipValue(); return null }
        return nextString().trim().takeIf { it.isNotEmpty() }
    }

    companion object {
        private const val ENDPOINT = "https://api.bigdatacloud.net/data/reverse-geocode-client"
        private val HTTP_CLIENT = OkHttpClient.Builder().callTimeout(5, TimeUnit.SECONDS)
            .connectTimeout(3, TimeUnit.SECONDS).readTimeout(3, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false).build()
    }
}
