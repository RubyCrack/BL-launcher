package com.ruben.launcherruby.core.diagnostics.crash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class AppErrorLogTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun writeCrashAndAnrHandleSameMillisecondCollisionsAndPruneByFilename() {
        val dir = tmp.newFolder()
        val sameMs = 1_700_000_000_000L

        repeat(AppErrorLog.MAX_FILES_PER_KIND + 3) { index ->
            val file = AppErrorLog.writeCrash(
                dir,
                Thread.currentThread(),
                RuntimeException("boom $index"),
                nowMs = sameMs
            )
            assertNotNull(file)
            // Simulate broken RTC where older files have newer lastModified timestamps.
            file!!.setLastModified(sameMs + (20 - index) * 10_000L)
        }

        val crashFiles = dir.listFiles { f -> f.name.startsWith("crash_") }!!.map { it.name }.sorted()
        assertEquals(AppErrorLog.MAX_FILES_PER_KIND, crashFiles.size)
        assertEquals(AppErrorLog.MAX_FILES_PER_KIND, AppErrorLog.count(dir))
        // Suffixes _0003.._0012 survive; the initial unsuffixed and _0001.._0002 are pruned.
        assertTrue(crashFiles.first().endsWith("_0003.txt"))
        assertTrue(crashFiles.last().endsWith("_0012.txt"))
    }

    @Test
    fun failedWriteDoesNotPruneExistingLogs() {
        val dir = tmp.newFolder()
        repeat(AppErrorLog.MAX_FILES_PER_KIND) { index ->
            assertNotNull(
                AppErrorLog.writeAnr(
                    dir,
                    1800L,
                    index.toLong(),
                    Thread.currentThread(),
                    emptyArray(),
                    nowMs = 1_700_000_000_000L + index
                )
            )
        }
        val fileInsteadOfDir = tmp.newFile("not_a_dir")
        val failed = AppErrorLog.writeAnr(
            fileInsteadOfDir,
            1800L,
            99L,
            Thread.currentThread(),
            emptyArray()
        )
        assertEquals(null, failed)
        assertEquals(AppErrorLog.MAX_FILES_PER_KIND, AppErrorLog.count(dir))
    }

    @Test
    fun listOrdersNewestFirstAcrossCrashAndAnrAndReadExportAreBounded() {
        val dir = tmp.newFolder()
        val older = AppErrorLog.writeCrash(
            dir,
            Thread.currentThread(),
            IllegalStateException("A".repeat(200)),
            nowMs = 1_700_000_001_000L
        )!!
        val newer = AppErrorLog.writeAnr(
            dir,
            5000L,
            7L,
            Thread.currentThread(),
            arrayOf(StackTraceElement("Pkg", "fn", "File.kt", 42)),
            nowMs = 1_700_000_002_000L
        )!!

        val entries = AppErrorLog.list(dir)
        assertEquals(listOf(newer, older), entries.map { it.file })
        assertTrue(entries[0].title.startsWith("Bloqueo (ANR)"))
        assertTrue(entries[1].title.startsWith("Crash"))

        val boundedRead = AppErrorLog.read(entries[1], maxChars = 60)
        assertTrue(boundedRead.contains("truncado"))
        assertFalse(boundedRead.contains("A".repeat(100)))

        val export = AppErrorLog.buildExport(dir, maxCharsPerFile = 60, maxTotalChars = 1_000)
        assertTrue(export.contains("APP ERROR LOG EXPORT — 2 registro(s)"))
        assertTrue(export.contains("MAIN_THREAD_STALL"))
        assertTrue(export.contains("truncado"))

        assertEquals(2, AppErrorLog.clear(dir))
        assertEquals(0, AppErrorLog.count(dir))
    }
}
