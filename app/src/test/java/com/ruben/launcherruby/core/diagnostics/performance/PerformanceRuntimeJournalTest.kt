package com.ruben.launcherruby.core.diagnostics.performance

import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedWriter
import java.io.File
import java.io.IOException
import java.io.Writer

class PerformanceRuntimeJournalTest {
    @Test fun intervalsUseTheDisplayBudgetAndIncludeTheTailWithoutDoubleCounting() {
        val directory = kotlin.io.path.createTempDirectory("perf-interval").toFile()
        try {
            val journal = PerformanceRuntimeJournal.open(directory, "interval", 100L)
            val frames = PerformanceFrameDiagnostics(20_000_000L)
            frames.record("Home", "classic", 15, 20_000_000, 0, 7_000_000, -1)
            frames.record("Settings", "settings", 50, 21_000_000, 1, -1, 2_000_000)
            journal.appendSample(emptyList(), frames.totals(5000))
            journal.appendSample(emptyList(), frames.totals(10200))
            frames.record("Home", "classic", 10300, 50_000_000, 2, 14_000_000, 0)
            val snapshot = frames.finish()
            journal.finish(frames.totals(10450))

            val lines = journal.file.readLines().filter { "PERF_FRAMES" in it }
            assertEquals(3, lines.size)
            assertTrue(lines[0].contains("fromMs=0 frames=2 jank=1 jankPct=50.00 over33_3=0"))
            assertTrue(lines[0].contains("avgCommandIssueMs=7.00 avgSwapBuffersMs=2.00 missingReports=1"))
            assertTrue(lines[1].contains("frames=0 jank=0 jankPct=n/a"))
            assertTrue(lines[1].contains("avgCommandIssueMs=n/a avgSwapBuffersMs=n/a"))
            assertTrue(lines[2].contains("sampleMs=10450 PERF_FRAMES fromMs=10200 frames=1 jank=1"))
            assertTrue(lines[2].contains("over33_3=1 avgCommandIssueMs=14.00 avgSwapBuffersMs=0.00 missingReports=2"))
            assertEquals(2L, snapshot.total?.jankFrames)
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test fun interruptedJournalRemainsRecoverableAndCompleteJournalKeepsEverySample() {
        val directory = createTempDir(prefix = "perf-journal")
        try {
            val interrupted = PerformanceRuntimeJournal.open(directory, "interrupted", 100L)
            interrupted.appendSample(listOf("SAMPLE elapsedMs=0"), PerformanceFrameDiagnostics.Totals())
            // Simulates process death: no finish marker is written and the flushed file remains readable.
            assertTrue(interrupted.file.readText().contains("SESSION_INCOMPLETE"))
            assertFalse(interrupted.file.readText().contains("SESSION_COMPLETE"))
            interrupted.closeIncomplete()

            val complete = PerformanceRuntimeJournal.open(directory, "long_trip", 100L)
            repeat(241) {
                val ms = it * 5_000L
                complete.appendSample(listOf("SAMPLE elapsedMs=$ms"), PerformanceFrameDiagnostics.Totals(ms))
            }
            complete.finish(PerformanceFrameDiagnostics.Totals(1_200_000L))
            val lines = complete.file.readLines()
            assertTrue(lines.first().contains("SESSION_INCOMPLETE"))
            assertTrue(lines.last().contains("SESSION_COMPLETE"))
            assertTrue(lines.count { it.startsWith("SAMPLE") } == 241)
            assertEquals(241, lines.count { "PERF_FRAMES" in it })
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test fun writeFailureIsRecordedAndNeverWritesCompleteMarker() {
        val directory = createTempDir(prefix = "perf-journal-failure")
        try {
            val file = File(directory, "performance_failed.runtime")
            val constructor = PerformanceRuntimeJournal::class.java
                .getDeclaredConstructor(File::class.java, BufferedWriter::class.java)
                .apply { isAccessible = true }
            val journal = constructor.newInstance(file, BufferedWriter(object : Writer() {
                override fun write(cbuf: CharArray, off: Int, len: Int) = throw IOException("disk full")
                override fun flush() = Unit
                override fun close() = Unit
            })) as PerformanceRuntimeJournal
            journal.appendSample(listOf("SAMPLE elapsedMs=0"), PerformanceFrameDiagnostics.Totals())
            journal.finish(PerformanceFrameDiagnostics.Totals())
            assertEquals("IOException", journal.failure)
            assertFalse(file.exists() && file.readText().contains("SESSION_COMPLETE"))
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test fun retentionKeepsNewestGroupsAndProtectsInterruptedGroup() {
        val directory = createTempDir(prefix = "perf-retention")
        try {
            repeat(12) { index ->
                val id = "session_$index"
                File(directory, "performance_$id.runtime").writeText("runtime")
                File(directory, "performance_$id.txt").writeText("report")
                File(directory, "performance_$id.txt.verified").writeText("verified")
                val whenMs = 1_000L + index
                directory.listFiles()!!.filter { it.name.contains(id) }.forEach { it.setLastModified(whenMs) }
            }
            File(directory, "unrelated.txt").writeText("keep")
            File(directory, "performance_runtime_only.runtime").writeText("interrupted")
            File(directory, "performance_unverified.txt").writeText("failed export")
            File(directory, "performance_legacy.txt.verified").writeText("legacy")
            directory.listFiles()!!.filter { it.name.contains("runtime_only") || it.name.contains("unverified") || it.name.contains("legacy") }
                .forEach { it.setLastModified(1_100L) }
            PerformanceRuntimeRetention.prune(directory, setOf("session_0"), 10)
            assertTrue(File(directory, "performance_session_0.runtime").exists())
            assertFalse(File(directory, "performance_session_1.runtime").exists())
            assertTrue(File(directory, "performance_session_11.txt.verified").exists())
            assertTrue(File(directory, "unrelated.txt").exists())
            assertTrue(File(directory, "performance_runtime_only.runtime").exists())
            assertTrue(File(directory, "performance_unverified.txt").exists())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test fun retentionUsesOneSnapshotAndKeepsFilesWhenReportDeletionFails() {
        val directory = createTempDir(prefix = "perf-retention-snapshot")
        try {
            val oldReport = File(directory, "performance_old.txt").apply {
                writeText("report")
                setLastModified(1L)
            }
            val marker = File(directory, "performance_old.txt.verified").apply {
                writeText("verified")
                setLastModified(1L)
            }
            val journal = File(directory, "performance_old.runtime").apply {
                writeText("runtime")
                setLastModified(1L)
            }
            repeat(3) { index ->
                File(directory, "performance_new_$index.runtime").apply {
                    writeText("runtime")
                    setLastModified(2L + index)
                }
            }
            var listings = 0
            var metadataReads = 0
            val countedDirectory = object : File(directory.absolutePath) {
                override fun listFiles(): Array<File>? {
                    listings++
                    return super.listFiles()?.map { file ->
                        object : File(file.absolutePath) {
                            override fun lastModified(): Long {
                                metadataReads++
                                return super.lastModified()
                            }
                            override fun delete(): Boolean = if (this == oldReport) false else super.delete()
                        }
                    }?.toTypedArray()
                }
            }
            PerformanceRuntimeRetention.prune(countedDirectory, emptySet(), 1)
            assertEquals(1, listings)
            assertEquals(6, metadataReads)
            assertTrue(oldReport.exists())
            assertTrue(marker.exists())
            assertTrue(journal.exists())
            assertFalse(File(directory, "performance_new_0.runtime").exists())
            assertFalse(File(directory, "performance_new_1.runtime").exists())
            assertTrue(File(directory, "performance_new_2.runtime").exists())
        } finally {
            directory.deleteRecursively()
        }
    }
}
