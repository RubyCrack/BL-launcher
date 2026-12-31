package com.ruben.launcherruby.core.diagnostics.performance

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CpuThreadSamplerTest {

    @Test fun mixedThermalUnitsAreNormalizedBeforeChoosingMaximum() {
        assertEquals(85, maxTempC(listOf(85, 84_000)))
        assertEquals(91, maxTempC(listOf(85_000, 91)))
        assertEquals(84, maxTempC(listOf(150_000, 84_000, -1, 0)))
        assertNull(maxTempC(emptyList()))
        assertNull(maxTempC(listOf(-1, 0, Long.MAX_VALUE)))
    }

    @Test fun samplersHaveIndependentCpuBaselines() {
        var now = 1000L
        var cpu = mapOf(1 to 100L)
        var processCpu = 100L
        fun sampler() = CpuThreadSampler(
            readCpuTimesMs = { cpu }, readProcessCpuMs = { processCpu }, nowMs = { now }, nameForTid = { "main" }, readTemperatureC = { null }
        )
        val can = sampler()
        val perf = sampler()
        assertEquals(true, can.sampleLine().contains("warming_up=true"))
        now = 2000L; cpu = mapOf(1 to 200L); processCpu = 200L
        assertEquals(true, perf.sampleLine().contains("warming_up=true"))
        now = 3000L; cpu = mapOf(1 to 400L); processCpu = 400L
        assertEquals(true, can.sampleLine().contains("procCpuPct=15"))
        assertEquals(true, perf.sampleLine().contains("procCpuPct=20"))
    }

    @Test fun unavailableCpuResetsBaselineAndCounterRollbackOrMissingThreadIsIgnored() {
        var now = 1000L
        var cpu: Map<Int, Long>? = null
        var processCpu: Long? = null
        val sampler = CpuThreadSampler(
            readCpuTimesMs = { cpu }, readProcessCpuMs = { processCpu }, nowMs = { now }, nameForTid = { "thread_$it" }, readTemperatureC = { null }
        )
        assertEquals(true, sampler.sampleLine().contains("unavailable=true"))
        now = 2000L; cpu = mapOf(1 to 300L, 2 to 500L); processCpu = 800L
        assertEquals(true, sampler.sampleLine().contains("warming_up=true"))
        now = 3000L; cpu = mapOf(1 to 200L); processCpu = 900L
        assertEquals(true, sampler.sampleLine().contains("procCpuPct=10"))
        now = 4000L; cpu = mapOf(1 to 300L); processCpu = 1_000L
        assertEquals(true, sampler.sampleLine().contains("thread_1:10"))
    }

    @Test fun processCounterIncludesNewWorkersAndAllowsMoreThanOneCore() {
        var now = 1_000L
        var processCpu = 100L
        var threads = mapOf(1 to 100L)
        val sampler = CpuThreadSampler(
            readCpuTimesMs = { threads }, readProcessCpuMs = { processCpu }, nowMs = { now },
            nameForTid = { "thread_$it" }, readTemperatureC = { null }
        )
        sampler.sampleLine()
        now = 2_000L; processCpu = 1_600L; threads = mapOf(1 to 100L, 2 to 1_500L)
        assertEquals(true, sampler.sampleLine().contains("procCpuPct=150"))
    }

    // Línea real de /proc/[tid]/stat: campo 2 entre paréntesis, utime=campo 14, stime=campo 15.
    private fun statLine(name: String, utime: Long, stime: Long): String =
        "123 ($name) S 1 123 0 0 -1 4194624 500 0 0 0 $utime $stime 0 0 20 0 1 0 300 0 0"

    @Test
    fun `suma utime y stime en ms con jiffy de 10ms`() {
        assertEquals(48_380L, CpuThreadSampler.parseStatCpuMs(statLine("main", 4520, 318)))
    }

    @Test
    fun `soporta nombres de hilo con espacios y parentesis`() {
        // El nombre (campo 2) puede contener ') ' — el parseo debe anclar en el ÚLTIMO ')'.
        assertEquals(
            30L,
            CpuThreadSampler.parseStatCpuMs(statLine("tile (prep) 1", 2, 1))
        )
    }

    @Test
    fun `lee contadores con signo y admite campos posteriores opacos`() {
        val counters = "123 (tile ) worker) \t S 1 123 0 0 -1 4194624 500 0 0 0 -2 +5"
        assertEquals(3L, CpuThreadSampler.parseStatJiffies("$counters\n"))
        assertEquals(3L, CpuThreadSampler.parseStatJiffies("$counters 0  -20 \t unreadable\n"))
    }

    @Test
    fun `stat malformado devuelve null`() {
        assertNull(CpuThreadSampler.parseStatCpuMs("garbage"))
        assertNull(CpuThreadSampler.parseStatCpuMs("123 (x) S 1 2"))
        assertNull(CpuThreadSampler.parseStatJiffies("1 2 3 4 5 6 7 8 9 10 11 12 13 14"))
        assertNull(CpuThreadSampler.parseStatJiffies("123 (x) S 1 123 0 0 -1 4194624 500 0 0 0 2"))
        assertNull(CpuThreadSampler.parseStatJiffies("123 (x) S 1 123 0 0 -1 4194624 500 0 0 0 2 9223372036854775808 0"))
    }
}
