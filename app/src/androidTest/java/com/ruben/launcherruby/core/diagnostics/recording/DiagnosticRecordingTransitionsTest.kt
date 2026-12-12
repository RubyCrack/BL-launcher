package com.ruben.launcherruby.core.diagnostics.recording

import android.Manifest
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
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
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import org.junit.Assume.assumeTrue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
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

    @Test fun performanceHandoffSurvivesHostRecreationWhenLegacyPermissionIsRequired() {
        val legacyStorage = Build.VERSION.SDK_INT <= Build.VERSION_CODES.P
        denyWritePermission = true
        var result: RecordingTransitionCoordinator.Result? = null
        instrumentation.runOnMainSync {
            activity.lifecycleScope.launch {
                result = DiagnosticRecordingTransitions.request(context, RecordingTransitionCoordinator.Target.PERFORMANCE)
            }
            if (legacyStorage) {
                assertTrue(CanBusDiagnosticLogger.isAcceptingEvents)
                assertFalse(PerfProbe.isActive)
                assertFalse(CombinedDiagnosticRecording.start(context))
            }
        }
        await { result != null }
        if (legacyStorage) {
            assertEquals(RecordingTransitionCoordinator.Result.REQUEST_PERMISSION, result)
            recreateHost()
            assertEquals(RecordingTransitionCoordinator.Phase.AWAITING_PERMISSION, DiagnosticRecordingTransitions.state.value.phase)
            denyWritePermission = false
            instrumentation.runOnMainSync { DiagnosticRecordingTransitions.permissionResult(true) }
        } else {
            assertEquals(RecordingTransitionCoordinator.Result.STARTED, result)
        }
        await { !DiagnosticRecordingTransitions.isBusy && PerfProbe.isActive }
        assertFalse(CanBusDiagnosticLogger.isAcceptingEvents)
        assertFalse(CanBusDiagnosticLogger.state.value.active)
    }

    @Test fun fpsHandoffRejectsRepeatedTapAndKeepsOnlyApplicationContext() {
        var first: RecordingTransitionCoordinator.Result? = null
        var second: RecordingTransitionCoordinator.Result? = null
        instrumentation.runOnMainSync {
            activity.lifecycleScope.launch {
                first = DiagnosticRecordingTransitions.request(activity, RecordingTransitionCoordinator.Target.FPS)
            }
            activity.lifecycleScope.launch {
                second = DiagnosticRecordingTransitions.request(activity, RecordingTransitionCoordinator.Target.FPS)
            }
            assertFalse(CombinedDiagnosticRecording.start(context))
            val operation = DiagnosticRecordingTransitions::class.java.getDeclaredField("coordinator")
                .apply { isAccessible = true }.get(DiagnosticRecordingTransitions)!!
            val port = operation.javaClass.getDeclaredField("port").apply { isAccessible = true }.get(operation)
            val captured = port.javaClass.declaredFields.map { it.apply { isAccessible = true }.get(port) }
            assertTrue(captured.any { it === activity.applicationContext })
            assertFalse(captured.any { it === activity })
        }
        await { first != null && second != null }
        assertEquals(RecordingTransitionCoordinator.Result.STARTED, first)
        assertEquals(RecordingTransitionCoordinator.Result.IGNORED, second)
        await { !DiagnosticRecordingTransitions.isBusy && FrameMetricsLogger.isActive }
        assertFalse(CanBusDiagnosticLogger.state.value.active)
        assertFalse(PerfProbe.isActive)
    }

    @Test fun cancelledOldValidationCannotCancelTheReplacementOperation() {
        assumeTrue(Build.VERSION.SDK_INT <= Build.VERSION_CODES.P)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val blockedContext = object : ContextWrapper(context) {
            override fun getApplicationContext(): Context = this
            override fun checkPermission(permission: String, pid: Int, uid: Int): Int {
                entered.countDown()
                check(release.await(5, TimeUnit.SECONDS))
                return super.checkPermission(permission, pid, uid)
            }
        }
        lateinit var oldRequest: Job
        var replacement: RecordingTransitionCoordinator.Result? = null
        denyWritePermission = true
        try {
            instrumentation.runOnMainSync {
                oldRequest = activity.lifecycleScope.launch {
                    DiagnosticRecordingTransitions.request(blockedContext, RecordingTransitionCoordinator.Target.PERFORMANCE)
                }
            }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            instrumentation.runOnMainSync {
                DiagnosticRecordingTransitions.cancel()
                activity.lifecycleScope.launch {
                    replacement = DiagnosticRecordingTransitions.request(context, RecordingTransitionCoordinator.Target.FPS)
                }
            }
            await { replacement != null }
            assertEquals(RecordingTransitionCoordinator.Result.REQUEST_PERMISSION, replacement)
            instrumentation.runOnMainSync { oldRequest.cancel() }
            release.countDown()
            await { oldRequest.isCompleted }
            assertEquals(RecordingTransitionCoordinator.Target.FPS, DiagnosticRecordingTransitions.state.value.target)
            assertTrue(DiagnosticRecordingTransitions.isBusy)
            assertTrue(CanBusDiagnosticLogger.isAcceptingEvents)
        } finally {
            release.countDown()
        }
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
