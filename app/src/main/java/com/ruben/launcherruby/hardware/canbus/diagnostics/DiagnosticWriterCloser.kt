package com.ruben.launcherruby.hardware.canbus.diagnostics

/** Flushes and closes a writer, attempting close even when flush fails. */
internal object DiagnosticWriterCloser {
    fun <T> close(
        writer: T?,
        flush: (T) -> Unit,
        close: (T) -> Unit,
        reportFailure: (Throwable) -> Unit
    ): Boolean {
        if (writer == null) return true

        var failure: Throwable? = null
        runCatching { flush(writer) }
            .onFailure { error -> failure = error }
        runCatching { close(writer) }
            .onFailure { error -> failure?.addSuppressed(error) ?: run { failure = error } }
        failure?.let(reportFailure)
        return failure == null
    }
}
