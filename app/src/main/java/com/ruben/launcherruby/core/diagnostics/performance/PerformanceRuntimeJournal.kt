package com.ruben.launcherruby.core.diagnostics.performance

import java.io.BufferedWriter
import java.io.File

/** Flushed, append-only runtime samples. Called only by PerfProbe's sampler thread. */
internal class PerformanceRuntimeJournal private constructor(
    val file: File,
    private var writer: BufferedWriter?
) {
    @Volatile var failure: String? = null
        private set
    private var previous = PerformanceFrameDiagnostics.Totals()

    @Synchronized
    fun appendSample(lines: List<String>, frames: PerformanceFrameDiagnostics.Totals) {
        appendBatch(lines + PerformanceFrameReport.intervalLine(previous, frames))
        previous = frames
    }

    private fun appendBatch(lines: Iterable<String>) {
        val current = writer ?: return
        runCatching {
            lines.forEach(current::appendLine)
            current.flush()
        }.onFailure { error ->
            failure = error.javaClass.simpleName
            runCatching { current.close() }
            writer = null
        }
    }

    @Synchronized
    fun finish(frames: PerformanceFrameDiagnostics.Totals) {
        appendBatch(buildList {
            if (frames != previous) add(PerformanceFrameReport.intervalLine(previous, frames))
            add("SESSION_COMPLETE")
        })
        runCatching { writer?.close() }.onFailure { failure = it.javaClass.simpleName }
        writer = null
    }

    /** Closes an interrupted capture without turning its header into a complete session. */
    @Synchronized
    fun closeIncomplete() {
        runCatching { writer?.close() }.onFailure { failure = it.javaClass.simpleName }
        writer = null
    }

    companion object {
        fun open(directory: File, sessionId: String, startedAtMs: Long): PerformanceRuntimeJournal {
            check((directory.isDirectory || directory.mkdirs()) && directory.isDirectory) {
                "No se pudo crear el diario de rendimiento"
            }
            val file = File(directory, "performance_${sessionId}.runtime")
            val writer = file.bufferedWriter()
            return try {
                writer.appendLine("SESSION_INCOMPLETE session=$sessionId startedAtElapsedMs=$startedAtMs")
                writer.flush()
                PerformanceRuntimeJournal(file, writer).also {
                    PerformanceRuntimeRetention.prune(directory, setOf(sessionId), MAX_FILES)
                }
            } catch (error: Throwable) {
                runCatching { writer.close() }
                throw error
            }
        }

        private const val MAX_FILES = 10
    }
}
