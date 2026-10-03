package com.ruben.launcherruby.core.diagnostics.recording

data class DiagnosticSessionContext(
    val id: String,
    val startedAtElapsedMs: Long,
    val mode: Mode
) {
    init {
        require(id.matches(Regex("[A-Za-z0-9_-]{1,80}")))
        require(startedAtElapsedMs >= 0L)
    }
    enum class Mode { CAN, PERFORMANCE, COMBINED }
    fun reportLine() = "diagnosticSessionId=$id startedAtElapsedMs=$startedAtElapsedMs mode=$mode " +
        "measurementIncludesCanLogging=${mode == Mode.COMBINED}"
}
