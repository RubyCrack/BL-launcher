package com.ruben.launcherruby.core.diagnostics.performance

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CpuThreadSamplerTest {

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
    fun `stat malformado devuelve null`() {
        assertNull(CpuThreadSampler.parseStatCpuMs("garbage"))
        assertNull(CpuThreadSampler.parseStatCpuMs("123 (x) S 1 2"))
    }
}
