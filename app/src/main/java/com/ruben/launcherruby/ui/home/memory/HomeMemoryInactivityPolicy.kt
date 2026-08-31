package com.ruben.launcherruby.ui.home.memory

internal object HomeMemoryInactivityPolicy {

    data class Option(val id: String, val label: String, val durationMs: Long)

    val options = listOf(
        Option("1m", "1 minuto (agresivo)", 60_000L),
        Option("5m", "5 minutos (recomendado)", 5L * 60_000L),
        Option("15m", "15 minutos", 15L * 60_000L),
        Option("30m", "30 minutos", 30L * 60_000L),
        Option("1h", "1 hora", 60L * 60_000L),
        Option("2h", "2 horas", 2L * 60L * 60_000L),
        Option("4h", "4 horas", 4L * 60L * 60_000L)
    )

    const val DEFAULT_ID = "5m"

    fun normalize(raw: String?): String =
        raw?.takeIf { id -> options.any { it.id == id } } ?: DEFAULT_ID

    fun durationMs(raw: String?): Long =
        options.first { it.id == normalize(raw) }.durationMs

    fun isStale(lastUsedEpochMs: Long?, nowEpochMs: Long, optionId: String?): Boolean =
        lastUsedEpochMs == null || nowEpochMs - lastUsedEpochMs >= durationMs(optionId)
}
