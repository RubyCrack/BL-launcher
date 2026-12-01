package com.ruben.launcherruby.hardware.jancar.connection

import android.os.DeadObjectException
import android.os.IBinder
import android.os.Parcel
import com.ruben.launcherruby.core.events.DispatcherProvider
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.coroutines.ContinuationInterceptor
import kotlin.coroutines.resume

private val pingLock = Any()
private val pendingPings = mutableSetOf<IBinder>()
private val pingExecutor = ThreadPoolExecutor(6, 6, 30, TimeUnit.SECONDS, ArrayBlockingQueue(6)) {
    Thread(it, "OemBinderPing").apply { isDaemon = true }
}.apply { allowCoreThreadTimeOut(true) }

/** Bounded ping so a stalled OEM daemon cannot wedge wake recovery indefinitely. */
internal suspend fun IBinder.pingBinderBounded(timeoutMs: Long = 1_500L): Boolean {
    if (currentCoroutineContext()[ContinuationInterceptor] !== DispatcherProvider.io) {
        return withTimeoutOrNull(timeoutMs) {
            runCatching { isBinderAlive && pingBinder() }.getOrDefault(false)
        } == true
    }
    val binder = this
    return withTimeoutOrNull(timeoutMs) {
        suspendCancellableCoroutine { continuation ->
            if (!synchronized(pingLock) { pendingPings.add(binder) }) {
                continuation.resume(false)
                return@suspendCancellableCoroutine
            }
            try {
                pingExecutor.execute {
                    val alive = try {
                        runCatching { isBinderAlive && pingBinder() }.getOrDefault(false)
                    } finally {
                        synchronized(pingLock) { pendingPings.remove(binder) }
                    }
                    if (continuation.isActive) continuation.resume(alive)
                }
            } catch (_: RejectedExecutionException) {
                synchronized(pingLock) { pendingPings.remove(binder) }
                if (continuation.isActive) continuation.resume(false)
            }
        }
    } == true
}

/** Single-shot Binder transaction with guaranteed Parcel recycling and DeadObject isolation. */
internal inline fun <T> IBinder.transactParcel(
    descriptor: String,
    code: Int,
    onDeadObject: () -> Unit = {},
    onError: (Throwable) -> Unit = {},
    write: (Parcel) -> Unit = {},
    read: (Parcel) -> T
): T? {
    val data = Parcel.obtain()
    val reply = Parcel.obtain()
    return try {
        data.writeInterfaceToken(descriptor)
        write(data)
        if (!transact(code, data, reply, 0)) return null
        reply.readException()
        read(reply)
    } catch (error: DeadObjectException) {
        onError(error)
        onDeadObject()
        null
    } catch (error: Exception) {
        onError(error)
        null
    } finally {
        reply.recycle()
        data.recycle()
    }
}
