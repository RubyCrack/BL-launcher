package com.ruben.launcherruby.features.maps.data

import android.app.Application
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import com.ruben.launcherruby.features.maps.GeoCoordinate
import com.ruben.launcherruby.features.maps.radar.RadarCanonicalizer
import com.ruben.launcherruby.features.maps.radar.RadarRelevancePolicy
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Timeout
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class RadarRepositoryPolicyTest {

    @Test fun invalidJsonInIgnoredFieldsCannotBeAcceptedAsAnEmptyZone() {
        for (literal in listOf("+1", "1e", "01")) {
            assertTrue(literal, runCatching {
                RadarRepository().parseRadarResponse("{\"ignored\":$literal,\"elements\":[]}")
            }.isFailure)
        }
    }

    @Test
    fun `runtime error fields reject empty and partial results in any root field order`() {
        val node = """{"type":"node","id":1,"lat":40.0,"lon":-3.0,"tags":{}}"""
        for (field in listOf("remark", "error")) {
            val error = """"$field":"runtime error: Query timed out""""
            for (elements in listOf("[]", "[$node]")) {
                for (json in listOf("{$error,\"elements\":$elements}", "{\"elements\":$elements,$error}")) {
                    val result = runCatching { RadarRepository().parseRadarResponse(json) }
                    assertTrue("Failed response must not replace cache: $json", result.isFailure)
                    assertNull(result.getOrNull())
                }
            }
        }
    }

    @Test
    fun `successful response with no cameras is still valid`() {
        assertTrue(RadarRepository().parseRadarResponse("""{"elements":[]}""").isEmpty())
    }

    @Test
    fun `responses without an elements array cannot replace cached cameras`() {
        for (json in listOf("{}", """{"version":0.6}""", """{"error":"Query failed"}""")) {
            val result = runCatching { RadarRepository().parseRadarResponse(json) }
            assertTrue("Missing elements must fail: $json", result.isFailure)
            assertNull(result.getOrNull())
        }
    }

    @Test
    fun `duplicate or non array elements reject the entire response`() {
        val node = """{"type":"node","id":1,"lat":40.0,"lon":-3.0,"tags":{}}"""
        for (json in listOf(
            """{"elements":[],"elements":[]}""",
            """{"elements":[$node],"elements":[]}""",
            """{"elements":null}""",
            """{"elements":{}}""",
        )) {
            val result = runCatching { RadarRepository().parseRadarResponse(json) }
            assertTrue("Ambiguous elements must fail: $json", result.isFailure)
            assertNull(result.getOrNull())
        }
    }

    @Test
    fun `Overpass query includes enforcement devices but never relation centers or approach nodes`() {
        val query = buildRadarOverpassQuery(40.4168, -3.7038)

        assertTrue(query.contains("node[\"highway\"=\"speed_camera\"]"))
        assertTrue(query.contains("around:10000,40.4168,-3.7038"))
        assertTrue(query.contains("out body"))
        assertFalse(query.contains("nwr"))
        assertTrue(query.contains("maxspeed|average_speed|traffic_signals"))
        assertTrue(query.contains("""node(r.controls:"device")(around:10000,40.4168,-3.7038)"""))
        assertFalse(query.contains("from"))
        assertFalse(query.contains("out center"))
        assertFalse(query.contains("out tags"))
    }

    @Test
    fun `A62 fixture survives parser canonicalization and selects both observed nodes`() {
        // Reduced Overpass-shaped fixture for the DGT A-62 km 233.35/233.6 pair.
        // Provenance and the synthetic-coordinate boundary are recorded in the JSON itself.
        val fixture = requireNotNull(javaClass.getResource("/radar/a62_speed_cameras.json"))
            .readText()

        val parsed = RadarRepository().parseRadarResponse(fixture)
        val records = RadarCanonicalizer().canonicalize(parsed)
        val policy = RadarRelevancePolicy()

        assertEquals(2, records.size)
        assertEquals(41.123456, records[0].latitude, 0.0)
        assertEquals(-5.123456, records[0].longitude, 0.0)
        assertEquals(41.123789, records[1].latitude, 0.0)
        assertEquals(-5.124321, records[1].longitude, 0.0)
        records.forEach { expected ->
            val selected = policy.select(
                origin = GeoCoordinate(expected.latitude, expected.longitude),
                bearingDegrees = null,
                speedKmh = 0f,
                records = records,
            )
            assertEquals(expected.id, selected?.record?.id)
        }
    }

    @Test
    fun `truncated response after a valid node returns no partial list`() {
        val truncated = """
            {"elements":[
              {"type":"node","id":1,"lat":40.0,"lon":-3.0,"tags":{}},
              {"type":"node","id":2,"lat":40.1
        """.trimIndent()

        val result = runCatching { RadarRepository().parseRadarResponse(truncated) }

        assertTrue(result.isFailure)
        assertNull(result.getOrNull())
    }

    @Test
    fun `radar coordinates require both latitude and longitude`() {
        assertNull(radarCoordinatesOrNull(40.0, -3.0, hasLatitude = true, hasLongitude = false))
        assertNull(radarCoordinatesOrNull(40.0, -3.0, hasLatitude = false, hasLongitude = true))
        assertTrue(
            radarCoordinatesOrNull(40.0, -3.0, hasLatitude = true, hasLongitude = true) != null
        )
    }

    @Test
    fun `radar coordinates reject non finite or out of range values`() {
        assertNull(radarCoordinatesOrNull(Double.NaN, -3.0, true, true))
        assertNull(radarCoordinatesOrNull(91.0, -3.0, true, true))
        assertNull(radarCoordinatesOrNull(40.0, -181.0, true, true))
    }

    @Test
    fun `cancelar preserves active rate limit cooldown and allows query after expiry`() {
        var nowMs = 1_000L
        lateinit var lastCallback: Callback
        lateinit var lastCall: Call
        val repository = RadarRepository(
            callFactory = Call.Factory { request ->
                object : Call {
                    private var canceled = false
                    private var executed = false
                    override fun request(): Request = request
                    override fun execute(): Response = error("Not used")
                    override fun enqueue(responseCallback: Callback) {
                        executed = true
                        lastCallback = responseCallback
                        lastCall = this
                    }
                    override fun cancel() { canceled = true }
                    override fun isCanceled(): Boolean = canceled
                    override fun isExecuted(): Boolean = executed
                    override fun timeout(): Timeout = Timeout.NONE
                    override fun clone(): Call = this
                }
            },
            elapsedRealtimeMs = { nowMs }
        )

        val errors = mutableListOf<String>()
        repository.consultar(40.0, -3.0, {}, { errors += it })
        lastCallback.onResponse(
            lastCall,
            Response.Builder()
                .request(lastCall.request())
                .protocol(Protocol.HTTP_1_1)
                .code(429)
                .message("Too Many Requests")
                .body("rate limited".toResponseBody())
                .build()
        )
        assertEquals(listOf("http_429"), errors)

        repository.cancelar(preserveBackoff = true)
        assertFalse(repository.puedeConsultar())
        nowMs += 59_999L
        assertFalse(repository.puedeConsultar())
        nowMs += 1L
        assertTrue(repository.puedeConsultar())

        repository.consultar(40.0, -3.0, {}, { errors += it })
        lastCallback.onResponse(
            lastCall,
            Response.Builder()
                .request(lastCall.request())
                .protocol(Protocol.HTTP_1_1)
                .code(429)
                .message("Too Many Requests")
                .body("rate limited".toResponseBody())
                .build()
        )
        assertFalse(repository.puedeConsultar())
        repository.cancelar()
        assertTrue(repository.puedeConsultar())
    }
}
