package com.ruben.launcherruby.features.weather

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * El Geocoder de algunos equipos puede quedar bloqueado en Binder. Un solo hilo dedicado evita
 * que esa llamada consuma workers de Dispatchers.IO usados por red, preferencias o la interfaz.
 */
internal class WeatherBlockingCallExecutor(threadName: String) : AutoCloseable {
    private val executor = ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS, LinkedBlockingQueue()) { runnable ->
        Thread(runnable, threadName).apply { isDaemon = true }
    }

    suspend fun <T> run(timeoutMs: Long, block: () -> T): T? =
        withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine { continuation ->
                val future = executor.submit {
                    runCatching(block).fold(
                        onSuccess = { value ->
                            if (continuation.isActive) continuation.resume(value)
                        },
                        onFailure = { error ->
                            if (continuation.isActive) continuation.resumeWithException(error)
                        }
                    )
                }
                continuation.invokeOnCancellation {
                    future.cancel(true)
                    executor.purge()
                }
            }
        }

    override fun close() {
        executor.shutdownNow()
    }
}

internal object WeatherGeocoderDispatcher {
    private val executor = WeatherBlockingCallExecutor("WeatherGeocoder")

    suspend fun <T> run(timeoutMs: Long, block: () -> T): T? = executor.run(timeoutMs, block)
}
