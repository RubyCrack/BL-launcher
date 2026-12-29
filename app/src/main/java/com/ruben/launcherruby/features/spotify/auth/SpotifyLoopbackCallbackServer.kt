package com.ruben.launcherruby.features.spotify.auth

import com.ruben.launcherruby.BuildConfig
import kotlinx.coroutines.*
import java.io.IOException
import java.net.BindException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException

/** Exists only while an explicit consent transaction is pending. */
internal class SpotifyLoopbackCallbackServer(
    private val session: SpotifyAuthSession,
    private val port: Int = 8888,
    private val timeoutMs: Long = 300_000,
    private val clientTimeoutMs: Int = 2000,
    private val callbackDispatcher: CoroutineDispatcher = CALLBACK_DISPATCHER,
    private val acceptPollMs: Int = 5_000
) {
    @Volatile private var listener: ServerSocket? = null
    @Volatile private var client: Socket? = null
    @Volatile private var closed = false
    @Volatile var boundPort: Int = -1
        private set

    suspend fun awaitCallback(onListening: () -> Unit): SpotifyCallbackResult =
        withTimeoutOrNull(timeoutMs) {
            coroutineScope {
                val closer = launch(start = CoroutineStart.UNDISPATCHED) {
                    try {
                        awaitCancellation()
                    } finally {
                        close()
                    }
                }
                try {
                    withContext(callbackDispatcher) {
                        try {
                            currentCoroutineContext().ensureActive()
                            val server = ServerSocket()
                            server.reuseAddress = true
                            listener = server
                            if (closed || !coroutineContext.isActive) {
                                server.close()
                                currentCoroutineContext().ensureActive()
                                return@withContext SpotifyCallbackResult.Expired
                            }
                            server.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), port), 16)
                            server.soTimeout = acceptPollMs.coerceAtLeast(1)
                            if (closed || !coroutineContext.isActive) {
                                server.close()
                                currentCoroutineContext().ensureActive()
                                return@withContext SpotifyCallbackResult.Expired
                            }
                            boundPort = server.localPort
                            onListening()
                            while (coroutineContext.isActive && !closed) {
                                val socket = try {
                                    server.accept()
                                } catch (_: SocketTimeoutException) {
                                    if (session.isExpired()) return@withContext SpotifyCallbackResult.Expired
                                    continue
                                }
                                client = socket
                                if (closed) { socket.close(); client = null; break }
                                var candidate: SpotifyCallbackResult = SpotifyCallbackResult.Invalid
                                try {
                                    socket.use {
                                        it.soTimeout = clientTimeoutMs
                                        val headers = readHeaders(it)
                                        val line = headers.firstOrNull()?.split(' ') ?: emptyList()
                                        val hosts = headers.drop(1).filter { h -> h.substringBefore(':').equals("Host", true) }
                                        val validHttp = line.size == 3 && line[0] == "GET" && line[2] in setOf("HTTP/1.1", "HTTP/1.0") && hosts.size == 1
                                        candidate = if (validHttp)
                                            session.consume(hosts.single().substringAfter(':').trim(), line[1]) else SpotifyCallbackResult.Invalid
                                        // Losing the browser response must not lose an already validated code.
                                        runCatching { respond(it, candidate,
                                            if (validHttp) session.lastRejection else null) }
                                    }
                                } catch (_: IOException) {
                                    // Preserve an already consumed result if socket.close() throws IOException.
                                }
                                client = null
                                if (candidate != SpotifyCallbackResult.Invalid) {
                                    close()
                                    return@withContext candidate
                                }
                            }
                            SpotifyCallbackResult.Expired
                        } catch (_: BindException) {
                            currentCoroutineContext().ensureActive()
                            if (closed) return@withContext SpotifyCallbackResult.Expired
                            throw SpotifyRequestException(SpotifyFailure.PORT_IN_USE)
                        } catch (_: Exception) {
                            currentCoroutineContext().ensureActive()
                            if (closed) SpotifyCallbackResult.Expired else throw SpotifyRequestException(SpotifyFailure.NETWORK)
                        } finally {
                            close()
                        }
                    }
                } finally {
                    closer.cancel()
                }
            }
        } ?: SpotifyCallbackResult.Expired

    private fun readHeaders(socket: Socket): List<String> {
        val input = socket.getInputStream()
        val buffer = ByteArray(8192)
        var length = 0
        val deadlineNs = System.nanoTime() + clientTimeoutMs.toLong().coerceAtLeast(1L) * 1_000_000L
        while (length < buffer.size) {
            val remainingMs = (deadlineNs - System.nanoTime()) / 1_000_000L
            if (remainingMs <= 0L) break
            socket.soTimeout = remainingMs.toInt().coerceAtLeast(1)
            val prevLength = length
            val read = input.read(buffer, length, buffer.size - length)
            if (read < 0) break
            length += read
            val endIndex = indexOfHeaderEnd(buffer, length, startFrom = maxOf(0, prevLength - 3))
            if (endIndex >= 0) {
                return buffer.copyOfRange(0, endIndex).toString(Charsets.US_ASCII)
                    .split("\r\n").filter { it.isNotEmpty() }
            }
        }
        return emptyList()
    }

    private fun indexOfHeaderEnd(bytes: ByteArray, length: Int, startFrom: Int): Int {
        for (i in startFrom..length - 4) {
            if (bytes[i] == '\r'.code.toByte() &&
                bytes[i + 1] == '\n'.code.toByte() &&
                bytes[i + 2] == '\r'.code.toByte() &&
                bytes[i + 3] == '\n'.code.toByte()
            ) {
                return i + 4
            }
        }
        return -1
    }

    private fun respond(socket: Socket, result: SpotifyCallbackResult, reason: SpotifyCallbackRejection?) {
        // Only fixed diagnostic text reaches the browser; never echo query values or headers.
        val message = when (result) {
            is SpotifyCallbackResult.Accepted -> "Autorización recibida. BlackBird está completando la conexión. Comprueba el resultado en Ajustes."
            SpotifyCallbackResult.Denied -> "Autorización cancelada. Tu cuenta no se ha vinculado."
            SpotifyCallbackResult.Expired -> "La autorización ha caducado. Vuelve a Ajustes para intentarlo de nuevo."
            SpotifyCallbackResult.Invalid -> "Solicitud no válida. ${reason?.message ?: "El formato de la petición no es válido."}"
        }
        val nonce = java.util.UUID.randomUUID().toString()
        val destination = "intent://spotify-return#Intent;scheme=launcherruby;package=${BuildConfig.APPLICATION_ID};component=${BuildConfig.APPLICATION_ID}/.features.spotify.auth.SpotifyReturnActivity;end"
        val countdown = if (result is SpotifyCallbackResult.Accepted)
            """<small id="countdown" role="status" aria-live="polite">Volviendo a Ajustes · Spotify en <span id="seconds">5</span> segundos…</small>""" else ""
        val autoReturn = if (result is SpotifyCallbackResult.Accepted) """
            var deadline = Date.now() + ${SpotifyConfig.RETURN_DELAY_MS};
            var seconds = document.getElementById('seconds');
            returnTimer = setInterval(function(){
                var remaining = Math.max(0, Math.ceil((deadline - Date.now()) / 1000));
                if(seconds.textContent !== String(remaining)) seconds.textContent = String(remaining);
                if(remaining === 0){
                    clearInterval(returnTimer);
                    document.getElementById('countdown').textContent = 'Abriendo Ajustes · Spotify…';
                    window.location.assign(returnLink.href);
                }
            },250);
        """.trimIndent() else ""
        val body = """
            <!doctype html><html lang="es"><head><meta charset="utf-8">
            <meta name="viewport" content="width=device-width,initial-scale=1"><title>BlackBird · Spotify</title>
            <style nonce="$nonce">
            *{box-sizing:border-box}body{margin:0;background:#121212;color:#fff;font:20px system-ui,sans-serif;
            min-height:100vh;display:flex;align-items:center;justify-content:center;padding:24px}
            main{max-width:600px;width:100%;text-align:center;background:#202020;border-radius:24px;padding:32px}
            svg{width:80px;height:64px;fill:#1ED760}h1{font-size:28px}p{line-height:1.5;color:#ddd}
            a{display:flex;min-height:64px;align-items:center;justify-content:center;background:#1ED760;
            color:#121212;border-radius:16px;padding:16px;text-decoration:none;font-weight:700}
            a:focus{outline:3px solid white;outline-offset:4px}small{display:block;margin-top:20px;color:#ccc}
            </style></head><body><main>
            <svg viewBox="0 0 100 80" role="img" aria-label="BlackBird"><path d="M5 10 46 30 77 12 95 28 77 29 68 48 45 61 23 76 32 51Z"/></svg>
            <h1>BlackBird · Spotify</h1><p>$message</p>
            <a id="return" href="$destination">Volver a BlackBird Launcher</a>
            $countdown
            <small>Si el navegador sigue abierto, pulsa el botón para volver.</small>
            <script nonce="$nonce">
            var returnLink = document.getElementById('return');
            var returnTimer;
            returnLink.addEventListener('click',function(){clearInterval(returnTimer);setTimeout(function(){window.close();},800);});
            $autoReturn
            </script></main></body></html>
        """.trimIndent().toByteArray(Charsets.UTF_8)
        socket.getOutputStream().write(("HTTP/1.1 ${if (result != SpotifyCallbackResult.Invalid) "200 OK" else "400 Bad Request"}\r\n" +
            "Content-Type: text/html; charset=utf-8\r\nCache-Control: no-store\r\nReferrer-Policy: no-referrer\r\n" +
            "Content-Security-Policy: default-src 'none'; style-src 'nonce-$nonce'; script-src 'nonce-$nonce'; base-uri 'none'; frame-ancestors 'none'\r\n" +
            "X-Content-Type-Options: nosniff\r\nConnection: close\r\nContent-Length: ${body.size}\r\n\r\n").toByteArray())
        socket.getOutputStream().write(body)
    }

    fun close() {
        closed = true
        val activeClient = client
        client = null
        runCatching { activeClient?.close() }
        runCatching { listener?.close() }
        session.cancel()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private companion object {
        // accept() can wait for minutes; keep the shared request workers available.
        val CALLBACK_DISPATCHER: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1)
    }
}
