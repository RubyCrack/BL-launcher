package com.ruben.launcherruby.features.maps

import com.ruben.launcherruby.core.prefs.*
import com.ruben.launcherruby.core.events.*
import com.ruben.launcherruby.core.common.*
import com.ruben.launcherruby.hardware.canbus.*
import com.ruben.launcherruby.hardware.apps.*
import com.ruben.launcherruby.features.music.*
import com.ruben.launcherruby.features.maps.*
import com.ruben.launcherruby.features.weather.*
import com.ruben.launcherruby.features.theme.*
import com.ruben.launcherruby.ui.views.*
import android.util.JsonReader
import android.util.Log
import android.os.SystemClock
import com.google.android.gms.maps.model.LatLng
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * RadarRepository v6.2 — AC8257 Hardened Edition
 *
 * FIXES v6.2 sobre v6.1:
 *
 *  FIX-SIDEEFFECT-VISIBLE  puedeConsultar() tenía un side-effect oculto:
 *         llamaba cancelar() internamente si detectaba un timeout. Un método
 *         llamado puedeConsultar() no debe mutar estado — viola el principio
 *         de menor sorpresa y dificulta el razonamiento del caller.
 *         Solución: puedeConsultar() se mantiene como query pura (sin efectos).
 *         El side-effect de liberación se eleva explícitamente al caller
 *         (MapManager.consultarRadaresSiProcede) mediante liberarSiColgado(),
 *         un método con nombre que comunica su efecto. El caller llama primero
 *         liberarSiColgado() y luego puedeConsultar(), haciendo el flujo legible
 *         y testeable de forma independiente.
 *
 * FIXES heredados de v6.1 / v6.0:
 *
 *  FIX-CALL-IDENTITY  La petición activa contiene su Call y su instante
 *         monotónico de inicio. Los callbacks solo publican o liberan estado
 *         si su propia petición sigue siendo la activa.
 *
 * FIXES heredados de v6.0:
 *
 *  FIX-SUBSTR  buildTitulo() una sola pasada con indexOfFirst.
 *  FIX-A  onResultado() invocado en hilo IO de OkHttp, nunca en Main.
 *  FIX-B  contains() con ignoreCase — sin String intermedia.
 *  FIX-C  Concatenación directa con + en lugar de template.
 *  FIX-D  Flag parseOk para no entregar lista parcial si el stream falla.
 *  FIX-E  OkHttpClient singleton de proceso en companion object.
 *  FIX-F  Petición activa registrada mediante CAS ANTES de enqueue.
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
        private const val ERROR_RETRY_DELAY_MS = 15_000L
        private const val TAG                 = "RadarRepository"

        // FIX-E: singleton de proceso — un solo pool de conexiones y thread pool OkHttp.
        private val clienteHttp: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .connectionPool(ConnectionPool(1, 2, TimeUnit.MINUTES))
            .build()
    }

    private data class ActiveRequest(
        val call: Call,
        val startedAtMs: Long
    )

    private val solicitudActiva = AtomicReference<ActiveRequest?>(null)
    private val siguienteIntentoPermitidoMs = AtomicLong(0L)

    /**
     * Libera la llamada activa si lleva más de
     * TIMEOUT_CONSULTA_MS sin completar (consulta colgada).
     *
     * FIX-SIDEEFFECT-VISIBLE: el side-effect de cancelación estaba oculto dentro
     * de puedeConsultar(). Extraído aquí con nombre explícito para que el caller
     * (MapManager) lo invoque conscientemente antes de consultar puedeConsultar().
     * Esto hace el flujo legible: "libera si está colgado, luego comprueba si puedes".
     *
     * @return true si se detectó y liberó una consulta colgada.
     */
    fun liberarSiColgado(): Boolean {
        val request = solicitudActiva.get() ?: return false
        val elapsed = SystemClock.elapsedRealtime() - request.startedAtMs
        if (elapsed <= TIMEOUT_CONSULTA_MS) return false
        if (!solicitudActiva.compareAndSet(request, null)) return false

        Log.w(TAG, "Consulta colgada (${elapsed}ms), desbloqueando")
        bloquearReintentos()
        request.call.cancel()
        return true
    }

    /**
     * Query pura: devuelve true si no hay ninguna consulta en curso.
     *
     * FIX-SIDEEFFECT-VISIBLE: no tiene side-effects. Llama a liberarSiColgado()
     * antes si quieres el comportamiento de watchdog combinado.
     */
    fun puedeConsultar(): Boolean =
        solicitudActiva.get() == null &&
                SystemClock.elapsedRealtime() >= siguienteIntentoPermitidoMs.get()

    /**
     * Ejecuta la consulta Overpass de forma asíncrona.
     *
     * FIX-A: onResultado se invoca en el hilo IO de OkHttp, nunca en Main.
     * El caller debe hacer withContext(Dispatchers.Main) antes de tocar vistas.
     */
    fun consultar(lat: Double, lng: Double, onResultado: (List<RadarInfo>) -> Unit) {
        if (!puedeConsultar()) {
            Log.d(TAG, "consultar() ignorada: consulta activa o backoff")
            return
        }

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

        val call = clienteHttp.newCall(request)
        val activeRequest = ActiveRequest(call, SystemClock.elapsedRealtime())
        if (!solicitudActiva.compareAndSet(null, activeRequest)) {
            Log.d(TAG, "consultar() colisión: otra consulta inició simultáneamente")
            return
        }

        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (!call.isCanceled()) Log.e(TAG, "Error de red: $e")
                finalizarConError(activeRequest)
            }

            override fun onResponse(call: Call, response: Response) {
                try {
                    response.use { resp ->
                        if (!resp.isSuccessful) {
                            Log.w(TAG, "Respuesta HTTP ${resp.code} de Overpass")
                            finalizarConError(activeRequest)
                            return
                        }
                        val body = resp.body
                        if (body == null) {
                            finalizarConError(activeRequest)
                            return
                        }
                        val radares = mutableListOf<RadarInfo>()
                        JsonReader(InputStreamReader(body.byteStream(), "UTF-8")).use { reader ->
                            procesarStreamRadares(reader, radares)
                        }
                        if (solicitudActiva.compareAndSet(activeRequest, null)) {
                            siguienteIntentoPermitidoMs.set(0L)
                            // En hilo OkHttp IO: el caller cambia a Main antes de tocar vistas.
                            onResultado(radares)
                        }
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Error procesando respuesta: $e")
                    finalizarConError(activeRequest)
                }
            }
        })
    }

    private fun finalizarConError(request: ActiveRequest) {
        if (solicitudActiva.compareAndSet(request, null)) {
            bloquearReintentos()
        }
    }

    private fun bloquearReintentos() {
        siguienteIntentoPermitidoMs.set(SystemClock.elapsedRealtime() + ERROR_RETRY_DELAY_MS)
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
        siguienteIntentoPermitidoMs.set(0L)
        solicitudActiva.getAndSet(null)?.call?.cancel()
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
