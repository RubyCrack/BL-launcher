package com.ruben.launcherruby.hardware.jancar.connection

import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** One pending reconnect with capped backoff. A successful connection resets the retry count. */
internal class ServiceReconnectController(
    private val schedule: (Runnable, Long) -> Unit,
    private val cancel: (Runnable) -> Unit,
    private val reconnect: () -> Unit,
    private val onScheduled: (delayMs: Long, reason: String?) -> Unit = { _, _ -> },
    private val keepRetryingWhileEnabled: Boolean = false
) {
    private var enabled = true
    private var attempts = 0
    private var generation = 0L
    private var pending: Runnable? = null

    @JvmOverloads
    @Synchronized fun schedule(reason: String? = null) {
        if (!enabled || pending != null || (attempts == 5 && !keepRetryingWhileEnabled)) return
        val delayMs = 1_000L shl attempts
        attempts = (attempts + 1).coerceAtMost(5)
        val token = ++generation
        val task = Runnable {
            synchronized(this) {
                if (generation != token || pending == null) return@Runnable
                pending = null
            }
            reconnect()
        }
        pending = task
        onScheduled(delayMs, reason)
        schedule(task, delayMs)
    }

    @Synchronized fun connected() {
        cancelPending()
        attempts = 0
    }

    @Synchronized fun cancelPending() {
        ++generation
        pending?.let(cancel)
        pending = null
    }

    @Synchronized fun setEnabled(enabled: Boolean) {
        this.enabled = enabled
        if (!enabled) cancelPending()
    }

    /** A foreground return may start another bounded burst after an outage. */
    @Synchronized fun retryIfExhausted() {
        if (!enabled || attempts < 5 || pending != null) return
        attempts = 0
        schedule()
    }

    companion object {
        fun onMainThread(reconnect: () -> Unit): ServiceReconnectController {
            val handler by lazy { Handler(Looper.getMainLooper()) }
            return ServiceReconnectController(
                schedule = { task, delay -> handler.postDelayed(task, delay) },
                cancel = { task -> handler.removeCallbacks(task) },
                reconnect = reconnect
            )
        }

        fun onScope(
            scope: CoroutineScope,
            keepRetryingWhileEnabled: Boolean = false,
            onScheduled: (delayMs: Long, reason: String?) -> Unit = { _, _ -> },
            reconnect: () -> Unit
        ): ServiceReconnectController {
            var job: Job? = null
            return ServiceReconnectController(
                schedule = { task, delayMs ->
                    job?.cancel()
                    job = scope.launch {
                        delay(delayMs)
                        task.run()
                    }
                },
                cancel = {
                    job?.cancel()
                    job = null
                },
                reconnect = reconnect,
                onScheduled = onScheduled,
                keepRetryingWhileEnabled = keepRetryingWhileEnabled
            )
        }
    }
}
