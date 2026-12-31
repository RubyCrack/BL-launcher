package com.ruben.launcherruby.core.diagnostics.recording

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.os.Looper
import com.ruben.launcherruby.core.diagnostics.performance.PerfProbe
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.hardware.obd.C4FapReading
import com.ruben.launcherruby.hardware.obd.C4FapResult
import com.ruben.launcherruby.hardware.obd.ObdDashboardTelemetry
import com.ruben.launcherruby.hardware.obd.ObdDiagnosticRecording
import com.ruben.launcherruby.utils.JancarMcuEventMonitor
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class DiagnosticRecordingTransitionsHardeningTest {

    @Test
    fun obdWriterKeepsHeaderAndEveryAttemptAdmittedBeforeStop() {
        val app = RuntimeEnvironment.getApplication()
        val opening = CountDownLatch(1)
        val allowOpen = CountDownLatch(1)
        val context = object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this

            override fun getFilesDir(): File {
                opening.countDown()
                check(allowOpen.await(5, TimeUnit.SECONDS)) { "Test did not release the OBD writer" }
                return app.filesDir
            }
        }
        val adapter = "CLASSIC|00:00:00:00:00:00"
        val prefs = app.getSharedPreferences(Prefs.FILE, 0)
        prefs.edit().putBoolean(Prefs.Key.OBD_ENABLED, true)
            .putString(Prefs.Key.OBD_DASHBOARD_ADAPTER, adapter).commit()
        val fap = ObdDashboardTelemetry.live(context).fap
        val revision = JancarMcuEventMonitor.state.value.powerRevision
        val reading = C4FapReading(false, 108, 674, 1.186, 0, 96, 7_160)
        val session = DiagnosticSessionContext.create(DiagnosticSessionContext.Mode.COMBINED, setOf(DiagnosticSource.OBD))
        val stopped = CountDownLatch(1)
        try {
            assertTrue(fap.publish(adapter, revision, C4FapResult.Success(reading)))
            assertTrue(ObdDiagnosticRecording.start(context, session, ready = {}, failed = {}))
            assertTrue("OBD writer did not reach file open", opening.await(5, TimeUnit.SECONDS))
            repeat(256) { ObdDiagnosticRecording.log(session.id, "OBD_PID queued=$it") }
            assertTrue(fap.publish(adapter, revision, C4FapResult.TimedOut))
            assertTrue(fap.publish(adapter, revision, C4FapResult.TimedOut))
        } finally {
            ObdDiagnosticRecording.stop(context, session.id) { stopped.countDown() }
            allowOpen.countDown()
            val deadline = System.currentTimeMillis() + 5_000L
            while (stopped.count > 0 && System.currentTimeMillis() < deadline) {
                shadowOf(Looper.getMainLooper()).idle()
                stopped.await(25, TimeUnit.MILLISECONDS)
            }
            assertEquals("OBD recorder did not stop", 0L, stopped.count)
        }
        assertTrue(fap.publish(adapter, revision, C4FapResult.Unavailable))

        val lines = File(app.filesDir, "CanBusLogs/obd_${session.id}.txt").readLines()
        val snapshots = lines.filter { it.startsWith("OBD_FAP_SNAPSHOT ") }
        assertEquals(3, snapshots.size)
        assertTrue(snapshots.first().contains("source=cache readingSource=cache"))
        assertTrue(snapshots.drop(1).all { it.contains("result=TimedOut ") && it.contains("source=attempt readingSource=cache") })
        val savedPids = lines.count { it.startsWith("OBD_PID queued=") }
        assertTrue(savedPids in 1..252)
        val dropped = lines.filter { it.startsWith("LOGGER_BACKPRESSURE dropped=") }.sumOf { it.substringAfter('=').toInt() }
        assertTrue(dropped >= 256 - savedPids)
        assertTrue(lines.indexOf(snapshots.last()) < lines.indexOfFirst { it.startsWith("SESSION_STOP_MANUAL ") })
    }

    @Test
    fun cancelIfAwaitingPermissionReleasesBusyStateWhenActivityFinishes() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        // No WRITE_EXTERNAL_STORAGE granted, no SAF folder -> STOP_ALL must request permission.
        assertTrue(PerfProbe.start(app))
        try {
            val result = DiagnosticRecordingTransitions.request(app, RecordingTransitionCoordinator.Target.STOP_ALL)
            assertEquals(RecordingTransitionCoordinator.Result.REQUEST_PERMISSION, result)
            assertTrue(DiagnosticRecordingTransitions.isBusy)

            DiagnosticRecordingTransitions.cancelIfAwaitingPermission()
            assertFalse(DiagnosticRecordingTransitions.isBusy)
        } finally {
            DiagnosticRecordingTransitions.cancel()
            if (PerfProbe.isActive) {
                val latch = CountDownLatch(1)
                PerfProbe.stop(app) { latch.countDown() }
                val deadline = System.currentTimeMillis() + 5_000L
                while (latch.count > 0 && System.currentTimeMillis() < deadline) {
                    shadowOf(Looper.getMainLooper()).idle()
                    latch.await(25, TimeUnit.MILLISECONDS)
                }
                assertEquals("PerfProbe teardown timed out", 0L, latch.count)
                assertFalse(PerfProbe.isExporting)
            }
        }
    }
}
