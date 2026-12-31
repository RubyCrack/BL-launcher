package com.ruben.launcherruby.core.diagnostics.performance

import android.os.SystemClock
import android.os.Process
import android.system.Os
import android.system.OsConstants
import java.io.File

/** Per-session CPU deltas. Call off Main; percentages use one core as 100%. */
class CpuThreadSampler internal constructor(
    private val readCpuTimesMs: () -> Map<Int, Long>? = ::readThreadCpuMs,
    private val readProcessCpuMs: () -> Long? = { Process.getElapsedCpuTime().takeIf { it >= 0L } },
    private val nowMs: () -> Long = SystemClock::elapsedRealtime,
    private val nameForTid: (Int) -> String = ::threadName,
    private val readTemperatureC: () -> Int? = ::readMaxTempC
) {
    private var lastThreadCpuMs: Map<Int, Long> = emptyMap()
    private var lastSampleAtMs: Long? = null
    private val processCpuUsage = ProcessCpuUsagePolicy()

    fun sampleLine(temperatureC: Int? = readTemperatureC()): String {
        val now = nowMs()
        val current = readCpuTimesMs()
        val processCpuMs = readProcessCpuMs()
        val prefix = "PERF_CPU tempC=${temperatureC ?: "--"} cpuUnit=one_core"
        if (processCpuMs == null) {
            lastThreadCpuMs = emptyMap()
            lastSampleAtMs = null
            processCpuUsage.reset()
            return "$prefix unavailable=true"
        }
        val previousTime = lastSampleAtMs
        val line = if (previousTime == null || now <= previousTime) {
            processCpuUsage.sample(now, processCpuMs)
            "$prefix warming_up=true"
        } else {
            val wallDeltaMs = now - previousTime
            val deltas = current.orEmpty().mapNotNull { (tid, cpuMs) ->
                val prev = lastThreadCpuMs[tid] ?: return@mapNotNull null
                val delta = cpuMs - prev
                if (delta <= 0L) null else tid to delta
            }.sortedByDescending { it.second }
            val procPct = processCpuUsage.sample(now, processCpuMs)?.toInt()
            val top = deltas.take(5).joinToString(",") { (tid, delta) ->
                "${nameForTid(tid).replace(' ', '_').replace('=', '_')}:${delta * 100 / wallDeltaMs}"
            }
            if (procPct == null) "$prefix warming_up=true" else
                "$prefix procCpuPct=$procPct top=${top.ifEmpty { "--" }}"
        }
        lastThreadCpuMs = current.orEmpty()
        lastSampleAtMs = now
        return line
    }

    companion object {
        private val ticksPerSecond by lazy {
            runCatching { Os.sysconf(OsConstants._SC_CLK_TCK).takeIf { it > 0L } }.getOrNull() ?: 100L
        }

        private fun readThreadCpuMs(): Map<Int, Long>? =
            File("/proc/self/task").listFiles()?.mapNotNull { taskDir ->
                val tid = taskDir.name.toIntOrNull() ?: return@mapNotNull null
                val cpu = runCatching {
                    parseStatCpuMs(File(taskDir, "stat").readText(), ticksPerSecond)
                }.getOrNull() ?: return@mapNotNull null
                tid to cpu
            }?.toMap()?.takeIf { it.isNotEmpty() }

        /** utime+stime fields 14/15; names can contain spaces and parentheses. */
        internal fun parseStatJiffies(stat: String): Long? {
            val close = stat.lastIndexOf(')')
            if (close < 0) return null
            // Keep fields 14 and 15 separate and leave the unused tail as one token.
            val afterName = stat.substring(close + 1).trim().split(' ', limit = 14)
            val utime = afterName.getOrNull(11)?.toLongOrNull() ?: return null
            val stime = afterName.getOrNull(12)?.toLongOrNull() ?: return null
            return utime + stime
        }

        internal fun parseStatCpuMs(stat: String, clockTicksPerSecond: Long = 100L): Long? {
            if (clockTicksPerSecond <= 0L) return null
            return parseStatJiffies(stat)?.let { it * 1000L / clockTicksPerSecond }
        }

        private fun threadName(tid: Int): String =
            runCatching { File("/proc/self/task/$tid/comm").readText().trim() }.getOrDefault(tid.toString())

        private fun readMaxTempC(): Int? =
            File("/sys/class/thermal").listFiles { f -> f.name.startsWith("thermal_zone") }
                ?.mapNotNull { zone ->
                    runCatching { File(zone, "temp").readText().trim().toLong() }.getOrNull()
                }?.let(::maxTempC)
    }
}

/** Normalize each valid thermal zone before comparing kernels' mixed units. */
internal fun maxTempC(rawTemperatures: Iterable<Long>): Int? = rawTemperatures.mapNotNull { raw ->
    val degrees = if (raw > 1000) raw / 1000 else raw
    degrees.takeIf { it in 1L..149L }?.toInt()
}.maxOrNull()
