package com.ruben.launcherruby.core.diagnostics.recording

import android.Manifest
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.ruben.launcherruby.core.diagnostics.performance.FrameMetricsLogger
import com.ruben.launcherruby.core.diagnostics.performance.PerfProbe
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
import com.ruben.launcherruby.testing.DiagnosticTestActivity
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class DiagnosticRecordingTransitionsTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private lateinit var activity: DiagnosticTestActivity
    private lateinit var context: Context
    private var denyWritePermission = false
    private val prefix = "transition_test_${UUID.randomUUID()}"

    @Before fun prepare() {
        instrumentation.uiAutomation.grantRuntimePermission(instrumentation.targetContext.packageName,
            Manifest.permission.READ_EXTERNAL_STORAGE)
        instrumentation.uiAutomation.executeShellCommand(
            "pm grant ${instrumentation.targetContext.packageName} ${Manifest.permission.WRITE_EXTERNAL_STORAGE}"
        ).use { android.os.ParcelFileDescriptor.AutoCloseInputStream(it).readBytes() }
        context = object : ContextWrapper(instrumentation.targetContext.applicationContext) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir() = File(super.getFilesDir(), prefix).apply { mkdirs() }
            override fun getSharedPreferences(name: String, mode: Int) = super.getSharedPreferences("${prefix}_$name", mode)
            override fun checkPermission(permission: String, pid: Int, uid: Int): Int =
                if (denyWritePermission && permission == Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    PackageManager.PERMISSION_DENIED else super.checkPermission(permission, pid, uid)
        }
        activity = instrumentation.startActivitySync(Intent(instrumentation.targetContext,
            DiagnosticTestActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as DiagnosticTestActivity
        stopAll()
        var ready = false
        instrumentation.runOnMainSync {
            assertTrue(CanBusDiagnosticLogger.startSession(context, silent = true, onStarted = { ready = it }))
        }
        await { ready }
    }

    @After fun cleanup() {
        denyWritePermission = false
        stopAll()
        instrumentation.runOnMainSync { activity.finish() }
        val names = context.filesDir.walkTopDown().filter { it.isFile }.map { it.name }.toSet()
        val exports = File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS), "BlackBird/CanBusLogs")
        exports.listFiles()?.filter { it.name in names }?.forEach { it.delete() }
        context.filesDir.deleteRecursively()
    }

    @Test fun permissionPendingOperationSurvivesHostRecreationAndStartsPerformanceAfterCanCloses() {
        denyWritePermission = true
        instrumentation.runOnMainSync {
            assertEquals(RecordingTransitionCoordinator.Result.REQUEST_PERMISSION,
                DiagnosticRecordingTransitions.request(context, RecordingTransitionCoordinator.Target.PERFORMANCE))
            assertTrue(CanBusDiagnosticLogger.isAcceptingEvents)
            assertFalse(PerfProbe.isActive)
            assertFalse(CombinedDiagnosticRecording.start(context))
        }
        recreateHost()
        assertEquals(RecordingTransitionCoordinator.Phase.AWAITING_PERMISSION, DiagnosticRecordingTransitions.state.value.phase)
        denyWritePermission = false
        instrumentation.runOnMainSync { DiagnosticRecordingTransitions.permissionResult(true) }
        await { !DiagnosticRecordingTransitions.isBusy && PerfProbe.isActive }
        assertFalse(CanBusDiagnosticLogger.isAcceptingEvents)
        assertFalse(CanBusDiagnosticLogger.state.value.active)
    }

    @Test fun fpsHandoffRejectsRepeatedTapAndKeepsOnlyApplicationContext() {
        instrumentation.runOnMainSync {
            assertEquals(RecordingTransitionCoordinator.Result.STARTED,
                DiagnosticRecordingTransitions.request(activity, RecordingTransitionCoordinator.Target.FPS))
            assertEquals(RecordingTransitionCoordinator.Result.IGNORED,
                DiagnosticRecordingTransitions.request(activity, RecordingTransitionCoordinator.Target.FPS))
            assertFalse(CombinedDiagnosticRecording.start(context))
            val field = DiagnosticRecordingTransitions::class.java.getDeclaredField("appContext").apply { isAccessible = true }
            assertSame(activity.applicationContext, field.get(DiagnosticRecordingTransitions))
        }
        await { !DiagnosticRecordingTransitions.isBusy && FrameMetricsLogger.isActive }
        assertFalse(CanBusDiagnosticLogger.state.value.active)
        assertFalse(PerfProbe.isActive)
    }

    private fun recreateHost() {
        val original = activity
        instrumentation.runOnMainSync { original.recreate() }
        await {
            var replacement: DiagnosticTestActivity? = null
            instrumentation.runOnMainSync {
                replacement = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                    .filterIsInstance<DiagnosticTestActivity>().firstOrNull { it !== original }
            }
            replacement?.let { activity = it }
            replacement != null && original.isDestroyed
        }
    }

    private fun stopAll() {
        var canStopped = false
        instrumentation.runOnMainSync {
            DiagnosticRecordingTransitions.cancel()
            CombinedDiagnosticRecording.stop()
            PerfProbe.stop(context)
            FrameMetricsLogger.stop(context)
            CanBusDiagnosticLogger.stopSession(silent = true, onExport = { canStopped = true }, reason = "instrumentation_cleanup")
        }
        await { canStopped && !CombinedDiagnosticRecording.ownsSession && !PerfProbe.isExporting &&
            !FrameMetricsLogger.isExporting && !CanBusDiagnosticLogger.state.value.active }
    }

    private fun await(condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 15_000
        while (SystemClock.elapsedRealtime() < deadline) {
            if (condition()) return
            SystemClock.sleep(50)
        }
        assertTrue("Timed out waiting for recording transition", condition())
    }
}
