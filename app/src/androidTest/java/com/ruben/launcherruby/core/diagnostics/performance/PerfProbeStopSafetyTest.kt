package com.ruben.launcherruby.core.diagnostics.performance

import android.content.Context
import android.content.ContextWrapper
import android.Manifest
import android.os.SystemClock
import android.os.Environment
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.BufferedWriter
import java.io.File
import java.io.FileWriter
import java.io.IOException
import java.io.Writer
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class PerfProbeStopSafetyTest {
    @Test fun journalWriteFailureMakesExportUnsavedAndKeepsIncompleteJournal() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val root = testContext(instrumentation.targetContext)
        try {
            assertTrue(PerfProbe.start(root))
            val writeFailed = CountDownLatch(1)
            val journalFile = installFailingWriter(writeFailed)
            assertTrue("failing writer was not invoked", writeFailed.await(7, TimeUnit.SECONDS))
            var saved: Boolean? = null
            instrumentation.runOnMainSync { PerfProbe.stop(root) { saved = it } }
            await { saved != null }
            assertFalse(saved!!)
            assertTrue(journalFile.exists())
            assertFalse(journalFile.readText().contains("SESSION_COMPLETE"))
            val report = File(root.filesDir, "perf_logs").listFiles()!!.single { it.name.endsWith(".txt") }
            assertTrue(report.readText().contains("WARNING RUNTIME_JOURNAL_WRITE_FAILED"))
        } finally {
            if (PerfProbe.isActive) instrumentation.runOnMainSync { PerfProbe.stop(root) }
            root.filesDir.deleteRecursively()
        }
    }

    @Test fun releasedInFlightSampleFinishesJournalAndExports() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.uiAutomation.grantRuntimePermission(
            instrumentation.targetContext.packageName, Manifest.permission.READ_EXTERNAL_STORAGE
        )
        instrumentation.uiAutomation.executeShellCommand(
            "pm grant ${instrumentation.targetContext.packageName} ${Manifest.permission.WRITE_EXTERNAL_STORAGE}"
        ).close()
        val root = testContext(instrumentation.targetContext)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        try {
            assertTrue(PerfProbe.start(root))
            val journalFile = installWriter(root, entered, release)
            assertTrue(entered.await(7, TimeUnit.SECONDS))
            var saved: Boolean? = null
            instrumentation.runOnMainSync { PerfProbe.stop(root) { saved = it } }
            release.countDown()
            await { saved != null }
            assertTrue(saved!!)
            val report = File(root.filesDir, "perf_logs").listFiles()!!
                .single { it.name.endsWith(".txt") }
            val content = report.readText()
            val headers = listOf(
                "=== DEVICE ===", "=== ANIMATION ===", "=== STARTUP TIMELINE ===",
                "=== STARTUP MAP TRACE ===", "=== STARTUP / NAVIGATION (ms from first mark) ===",
                "=== RUNTIME SAMPLES (5s; heap KB; retained preview) ===",
                "=== RUNTIME CONTEXT / THERMAL WATCHDOG ===", "=== FULL RUNTIME JOURNAL ==="
            )
            val positions = headers.map { content.indexOf(it) }
            assertTrue("Missing report section", positions.all { it >= 0 })
            assertTrue("Report sections changed order", positions.zipWithNext().all { (left, right) -> left < right })
            assertTrue(content.contains("SESSION_COMPLETE"))
            assertTrue(content.lineSequence().count { it.startsWith("SAMPLE elapsedMs=") } >= 2)
            assertFalse(journalFile.exists())
            File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "BlackBird/CanBusLogs")
                .listFiles()?.filter { it.name == report.name }?.forEach { it.delete() }
        } finally {
            release.countDown()
            if (PerfProbe.isActive) instrumentation.runOnMainSync { PerfProbe.stop(root) }
            root.filesDir.deleteRecursively()
        }
    }

    @Test fun stalledSamplerReturnsFailureWithoutFinalizingItsJournal() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val root = testContext(instrumentation.targetContext)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        try {
            assertTrue(PerfProbe.start(root))
            val journalFile = installWriter(root, entered, release)
            assertTrue("next accepted sample did not enter writer", entered.await(7, TimeUnit.SECONDS))

            var saved: Boolean? = null
            val stopStarted = SystemClock.elapsedRealtime()
            instrumentation.runOnMainSync { PerfProbe.stop(root) { saved = it } }
            assertTrue("stop blocked Main", SystemClock.elapsedRealtime() - stopStarted < 250L)
            await { saved != null }
            assertFalse(saved!!)
            assertTrue("bounded stop exceeded", SystemClock.elapsedRealtime() - stopStarted < 7_500L)
            assertFalse(journalFile.readText().contains("SESSION_COMPLETE"))
            assertFalse("retiring sampler must reject another recording", PerfProbe.start(root))

            release.countDown()
            await("restart blocked: ${perfState()}") { PerfProbe.start(root) }
            var finalSaved: Boolean? = null
            instrumentation.runOnMainSync { PerfProbe.stop(root) { finalSaved = it } }
            await { finalSaved != null }
        } finally {
            release.countDown()
            if (PerfProbe.isActive) instrumentation.runOnMainSync { PerfProbe.stop(root) }
            root.filesDir.deleteRecursively()
        }
    }

    private fun testContext(target: Context) = object : ContextWrapper(target.applicationContext) {
        private val directory = File(super.getFilesDir(), "perf-stop-${UUID.randomUUID()}")
        override fun getApplicationContext(): Context = this
        override fun getFilesDir() = directory.apply { mkdirs() }
    }

    private fun installWriter(root: Context, entered: CountDownLatch, release: CountDownLatch): File {
        val sampling = awaitField("samplingSession")
        val journal = awaitNestedField(sampling, "journal")
        val journalFile = journal.javaClass.getDeclaredField("file").apply { isAccessible = true }.get(journal) as File
        await { journalFile.readText().contains("SAMPLE elapsedMs=") }
        val writerField = journal.javaClass.getDeclaredField("writer").apply { isAccessible = true }
        val swapped = CountDownLatch(1)
        val executor = PerfProbe::class.java.getDeclaredField("sampler").apply { isAccessible = true }
            .get(PerfProbe) as ExecutorService
        executor.execute {
            (writerField.get(journal) as BufferedWriter).close()
            writerField.set(journal, BufferedWriter(BlockingFileWriter(journalFile, entered, release)))
            swapped.countDown()
        }
        assertTrue("sampler did not install blocked writer", swapped.await(2, TimeUnit.SECONDS))
        return journalFile
    }

    private fun installFailingWriter(writeFailed: CountDownLatch): File {
        val sampling = awaitField("samplingSession")
        val journal = awaitNestedField(sampling, "journal")
        val journalFile = journal.javaClass.getDeclaredField("file").apply { isAccessible = true }.get(journal) as File
        await { journalFile.readText().contains("SAMPLE elapsedMs=") }
        val writerField = journal.javaClass.getDeclaredField("writer").apply { isAccessible = true }
        val swapped = CountDownLatch(1)
        val executor = PerfProbe::class.java.getDeclaredField("sampler").apply { isAccessible = true }
            .get(PerfProbe) as ExecutorService
        executor.execute {
            (writerField.get(journal) as BufferedWriter).close()
            writerField.set(journal, BufferedWriter(object : Writer() {
                override fun write(chars: CharArray, offset: Int, length: Int) {
                    writeFailed.countDown()
                    throw IOException("disk full")
                }
                override fun flush() = Unit
                override fun close() = Unit
            }))
            swapped.countDown()
        }
        assertTrue(swapped.await(2, TimeUnit.SECONDS))
        return journalFile
    }

    private fun awaitField(name: String): Any {
        var value: Any? = null
        await {
            value = PerfProbe::class.java.getDeclaredField(name).apply { isAccessible = true }.get(PerfProbe)
            value != null
        }
        return value!!
    }

    private fun awaitNestedField(target: Any, name: String): Any {
        var value: Any? = null
        await {
            value = target.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(target)
            value != null
        }
        return value!!
    }

    private fun perfState(): String {
        val retiring = PerfProbe::class.java.getDeclaredField("retiringSampler").apply { isAccessible = true }.get(PerfProbe)
        val terminated = retiring?.javaClass?.getDeclaredField("executor")?.let {
            it.isAccessible = true
            (it.get(retiring) as ExecutorService).isTerminated
        }
        return "active=${PerfProbe.isActive} exporting=${PerfProbe.isExporting} retiringTerminated=$terminated"
    }

    private fun await(message: String = "Timed out", condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 15_000L
        while (SystemClock.elapsedRealtime() < deadline) {
            if (condition()) return
            SystemClock.sleep(25)
        }
        assertTrue(message, condition())
    }

    private class BlockingFileWriter(
        private val file: File,
        private val entered: CountDownLatch,
        private val release: CountDownLatch
    ) : Writer() {
        override fun write(chars: CharArray, offset: Int, length: Int) {
            entered.countDown()
            val deadline = SystemClock.elapsedRealtime() + 15_000L
            while (release.count > 0 && SystemClock.elapsedRealtime() < deadline) {
                try {
                    release.await(100, TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) { /* emulate an interruption-resistant filesystem write */ }
            }
            check(release.count == 0L)
            FileWriter(file, true).use { it.write(chars, offset, length) }
        }
        override fun flush() = Unit
        override fun close() = Unit
    }
}
