package com.ruben.launcherruby.core.diagnostics.performance

import com.ruben.launcherruby.core.diagnostics.crash.OfflineCrashReporter

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Vigía del Main Thread (detector de ANR ligero).
 *
 * Un hilo daemon postea un "latido" trivial al Looper principal y comprueba si se procesó dentro de
 * [stallThresholdMs]. Si el Main Thread no responde en ese plazo, vuelca su stack trace a un archivo
 * `anr_*.txt` (junto a los crash_ del [OfflineCrashReporter]) para verlo/exportarlo desde Ajustes.
 *
 * Por qué existe: los ANR NO son excepciones, así que el UncaughtExceptionHandler del crash reporter
 * nunca los captura. Sin esto, un congelado del Main Thread (mapa GE8300 + vistas custom saturando el
 * hilo en arranque) no deja rastro: el usuario solo ve el diálogo "La app no responde" que no puede
 * cerrar. Este vigía deja la traza exacta de QUÉ estaba bloqueando.
 *
 * Coste: un Runnable vacío posteado cada [checkIntervalMs] y un sleep en un hilo daemon aparte. El
 * volcado solo ocurre durante un stall real y se de-duplica (un único archivo por episodio hasta que
 * el hilo se recupera), así que no añade carga al Main Thread en uso normal.
 */
class MainThreadWatchdog private constructor(
    context: Context,
    private val checkIntervalMs: Long,
    private val stallThresholdMs: Long
) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val mainThread = Looper.getMainLooper().thread

    @Volatile private var tick = 0L
    @Volatile private var lastProcessedTick = 0L

    private val ticker = Runnable { lastProcessedTick = tick }

    private val watcher = Thread({ loop() }, "MainThreadWatchdog").apply { isDaemon = true }

    private fun loop() {
        while (!Thread.currentThread().isInterrupted) {
            val expected = ++tick
            mainHandler.post(ticker)

            val deadline = SystemClock.uptimeMillis() + stallThresholdMs
            var dumped = false
            // Espera hasta el umbral; si el Main procesa el latido antes, sale enseguida.
            while (lastProcessedTick < expected) {
                if (!dumped && SystemClock.uptimeMillis() >= deadline) {
                    dumpStall(expected)
                    dumped = true
                    // Ya volcado este episodio: espera a que el Main se recupere sin volver a volcar.
                }
                if (sleepInterrupted(POLL_MS)) return
            }

            if (sleepInterrupted(checkIntervalMs)) return
        }
    }

    private fun dumpStall(stalledTick: Long) {
        runCatching {
            val stall = mainThread.stackTrace
            val logDir = File(appContext.filesDir, CRASH_LOG_DIR).apply { if (!exists()) mkdirs() }
            pruneOldAnrLogs(logDir)
            val timestamp = SimpleDateFormat(FILE_DATE, Locale.US).format(Date())
            File(logDir, "anr_$timestamp.txt").writeText(buildReport(stalledTick, timestamp, stall))
        }
    }

    private fun buildReport(
        stalledTick: Long,
        timestamp: String,
        stack: Array<StackTraceElement>
    ): String = buildString {
        appendLine("Type: MAIN_THREAD_STALL${if (stallThresholdMs >= 5_000L) " (ANR)" else " (sub-ANR jank)"}")
        appendLine("Time: $timestamp")
        appendLine("StallThresholdMs: $stallThresholdMs")
        appendLine("Tick: $stalledTick")
        appendLine("Thread: ${mainThread.name} state=${mainThread.state}")
        appendLine()
        appendLine("Main thread stack at stall:")
        stack.forEach { appendLine("\tat $it") }
    }

    private fun pruneOldAnrLogs(logDir: File) {
        val logs = logDir.listFiles { file -> file.isFile && file.name.startsWith("anr_") }
            ?.sortedByDescending { it.lastModified() } ?: return
        logs.drop(MAX_ANR_FILES - 1).forEach { runCatching { it.delete() } }
    }

    private fun sleepInterrupted(ms: Long): Boolean =
        try {
            Thread.sleep(ms)
            false
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            true
        }

    companion object {
        private const val CRASH_LOG_DIR = "CrashLogs"
        private const val MAX_ANR_FILES = 10
        private const val POLL_MS = 200L
        private const val FILE_DATE = "yyyy-MM-dd_HH-mm-ss"

        @Volatile private var instance: MainThreadWatchdog? = null

        /**
         * Arranca el vigía una sola vez. [stallThresholdMs] por defecto a 5 s (igual que el umbral de
         * ANR de input de Android). [checkIntervalMs] es la cadencia del latido en condiciones normales.
         */
        fun install(context: Context, checkIntervalMs: Long = 2_000L, stallThresholdMs: Long = 5_000L) {
            if (instance != null) return
            instance = MainThreadWatchdog(context, checkIntervalMs, stallThresholdMs).also {
                it.watcher.start()
            }
        }
    }
}
