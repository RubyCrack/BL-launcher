package com.ruben.launcherruby.core.diagnostics.recording

internal class DiagnosticEventCounter {
    private val counts = LinkedHashMap<String, Int>()

    @Synchronized
    fun record(event: String) {
        val name = event.substringBefore(' ').ifBlank { "UNKNOWN" }
        counts[name] = (counts[name] ?: 0) + 1
    }

    @Synchronized
    fun summary(limit: Int = 10): String = counts.entries
        .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
        .take(limit)
        .joinToString(",") { "${it.key}=${it.value}" }
        .ifBlank { "none" }

    @Synchronized
    fun reset() = counts.clear()
}
