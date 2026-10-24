package com.ruben.launcherruby.features.spotify.auth

import kotlinx.coroutines.*
import java.net.BindException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Exists only while an explicit consent transaction is pending. */
internal class SpotifyLoopbackCallbackServer(
    private val session: SpotifyAuthSession,
    private val port: Int = 8888,
    private val timeoutMs: Long = 300_000,
    private val clientTimeoutMs: Int = 2000,
    private val callbackDispatcher: CoroutineDispatcher = CALLBACK_DISPATCHER
) {
    @Volatile private var listener: ServerSocket? = null
    @Volatile private var client: Socket? = null
    @Volatile private var closed = false
    @Volatile var boundPort: Int = -1
        private set

    suspend fun awaitCallback(onListening: () -> Unit): SpotifyCallbackResult =
        withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine { continuation ->
                continuation.invokeOnCancellation { close() }
                CoroutineScope(continuation.context).launch(callbackDispatcher) {
                    try {
                        if (!continuation.isActive) return@launch
                        val server = ServerSocket(port, 2, InetAddress.getByName("127.0.0.1"))
                        listener = server
                        if (closed || !continuation.isActive) { server.close(); return@launch }
                        boundPort = server.localPort
                        onListening()
                        while (continuation.isActive && !closed) {
                            val socket = server.accept()
                            client = socket
                            if (closed) { socket.close(); break }
                            val result = try { socket.use {
                                it.soTimeout = clientTimeoutMs
                                val headers = readHeaders(it)
                                val line = headers.firstOrNull()?.split(' ') ?: emptyList()
                                val hosts = headers.drop(1).filter { h -> h.substringBefore(':').equals("Host", true) }
                                val validHttp = line.size == 3 && line[0] == "GET" && line[2] in setOf("HTTP/1.1", "HTTP/1.0") && hosts.size == 1
                                val candidate = if (validHttp)
                                    session.consume(hosts.single().substringAfter(':').trim(), line[1]) else SpotifyCallbackResult.Invalid
                                // Losing the browser response must not lose an already validated code.
                                runCatching { respond(it, candidate != SpotifyCallbackResult.Invalid,
                                    if (validHttp) session.lastRejection else null) }
                                candidate
                            } } catch (_: IOException) { SpotifyCallbackResult.Invalid }
                            client = null
                            if (result != SpotifyCallbackResult.Invalid) {
                                close()
                                if (continuation.isActive) continuation.resume(result)
                                break
                            }
                        }
                    } catch (_: BindException) {
                        if (continuation.isActive) continuation.resumeWithException(SpotifyRequestException(SpotifyFailure.PORT_IN_USE))
                    } catch (_: Exception) {
                        if (continuation.isActive) continuation.resumeWithException(SpotifyRequestException(SpotifyFailure.NETWORK))
                    } finally { close() }
                }
            }
        } ?: SpotifyCallbackResult.Expired

    private fun readHeaders(socket: Socket): List<String> {
        val input = socket.getInputStream()
        val bytes = java.io.ByteArrayOutputStream(8192)
        var tail = 0
        while (bytes.size() < 8192) {
            val next = input.read()
            if (next < 0) break
            bytes.write(next)
            tail = (tail shl 8) or next
            if (tail == 0x0d0a0d0a) return bytes.toByteArray().toString(Charsets.US_ASCII)
                .split("\r\n").filter { it.isNotEmpty() }
        }
        return emptyList()
    }

    private fun respond(socket: Socket, accepted: Boolean, reason: SpotifyCallbackRejection?) {
        // Only fixed diagnostic text reaches the browser; never echo query values or headers.
        val message = if (accepted) "Autorización recibida. Vuelve a Ajustes para comprobar el resultado."
            else "Solicitud no válida. ${reason?.message ?: "El formato de la petición no es válido."}"
        val body = "<!doctype html><html lang=\"es\"><meta charset=\"utf-8\"><title>Spotify</title><body><p>$message</p></body></html>".toByteArray()
        socket.getOutputStream().write(("HTTP/1.1 ${if (accepted) "200 OK" else "400 Bad Request"}\r\n" +
            "Content-Type: text/html; charset=utf-8\r\nCache-Control: no-store\r\nReferrer-Policy: no-referrer\r\n" +
            "Content-Security-Policy: default-src 'none'\r\nConnection: close\r\nContent-Length: ${body.size}\r\n\r\n").toByteArray())
        socket.getOutputStream().write(body)
    }

    fun close() {
        closed = true
        runCatching { client?.close() }
        runCatching { listener?.close() }
        session.cancel()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private companion object {
        // accept() can wait for minutes; keep the shared request workers available.
        val CALLBACK_DISPATCHER: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1)
    }
}
