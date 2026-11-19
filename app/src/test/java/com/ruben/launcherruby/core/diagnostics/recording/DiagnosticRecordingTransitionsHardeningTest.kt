package com.ruben.launcherruby.core.diagnostics.recording

import android.app.Application
import android.os.Looper
import com.ruben.launcherruby.core.diagnostics.performance.PerfProbe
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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class DiagnosticRecordingTransitionsHardeningTest {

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
