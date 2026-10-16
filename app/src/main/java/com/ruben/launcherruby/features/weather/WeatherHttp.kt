package com.ruben.launcherruby.features.weather

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import java.io.IOException

/** Owns the response until parsing completes, including late callbacks after cancellation. */
internal suspend fun <T> Call.awaitWeatherResponse(parse: (Response) -> T): T =
    suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onFailure(call: Call, error: IOException) {
                if (continuation.isActive) continuation.resumeWith(Result.failure(error))
            }
            override fun onResponse(call: Call, response: Response) {
                if (!continuation.isActive) { response.close(); return }
                val result = runCatching { response.use(parse) }
                if (continuation.isActive) continuation.resumeWith(result)
            }
        })
    }
