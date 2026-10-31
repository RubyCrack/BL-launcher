package com.ruben.launcherruby.features.maps.data

import android.app.Application
import io.mockk.*
import kotlinx.coroutines.test.runTest
import okhttp3.*
import okhttp3.Call
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.InterruptedIOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class RadarRepositoryHardeningTest {
    @Test fun invalidCoordinatesNeverReachHttpOrOccupyTheRequestSlot() = runTest {
        val f = Fixture()
        for ((lat, lon) in listOf(Double.NaN to 0.0, 91.0 to 0.0, 0.0 to Double.POSITIVE_INFINITY, 0.0 to -181.0)) {
            f.repository.consultar(lat, lon, { fail("Invalid query delivered a result") }, f.errors::add)
        }
        verify(exactly = 0) { f.factory.newCall(any()) }
        assertEquals(List(4) { "invalid_coordinates" }, f.errors)
        assertTrue(f.repository.puedeConsultar())
    }

    @Test fun timeoutBackoffAndCancellationRejectLateResults() = runTest {
        val f = Fixture()
        f.start()
        val old = f.calls.single()
        every { old.isCanceled() } returns true // OkHttp marks a total call timeout as canceled.
        f.callbacks.single().onFailure(old, InterruptedIOException("timeout"))
        assertFalse(f.repository.puedeConsultar())
        f.now += 15_000L
        f.start()
        f.repository.cancelar()
        verify(exactly = 1) { f.calls.last().cancel() }
        f.callbacks.last().onFailure(f.calls.last(), java.io.IOException("Canceled"))
        f.respond(0, "{\"elements\":[]}".toResponseBody())
        f.respond(1, "{\"elements\":[]}".toResponseBody())
        assertEquals(0, f.results)
        assertEquals(listOf("network_InterruptedIOException"), f.errors)
        assertTrue(f.repository.puedeConsultar())
    }

    @Test fun oversizedChunkedPayloadFailsWithoutPublishingAnEmptyZone() = runTest {
        val f = Fixture()
        val source = Buffer().writeUtf8("{\"ignored\":\"").writeUtf8("x".repeat(4 * 1024 * 1024))
            .writeUtf8("\",\"elements\":[]}")
        val body = object : ResponseBody() {
            override fun contentType(): MediaType? = null
            override fun contentLength() = -1L
            override fun source() = source
        }
        f.start()
        f.respond(0, body)
        assertEquals(0, f.results)
        assertEquals(1, f.errors.size)
        assertTrue(f.errors.single().startsWith("parse_"))
        assertFalse(f.repository.puedeConsultar())
    }

    @Test fun nativeParserSkipsDeepUnknownValuesWithoutRecursiveStackGrowth() = runTest {
        val nested = "[".repeat(2000) + "0" + "]".repeat(2000)
        assertTrue(RadarRepository().parseRadarResponse("{\"ignored\":$nested,\"elements\":[]}").isEmpty())
    }

    private class Fixture {
        val factory = mockk<Call.Factory>()
        var now = 1000L
        val calls = mutableListOf<Call>()
        val requests = mutableListOf<Request>()
        val callbacks = mutableListOf<Callback>()
        val errors = mutableListOf<String>()
        var results = 0
        init {
            every { factory.newCall(any()) } answers {
                requests += firstArg<Request>()
                mockk<Call>(relaxed = true).also { call ->
                    calls += call
                    every { call.enqueue(any()) } answers { callbacks += firstArg<Callback>(); Unit }
                }
            }
        }
        val repository = RadarRepository(factory) { now }
        fun start() = repository.consultar(40.0, -3.0, { results++ }, { errors += it })
        fun respond(index: Int, body: ResponseBody) = callbacks[index].onResponse(calls[index],
            Response.Builder().request(requests[index]).protocol(Protocol.HTTP_1_1)
                .code(200).message("fixture").body(body).build())
    }
}
