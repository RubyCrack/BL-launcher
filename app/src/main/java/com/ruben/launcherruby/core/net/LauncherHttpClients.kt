package com.ruben.launcherruby.core.net

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.ResponseBody
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream

/** Shared process-wide OkHttp dispatcher and connection pool derived via newBuilder(). */
internal object LauncherHttpClients {
    val base: OkHttpClient = OkHttpClient.Builder().build()
}

/** Owns the response until parsing completes, including late callbacks after cancellation. */
internal suspend fun <T> Call.awaitResponse(parse: (Response) -> T): T =
    suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) continuation.resumeWith(Result.failure(e))
            }
            override fun onResponse(call: Call, response: Response) {
                if (!continuation.isActive) { response.close(); return }
                val result = runCatching { response.use(parse) }
                if (continuation.isActive) continuation.resumeWith(result)
            }
        })
    }

internal fun ResponseBody.boundedInputStream(maxBytes: Long): InputStream {
    val declared = contentLength()
    if (declared > maxBytes) throw IOException("Respuesta HTTP supera $maxBytes bytes")
    return object : FilterInputStream(byteStream()) {
        private var readBytes = 0L
        private fun account(count: Int): Int {
            if (count > 0) {
                readBytes += count
                if (readBytes > maxBytes) throw IOException("Respuesta HTTP supera $maxBytes bytes")
            }
            return count
        }
        override fun read(): Int {
            val byte = super.read()
            if (byte >= 0) account(1)
            return byte
        }
        override fun read(b: ByteArray, off: Int, len: Int): Int = account(super.read(b, off, len))
    }
}
