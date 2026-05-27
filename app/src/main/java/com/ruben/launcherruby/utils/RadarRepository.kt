package com.ruben.launcherruby.utils

import android.util.Log
import com.google.android.gms.maps.model.LatLng
import okhttp3.Call
import okhttp3.Callback
import okhttp3.ConnectionPool
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Responsabilidad única: consultar la API Overpass y parsear la respuesta.
 * No sabe nada de mapas, marcadores ni UI.
 */
class RadarRepository {

    data class RadarInfo(
        val id: Long,
        val posicion: LatLng,
        val titulo: String
    )

    private val clienteHttp = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)
        // FIX #5 — Pool explícito de 1 conexión con keepAlive de 2 min.
        // El pool por defecto mantiene 5 conexiones durante 5 minutos, innecesario
        // para este caso: máximo 1 consulta activa a Overpass cada 150–400 m.
        // Reducir el pool libera sockets y memoria de la pila TCP en el kernel,
        // relevante en dispositivos con 1 GB de RAM compartida con el modem.
        .connectionPool(ConnectionPool(1, 2, TimeUnit.MINUTES))
        .build()

    // FIX 1: Replace the two independent @Volatile variables with a single
    // AtomicBoolean guard + a @Volatile call reference that is only written
    // under the protection of the compareAndSet below. This closes the TOCTOU
    // window between puedeConsultar() and consultar(): a second caller that
    // wins the race will find consultaEnCurso already true and bail out.
    private val consultaEnCurso = AtomicBoolean(false)
    @Volatile private var llamadaActiva: Call? = null
    @Volatile private var timestampUltimaConsulta = 0L

    companion object {
        private const val RADIO_METROS        = 1000
        private const val TIMEOUT_CONSULTA_MS = 15_000L
        private const val TAG                 = "RadarRepository"
    }

    fun puedeConsultar(): Boolean {
        if (!consultaEnCurso.get()) return true
        val elapsed = System.currentTimeMillis() - timestampUltimaConsulta
        if (elapsed > TIMEOUT_CONSULTA_MS) {
            Log.w(TAG, "Consulta colgada (${elapsed}ms), desbloqueando")
            cancelar()
            return true
        }
        return false
    }

    fun consultar(lat: Double, lng: Double, onResultado: (List<RadarInfo>) -> Unit) {
        // FIX 1: Atomic compare-and-set: only one caller can flip false→true.
        // If another thread already set it to true this call returns immediately.
        if (!consultaEnCurso.compareAndSet(false, true)) {
            Log.d(TAG, "consultar() ignorada: ya hay una consulta en curso")
            return
        }
        timestampUltimaConsulta = System.currentTimeMillis()

        val query = """
            [out:json][timeout:10];
            (
              node["highway"="speed_camera"](around:$RADIO_METROS,$lat,$lng);
              node["enforcement"="maxspeed"](around:$RADIO_METROS,$lat,$lng);
              node["man_made"="surveillance"]["surveillance:type"="camera"](around:$RADIO_METROS,$lat,$lng);
            );
            out body;
        """.trimIndent()

        val request = Request.Builder()
            .url("https://overpass-api.de/api/interpreter")
            .post(query.toRequestBody("text/plain".toMediaType()))
            .build()

        llamadaActiva = clienteHttp.newCall(request).also { call ->
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (!call.isCanceled()) Log.e(TAG, "Error de red: $e")
                    consultaEnCurso.set(false)
                    llamadaActiva = null
                }

                override fun onResponse(call: Call, response: Response) {
                    // FIX 2: Wrap the entire body consumption inside try/use so
                    // the Response is always closed — even if body.string() or
                    // JSON parsing throws. response.use {} calls response.close()
                    // in its finally block regardless of success or exception.
                    try {
                        response.use { resp ->
                            val cuerpo = resp.body?.string() ?: return
                            val elementos = JSONObject(cuerpo).getJSONArray("elements")
                            val radares = (0 until elementos.length()).map { i ->
                                val nodo   = elementos.getJSONObject(i)
                                val tags   = nodo.optJSONObject("tags")
                                // FIX 3: Normalise the maxspeed tag to always display
                                // a "km/h" label. Overpass returns values like "50",
                                // "50 mph", "50 mph", "FR:urban", or empty string.
                                // We parse a numeric prefix and convert mph→km/h so
                                // the marker title is always consistent.
                                val titulo = buildTitulo(tags?.optString("maxspeed", ""))
                                RadarInfo(
                                    id       = nodo.getLong("id"),
                                    posicion = LatLng(nodo.getDouble("lat"), nodo.getDouble("lon")),
                                    titulo   = titulo
                                )
                            }
                            onResultado(radares)
                        }
                    } catch (e: Exception) {
                        Log.e(TAG, "Error procesando respuesta: $e")
                    } finally {
                        consultaEnCurso.set(false)
                        llamadaActiva = null
                    }
                }
            })
        }
    }

    fun cancelar() {
        llamadaActiva?.cancel()
        llamadaActiva = null
        consultaEnCurso.set(false)
    }

    // ── Helpers ──────────────────────────────────────────────────────────────

    /**
     * Convierte el tag [maxspeed] de Overpass a un título para mostrar en España.
     *
     * Casos posibles:
     *  - Vacío / null / no numérico (p.ej. "ES:urban") → "Radar"
     *  - Solo número (p.ej. "50")                      → "Radar · 50 km/h"
     *  - Con unidades métricas (p.ej. "120 km/h")      → "Radar · 120 km/h"
     *
     * Aunque en España la unidad legal es siempre km/h, Overpass puede
     * devolver tags introducidos por usuarios de otros países (mph, knots).
     * Los convertimos igualmente para no mostrar nada raro.
     */
    private fun buildTitulo(maxspeed: String?): String {
        if (maxspeed.isNullOrBlank()) return "Radar"

        val lower  = maxspeed.trim().lowercase()
        val numStr = lower.substringBefore(" ").substringBefore("\t")
        val speed  = numStr.toDoubleOrNull() ?: return "Radar"

        val kmh = when {
            lower.contains("mph")   -> (speed * 1.60934).toInt()
            lower.contains("knots") -> (speed * 1.852).toInt()
            else                    -> speed.toInt()
        }

        return "Radar · $kmh km/h"
    }
}