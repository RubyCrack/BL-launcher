package com.ruben.launcherruby.ui.settings

import android.app.ActivityManager
import android.content.Context
import android.os.Debug
import android.os.SystemClock
import com.ruben.launcherruby.core.diagnostics.performance.ProcessCpuUsagePolicy
import com.ruben.launcherruby.core.diagnostics.performance.SectionStats
import java.io.File

internal data class RawSettingsResourceSample(
    val totalRamBytes: Long?,
    val availableRamBytes: Long?,
    val launcherPssKb: Long?,
    val javaHeapUsedBytes: Long?,
    val javaHeapMaxBytes: Long?,
    val elapsedMs: Long,
    val processCpuMs: Long?
)

internal fun interface SettingsResourceReader {
    fun read(): RawSettingsResourceSample
}

internal class SettingsResourceSampler(
    private val reader: SettingsResourceReader,
    private val cpuPolicy: ProcessCpuUsagePolicy = ProcessCpuUsagePolicy(),
    private val externalAppMemorySampler: SettingsExternalAppMemorySampler? = null
) {
    constructor(context: Context) : this(
        reader = AndroidSettingsResourceReader(context.applicationContext),
        externalAppMemorySampler = SettingsExternalAppMemorySampler(
            SettingsExternalAppMemoryReader(
                AndroidSettingsExternalAppMemoryBackend(context.applicationContext)
            )
        )
    )

    fun sample(frameStats: SectionStats?): SettingsResourceSnapshot {
        val raw = reader.read()
        val cpuPercent = raw.processCpuMs?.let { cpuMs ->
            cpuPolicy.sample(raw.elapsedMs, cpuMs)
        }
        return SettingsResourceSnapshot(
            totalRamBytes = raw.totalRamBytes?.takeIf { it >= 0L },
            availableRamBytes = raw.availableRamBytes?.takeIf { it >= 0L },
            launcherPssKb = raw.launcherPssKb?.takeIf { it >= 0L },
            javaHeapUsedBytes = raw.javaHeapUsedBytes?.takeIf { it >= 0L },
            javaHeapMaxBytes = raw.javaHeapMaxBytes?.takeIf { it > 0L },
            processCpuPercent = cpuPercent,
            frameStats = frameStats,
            externalApps = externalAppMemorySampler?.sample(raw.elapsedMs)
                ?: SettingsExternalAppMemorySnapshot(
                    status = SettingsExternalAppMemoryStatus.UNAVAILABLE,
                    apps = emptyList()
                )
        )
    }

    internal companion object {
        private const val CLOCK_TICK_MS = 10L
        private val WHITESPACE = Regex("\\s+")

        fun parseProcessCpuMs(stat: String, clockTickMs: Long = CLOCK_TICK_MS): Long? {
            if (clockTickMs <= 0L) return null
            val closeName = stat.lastIndexOf(')')
            if (closeName < 0 || closeName + 1 >= stat.length) return null
            val fields = stat.substring(closeName + 1).trim().split(WHITESPACE)
            val userTicks = fields.getOrNull(11)?.toLongOrNull() ?: return null
            val systemTicks = fields.getOrNull(12)?.toLongOrNull() ?: return null
            if (userTicks < 0L || systemTicks < 0L) return null
            return (userTicks + systemTicks) * clockTickMs
        }
    }
}

private class AndroidSettingsResourceReader(context: Context) : SettingsResourceReader {
    private val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager

    override fun read(): RawSettingsResourceSample {
        val systemMemory = runCatching {
            val manager = activityManager ?: return@runCatching null
            val info = ActivityManager.MemoryInfo()
            manager.getMemoryInfo(info)
            info.totalMem to info.availMem
        }.getOrNull()
        val pssKb = runCatching {
            val info = Debug.MemoryInfo()
            Debug.getMemoryInfo(info)
            info.totalPss.toLong()
        }.getOrNull()
        val runtime = Runtime.getRuntime()
        val heap = runCatching {
            (runtime.totalMemory() - runtime.freeMemory()) to runtime.maxMemory()
        }.getOrNull()
        val processCpuMs = runCatching {
            SettingsResourceSampler.parseProcessCpuMs(File("/proc/self/stat").readText())
        }.getOrNull()

        return RawSettingsResourceSample(
            totalRamBytes = systemMemory?.first,
            availableRamBytes = systemMemory?.second,
            launcherPssKb = pssKb,
            javaHeapUsedBytes = heap?.first,
            javaHeapMaxBytes = heap?.second,
            elapsedMs = SystemClock.elapsedRealtime(),
            processCpuMs = processCpuMs
        )
    }
}
