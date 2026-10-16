package com.ruben.launcherruby.features.maps.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Timeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

@RunWith(AndroidJUnit4::class)
class RadarRepositoryConcurrencyTest {
    private class Fixture(clock: (() -> Long)? = null) {
        var now = 1_000L
        val calls = mutableListOf<ControlledCall>()
        val errors = mutableListOf<String>()
        var results = 0
        val repository = RadarRepository(Call.Factory { request ->
            ControlledCall(request).also { calls.add(it) }
        }, clock ?: { now })
        fun start(onError: (String) -> Unit = { errors.add(it) }) {
            repository.consultar(40.0, -3.0, { results++ }, onError)
        }
    }

    @Test fun releasingTheRequestAndSettingBackoffAreOneTransition() {
        val enteringBackoff = CountDownLatch(1)
        val allowBackoff = CountDownLatch(1)
        val probeDone = CountDownLatch(1)
        val observedAvailable = AtomicBoolean(false)
        val workerFailed = AtomicBoolean(false)
        val fixture = Fixture {
            if (Thread.currentThread().name == "radar-failure") {
                enteringBackoff.countDown()
                check(allowBackoff.await(5, TimeUnit.SECONDS))
            }
            1_000L
        }
        fixture.start()
        val failure = thread(name = "radar-failure") {
            try { fixture.calls.single().fail() }
            catch (_: Throwable) { workerFailed.set(true) }
        }
        var probe: Thread? = null
        try {
            assertTrue(enteringBackoff.await(5, TimeUnit.SECONDS))
            probe = thread {
                observedAvailable.set(fixture.repository.puedeConsultar())
                probeDone.countDown()
            }
            // The old implementation exposes an available slot while the backoff clock is blocked.
            probeDone.await(200, TimeUnit.MILLISECONDS)
        } finally {
            allowBackoff.countDown()
            failure.join(5_000L)
            probe?.join(5_000L)
            fixture.repository.cancelar()
        }
        assertFalse(workerFailed.get())
        assertEquals(0L, probeDone.count)
        assertFalse("A competing query observed the slot before backoff was committed", observedAvailable.get())
    }

    @Test fun cancelledHttpAndParseErrorsCannotPublishOrReleaseTheirReplacement() {
        for ((code, body) in listOf(503 to "offline", 200 to "truncated JSON")) {
            val fixture = Fixture()
            fixture.start()
            val old = fixture.calls.single()
            fixture.repository.cancelar()
            fixture.start()
            old.respond(code, body)
            assertTrue(fixture.errors.isEmpty())
            assertFalse(fixture.repository.puedeConsultar())
            fixture.calls.last().respond()
            assertEquals(1, fixture.results)
            assertTrue(fixture.repository.puedeConsultar())
        }
    }

    @Test fun failuresBackOffAndSuccessResetsTheFailureCount() {
        val fixture = Fixture()
        fun failAndWait(code: Int, delay: Long) {
            fixture.start()
            fixture.calls.last().respond(code, "error")
            assertFalse(fixture.repository.puedeConsultar())
            fixture.now += delay - 1
            assertFalse(fixture.repository.puedeConsultar())
            fixture.now++
            assertTrue(fixture.repository.puedeConsultar())
        }
        failAndWait(503, 15_000L)
        failAndWait(503, 30_000L)
        fixture.start()
        fixture.calls.last().respond()
        assertEquals(1, fixture.results)
        failAndWait(429, 60_000L)
        assertEquals(listOf("http_503", "http_503", "http_429"), fixture.errors)
    }

    @Test fun timeoutCancelsItsCallAndLateCallbacksCannotChangeTheNextRequest() {
        val fixture = Fixture()
        fixture.start()
        val old = fixture.calls.single()
        fixture.now += 30_001L
        assertTrue(fixture.repository.liberarSiColgado())
        assertTrue(old.isCanceled())
        assertFalse(fixture.repository.puedeConsultar())
        fixture.now += 15_000L
        fixture.start()
        old.respond(503, "late failure")
        old.fail()
        assertTrue(fixture.errors.isEmpty())
        assertFalse(fixture.repository.puedeConsultar())
        fixture.calls.last().respond()
        assertTrue(fixture.repository.puedeConsultar())
        assertEquals(1, fixture.results)
    }

    @Test fun throwingErrorConsumerCannotKeepTheRequestSlotBusy() {
        val fixture = Fixture()
        fixture.start { throw IllegalStateException("consumer failed") }
        assertTrue(runCatching { fixture.calls.single().fail() }.isFailure)
        fixture.now += 15_000L
        assertTrue(fixture.repository.puedeConsultar())
    }

    @Test fun cancellationClearsBackoffAndObsoleteSuccessIsNotDelivered() {
        val fixture = Fixture()
        fixture.start()
        fixture.calls.last().respond(429, "rate limited")
        fixture.repository.cancelar()
        assertTrue(fixture.repository.puedeConsultar())
        fixture.start()
        val old = fixture.calls.last()
        fixture.repository.cancelar()
        fixture.start()
        old.respond()
        assertEquals(0, fixture.results)
        assertFalse(fixture.repository.puedeConsultar())
        fixture.calls.last().respond()
        assertEquals(1, fixture.results)
    }

    private class ControlledCall(private val request: Request) : Call {
        private lateinit var callback: Callback
        private var cancelled = false
        private var executed = false
        fun fail() = callback.onFailure(this, IOException("controlled failure"))
        fun respond(code: Int = 200, body: String = "{\"elements\":[]}") = callback.onResponse(this,
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code)
                .message("controlled").body(body.toResponseBody()).build())
        override fun request() = request
        override fun execute(): Response = error("No network in these tests")
        override fun enqueue(responseCallback: Callback) { executed = true; callback = responseCallback }
        override fun cancel() { cancelled = true }
        override fun isCanceled() = cancelled
        override fun isExecuted() = executed
        override fun timeout() = Timeout.NONE
        override fun clone(): Call = ControlledCall(request)
    }
}
