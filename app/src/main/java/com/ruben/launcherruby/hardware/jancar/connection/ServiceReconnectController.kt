package com.ruben.launcherruby.hardware.jancar.connection

import android.os.Handler
import android.os.Looper

/** One pending reconnect, at most five attempts per outage; a successful connection resets it. */
internal class ServiceReconnectController(
    private val schedule: (Runnable, Long) -> Unit,
    private val cancel: (Runnable) -> Unit,
    private val reconnect: () -> Unit
) {
    private var enabled = true
    private var attempts = 0
    private var generation = 0L
    private var pending: Runnable? = null

    @Synchronized fun schedule() {
        if (!enabled || pending != null || attempts >= 5) return
        val delayMs = 1_000L shl attempts++
        val token = ++generation
        val task = Runnable {
            synchronized(this) {
                if (generation != token || pending == null) return@Runnable
                pending = null
            }
            reconnect()
        }
        pending = task
        schedule(task, delayMs)
    }

    @Synchronized fun connected() {
        ++generation
        pending?.let(cancel)
        pending = null
        attempts = 0
    }

    @Synchronized fun setEnabled(enabled: Boolean) {
        this.enabled = enabled
        if (!enabled) {
            ++generation
            pending?.let(cancel)
            pending = null
        }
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
    }
}
