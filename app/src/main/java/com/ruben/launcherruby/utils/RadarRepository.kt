package com.ruben.launcherruby.utils

import android.util.JsonReader
import android.util.Log
import com.google.android.gms.maps.model.LatLng
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * RadarRepository v6.1 — AC8257 Hardened Edition
 *
 * FIXES v6.1 sobre v6.0:
 *
 *  FIX-CALL-IDENTITY  cancelar() asigna llamadaActiva = null, pero si
 *         una nueva consultar() ya había registrado una nueva llamada,
 *         el onFailure/onResponse de la llamada anterior podía nullificar
 *         llamadaActiva apuntando ya a la llamada NUEVA, dejándola
 *         sin referencia para cancelar y marcando consultaEnCurso=false
 *         prematuramente.
 *         Solución: llamadaActiva migrado a AtomicReference<Call?>.
 *         onFailure y onResponse verifican llamadaActiva.compareAndSet(call, null)
 *         — solo nullifican si la referencia aún apunta a su propia llamada.
 *         cancelar() usa getAndSet(null) para obtener la referencia a cancelar
 *         sin dejar ventana de sustitución.
 *
 * FIXES heredados de v6.0:
 *
 *  FIX-SUBSTR  buildTitulo() una sola pasada con indexOfFirst.
 *  FIX-A  onResultado() invocado en hilo IO de OkHttp, nunca en Main.
 *  FIX-B  contains() con ignoreCase — sin String intermedia.
 *  FIX-C  Concatenación directa con + en lugar de template.
 *  FIX-D  Flag parseOk para no entregar lista parcial si el stream falla.
 *  FIX-E  OkHttpClient singleton de proceso en companion object.
 *  FIX-F  Call asignado a llamadaActiva ANTES de enqueue.
 */
class RadarRepository {

    data class RadarInfo(
        val id: Long,
        val posicion: LatLng,
        val titulo: String
    )

    companion object {
        private const val RADIO_METROS        = 10_000
        private const val TIMEOUT_CONSULTA_MS = 30_000L
        private const val TAG                 = "RadarRepository"

        // FIX-E: singleton de proceso — un solo pool de conexiones y thread pool OkHttp.
        private val clienteHttp: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .connectionPool(ConnectionPool(1, 2, TimeUnit.MINUTES))
            .build()
    }

    private val consultaEnCurso = AtomicBoolean(false)
    private val callLock = Any()

    // FIX-CALL-IDENTITY: AtomicReference en lugar de @Volatile var.
    // Permite CAS en onFailure/onResponse para evitar nullificar una llamada
    // diferente de la que completó, y getAndSet en cancelar() para evitar
    // la ventana de sustitución entre get() y set(null).
    private val llamadaActiva = AtomicReference<Call?>(null)

    @Volatile private var timestampUltimaConsulta: Long = 0L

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

    /**
     * Ejecuta la consulta Overpass de forma asíncrona.
     *
     * FIX-A: onResultado se invoca en el hilo IO de OkHttp, nunca en Main.
     * El caller debe hacer withContext(Dispatchers.Main) antes de tocar vistas.
     */
    fun consultar(lat: Double, lng: Double, onResultado: (List<RadarInfo>) -> Unit) {
        val call = synchronized(callLock) {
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
                .header("User-Agent", "LauncherRuby/6.1 (Automotive; MediaTek AC8257)")
                .post(query.toRequestBody("text/plain".toMediaType()))
                .build()

            // Asignar antes de liberar el lock para que cancelar() siempre vea
            // la llamada que corresponde a consultaEnCurso=true.
            clienteHttp.newCall(request).also { llamadaActiva.set(it) }
        }

        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (!call.isCanceled()) Log.e(TAG, "Error de red: $e")
                // FIX-CALL-IDENTITY: solo nullificar si esta llamada sigue siendo
                // la activa. Si cancelar() ya registró una nueva, compareAndSet
                // falla silenciosamente — correcto.
                synchronized(callLock) {
                    if (llamadaActiva.compareAndSet(call, null)) {
                        consultaEnCurso.set(false)
                    }
                }
            }

            override fun onResponse(call: Call, response: Response) {
                // FIX-D: solo llamar onResultado si el parseo completó sin excepción.
                var parseOk = false
                try {
                    response.use { resp ->
                        val body = resp.body ?: return
                        val radares = mutableListOf<RadarInfo>()
                        JsonReader(InputStreamReader(body.byteStream(), "UTF-8")).use { reader ->
                            procesarStreamRadares(reader, radares)
                        }
                        parseOk = true
                        // FIX-A: en hilo OkHttp IO — el caller hace withContext(Main).
                        onResultado(radares)
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Error procesando respuesta (parseOk=$parseOk): $e")
                } finally {
                    // FIX-CALL-IDENTITY: misma guardia que en onFailure.
                    synchronized(callLock) {
                        if (llamadaActiva.compareAndSet(call, null)) {
                            consultaEnCurso.set(false)
                        }
                    }
                }
            }
        })
    }

    private fun procesarStreamRadares(reader: JsonReader, lista: MutableList<RadarInfo>) {
        reader.beginObject()
        while (reader.hasNext()) {
            if (reader.nextName() == "elements") {
                reader.beginArray()
                while (reader.hasNext()) {
                    parsearRadar(reader)?.let { lista.add(it) }
                }
                reader.endArray()
            } else {
                reader.skipValue()
            }
        }
        reader.endObject()
    }

    private fun parsearRadar(reader: JsonReader): RadarInfo? {
        var id       = 0L
        var lat      = 0.0
        var lon      = 0.0
        var maxspeed = ""

        reader.beginObject()
        while (reader.hasNext()) {
            when (reader.nextName()) {
                "id"   -> id       = reader.nextLong()
                "lat"  -> lat      = reader.nextDouble()
                "lon"  -> lon      = reader.nextDouble()
                "tags" -> maxspeed = parsearTags(reader)
                else   -> reader.skipValue()
            }
        }
        reader.endObject()

        return if (id != 0L) RadarInfo(id, LatLng(lat, lon), buildTitulo(maxspeed)) else null
    }

    private fun parsearTags(reader: JsonReader): String {
        var maxspeed = ""
        reader.beginObject()
        while (reader.hasNext()) {
            if (reader.nextName() == "maxspeed") maxspeed = reader.nextString()
            else reader.skipValue()
        }
        reader.endObject()
        return maxspeed
    }

    fun cancelar() {
        val call = synchronized(callLock) {
            consultaEnCurso.set(false)
            llamadaActiva.getAndSet(null)
        }
        call?.cancel()
    }

    /**
     * FIX-SUBSTR: una sola pasada con indexOfFirst para localizar el primer
     * delimitador. Si no hay ninguno, numStr es la String original sin copia.
     * Caso típico ("50", "30"): cero allocations de String intermedia.
     *
     * FIX-B: contains() con ignoreCase — sin lowercase() ni String intermedia.
     * FIX-C: concatenación directa con + en lugar de template.
     */
    private fun buildTitulo(maxspeed: String?): String {
        if (maxspeed.isNullOrBlank()) return "Radar"

        val delimIdx = maxspeed.indexOfFirst { it == ' ' || it == '\t' }
        val numStr   = if (delimIdx < 0) maxspeed else maxspeed.substring(0, delimIdx)
        val speed    = numStr.toDoubleOrNull() ?: return "Radar"

        val kmh = when {
            maxspeed.contains("mph",   ignoreCase = true) -> (speed * 1.60934).toInt()
            maxspeed.contains("knots", ignoreCase = true) -> (speed * 1.852).toInt()
            else                                          -> speed.toInt()
        }

        // FIX-C: concatenación directa — el compilador lo optimiza a un StringBuilder.
        return "Radar · " + kmh + " km/h"
    }
}
