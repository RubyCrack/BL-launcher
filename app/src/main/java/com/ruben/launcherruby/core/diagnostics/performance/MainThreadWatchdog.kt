package com.ruben.launcherruby.core.diagnostics.performance

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.ruben.launcherruby.core.diagnostics.crash.AppErrorLog
import com.ruben.launcherruby.utils.McuState
import java.io.File
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

/**
 * Vigía del Main Thread (detector de ANR ligero).
 *
 * Un hilo daemon postea un "latido" trivial al Looper principal y comprueba si se procesó dentro de
 * [stallThresholdMs]. Si el Main Thread no responde en ese plazo, vuelca su stack trace a un archivo
 * `anr_*.txt` mediante [AppErrorLog] para verlo/exportarlo desde Ajustes.
 *
 * Espera la señal de encendido durante `ACC_OFF` y aplica una ventana de gracia tras
 * `ACC_ON` para no disparar falsos ANR ni I/O en eMMC durante transiciones STR.
 */
class MainThreadWatchdog internal constructor(
    context: Context,
    private val checkIntervalMs: Long,
    private val stallThresholdMs: Long,
    private val power: StateFlow<McuState>,
    private val accOnGraceMs: Long = ACC_ON_GRACE_MS,
    private val uptimeMs: () -> Long = SystemClock::uptimeMillis,
    private val sleepMs: (Long) -> Boolean = ::sleepInterruptedDefault,
    private val postBeat: ((Runnable) -> Unit)? = null,
    private val targetThread: Thread? = null,
    private val dumpDir: File? = null
) {
    private val appContext = context.applicationContext
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private val mainThread by lazy { Looper.getMainLooper().thread }

    private val tick = AtomicLong(0L)
    private val lastProcessedTick = AtomicLong(0L)

    private val watcher = Thread({ loop() }, "MainThreadWatchdog").apply { isDaemon = true }

    internal fun loop() {
        var readyRevision = power.value.takeIf { it.powerAwake }?.powerRevision
        while (!Thread.currentThread().isInterrupted) {
            val current = power.value
            if (!current.powerAwake) {
                readyRevision = null
                try {
                    runBlocking { power.first { it.powerAwake } }
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return
                }
                continue
            }
            val revision = current.powerRevision
            if (readyRevision != revision) {
                readyRevision = revision
                if (accOnGraceMs > 0L && sleepMs(accOnGraceMs)) return
            }
            if (!isAwakeIn(revision)) continue

            val expected = tick.incrementAndGet()
            val beat = Runnable { lastProcessedTick.updateAndGet { prev -> maxOf(prev, expected) } }
            if (postBeat != null) postBeat.invoke(beat) else mainHandler.post(beat)

            val deadline = uptimeMs() + stallThresholdMs
            var dumped = false
            // Espera hasta el umbral; si el Main procesa el latido antes, sale enseguida.
            while (lastProcessedTick.get() < expected && isAwakeIn(revision)) {
                if (!dumped && uptimeMs() >= deadline) {
                    dumpStall(expected)
                    dumped = true
                    // Ya volcado este episodio: espera a que el Main se recupere sin volver a volcar.
                }
                if (sleepMs(POLL_MS)) return
            }
            if (!isAwakeIn(revision)) continue

            if (sleepMs(checkIntervalMs)) return
        }
    }

    private fun isAwakeIn(revision: Long): Boolean =
        power.value.let { it.powerAwake && it.powerRevision == revision }

    private fun dumpStall(stalledTick: Long) {
        runCatching {
            val thread = targetThread ?: mainThread
            val stack = thread.stackTrace
            val dir = dumpDir ?: AppErrorLog.logDir(appContext)
            AppErrorLog.writeAnr(dir, stallThresholdMs, stalledTick, thread, stack)
        }
    }

    companion object {
        private const val POLL_MS = 200L
        private const val ACC_ON_GRACE_MS = 3_000L

        @Volatile
        private var instance: MainThreadWatchdog? = null

        private fun sleepInterruptedDefault(ms: Long): Boolean =
            try {
                Thread.sleep(ms)
                false
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                true
            }

        /**
         * Arranca el vigía una sola vez. [stallThresholdMs] por defecto a 5 s (igual que el umbral de
         * ANR de input de Android). [checkIntervalMs] es la cadencia del latido en condiciones normales.
         */
        @Synchronized
        fun install(
            context: Context,
            checkIntervalMs: Long = 2_000L,
            stallThresholdMs: Long = 5_000L,
            power: StateFlow<McuState>
        ) {
            if (instance != null) return
            instance = MainThreadWatchdog(
                context = context,
                checkIntervalMs = checkIntervalMs,
                stallThresholdMs = stallThresholdMs,
                power = power
            ).also {
                it.watcher.start()
            }
        }
    }
}
