package com.ruben.launcherruby.features.maps.data

import android.util.Log
import android.os.SystemClock
import com.google.android.gms.maps.model.LatLng
import com.ruben.launcherruby.core.net.AndroidCertificateChainValidator
import com.ruben.launcherruby.core.net.ClockTolerantTrustManager
import com.ruben.launcherruby.core.time.ClockSanity
import com.ruben.launcherruby.features.maps.radar.RadarQuerySource
import com.ruben.launcherruby.features.maps.radar.RadarRecord
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.BufferedReader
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

internal fun buildRadarOverpassQuery(latitude: Double, longitude: Double): String {
    val latitudeText = latitude.toString()
    val longitudeText = longitude.toString()
    return String.format(
        RADAR_QUERY_TEMPLATE,
        latitudeText,
        longitudeText,
        latitudeText,
        longitudeText
    )
}

internal fun radarCoordinatesOrNull(
    latitude: Double,
    longitude: Double,
    hasLatitude: Boolean,
    hasLongitude: Boolean
): Pair<Double, Double>? =
    if (
        hasLatitude && hasLongitude &&
        latitude.isFinite() && longitude.isFinite() &&
        latitude in -90.0..90.0 && longitude in -180.0..180.0
    ) {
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


    data class RadarInfo(
        val id: Long,
        val posicion: LatLng,
        val titulo: String
    )

    companion object {
        private const val TIMEOUT_CONSULTA_MS = 30_000L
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
                if (finalizarSolicitud(activeRequest, error = true) && !call.isCanceled()) {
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
                        val radares = mutableListOf<RadarInfo>()
                        InputStreamReader(body.byteStream(), Charsets.UTF_8).use { reader ->
                            procesarStreamRadares(reader, radares)
                        }
                        if (finalizarSolicitud(activeRequest)) {
                            // En hilo OkHttp IO: el caller cambia a Main antes de tocar vistas.
                            onResultado(radares.map(::toRadarRecord))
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
        val radares = mutableListOf<RadarInfo>()
        StringReader(json).use { reader ->
            procesarStreamRadares(reader, radares)
        }
        return radares.map(::toRadarRecord)
    }

    private fun procesarStreamRadares(reader: Reader, lista: MutableList<RadarInfo>) {
        RadarResponseParser(reader).parse { element ->
            val coordinates = radarCoordinatesOrNull(
                latitude = element.latitude,
                longitude = element.longitude,
                hasLatitude = element.hasLatitude,
                hasLongitude = element.hasLongitude
            )
            if (element.id != 0L && coordinates != null) {
                lista += RadarInfo(
                    id = buildStableId(element.type, element.id),
                    posicion = LatLng(coordinates.first, coordinates.second),
                    titulo = buildTitulo(element.maxspeed)
                )
            }
        }
    }

    private fun toRadarRecord(radar: RadarInfo): RadarRecord = RadarRecord(
        id = radar.id,
        latitude = radar.posicion.latitude,
        longitude = radar.posicion.longitude,
        title = radar.titulo
    )

    private fun buildStableId(type: String, id: Long): Long = when (type) {
        "way" -> id + WAY_ID_OFFSET
        "relation" -> id + RELATION_ID_OFFSET
        else -> id
    }

    override fun cancelar() {
        val request = synchronized(requestLock) {
            siguienteIntentoPermitidoMs = 0L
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
    private val input = if (reader is BufferedReader) reader else BufferedReader(reader, 8 * 1024)
    private var current = input.read()

    fun parse(emit: (ParsedRadarElement) -> Unit) {
        parseRoot(emit)
        skipWhitespace()
        check(current == -1) { "Unexpected content after Overpass response" }
    }

    private fun parseRoot(emit: (ParsedRadarElement) -> Unit) {
        var elementsFound = false
        expect('{')
        check(!consume('}')) { "Missing Overpass elements array" }
        while (true) {
            when (readString()) {
                "elements" -> {
                    check(!elementsFound) { "Duplicate Overpass elements array" }
                    elementsFound = true
                    expect(':')
                    parseElements(emit)
                }
                "remark", "error" -> {
                    expect(':')
                    check(readStringOrEmpty().isBlank()) { "Overpass returned an incomplete response" }
                }
                else -> {
                    expect(':')
                    skipValue()
                }
            }
            if (consume('}')) break
            expect(',')
        }
        check(elementsFound) { "Missing Overpass elements array" }
    }

    private fun parseElements(emit: (ParsedRadarElement) -> Unit) {
        expect('[')
        if (consume(']')) return
        while (true) {
            emit(parseElement())
            if (consume(']')) return
            expect(',')
        }
    }

    private fun parseElement(): ParsedRadarElement {
        var type = "node"
        var id = 0L
        var latitude = 0.0
        var longitude = 0.0
        var hasLatitude = false
        var hasLongitude = false
        var maxspeed = ""

        expect('{')
        if (!consume('}')) {
            while (true) {
                when (readString()) {
                    "type" -> {
                        expect(':')
                        type = readStringOrEmpty()
                    }
                    "id" -> {
                        expect(':')
                        id = readLong()
                    }
                    "lat" -> {
                        expect(':')
                        readDoubleOrNull()?.let {
                            latitude = it
                            hasLatitude = true
                        }
                    }
                    "lon" -> {
                        expect(':')
                        readDoubleOrNull()?.let {
                            longitude = it
                            hasLongitude = true
                        }
                    }
                    "center" -> {
                        expect(':')
                        parseCenter()?.let { center ->
                            latitude = center.first
                            longitude = center.second
                            hasLatitude = true
                            hasLongitude = true
                        }
                    }
                    "tags" -> {
                        expect(':')
                        maxspeed = parseTags()
                    }
                    else -> {
                        expect(':')
                        skipValue()
                    }
                }
                if (consume('}')) break
                expect(',')
            }
        }

        return ParsedRadarElement(
            type = type,
            id = id,
            latitude = latitude,
            longitude = longitude,
            hasLatitude = hasLatitude,
            hasLongitude = hasLongitude,
            maxspeed = maxspeed
        )
    }

    private fun parseCenter(): Pair<Double, Double>? {
        var latitude: Double? = null
        var longitude: Double? = null
        expect('{')
        if (consume('}')) return null
        while (true) {
            when (readString()) {
                "lat" -> {
                    expect(':')
                    latitude = readDoubleOrNull()
                }
                "lon" -> {
                    expect(':')
                    longitude = readDoubleOrNull()
                }
                else -> {
                    expect(':')
                    skipValue()
                }
            }
            if (consume('}')) break
            expect(',')
        }
        return if (latitude != null && longitude != null) latitude!! to longitude!! else null
    }

    private fun parseTags(): String {
        var maxspeed = ""
        expect('{')
        if (consume('}')) return maxspeed
        while (true) {
            when (readString()) {
                "maxspeed" -> {
                    expect(':')
                    maxspeed = readStringOrEmpty()
                }
                else -> {
                    expect(':')
                    skipValue()
                }
            }
            if (consume('}')) break
            expect(',')
        }
        return maxspeed
    }

    private fun readStringOrEmpty(): String {
        skipWhitespace()
        return if (consumeLiteral("null")) "" else readString()
    }

    private fun readDoubleOrNull(): Double? {
        skipWhitespace()
        return if (consumeLiteral("null")) null else readNumberLiteral().toDouble()
    }

    private fun readLong(): Long = readNumberLiteral().toLong()

    private fun readNumberLiteral(): String {
        skipWhitespace()
        val result = StringBuilder()
        while (current >= 0 && current.toChar() in "-+0123456789.eE") {
            result.append(current.toChar())
            advance()
        }
        check(result.isNotEmpty()) { "Expected JSON number" }
        return result.toString()
    }

    private fun readString(): String {
        skipWhitespace()
        check(current == '"'.code) { "Expected JSON string" }
        advance()
        val result = StringBuilder()
        while (current >= 0) {
            when (val character = current.toChar()) {
                '"' -> {
                    advance()
                    return result.toString()
                }
                '\\' -> {
                    advance()
                    check(current >= 0) { "Unterminated JSON escape" }
                    when (val escaped = current.toChar()) {
                        '"', '\\', '/' -> result.append(escaped)
                        'b' -> result.append('\b')
                        'f' -> result.append('\u000C')
                        'n' -> result.append('\n')
                        'r' -> result.append('\r')
                        't' -> result.append('\t')
                        'u' -> {
                            advance()
                            val hex = buildString {
                                repeat(4) {
                                    check(current >= 0) { "Incomplete JSON unicode escape" }
                                    append(current.toChar())
                                    advance()
                                }
                            }
                            result.append(hex.toInt(16).toChar())
                            continue
                        }
                        else -> error("Unsupported JSON escape: $escaped")
                    }
                    advance()
                }
                else -> {
                    result.append(character)
                    advance()
                }
            }
        }
        error("Unterminated JSON string")
    }

    private fun skipValue() {
        skipWhitespace()
        when (current) {
            '{'.code -> skipObject()
            '['.code -> skipArray()
            '"'.code -> readString()
            't'.code -> consumeLiteral("true")
            'f'.code -> consumeLiteral("false")
            'n'.code -> consumeLiteral("null")
            else -> readNumberLiteral()
        }
    }

    private fun skipObject() {
        expect('{')
        if (consume('}')) return
        while (true) {
            readString()
            expect(':')
            skipValue()
            if (consume('}')) return
            expect(',')
        }
    }

    private fun skipArray() {
        expect('[')
        if (consume(']')) return
        while (true) {
            skipValue()
            if (consume(']')) return
            expect(',')
        }
    }

    private fun consumeLiteral(literal: String): Boolean {
        skipWhitespace()
        if (current != literal.firstOrNull()?.code) return false
        literal.forEach { expected ->
            check(current == expected.code) { "Invalid JSON literal" }
            advance()
        }
        return true
    }

    private fun expect(character: Char) {
        skipWhitespace()
        check(current == character.code) { "Expected '$character'" }
        advance()
    }

    private fun consume(character: Char): Boolean {
        skipWhitespace()
        if (current != character.code) return false
        advance()
        return true
    }

    private fun advance() {
        current = input.read()
    }

    private fun skipWhitespace() {
        while (current >= 0 && current.toChar().isWhitespace()) advance()
    }
}
