package com.ruben.launcherruby.core.diagnostics.performance

import android.os.SystemClock
import java.io.File

/**
 * Atribución de CPU y temperatura SIN adb (la radio no lo permite): muestrea los hilos
 * del PROPIO proceso vía /proc/self/task (siempre legible, incluso con hidepid) y las
 * zonas térmicas del SoC. Clave: el SDK de Google Maps renderiza EN nuestro proceso
 * (hilos androidmapsapi-*, GLThread), así que el top de hilos separa "es el mapa" de
 * "son los Canvas views" o "es el main thread" en el pico de 91°C (council 2026-07-06).
 *
 * Se emite como línea PERF_CPU junto al HEALTH_SUMMARY cada 60s en el log CAN.
 * Formato: PERF_CPU tempC=87 procCpuPct=42 top=androidmapsapi-TilePrep_1:31,RenderThread:12
 * (porcentajes de UN core; en un A55 quad, 100 = un core saturado).
 */
object CpuThreadSampler {

    private const val TOP_THREADS = 5
    private const val JIFFY_MS = 10L
    private var lastThreadCpuMs: Map<Int, Long> = emptyMap()
    private var lastSampleAtMs = 0L

    /** Línea PERF_CPU para el log. Llamar fuera del Main (executor del logger). */
    fun sampleLine(): String {
        val now = SystemClock.elapsedRealtime()
        val current = readThreadCpuMs()
        val wallDeltaMs = (now - lastSampleAtMs).coerceAtLeast(1L)
        val line = if (lastSampleAtMs == 0L) {
            "PERF_CPU tempC=${readMaxTempC() ?: "--"} warming_up=true"
        } else {
            val deltas = current.mapNotNull { (tid, cpuMs) ->
                val prev = lastThreadCpuMs[tid] ?: return@mapNotNull null
                val delta = cpuMs - prev
                if (delta <= 0L) null else tid to delta
            }.sortedByDescending { it.second }
            val procPct = deltas.sumOf { it.second } * 100 / wallDeltaMs
            val top = deltas.take(TOP_THREADS).joinToString(",") { (tid, delta) ->
                "${threadName(tid)}:${delta * 100 / wallDeltaMs}"
            }
            "PERF_CPU tempC=${readMaxTempC() ?: "--"} procCpuPct=$procPct top=${top.ifEmpty { "--" }}"
        }
        lastThreadCpuMs = current
        lastSampleAtMs = now
        return line
    }

    private fun readThreadCpuMs(): Map<Int, Long> =
        File("/proc/self/task").listFiles()
            ?.mapNotNull { taskDir ->
                val tid = taskDir.name.toIntOrNull() ?: return@mapNotNull null
                val cpu = runCatching { parseStatCpuMs(File(taskDir, "stat").readText()) }.getOrNull()
                    ?: return@mapNotNull null
                tid to cpu
            }?.toMap().orEmpty()

    /**
     * utime+stime (campos 14 y 15 de /proc/[tid]/stat) en ms. El nombre del hilo (campo 2)
     * va entre paréntesis y puede contener espacios: se parsea desde el ÚLTIMO ')'.
     */
    internal fun parseStatCpuMs(stat: String): Long? {
        val afterName = stat.substringAfterLast(')').trim().split(' ')
        // afterName[0] = state (campo 3) → utime es índice 11, stime 12.
        val utime = afterName.getOrNull(11)?.toLongOrNull() ?: return null
        val stime = afterName.getOrNull(12)?.toLongOrNull() ?: return null
        return (utime + stime) * JIFFY_MS
    }

    private fun threadName(tid: Int): String =
        runCatching { File("/proc/self/task/$tid/comm").readText().trim() }
            .getOrDefault(tid.toString())
            .replace(' ', '_').replace('=', '_')

    /** Máxima temperatura entre las zonas térmicas del SoC, en °C. Null si /sys no es legible. */
    private fun readMaxTempC(): Int? =
        File("/sys/class/thermal").listFiles { f -> f.name.startsWith("thermal_zone") }
            ?.mapNotNull { zone ->
                runCatching { File(zone, "temp").readText().trim().toLong() }.getOrNull()
            }
            ?.filter { it > 0 }
            ?.maxOrNull()
            // Los kernels reportan en milligrados (85000) o en grados (85).
            ?.let { raw -> if (raw > 1000) (raw / 1000).toInt() else raw.toInt() }
            ?.takeIf { it in 1..149 }
}
