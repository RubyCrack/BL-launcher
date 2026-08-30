package com.ruben.launcherruby.ui.settings

import java.text.NumberFormat
import java.util.Locale
import kotlin.math.roundToInt

internal object SettingsResourceFormatter {
    private const val KIB_PER_MIB = 1_024L
    private const val BYTES_PER_MIB = 1_024L * 1_024L
    private const val BYTES_PER_GIB = BYTES_PER_MIB * 1_024L

    fun format(snapshot: SettingsResourceSnapshot, locale: Locale): SettingsResourceText =
        SettingsResourceText(
            systemRam = formatSystemRam(snapshot, locale),
            launcherMemory = formatLauncherMemory(snapshot),
            launcherCpu = snapshot.processCpuPercent
                ?.takeIf(Double::isFinite)
                ?.let { "${it.roundToInt()} %" }
                ?: "CALENTANDO",
            renderLoad = formatRenderLoad(snapshot, locale)
        )

    private fun formatSystemRam(snapshot: SettingsResourceSnapshot, locale: Locale): String {
        val total = snapshot.totalRamBytes?.takeIf { it > 0L } ?: return "--"
        val available = snapshot.availableRamBytes?.takeIf { it >= 0L } ?: return "--"
        val used = (total - available).coerceAtLeast(0L)
        return "${decimal(used.toDouble() / BYTES_PER_GIB, locale)}/" +
            "${decimal(total.toDouble() / BYTES_PER_GIB, locale)} GB · " +
            "${available / BYTES_PER_MIB} MB libres"
    }

    private fun formatLauncherMemory(snapshot: SettingsResourceSnapshot): String {
        val pss = snapshot.launcherPssKb
            ?.takeIf { it >= 0L }
            ?.let { "${it / KIB_PER_MIB} MB" }
            ?: "--"
        val heapUsed = snapshot.javaHeapUsedBytes?.takeIf { it >= 0L }
        val heapMax = snapshot.javaHeapMaxBytes?.takeIf { it > 0L }
        val heap = if (heapUsed != null && heapMax != null) {
            "${heapUsed / BYTES_PER_MIB}/${heapMax / BYTES_PER_MIB} MB"
        } else {
            "--"
        }
        return "PSS $pss · heap $heap"
    }

    private fun formatRenderLoad(snapshot: SettingsResourceSnapshot, locale: Locale): String {
        val stats = snapshot.frameStats?.takeIf { it.frameCount > 0L } ?: return "SIN MUESTRAS"
        return "GPU~ ${decimal(stats.avgGpuMs, locale)} ms · ${stats.jankPercent.roundToInt()} % lento"
    }

    private fun decimal(value: Double, locale: Locale): String =
        NumberFormat.getNumberInstance(locale).apply {
            minimumFractionDigits = 1
            maximumFractionDigits = 1
            isGroupingUsed = false
        }.format(value)
}
