package com.ruben.launcherruby.core.diagnostics.recording

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class CanLoggerAdmissionTimeTest {
    @Test fun queuedEventKeepsAdmissionTimeAndReportsQueueDelay() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        var started = false
        var released = false
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        try {
            var previousStopped = false
            CanBusDiagnosticLogger.stopSession(silent = true, onExport = { previousStopped = true })
            await { previousStopped || !CanBusDiagnosticLogger.state.value.active }
            assertTrue(CanBusDiagnosticLogger.startSession(context, silent = true))
            await { CanBusDiagnosticLogger.state.value.active }
            started = true
            val executor = CanBusDiagnosticLogger::class.java.getDeclaredField("executor").apply { isAccessible = true }
                .get(CanBusDiagnosticLogger) as ExecutorService
            executor.execute { entered.countDown(); release.await(5, TimeUnit.SECONDS) }
            assertTrue(entered.await(2, TimeUnit.SECONDS))
            val sessionStart = requireNotNull(CanBusDiagnosticLogger.activeRecordingContext).startedAtElapsedMs
            val marker = "ADMISSION_TIME_${SystemClock.elapsedRealtime()}"
            val before = SystemClock.elapsedRealtime()
            CanBusDiagnosticLogger.log(marker)
            val after = SystemClock.elapsedRealtime()
            SystemClock.sleep(250)
            release.countDown(); released = true
            var stopped = false
            CanBusDiagnosticLogger.stopSession(silent = true, onExport = { stopped = true })
            await { stopped && !CanBusDiagnosticLogger.state.value.active }
            val file = File(context.filesDir, "CanBusLogs/${CanBusDiagnosticLogger.state.value.fileName}")
            val line = file.readLines().last { it.endsWith(marker) }
            val elapsed = Regex("\\+(\\d+)ms").find(line)!!.groupValues[1].toLong()
            val delay = Regex("queueDelayMs=(\\d+)").find(line)!!.groupValues[1].toLong()
            assertTrue(
                "line=$line elapsed=$elapsed before=$before after=$after sessionStart=$sessionStart",
                elapsed in (before - sessionStart)..(after - sessionStart)
            )
            assertTrue("queue delay was $delay", delay >= 200L)
        } finally {
            if (!released) release.countDown()
            if (started && CanBusDiagnosticLogger.state.value.active) {
                CanBusDiagnosticLogger.stopSession(silent = true)
            }
        }
    }

    private fun await(condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 8_000L
        while (!condition() && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(20)
        assertTrue("Timed out", condition())
    }
}
