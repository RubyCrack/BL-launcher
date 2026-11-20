package com.ruben.launcherruby.features.maps.data

import android.util.Log
import android.os.SystemClock
import android.util.JsonReader
import android.util.JsonToken
import okio.Buffer
import okio.ForwardingSource
import okio.buffer
import com.ruben.launcherruby.core.net.AndroidCertificateChainValidator
import com.ruben.launcherruby.core.net.ClockTolerantTrustManager
import com.ruben.launcherruby.core.time.ClockSanity
import com.ruben.launcherruby.features.maps.GeoMath
import com.ruben.launcherruby.features.maps.radar.RadarQuerySource
import com.ruben.launcherruby.features.maps.radar.RadarRecord
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.io.InputStreamReader
import java.io.Reader
import java.io.StringReader
import java.security.KeyStore
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

private const val RADAR_QUERY_RADIUS_METERS = 10_000
private val RADAR_QUERY_TEMPLATE = """
    [out:json][timeout:10];
    node["highway"="speed_camera"](around:$RADAR_QUERY_RADIUS_METERS,%s,%s);
    out body;
""".trimIndent()

internal fun buildRadarOverpassQuery(latitude: Double, longitude: Double): String =
    String.format(
        RADAR_QUERY_TEMPLATE,
        latitude.toString(),
        longitude.toString()
    )

internal fun radarCoordinatesOrNull(
    latitude: Double,
    longitude: Double,
    hasLatitude: Boolean,
    hasLongitude: Boolean
): Pair<Double, Double>? =
    if (hasLatitude && hasLongitude && GeoMath.isValidCoordinate(latitude, longitude)) {
        latitude to longitude
    } else {
        null
    }

/**
 * Consulta Overpass con una única petición activa y backoff compartidos bajo el mismo lock.
 * Los callbacks y la cancelación de red se ejecutan fuera del lock.
 */
class RadarRepository internal constructor(
    private val callFactory: Call.Factory,
    private val elapsedRealtimeMs: () -> Long
) : RadarQuerySource {
    constructor() : this(clienteHttp, SystemClock::elapsedRealtime)


    companion object {
        private const val TIMEOUT_CONSULTA_MS = 30_000L
        private const val MAX_RESPONSE_BYTES = 4L * 1024 * 1024
        // Backoff exponencial: base 15s que dobla con cada fallo consecutivo (15→30→60→120→…)
        // hasta un techo de 5 min. Overpass es un servicio gratuito con cuota; martillearlo cada
        // 15s ante fallo/429 incumple su política de uso y arriesga un baneo temporal de la IP.
        private const val ERROR_RETRY_DELAY_MS = 15_000L
        // HTTP 429 = límite explícito de peticiones → suelo de espera mayor antes de reintentar.
        private const val RATE_LIMIT_BACKOFF_MS = 60_000L
        private const val MAX_BACKOFF_MS        = 300_000L
        // Cap del exponente para que el shift no desborde ni pase del techo (15s·2^4 = 240s).
        private const val MAX_BACKOFF_SHIFT     = 4
        private const val WAY_ID_OFFSET       = 1_000_000_000_000L
        private const val RELATION_ID_OFFSET  = 2_000_000_000_000L
        private const val TAG                 = "RadarRepository"

        // FIX-E: singleton de proceso — un solo pool de conexiones y thread pool OkHttp.
        private val clienteHttp: OkHttpClient = OkHttpClient.Builder()
            .callTimeout(TIMEOUT_CONSULTA_MS, TimeUnit.MILLISECONDS)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .connectionPool(ConnectionPool(1, 2, TimeUnit.MINUTES))
            .aplicarToleranciaDeReloj()
            .build()

        /**
         * FIX-RELOJ-TLS: el HAL GPS de la radio mete 2018-06-03 en el reloj del sistema
         * al primer fix en frío (ver log canbus_2026-07-10). Con esa fecha, el certificado
         * de overpass-api.de es "not yet valid" y TODA consulta muere con
         * SSLHandshakeException: el conductor se queda sin avisos de radar el resto del
         * trayecto. Aquí la cadena se sigue validando (firma + raíz del sistema); lo único
         * que se ignora, y solo con el reloj demostrablemente falso, es la ventana temporal.
         *
         * Si algo falla al instalarlo, se devuelve el builder intacto: el radar se queda
         * como está hoy, nunca peor.
         */
        private fun OkHttpClient.Builder.aplicarToleranciaDeReloj(): OkHttpClient.Builder = apply {
            runCatching {
                val fabrica = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
                fabrica.init(null as KeyStore?)
                val porDefecto = fabrica.trustManagers.filterIsInstance<X509TrustManager>().first()

                val tolerante = ClockTolerantTrustManager(
                    delegate = porDefecto,
                    fallbackValidator = AndroidCertificateChainValidator(),
                    clockIsSane = { !ClockSanity.isImplausible(System.currentTimeMillis()) },
                    onDateBypass = {
                        CanBusDiagnosticLogger.log(
                            "RADAR_TLS_DATE_BYPASS reason=implausible_clock " +
                                "wallMs=${System.currentTimeMillis()}"
                        )
                    }
                )

                val contexto = SSLContext.getInstance("TLS").apply {
                    init(null, arrayOf<TrustManager>(tolerante), null)
                }
                sslSocketFactory(contexto.socketFactory, tolerante)
            }.onFailure { error ->
                Log.w(TAG, "TrustManager tolerante al reloj no instalado: $error")
            }
        }
    }

    private data class ActiveRequest(
        val call: Call,
        val startedAtMs: Long
    )

    private val requestLock = Any()
    private var solicitudActiva: ActiveRequest? = null
    private var siguienteIntentoPermitidoMs = 0L
    private var fallosConsecutivos = 0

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
    override fun liberarSiColgado(): Boolean {
        val request = synchronized(requestLock) {
            solicitudActiva?.takeIf { elapsedRealtimeMs() - it.startedAtMs > TIMEOUT_CONSULTA_MS }
        } ?: return false
        if (!finalizarSolicitud(request, error = true)) return false

        Log.w(TAG, "Consulta colgada, cancelando")
        request.call.cancel()
        return true
    }

    /**
     * Query pura: devuelve true si no hay ninguna consulta en curso.
     *
     * FIX-SIDEEFFECT-VISIBLE: no tiene side-effects. Llama a liberarSiColgado()
     * antes si quieres el comportamiento de watchdog combinado.
     */
    override fun puedeConsultar(): Boolean = synchronized(requestLock) { puedeConsultarLocked() }

    private fun puedeConsultarLocked(): Boolean =
        solicitudActiva == null && elapsedRealtimeMs() >= siguienteIntentoPermitidoMs

    /**
     * Ejecuta la consulta Overpass de forma asíncrona.
     *
     * FIX-A: onResultado se invoca en el hilo IO de OkHttp, nunca en Main.
     * El caller debe hacer withContext(Dispatchers.Main) antes de tocar vistas.
     */
    @Suppress("PARAMETER_NAME_CHANGED_ON_OVERRIDE")
    override fun consultar(
        lat: Double,
        lng: Double,
        onResultado: (List<RadarRecord>) -> Unit,
        onError: (String) -> Unit
    ) {
        if (radarCoordinatesOrNull(lat, lng, true, true) == null) {
            onError("invalid_coordinates")
            return
        }
        if (!puedeConsultar()) {
            Log.d(TAG, "consultar() ignorada: consulta activa o backoff")
            return
        }

        // FIX-QUERY-ALLOC: String.format sobre la plantilla constante — solo el
        // formateo de coordenadas ocurre aquí; trimIndent() ya no se ejecuta en runtime.
        val query = buildRadarOverpassQuery(lat, lng)

        val request = Request.Builder()
            .url("https://overpass-api.de/api/interpreter")
            .header("User-Agent", "LauncherRuby/6.1 (Automotive; MediaTek AC8257)")
            .post(query.toRequestBody("text/plain".toMediaType()))
            .build()

        val call = callFactory.newCall(request)
        val activeRequest = ActiveRequest(call, elapsedRealtimeMs())
        val admitted = synchronized(requestLock) {
            if (!puedeConsultarLocked()) false else {
                solicitudActiva = activeRequest
                true
            }
        }
        if (!admitted) {
            call.cancel()
            return
        }

        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (finalizarSolicitud(activeRequest, error = true)) {
                    Log.e(TAG, "Error de red: $e")
                    onError("network_${e.javaClass.simpleName}")
                }
            }

            override fun onResponse(call: Call, response: Response) {
                try {
                    response.use { resp ->
                        if (!resp.isSuccessful) {
                            Log.w(TAG, "Respuesta HTTP ${resp.code} de Overpass")
                            if (finalizarSolicitud(activeRequest, error = true, rateLimited = resp.code == 429)) {
                                onError("http_${resp.code}")
                            }
                            return
                        }
                        val body = resp.body
                        if (body == null) {
                            if (finalizarSolicitud(activeRequest, error = true)) onError("empty_body")
                            return
                        }
                        val radares = mutableListOf<RadarRecord>()
                        var receivedBytes = 0L
                        val boundedSource = object : ForwardingSource(body.source()) {
                            override fun read(sink: Buffer, byteCount: Long): Long {
                                if (call.isCanceled()) throw IOException("Canceled")
                                val count = super.read(sink, byteCount)
                                if (count > 0L) receivedBytes += count
                                require(receivedBytes <= MAX_RESPONSE_BYTES) { "Overpass response too large" }
                                return count
                            }
                        }.buffer()
                        InputStreamReader(boundedSource.inputStream(), Charsets.UTF_8).use { reader ->
                            procesarStreamRadares(reader, radares)
                        }
                        if (finalizarSolicitud(activeRequest)) {
                            // En hilo OkHttp IO: el caller cambia a Main antes de tocar vistas.
                            onResultado(radares)
                        }
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Error procesando respuesta: $e")
                    if (finalizarSolicitud(activeRequest, error = true)) {
                        onError("parse_${e.javaClass.simpleName}")
                    }
                }
            }
        })
    }

    private fun finalizarSolicitud(
        request: ActiveRequest, error: Boolean = false, rateLimited: Boolean = false
    ): Boolean = synchronized(requestLock) {
        if (solicitudActiva !== request) return false
        if (error) {
            fallosConsecutivos++
            val base = if (rateLimited) RATE_LIMIT_BACKOFF_MS else ERROR_RETRY_DELAY_MS
            val shift = (fallosConsecutivos - 1).coerceIn(0, MAX_BACKOFF_SHIFT)
            val backoff = (base shl shift).coerceAtMost(MAX_BACKOFF_MS)
            siguienteIntentoPermitidoMs = elapsedRealtimeMs() + backoff
        } else {
            siguienteIntentoPermitidoMs = 0L
            fallosConsecutivos = 0
        }
        solicitudActiva = null
        true
    }

    /** Fixture seam that exercises the same streaming parser used by HTTP. */
    internal fun parseRadarResponse(json: String): List<RadarRecord> {
        val radares = mutableListOf<RadarRecord>()
        StringReader(json).use { reader ->
            procesarStreamRadares(reader, radares)
        }
        return radares
    }

    private fun procesarStreamRadares(reader: Reader, lista: MutableList<RadarRecord>) {
        RadarResponseParser(reader).parse { element ->
            val coordinates = radarCoordinatesOrNull(
                latitude = element.latitude,
                longitude = element.longitude,
                hasLatitude = element.hasLatitude,
                hasLongitude = element.hasLongitude
            )
            if (element.id != 0L && coordinates != null) {
                lista += RadarRecord(
                    id = buildStableId(element.type, element.id),
                    latitude = coordinates.first,
                    longitude = coordinates.second,
                    title = buildTitulo(element.maxspeed)
                )
            }
        }
    }

    private fun buildStableId(type: String, id: Long): Long = when (type) {
        "way" -> id + WAY_ID_OFFSET
        "relation" -> id + RELATION_ID_OFFSET
        else -> id
    }

    fun cancelar() = cancelar(preserveBackoff = false)

    override fun cancelar(preserveBackoff: Boolean) {
        val now = elapsedRealtimeMs()
        val request = synchronized(requestLock) {
            if (!preserveBackoff || siguienteIntentoPermitidoMs <= now) {
                siguienteIntentoPermitidoMs = 0L
            }
            solicitudActiva.also { solicitudActiva = null }
        }
        request?.call?.cancel()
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

        val converted = when {
            maxspeed.contains("mph",   ignoreCase = true) -> speed * 1.60934
            maxspeed.contains("knots", ignoreCase = true) -> speed * 1.852
            else                                          -> speed
        }
        if (!converted.isFinite() || converted !in 1.0..Int.MAX_VALUE.toDouble()) return "Radar"
        val kmh = converted.toInt()

        // FIX-C: concatenación directa — el compilador lo optimiza a un StringBuilder.
        return "Radar · " + kmh + " km/h"
    }
}

private data class ParsedRadarElement(
    val type: String,
    val id: Long,
    val latitude: Double,
    val longitude: Double,
    val hasLatitude: Boolean,
    val hasLongitude: Boolean,
    val maxspeed: String
)

/**
 * Streaming Overpass JSON parser shared by the HTTP response and JVM fixtures.
 * It buffers only the reader's small input window and one element at a time;
 * it never materializes the complete response tree.
 */
private class RadarResponseParser(reader: Reader) {
    private val input = JsonReader(reader)

    fun parse(emit: (ParsedRadarElement) -> Unit) {
        var elementsFound = false
        input.beginObject()
        while (input.hasNext()) {
            when (input.nextName()) {
                "elements" -> {
                    check(!elementsFound) { "Duplicate Overpass elements array" }
                    elementsFound = true
                    input.beginArray()
                    while (input.hasNext()) emit(parseElement())
                    input.endArray()
                }
                "remark", "error" -> check(readStringOrEmpty().isBlank()) {
                    "Overpass returned an incomplete response"
                }
                else -> input.skipValue()
            }
        }
        input.endObject()
        check(elementsFound) { "Missing Overpass elements array" }
        check(input.peek() == JsonToken.END_DOCUMENT) { "Unexpected content after Overpass response" }
    }

    private fun parseElement(): ParsedRadarElement {
        var type = "node"
        var id = 0L
        var latitude: Double? = null
        var longitude: Double? = null
        var maxspeed = ""
        input.beginObject()
        while (input.hasNext()) {
            when (input.nextName()) {
                "type" -> type = readStringOrEmpty()
                "id" -> id = input.nextLong()
                "lat" -> latitude = readDoubleOrNull()
                "lon" -> longitude = readDoubleOrNull()
                "center" -> parseCenter()?.let { (lat, lon) -> latitude = lat; longitude = lon }
                "tags" -> maxspeed = parseTags()
                else -> input.skipValue()
            }
        }
        input.endObject()
        return ParsedRadarElement(type, id, latitude ?: 0.0, longitude ?: 0.0,
            latitude != null, longitude != null, maxspeed)
    }

    private fun parseCenter(): Pair<Double, Double>? {
        var latitude: Double? = null
        var longitude: Double? = null
        input.beginObject()
        while (input.hasNext()) {
            when (input.nextName()) {
                "lat" -> latitude = readDoubleOrNull()
                "lon" -> longitude = readDoubleOrNull()
                else -> input.skipValue()
            }
        }
        input.endObject()
        return latitude?.let { lat -> longitude?.let { lon -> lat to lon } }
    }

    private fun parseTags(): String {
        var maxspeed = ""
        input.beginObject()
        while (input.hasNext()) {
            if (input.nextName() == "maxspeed") maxspeed = readStringOrEmpty() else input.skipValue()
        }
        input.endObject()
        return maxspeed
    }

    private fun readStringOrEmpty(): String = if (input.peek() == JsonToken.NULL) {
        input.nextNull(); ""
    } else {
        check(input.peek() == JsonToken.STRING) { "Expected JSON string" }
        input.nextString()
    }

    private fun readDoubleOrNull(): Double? = if (input.peek() == JsonToken.NULL) {
        input.nextNull(); null
    } else {
        check(input.peek() == JsonToken.NUMBER) { "Expected JSON number" }
        input.nextDouble()
    }
}
