package com.ruben.launcherruby.core.diagnostics.recording

import android.content.Context
import android.content.ContextWrapper
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class CanExportIsolationTest {
    @Test fun stalledExportCannotBlockCanWriterOrOverwriteTheNextSession() {
        val target = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        val dir = File(target.cacheDir, "can-export-${UUID.randomUUID()}").apply { mkdirs() }
        val context = object : ContextWrapper(target) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = dir
        }
        val writer = executor("executor")
        val exports = executor("exportExecutor")
        val blocked = CountDownLatch(1)
        val release = CountDownLatch(1)
        val firstStopped = CountDownLatch(1)
        val lastStopped = CountDownLatch(1)
        try {
            stopPrevious()
            val firstReady = CountDownLatch(1)
            assertTrue(CanBusDiagnosticLogger.startSession(context, silent = true, onStarted = { firstReady.countDown() }))
            assertTrue(firstReady.await(8, TimeUnit.SECONDS))
            val firstName = requireNotNull(CanBusDiagnosticLogger.state.value.fileName)
            val token = CanBusDiagnosticLogger.activeSessionToken
            exports.execute { blocked.countDown(); release.await(8, TimeUnit.SECONDS) }
            assertTrue(blocked.await(2, TimeUnit.SECONDS))
            val backup = CanBusDiagnosticLogger.javaClass.getDeclaredMethod("exportActiveSnapshot", Long::class.javaPrimitiveType, String::class.java)
                .apply { isAccessible = true }
            writer.submit { backup.invoke(CanBusDiagnosticLogger, token, "TEST_BACKUP") }.get(2, TimeUnit.SECONDS)
            repeat(100) { CanBusDiagnosticLogger.log("EXPORT_BLOCKED_MARKER index=$it") }
            CanBusDiagnosticLogger.flushNow()
            writer.submit {}.get(2, TimeUnit.SECONDS)
            val file = File(dir, "CanBusLogs/$firstName")
            assertEquals(100, file.readLines().count { it.contains("EXPORT_BLOCKED_MARKER") })
            writer.submit { backup.invoke(CanBusDiagnosticLogger, token, "DUPLICATE_BACKUP") }.get(2, TimeUnit.SECONDS)
            CanBusDiagnosticLogger.stopSession(silent = true, onExport = { firstStopped.countDown() })
            writer.submit {}.get(2, TimeUnit.SECONDS)
            assertEquals(1L, firstStopped.count)
            val firstLog = file.readText()
            assertFalse(firstLog.contains("DUPLICATE_BACKUP"))
            assertTrue(firstLog.contains("LOGGER_QUEUE admitted="))
            assertTrue(firstLog.contains("dropped=0"))

            val secondReady = CountDownLatch(1)
            assertTrue(CanBusDiagnosticLogger.startSession(context, silent = true, onStarted = { secondReady.countDown() }))
            assertTrue(secondReady.await(2, TimeUnit.SECONDS))
            val secondName = CanBusDiagnosticLogger.state.value.fileName
            assertNotEquals(firstName, secondName)
            release.countDown()
            assertTrue(firstStopped.await(8, TimeUnit.SECONDS))
            assertEquals(secondName, CanBusDiagnosticLogger.state.value.fileName)
            assertTrue(CanBusDiagnosticLogger.state.value.active)
            assertTrue(CanBusDiagnosticLogger.isAcceptingEvents)
            CanBusDiagnosticLogger.stopSession(silent = true, onExport = { lastStopped.countDown() })
            assertTrue(lastStopped.await(8, TimeUnit.SECONDS))
        } finally {
            release.countDown()
            stopPrevious()
            writer.submit {}.get(8, TimeUnit.SECONDS)
            exports.submit {}.get(8, TimeUnit.SECONDS)
            dir.deleteRecursively()
        }
    }

    private fun executor(name: String) = CanBusDiagnosticLogger.javaClass.getDeclaredField(name)
        .apply { isAccessible = true }.get(CanBusDiagnosticLogger) as ExecutorService

    private fun stopPrevious() {
        val stopped = CountDownLatch(1)
        CanBusDiagnosticLogger.stopSession(silent = true, onExport = { stopped.countDown() })
        assertTrue(stopped.await(8, TimeUnit.SECONDS))
        val deadline = SystemClock.elapsedRealtime() + 8_000L
        while (CanBusDiagnosticLogger.state.value.active && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(10)
        assertFalse(CanBusDiagnosticLogger.state.value.active)
    }
}
