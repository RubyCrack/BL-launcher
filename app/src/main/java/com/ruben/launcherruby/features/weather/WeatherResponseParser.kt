package com.ruben.launcherruby.features.weather

import android.util.JsonReader
import android.util.JsonToken
import android.util.MalformedJsonException
import com.ruben.launcherruby.core.net.boundedInputStream
import okhttp3.Response
import java.io.EOFException
import java.io.InputStream
import java.io.InputStreamReader

/** Streaming Open-Meteo decoding; invalid/incomplete payloads remain absent readings. */
internal object WeatherResponseParser {
    private const val MAX_RESPONSE_BYTES = 64L * 1024L

    fun parse(response: Response): WeatherReading? {
        val stream = response.body?.boundedInputStream(MAX_RESPONSE_BYTES) ?: return null
        return try {
            analizarStreamJson(stream)
        } catch (_: MalformedJsonException) {
            null
        } catch (_: EOFException) {
            null
        } catch (_: IllegalStateException) {
            null
        } catch (_: NumberFormatException) {
            null
        }
    }

    private fun analizarStreamJson(inputStream: InputStream): WeatherReading? {
        JsonReader(InputStreamReader(inputStream, Charsets.UTF_8)).use { reader ->
            reader.beginObject()
            while (reader.hasNext()) {
                if (reader.nextName() == "current_weather") {
                    return extraerValoresClima(reader)
                } else {
                    reader.skipValue()
                }
            }
            reader.endObject()
        }
        return null
    }

    private fun extraerValoresClima(reader: JsonReader): WeatherReading? {
        // temp nullable: si la respuesta trae el objeto current_weather pero SIN campo
        // "temperature" (parcial/malformada), devolvemos null en vez de un 0 °C que se
        // trataría como lectura válida y se cachearía. Un código ausente queda desconocido.
        var temp: Int? = null
        var code = -1
        reader.beginObject()
        while (reader.hasNext()) {
            when (reader.nextName()) {
                // Math.round (no toInt): toInt trunca hacia cero → 20.7 °C se mostraba como
                // 20°, y en negativos -3.6 °C como -3° (debería ser -4°). Redondear al grado
                // más cercano corrige hasta ~1° de sesgo en cada lectura.
                "temperature" -> temp = when (reader.peek()) {
                    JsonToken.NUMBER, JsonToken.STRING -> try {
                        val value = reader.nextDouble()
                        if (isSupportedWeatherCelsius(value)) Math.round(value).toInt() else null
                    } catch (_: NumberFormatException) {
                        reader.skipValue()
                        null
                    }
                    else -> {
                        reader.skipValue()
                        null
                    }
                }
                "weathercode" -> code = when (reader.peek()) {
                    JsonToken.NUMBER, JsonToken.STRING -> try { reader.nextInt() }
                        catch (_: NumberFormatException) { reader.skipValue(); -1 }
                    else -> { reader.skipValue(); -1 }
                }
                else          -> reader.skipValue()
            }
        }
        reader.endObject()
        return temp?.let { WeatherReading(it, code) }
    }

}
