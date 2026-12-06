package com.ruben.launcherruby.core.diagnostics.recording

import android.os.SystemClock
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

enum class DiagnosticSource(val label: String) {
    CAN("CAN"), OBD("OBD"), PERFORMANCE("Rendimiento")
}

data class DiagnosticSessionContext(
    val id: String,
    val startedAtElapsedMs: Long,
    val mode: Mode,
    val sources: Set<DiagnosticSource> = mode.defaultSources
) {
    init {
        require(id.matches(Regex("[A-Za-z0-9_-]{1,80}")))
        require(startedAtElapsedMs >= 0L)
        require(sources.isNotEmpty())
    }

    enum class Mode(val defaultSources: Set<DiagnosticSource>) {
        CAN(setOf(DiagnosticSource.CAN)),
        PERFORMANCE(setOf(DiagnosticSource.PERFORMANCE)),
        COMBINED(setOf(DiagnosticSource.CAN, DiagnosticSource.PERFORMANCE))
    }

    val includesCanAndPerformance: Boolean
        get() = DiagnosticSource.CAN in sources && DiagnosticSource.PERFORMANCE in sources

    fun reportLine() = "diagnosticSessionId=$id startedAtElapsedMs=$startedAtElapsedMs mode=$mode " +
        "measurementIncludesCanLogging=$includesCanAndPerformance sources=${sources.joinToString(",") { it.name }}"

    companion object {
        private val ID_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss", Locale.US)

        fun create(
            mode: Mode,
            sources: Set<DiagnosticSource> = mode.defaultSources,
            startedAtElapsedMs: Long = SystemClock.elapsedRealtime()
        ): DiagnosticSessionContext = DiagnosticSessionContext(
            id = "${LocalDateTime.now().format(ID_FORMAT)}_${UUID.randomUUID().toString().take(8)}",
            startedAtElapsedMs = startedAtElapsedMs,
            mode = mode,
            sources = sources
        )
    }
}
