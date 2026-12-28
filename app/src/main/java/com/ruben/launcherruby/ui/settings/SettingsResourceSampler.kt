package com.ruben.launcherruby.ui.settings

import android.app.ActivityManager
import android.content.Context
import android.os.Debug
import android.os.SystemClock
import com.ruben.launcherruby.core.diagnostics.performance.ProcessCpuUsagePolicy
import com.ruben.launcherruby.core.diagnostics.performance.SectionStats
import java.io.File
import com.ruben.launcherruby.core.events.DispatcherProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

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
    suspend fun read(): RawSettingsResourceSample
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

    suspend fun sample(frameStats: SectionStats?): SettingsResourceSnapshot = withContext(DispatcherProvider.telemetry) {
        val raw = readSettingsResource { reader.read() }.getOrThrow()
        val cpuPercent = raw.processCpuMs?.let { cpuMs ->
            cpuPolicy.sample(raw.elapsedMs, cpuMs)
        }
        SettingsResourceSnapshot(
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
    private val clockTickMs: Long = runCatching {
        val ticksPerSecond = android.system.Os.sysconf(android.system.OsConstants._SC_CLK_TCK)
        if (ticksPerSecond > 0L) (1_000L / ticksPerSecond).coerceAtLeast(1L) else 10L
    }.getOrDefault(10L)

    override suspend fun read(): RawSettingsResourceSample {
        val systemMemory = readSettingsResource {
            val manager = activityManager ?: return@readSettingsResource null
            val info = ActivityManager.MemoryInfo()
            manager.getMemoryInfo(info)
            info.totalMem to info.availMem
        }.getOrNull()
        val pssKb = readSettingsResource {
            val info = Debug.MemoryInfo()
            Debug.getMemoryInfo(info)
            info.totalPss.toLong()
        }.getOrNull()
        val runtime = Runtime.getRuntime()
        val heap = readSettingsResource {
            (runtime.totalMemory() - runtime.freeMemory()) to runtime.maxMemory()
        }.getOrNull()
        val processCpuMs = readSettingsResource {
            SettingsResourceSampler.parseProcessCpuMs(File("/proc/self/stat").readText(), clockTickMs)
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

internal suspend inline fun <T> readSettingsResource(block: () -> T): Result<T> {
    val context = currentCoroutineContext()
    context.ensureActive()
    val result = runCatching(block).onFailure { if (it is CancellationException) throw it }
    context.ensureActive()
    return result
}
