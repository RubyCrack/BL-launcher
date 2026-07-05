package com.ruben.launcherruby.core.diagnostics.crash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.LocalDateTime

class LeakTraceStoreTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun ts(second: Int): LocalDateTime = LocalDateTime.of(2026, 7, 5, 16, 45, second)

    @Test
    fun `record escribe el analisis con nombre fechado`() {
        val dir = tmp.newFolder()
        LeakTraceStore.record(dir, "APPLICATION LEAKS (1)", ts(1))

        val files = dir.listFiles()!!
        assertEquals(1, files.size)
        assertTrue(files[0].name.startsWith("leak_20260705_164501"))
        assertEquals("APPLICATION LEAKS (1)", files[0].readText())
    }

    @Test
    fun `record poda dejando solo los mas recientes`() {
        val dir = tmp.newFolder()
        repeat(LeakTraceStore.MAX_FILES + 5) { i ->
            LeakTraceStore.record(dir, "leak $i", ts(i))
        }

        val names = dir.listFiles()!!.map { it.name }.sorted()
        assertEquals(LeakTraceStore.MAX_FILES, names.size)
        // Sobreviven los más nuevos: el más antiguo restante es el índice 5.
        assertTrue(names.first().startsWith("leak_20260705_164505"))
    }

    @Test
    fun `buildReportSection incluye los ultimos analisis primero`() {
        val dir = tmp.newFolder()
        LeakTraceStore.record(dir, "viejo", ts(1))
        LeakTraceStore.record(dir, "nuevo", ts(2))

        val report = LeakTraceStore.buildReportSection(dir, maxFiles = 2, maxCharsPerFile = 1000)
        assertTrue(report.contains("[leaks]"))
        assertTrue(report.indexOf("nuevo") < report.indexOf("viejo"))
    }

    @Test
    fun `buildReportSection trunca analisis largos`() {
        val dir = tmp.newFolder()
        LeakTraceStore.record(dir, "x".repeat(500), ts(1))

        val report = LeakTraceStore.buildReportSection(dir, maxFiles = 1, maxCharsPerFile = 100)
        assertTrue(report.contains("truncado"))
        assertFalse(report.contains("x".repeat(101)))
    }

    @Test
    fun `buildReportSection sin leaks lo dice explicitamente`() {
        val dir = tmp.newFolder()
        val report = LeakTraceStore.buildReportSection(dir, maxFiles = 3, maxCharsPerFile = 100)
        assertTrue(report.contains("sin leaks registrados"))
    }
}
