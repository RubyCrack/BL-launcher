package com.ruben.launcherruby.features.spotify.auth

import com.ruben.launcherruby.core.events.DispatcherProvider
import java.net.Socket
import java.net.URI
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class SpotifyLoopbackCallbackServerTest {
    @Test fun pendingConsentAndSlowDownloadLeaveARequestWorkerAvailable() = runBlocking {
        val downloadStarted = CountDownLatch(1)
        val releaseDownload = CountDownLatch(1)
        val requestStarted = CountDownLatch(1)
        val ready = CompletableDeferred<Unit>()
        val server = SpotifyLoopbackCallbackServer(SpotifyAuthSession(nowElapsedMs = { 1L }), port = 0)
        val download = launch(DispatcherProvider.network) {
            downloadStarted.countDown()
            check(releaseDownload.await(10, TimeUnit.SECONDS))
        }
        val consent = async { server.awaitCallback { ready.complete(Unit) } }
        try {
            assertTrue(downloadStarted.await(2, TimeUnit.SECONDS))
            withTimeout(2000) { ready.await() }
            launch(DispatcherProvider.network) { requestStarted.countDown() }
            assertTrue("Pending consent occupied the remaining request worker",
                requestStarted.await(2, TimeUnit.SECONDS))
        } finally {
            releaseDownload.countDown()
            consent.cancelAndJoin()
            download.cancelAndJoin()
        }
    }

    @Test fun cancellationClosesListeningSocket() = runBlocking {
        val ready = CompletableDeferred<Int>()
        val server = SpotifyLoopbackCallbackServer(SpotifyAuthSession(nowElapsedMs = { 1L }), port = 0)
        val job = launch { server.awaitCallback { ready.complete(server.boundPort) } }
        val port = withTimeout(2000) { ready.await() }
        job.cancelAndJoin()
        assertTrue(runCatching { Socket("127.0.0.1", port).close() }.isFailure)
    }
    @Test fun validCallbackCompletesAndInvalidDoesNotConsumeSession() = runBlocking {
        val session = SpotifyAuthSession(nowElapsedMs = { 1L })
        val req = session.prepare("RUBEN", 7)
        val state = URI(req.authorizationUrl).rawQuery.split('&').first { it.startsWith("state=") }
        val server = SpotifyLoopbackCallbackServer(session, port = 0)
        val ready = CompletableDeferred<Int>()
        val result = async { server.awaitCallback { ready.complete(server.boundPort) } }
        val port = withTimeout(2000) { ready.await() }
        withContext(Dispatchers.IO) {
            for (target in listOf("/favicon.ico", "/callback?state=wrong-private-state&code=private-rejected-code",
                "/callback?$state&code=fake&scope=playlist-read-private")) Socket("127.0.0.1", port).use {
                it.soTimeout = 2000
                it.getOutputStream().write("GET $target HTTP/1.1\r\nHost: 127.0.0.1:8888\r\n\r\n".toByteArray())
                val response = it.getInputStream().bufferedReader().readText()
                assertFalse(response.contains("code=fake"))
                assertFalse(response.contains("private-rejected-code"))
                assertFalse(response.contains("wrong-private-state"))
                assertFalse(response.contains(state))
                if (target.contains("wrong-private-state")) {
                    assertTrue(response.startsWith("HTTP/1.1 400"))
                    assertTrue(response.contains("otra solicitud de conexión"))
                } else if (target.contains("scope=")) {
                    assertTrue(response.startsWith("HTTP/1.1 200"))
                    assertTrue(response.contains("#121212"))
                    assertTrue(response.contains("id=\"seconds\">5</span>"))
                    assertTrue(response.contains("Date.now() + 5000"))
                    assertTrue(response.contains("window.location.assign(returnLink.href)"))
                    java.io.File("build/reports/spotify-return/accepted.html").apply {
                        requireNotNull(parentFile).mkdirs()
                        writeText(response.substringAfter("\r\n\r\n"))
                    }
                    assertTrue(response.contains("Volver a BlackBird Launcher"))
                    assertTrue(response.contains("component=com.ruben.launcherruby/.features.spotify.auth.SpotifyReturnActivity"))
                    assertTrue(response.contains("window.close()"))
                    assertTrue(response.contains("Content-Security-Policy:"))
                    assertFalse(response.contains("unsafe-inline"))
                }
            }
        }
        assertTrue(withTimeout(2000) { result.await() } is SpotifyCallbackResult.Accepted)
        assertTrue(runCatching { Socket("127.0.0.1", port).close() }.isFailure)
    }
    @Test fun deniedAndExpiredCallbacksNeverClaimAuthorizationWasReceived() = runBlocking {
        for (expired in listOf(false, true)) {
            var elapsed = 1L
            val session = SpotifyAuthSession(nowElapsedMs = { elapsed })
            val request = session.prepare("PAPA", 1)
            val state = URI(request.authorizationUrl).rawQuery.split('&').first { it.startsWith("state=") }
            if (expired) elapsed += 300_000
            val server = SpotifyLoopbackCallbackServer(session, port = 0)
            val ready = CompletableDeferred<Int>()
            val result = async { server.awaitCallback { ready.complete(server.boundPort) } }
            val port = withTimeout(2000) { ready.await() }
            val response = withContext(Dispatchers.IO) {
                Socket("127.0.0.1", port).use { socket ->
                    socket.soTimeout = 2000
                    socket.getOutputStream().write("GET /callback?$state&error=access_denied HTTP/1.1\r\nHost: 127.0.0.1:8888\r\n\r\n".toByteArray())
                    socket.getInputStream().readBytes().toString(Charsets.UTF_8)
                }
            }
            assertFalse(response.contains("Autorización recibida"))
            assertFalse(response.contains("id=\"countdown\""))
            assertFalse(response.contains("Date.now() + 5000"))
            assertTrue(response.contains(if (expired) "caducado" else "cancelada"))
            assertEquals(if (expired) SpotifyCallbackResult.Expired else SpotifyCallbackResult.Denied, withTimeout(2000) { result.await() })
        }
    }
    @Test fun occupiedPortAndDeadlineDoNotLeaveListener() = runBlocking {
        java.net.ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1")).use { occupied ->
            try {
                SpotifyLoopbackCallbackServer(SpotifyAuthSession(nowElapsedMs = { 1L }), port = occupied.localPort).awaitCallback {}
                fail("occupied port accepted")
            } catch (failure: SpotifyRequestException) { assertEquals(SpotifyFailure.PORT_IN_USE, failure.failure) }
        }
        val server = SpotifyLoopbackCallbackServer(SpotifyAuthSession(nowElapsedMs = { 1L }), port = 0, timeoutMs = 30)
        assertEquals(SpotifyCallbackResult.Expired, server.awaitCallback {})
        assertTrue(runCatching { Socket("127.0.0.1", server.boundPort).close() }.isFailure)
    }
    @Test fun abandonedBrowserConnectionDoesNotCancelConsent() = runBlocking {
        val session = SpotifyAuthSession(nowElapsedMs = { 1L })
        val request = session.prepare("PAPA", 1)
        val state = URI(request.authorizationUrl).rawQuery.split('&').first { it.startsWith("state=") }
        val server = SpotifyLoopbackCallbackServer(session, port = 0, clientTimeoutMs = 30)
        val ready = CompletableDeferred<Int>()
        val result = async { server.awaitCallback { ready.complete(server.boundPort) } }
        val port = withTimeout(2000) { ready.await() }
        withContext(Dispatchers.IO) {
            Socket("127.0.0.1", port).use { it.soTimeout = 2000; it.getInputStream().readBytes() }
            Socket("127.0.0.1", port).use {
                it.soTimeout = 2000
                it.getOutputStream().write("GET /callback?$state&code=x HTTP/1.1\r\nHost: 127.0.0.1:8888\r\n\r\n".toByteArray())
                it.getInputStream().readBytes()
            }
        }
        assertTrue(withTimeout(2000) { result.await() } is SpotifyCallbackResult.Accepted)
    }
    @Test fun aNewConsentCanImmediatelyReusePortAfterCallback() = runBlocking {
        var port = 0
        repeat(2) {
            val session = SpotifyAuthSession(nowElapsedMs = { 1L })
            val request = session.prepare("PAPA", 1)
            val state = URI(request.authorizationUrl).rawQuery.split('&').first { it.startsWith("state=") }
            val server = SpotifyLoopbackCallbackServer(session, port = port)
            val ready = CompletableDeferred<Int>()
            val result = async { server.awaitCallback { ready.complete(server.boundPort) } }
            port = withTimeout(2000) { ready.await() }
            withContext(Dispatchers.IO) {
                Socket("127.0.0.1", port).use { socket ->
                    socket.getOutputStream().write("GET /callback?$state&code=x HTTP/1.1\r\nHost: 127.0.0.1:8888\r\n\r\n".toByteArray())
                    socket.soTimeout = 2000
                    socket.getInputStream().readBytes()
                }
            }
            assertTrue(withTimeout(2000) { result.await() } is SpotifyCallbackResult.Accepted)
        }
    }

    @Test fun immediateRebindAfterCancellationReusesSamePort() = runBlocking {
        val firstReady = CompletableDeferred<Int>()
        val firstServer = SpotifyLoopbackCallbackServer(SpotifyAuthSession(nowElapsedMs = { 1L }), port = 0)
        val firstJob = launch { firstServer.awaitCallback { firstReady.complete(firstServer.boundPort) } }
        val port = withTimeout(2000) { firstReady.await() }
        firstJob.cancelAndJoin()

        val session = SpotifyAuthSession(nowElapsedMs = { 1L })
        val request = session.prepare("PAPA", 1)
        val state = URI(request.authorizationUrl).rawQuery.split('&').first { it.startsWith("state=") }
        val secondServer = SpotifyLoopbackCallbackServer(session, port = port)
        val secondReady = CompletableDeferred<Int>()
        val secondResult = async { secondServer.awaitCallback { secondReady.complete(secondServer.boundPort) } }
        assertEquals(port, withTimeout(2000) { secondReady.await() })
        withContext(Dispatchers.IO) {
            Socket("127.0.0.1", port).use { socket ->
                socket.soTimeout = 2000
                socket.getOutputStream().write("GET /callback?$state&code=x HTTP/1.1\r\nHost: 127.0.0.1:8888\r\n\r\n".toByteArray())
                socket.getInputStream().readBytes()
            }
        }
        assertTrue(withTimeout(2000) { secondResult.await() } is SpotifyCallbackResult.Accepted)
    }

    @Test fun externalCancellationPropagatesCancellationException() = runBlocking {
        val ready = CompletableDeferred<Int>()
        val server = SpotifyLoopbackCallbackServer(SpotifyAuthSession(nowElapsedMs = { 1L }), port = 0)
        val deferred = async { server.awaitCallback { ready.complete(server.boundPort) } }
        val port = withTimeout(2000) { ready.await() }
        deferred.cancel()
        try {
            deferred.await()
            fail("cancellation should propagate as CancellationException")
        } catch (_: CancellationException) {
        }
        assertTrue(runCatching { Socket("127.0.0.1", port).close() }.isFailure)
    }

    @Test fun fragmentedMultiWriteTcpHeadersAreAccepted() = runBlocking {
        val session = SpotifyAuthSession(nowElapsedMs = { 1L })
        val request = session.prepare("PAPA", 1)
        val state = URI(request.authorizationUrl).rawQuery.split('&').first { it.startsWith("state=") }
        val server = SpotifyLoopbackCallbackServer(session, port = 0)
        val ready = CompletableDeferred<Int>()
        val result = async { server.awaitCallback { ready.complete(server.boundPort) } }
        val port = withTimeout(2000) { ready.await() }
        withContext(Dispatchers.IO) {
            Socket("127.0.0.1", port).use { socket ->
                socket.soTimeout = 2000
                val raw = "GET /callback?$state&code=fragmented HTTP/1.1\r\nHost: 127.0.0.1:8888\r\n\r\n".toByteArray()
                val out = socket.getOutputStream()
                var offset = 0
                while (offset < raw.size) {
                    val chunk = minOf(5, raw.size - offset)
                    out.write(raw, offset, chunk)
                    out.flush()
                    offset += chunk
                }
                val response = socket.getInputStream().readBytes().toString(Charsets.UTF_8)
                assertTrue(response.startsWith("HTTP/1.1 200"))
            }
        }
        val accepted = withTimeout(2000) { result.await() } as SpotifyCallbackResult.Accepted
        assertEquals("fragmented", accepted.code)
    }

    @Test fun oversizedHeadersAndDuplicateHostHeadersAreRejectedWithoutConsumingSession() = runBlocking {
        val session = SpotifyAuthSession(nowElapsedMs = { 1L })
        val request = session.prepare("PAPA", 1)
        val state = URI(request.authorizationUrl).rawQuery.split('&').first { it.startsWith("state=") }
        val server = SpotifyLoopbackCallbackServer(session, port = 0)
        val ready = CompletableDeferred<Int>()
        val result = async { server.awaitCallback { ready.complete(server.boundPort) } }
        val port = withTimeout(2000) { ready.await() }
        withContext(Dispatchers.IO) {
            Socket("127.0.0.1", port).use { socket ->
                socket.soTimeout = 2000
                val oversized = "GET /callback?$state&code=bad HTTP/1.1\r\nHost: 127.0.0.1:8888\r\nX-Pad: ${"a".repeat(8200)}\r\n\r\n"
                socket.getOutputStream().write(oversized.toByteArray())
                val statusLine = try {
                    socket.getInputStream().bufferedReader().readLine()
                } catch (_: java.net.SocketException) {
                    "HTTP/1.1 400"
                }
                assertTrue(statusLine == null || statusLine.startsWith("HTTP/1.1 400"))
            }
            Socket("127.0.0.1", port).use { socket ->
                socket.soTimeout = 2000
                val duplicateHost = "GET /callback?$state&code=bad HTTP/1.1\r\nHost: 127.0.0.1:8888\r\nHost: 127.0.0.1:8888\r\n\r\n"
                socket.getOutputStream().write(duplicateHost.toByteArray())
                val response = socket.getInputStream().readBytes().toString(Charsets.UTF_8)
                assertTrue(response.startsWith("HTTP/1.1 400"))
            }
            Socket("127.0.0.1", port).use { socket ->
                socket.soTimeout = 2000
                socket.getOutputStream().write("GET /callback?$state&code=good HTTP/1.1\r\nHost: 127.0.0.1:8888\r\n\r\n".toByteArray())
                val response = socket.getInputStream().readBytes().toString(Charsets.UTF_8)
                assertTrue(response.startsWith("HTTP/1.1 200"))
            }
        }
        val accepted = withTimeout(2000) { result.await() } as SpotifyCallbackResult.Accepted
        assertEquals("good", accepted.code)
    }

    @Test fun closedBeforeBindReturnsExpiredInsteadOfPortInUse() = runBlocking {
        java.net.ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1")).use { occupied ->
            val server = SpotifyLoopbackCallbackServer(SpotifyAuthSession(nowElapsedMs = { 1L }), port = occupied.localPort)
            server.close()
            assertEquals(SpotifyCallbackResult.Expired, server.awaitCallback {})
        }
    }

    @Test fun sleepClockExpiryClosesListenerWithoutWaitingForMonotonicTimeout() = runBlocking {
        var elapsed = 1_000L
        val session = SpotifyAuthSession(nowElapsedMs = { elapsed })
        session.prepare("PAPA", 1)
        val ready = CompletableDeferred<Int>()
        val server = SpotifyLoopbackCallbackServer(session, port = 0, timeoutMs = 60_000L, acceptPollMs = 20)
        val result = async { server.awaitCallback { ready.complete(server.boundPort) } }
        val port = withTimeout(2_000) { ready.await() }
        elapsed += 300_000L
        assertEquals(SpotifyCallbackResult.Expired, withTimeout(2_000) { result.await() })
        assertTrue(runCatching { Socket("127.0.0.1", port).close() }.isFailure)
    }
}
