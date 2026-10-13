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
    @Test fun interruptedJournalRemainsRecoverableAndCompleteJournalKeepsEverySample() {
        val directory = createTempDir(prefix = "perf-journal")
        try {
            val interrupted = PerformanceRuntimeJournal.open(directory, "interrupted", 100L)
            interrupted.appendBatch(listOf("SAMPLE elapsedMs=0"))
            // Simulates process death: no finish marker is written and the flushed file remains readable.
            assertTrue(interrupted.file.readText().contains("SESSION_INCOMPLETE"))
            assertFalse(interrupted.file.readText().contains("SESSION_COMPLETE"))
            interrupted.closeIncomplete()

            val complete = PerformanceRuntimeJournal.open(directory, "long_trip", 100L)
            repeat(241) { complete.appendBatch(listOf("SAMPLE elapsedMs=${it * 5_000L}")) }
            complete.finish()
            val lines = complete.file.readLines()
            assertTrue(lines.first().contains("SESSION_INCOMPLETE"))
            assertTrue(lines.last().contains("SESSION_COMPLETE"))
            assertTrue(lines.count { it.startsWith("SAMPLE") } == 241)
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
            journal.appendBatch(listOf("SAMPLE elapsedMs=0"))
            journal.finish()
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
