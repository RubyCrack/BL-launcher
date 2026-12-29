package com.ruben.launcherruby.core.diagnostics.crash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.LocalDateTime
import java.io.Reader
import java.io.StringReader

class LeakTraceStoreTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun ts(second: Int): LocalDateTime = LocalDateTime.of(2026, 7, 5, 16, 45, second)

    @Test
    fun `lee trazas grandes con buffer fijo y cuenta todo el contenido omitido`() {
        var remaining = 1_000_000
        val reader = object : Reader() {
            override fun read(buffer: CharArray, offset: Int, length: Int): Int {
                assertTrue(length <= DEFAULT_BUFFER_SIZE)
                if (remaining == 0) return -1
                val count = minOf(length, remaining)
                buffer.fill('é', offset, offset + count)
                remaining -= count
                return count
            }
            override fun close() = Unit
        }
        val text = reader.use { LeakTraceStore.readTraceText(it, 100) }

        assertEquals(0, remaining)
        assertEquals("é".repeat(100) + "\n… (truncado: 999900 caracteres omitidos)", text)
    }

    @Test
    fun `limite cero y texto Unicode conservan el conteo UTF16`() {
        assertEquals("", LeakTraceStore.readTraceText(StringReader(""), 0))
        assertEquals("\n… (truncado: 1 caracteres omitidos)", LeakTraceStore.readTraceText(StringReader("é"), 0))
        assertEquals("🙂\n… (truncado: 1 caracteres omitidos)", LeakTraceStore.readTraceText(StringReader("🙂é"), 2))
    }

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

    @Test
    fun `record conserva la nueva traza aunque el reloj retroceda a 2018`() {
        val dir = tmp.newFolder()
        repeat(LeakTraceStore.MAX_FILES) { i ->
            LeakTraceStore.record(dir, "leak 2026 $i", ts(i))
        }
        val coldBoot2018 = LocalDateTime.of(2018, 6, 3, 10, 0, 0)
        LeakTraceStore.record(dir, "leak 2018", coldBoot2018)

        val names = dir.listFiles()!!.map { it.name }
        assertEquals(LeakTraceStore.MAX_FILES, names.size)
        assertTrue(names.any { it.startsWith("leak_20180603_100000") })
    }
}
