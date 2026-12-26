package com.ruben.launcherruby.core.diagnostics.recording

import android.Manifest
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.os.Environment
import android.os.SystemClock
import android.view.LayoutInflater
import android.view.View
import android.widget.ScrollView
import androidx.lifecycle.lifecycleScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.action.ViewActions.scrollTo
import androidx.test.espresso.matcher.RootMatchers.isDialog
import androidx.test.espresso.matcher.ViewMatchers.withText
import com.ruben.launcherruby.R
import com.ruben.launcherruby.hardware.obd.ObdDiagnosticRecording
import com.ruben.launcherruby.hardware.obd.ObdDashboardTelemetry
import com.ruben.launcherruby.hardware.obd.ObdLiveFailure
import com.ruben.launcherruby.hardware.obd.ObdLiveStage
import com.ruben.launcherruby.hardware.obd.ObdLiveState
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.core.diagnostics.performance.PerfProbe
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.databinding.TabAdvancedLogsBinding
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
import com.ruben.launcherruby.testing.DiagnosticTestActivity
import com.ruben.launcherruby.ui.settings.SettingsUiStyler
import com.ruben.launcherruby.ui.settings.SettingsCanLogController
import com.ruben.launcherruby.ui.views.SafeRouteLogBadgeState
import com.ruben.launcherruby.utils.JancarMcuEventMonitor
import com.ruben.launcherruby.utils.McuState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class CombinedDiagnosticRecordingTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private lateinit var activity: DiagnosticTestActivity
    private lateinit var context: Context
    private lateinit var binding: TabAdvancedLogsBinding
    private lateinit var controller: SettingsCanLogController
    private val prefix = "combined_test_${UUID.randomUUID()}"
    private var homeToken = 0L
    private var sessionId: String? = null

    @Before fun openHost() {
        // Grant the whole storage permission group, as Android's permission dialog does.
        instrumentation.uiAutomation.grantRuntimePermission(instrumentation.targetContext.packageName,
            Manifest.permission.READ_EXTERNAL_STORAGE)
        instrumentation.uiAutomation.executeShellCommand(
            "pm grant ${instrumentation.targetContext.packageName} ${Manifest.permission.WRITE_EXTERNAL_STORAGE}"
        ).use { android.os.ParcelFileDescriptor.AutoCloseInputStream(it).readBytes() }
        activity = instrumentation.startActivitySync(
            Intent(instrumentation.targetContext, DiagnosticTestActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ) as DiagnosticTestActivity
        var autoStopped = false
        instrumentation.runOnMainSync {
            CanBusDiagnosticLogger.stopSession(silent = true, reason = "instrumentation_setup", onExport = { autoStopped = true })
        }
        await { autoStopped && !CanBusDiagnosticLogger.state.value.active }
        context = object : ContextWrapper(activity.applicationContext) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = File(super.getFilesDir(), prefix).apply { mkdirs() }
            override fun getSharedPreferences(name: String, mode: Int) = super.getSharedPreferences("${prefix}_$name", mode)
        }
        context.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE).edit()
            .putString(Prefs.Key.PERFIL_ACTIVO, "RUBEN").commit()
        instrumentation.runOnMainSync {
            binding = TabAdvancedLogsBinding.inflate(LayoutInflater.from(activity))
            controller = SettingsCanLogController(context, context.getSharedPreferences(Prefs.FILE, 0),
                ProfilePrefsManager(context), activity.lifecycleScope,
                requestStopWithPermission = { CombinedDiagnosticRecording.stop() }, chooseFolder = {},
                requestExportDiagnosticsWithPermission = {}, requestOemLogcatWithPermission = {})
            controller.bind(binding)
            // Only the existing logs section, presented in the same scrollable Settings card.
            binding.root.removeView(binding.advancedLogsContainer)
            val scroll = ScrollView(activity).apply {
                setBackgroundColor(android.graphics.Color.rgb(25, 27, 35))
                addView(binding.advancedLogsContainer)
            }
            activity.setContentView(scroll)
            PerfProbe.attachFrames(activity, "DiagnosticTest")
        }
    }

    @Test fun obdOnlyKeepsAnIndependentFileAndClosesBeforePublishing() {
        context.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE).edit()
            .putBoolean(Prefs.Key.OBD_ENABLED, true)
            .putString(Prefs.Key.OBD_DASHBOARD_ADAPTER, "CLASSIC|00:00:00:00:00:00").commit()
        instrumentation.runOnMainSync {
            assertTrue(CombinedDiagnosticRecording.start(context, setOf(DiagnosticSource.OBD)))
        }
        await { CombinedDiagnosticRecording.state.value.phase == CombinedRecordingCoordinator.Phase.RECORDING }
        val session = CombinedDiagnosticRecording.state.value.session!!
        sessionId = session.id
        assertFalse(CanBusDiagnosticLogger.isAcceptingEvents)
        assertFalse(PerfProbe.isActive)
        ObdDiagnosticRecording.log(session.id, "OBD_PID pid=015E status=ok value=2.5 unit=L/h")
        instrumentation.runOnMainSync { assertTrue(CombinedDiagnosticRecording.stop()) }
        await { !CombinedDiagnosticRecording.ownsSession }
        assertEquals(mapOf(DiagnosticSource.OBD to true), CombinedDiagnosticRecording.state.value.saved)
        val content = File(context.filesDir, "CanBusLogs/obd_${session.id}.txt").readText()
        assertTrue(content.contains(session.reportLine()))
        assertTrue(content.contains("value=2.5"))
        assertTrue(content.contains("SESSION_STOP_MANUAL"))
        assertFalse(content.contains("GPS_SAMPLE"))
        val exported = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "BlackBird/CanBusLogs/obd_${session.id}.txt")
        assertTrue(exported.isFile && exported.length() > 0L)
    }

    @Test fun canAndObdCaptureAComparisonAverageWithSettingsOpen() {
        context.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE).edit()
            .putBoolean(Prefs.Key.OBD_ENABLED, true)
            .putString(Prefs.Key.OBD_DASHBOARD_ADAPTER, "CLASSIC|00:00:00:00:00:00").commit()
        instrumentation.runOnMainSync {
            assertTrue(CombinedDiagnosticRecording.start(context, setOf(DiagnosticSource.CAN, DiagnosticSource.OBD)))
        }
        await { CombinedDiagnosticRecording.state.value.phase == CombinedRecordingCoordinator.Phase.RECORDING }
        val session = CombinedDiagnosticRecording.state.value.session!!
        sessionId = session.id
        val obd = File(context.filesDir, "CanBusLogs/obd_${session.id}.txt")
        await { obd.readText().contains("FUEL_COMPARISON_AVERAGE ") }
        instrumentation.runOnMainSync { assertTrue(CombinedDiagnosticRecording.stop()) }
        await { !CombinedDiagnosticRecording.ownsSession }
        assertEquals(mapOf(DiagnosticSource.CAN to true, DiagnosticSource.OBD to true), CombinedDiagnosticRecording.state.value.saved)
        assertTrue(obd.readText().contains("FUEL_COMPARISON_AVERAGE "))
        assertTrue(canFile().readText().contains(session.reportLine()))
        assertFalse(PerfProbe.isActive)
    }

    @Test fun bluetoothGapKeepsBothRecordingsOpenAndRecoversInTheSameFile() {
        context.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE).edit()
            .putBoolean(Prefs.Key.OBD_ENABLED, true)
            .putString(Prefs.Key.OBD_DASHBOARD_ADAPTER, "CLASSIC|00:00:00:00:00:00").commit()
        val resumePoll = CompletableDeferred<Unit>()
        val paused = CompletableDeferred<Unit>()
        val live = ObdDashboardTelemetry.live(context)
        val job = activity.lifecycleScope.launch {
            live.pausePolling {
                paused.complete(Unit)
                resumePoll.await()
            }
        }
        @Suppress("UNCHECKED_CAST")
        val states = live.javaClass.getDeclaredField("state").apply { isAccessible = true }
            .get(live) as MutableStateFlow<ObdLiveState>
        @Suppress("UNCHECKED_CAST")
        val mcu = JancarMcuEventMonitor.javaClass.getDeclaredField("_state").apply { isAccessible = true }
            .get(JancarMcuEventMonitor) as MutableStateFlow<McuState>
        val previousMcu = mcu.value
        try {
            await { paused.isCompleted }
            instrumentation.runOnMainSync {
                states.value = ObdLiveState(ObdLiveStage.LIVE)
                assertTrue(CombinedDiagnosticRecording.start(context, setOf(DiagnosticSource.CAN, DiagnosticSource.OBD)))
            }
            await { CombinedDiagnosticRecording.state.value.phase == CombinedRecordingCoordinator.Phase.RECORDING }
            val id = CombinedDiagnosticRecording.state.value.session!!.id
            sessionId = id
            instrumentation.runOnMainSync {
                mcu.value = previousMcu.copy(zlinkPowerOn = true)
                states.value = ObdLiveState(ObdLiveStage.UNAVAILABLE, failure = ObdLiveFailure.BLUETOOTH_DISABLED)
            }
            await { DiagnosticRecordingState.status.value.obdLinkInterrupted }
            instrumentation.runOnMainSync {
                val status = DiagnosticRecordingState.current()
                assertEquals(id, status.obdSessionId)
                assertTrue(status.canAccepting)
                assertTrue(status.canStop)
                assertEquals("OBD SIN DATOS", SafeRouteLogBadgeState.resolve(status).label)
                controller.updateCanLogState(binding, status)
                assertTrue(binding.rowCanLogValue.text.contains("OBD sin conexión"))
                CanBusDiagnosticLogger.log("CAN_CONTINUED_DURING_OBD_GAP")
                states.value = ObdLiveState(ObdLiveStage.CONNECTING)
            }
            instrumentation.runOnMainSync {
                assertTrue(DiagnosticRecordingState.current().obdLinkInterrupted)
                mcu.value = previousMcu.copy(zlinkPowerOn = false)
                states.value = ObdLiveState(ObdLiveStage.LIVE)
            }
            await { !DiagnosticRecordingState.status.value.obdLinkInterrupted }
            instrumentation.runOnMainSync {
                assertEquals(id, DiagnosticRecordingState.current().obdSessionId)
                assertEquals("CAN + OBD", SafeRouteLogBadgeState.resolve(DiagnosticRecordingState.current()).label)
                assertTrue(CombinedDiagnosticRecording.stop())
            }
            await { !CombinedDiagnosticRecording.ownsSession }
            assertEquals(mapOf(DiagnosticSource.CAN to true, DiagnosticSource.OBD to true),
                CombinedDiagnosticRecording.state.value.saved)
            val obd = File(context.filesDir, "CanBusLogs/obd_$id.txt").readLines()
            assertEquals(1, obd.count { it.startsWith("OBD_GAP state=start") })
            assertTrue(obd.any { it.startsWith("OBD_GAP state=start reason=BLUETOOTH_DISABLED zlinkPowerOn=true") })
            assertEquals(1, obd.count { it.startsWith("OBD_GAP state=end durationMs=") })
            assertTrue(obd.any { it.startsWith("OBD_ZLINK powerOn=true") })
            assertTrue(canFile().readText().contains("CAN_CONTINUED_DURING_OBD_GAP"))
        } finally {
            instrumentation.runOnMainSync { mcu.value = previousMcu }
            resumePoll.complete(Unit)
            job.cancel()
        }
    }

    @After fun closeHost() {
        instrumentation.runOnMainSync { CombinedDiagnosticRecording.stop() }
        await { !CombinedDiagnosticRecording.ownsSession }
        instrumentation.runOnMainSync {
            DiagnosticGraphicsContext.home.setForeground(homeToken, false)
            activity.finish()
        }
        context.filesDir.walkTopDown().filter { it.isFile && it.extension == "txt" }.forEach {
            it.copyTo(File(context.cacheDir, "proof-${it.name}"), overwrite = true)
        }
        context.filesDir.deleteRecursively()
        val id = sessionId
        if (id != null) File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            "BlackBird/CanBusLogs").listFiles()?.filter { it.name.contains(id) }?.forEach { it.delete() }
    }

    @Test fun laterIndividualExportFailureReplacesSuccessfulCombinedResult() {
        recordAndVerify("card")
        instrumentation.runOnMainSync { assertTrue(CanBusDiagnosticLogger.startSession(context, silent = true)) }
        await { CanBusDiagnosticLogger.state.value.active }
        // Block only this unique destination filename; never revoke a live runner's permission.
        val blocked = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            "BlackBird/CanBusLogs/${CanBusDiagnosticLogger.state.value.fileName}").apply {
                mkdirs()
                File(this, "blocker").writeText("non-empty directory blocks overwrite")
            }
        try {
            var finished = false
            instrumentation.runOnMainSync { CanBusDiagnosticLogger.stopSession(silent = true, onExport = { finished = true }) }
            await { finished }
            assertTrue(CanBusDiagnosticLogger.state.value.exportStatus.orEmpty().contains("Error al exportar"))
            instrumentation.runOnMainSync {
                controller.updateCanLogState(binding)
                assertTrue(binding.rowCanLogValue.text.contains("Error al exportar"))
                assertFalse(binding.rowCanLogValue.text.contains("CAN: guardado"))
            }
        } finally { blocked.deleteRecursively() }
    }

    @Test fun failedCanOpenStopsPerformanceAndReportsEachFailure() {
        val original = context
        val blocked = File(original.filesDir, "blocked").apply { writeText("not a directory") }
        val bad = object : ContextWrapper(original) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = blocked
        }
        instrumentation.runOnMainSync { assertTrue(CombinedDiagnosticRecording.start(bad)) }
        await { !CombinedDiagnosticRecording.ownsSession }
        assertFalse(PerfProbe.isActive)
        assertFalse(CanBusDiagnosticLogger.isAcceptingEvents)
        val result = CombinedDiagnosticRecording.state.value
        assertNotNull(result.error)
        assertEquals(false, result.canSaved)
        assertEquals(false, result.performanceSaved)
    }

    @Test fun cardSamplesKeepGraphicsHistoryAndBothExportsShareSession() = recordAndVerify("card")
    @Test fun classicSamplesKeepGraphicsHistoryAndBothExportsShareSession() = recordAndVerify("classic")

    private fun recordAndVerify(dashboard: String) {
        val prefs = ProfilePrefsManager(context)
        prefs.putString(Prefs.Key.DASHBOARD_TIPO, dashboard)
        prefs.putString(Prefs.Key.GRAPHICS_QUALITY, "enhanced")
        prefs.putString(Prefs.Key.MOTION_MODE, "medium")
        homeToken = DiagnosticGraphicsContext.home.register(dashboard)
        DiagnosticGraphicsContext.home.setForeground(homeToken, true)
        DiagnosticGraphicsContext.home.apply(homeToken, mapOf("profile" to "RUBEN", "dashboard" to dashboard, "quality" to "enhanced"))
        prefs.putString(Prefs.Key.UI_THEME, if (dashboard == "classic") "Light" else "Dark")
        instrumentation.runOnMainSync {
            val styler = SettingsUiStyler(context, prefs)
            styler.applyCommonTabStyle(binding.advancedLogsContainer)
            styler.applyLightThemeContrast(binding.advancedLogsContainer)
            (binding.advancedLogsContainer.parent as ScrollView).setBackgroundColor(
                if (dashboard == "classic") android.graphics.Color.rgb(243,245,248) else android.graphics.Color.rgb(25,27,35))
        }
        await { binding.btnStartCombinedLog.height > 0 }
        instrumentation.waitForIdleSync()
        SystemClock.sleep(350) // Let the next rendered frame and Activity transition settle.
        instrumentation.uiAutomation.takeScreenshot().apply {
            File(context.cacheDir, "combined-ui-$dashboard.png").outputStream().use { compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            recycle()
        }
        instrumentation.runOnMainSync {
            assertTrue(binding.btnStartCombinedLog.isEnabled)
            assertTrue(binding.btnStartCombinedLog.height >= (64 * activity.resources.displayMetrics.density).toInt())
            assertEquals(1, binding.btnStartCombinedLog.layout.lineCount)
            binding.btnStartCombinedLog.performClick()
            assertFalse(CombinedDiagnosticRecording.ownsSession)
        }
        onView(withText("CAN")).inRoot(isDialog()).perform(click())
        onView(withText("Rendimiento")).inRoot(isDialog()).perform(scrollTo(), click())
        onView(withText(R.string.recording_continue)).inRoot(isDialog()).perform(click())
        assertFalse(CombinedDiagnosticRecording.ownsSession)
        onView(withText(R.string.recording_start)).inRoot(isDialog()).perform(click())
        await { CombinedDiagnosticRecording.state.value.phase == CombinedRecordingCoordinator.Phase.RECORDING }
        val session = CombinedDiagnosticRecording.state.value.session!!
        assertEquals(session.id, PerfProbe.activeRecordingContext?.id)
        sessionId = session.id
        CanBusDiagnosticLogger.flushNow()
        await { canFile().readText().contains("quality=enhanced") }
        // Allow the scheduled performance sample to complete before changing preferences.
        SystemClock.sleep(1500)
        prefs.putString(Prefs.Key.GRAPHICS_QUALITY, "standard")
        DiagnosticGraphicsContext.home.apply(homeToken, mapOf("profile" to "RUBEN", "dashboard" to dashboard, "quality" to "standard"))
        SystemClock.sleep(5500)
        instrumentation.runOnMainSync {
            controller.updateCanLogState(binding)
            assertTrue(binding.rowCanLogValue.text.contains("CAN + Rendimiento"))
            binding.btnStopCanLog.performClick()
            controller.updateCanLogState(binding)
            assertFalse(binding.btnStartCombinedLog.isEnabled)
        }
        await { !CombinedDiagnosticRecording.ownsSession }
        val result = CombinedDiagnosticRecording.state.value
        assertEquals(CanBusDiagnosticLogger.state.value.exportStatus ?: "$result", true, result.canSaved)
        assertEquals(PerfProbe.status().lastExportStatus ?: "No performance export: $result", true, result.performanceSaved)
        assertFalse(PerfProbe.isActive)
        assertFalse(CanBusDiagnosticLogger.isAcceptingEvents)
        val can = canFile().readText()
        val performance = File(context.filesDir, "perf_logs").listFiles()!!
            .single { it.name.contains(session.id) && it.name.endsWith(".txt") }.readText()
        for (report in listOf(can, performance)) {
            assertTrue(report.contains(session.reportLine()))
            assertTrue(report.contains("dashboard=$dashboard"))
            assertTrue(report.contains("homeDashboard=$dashboard"))
            assertTrue(report.contains("quality=enhanced"))
            assertTrue(report.contains("quality=standard"))
            assertTrue(report.contains("profile=RUBEN"))
            assertTrue(report.contains("MAP_WORK mapToken="))
            assertTrue(report.contains("counterScope=map_instance_totals"))
        }
        val mapLines = Regex("MAP_WORK [^\\r\\n]+")
        assertTrue(mapLines.findAll(can).map { it.value }.toSet()
            .intersect(mapLines.findAll(performance).map { it.value }.toSet()).isNotEmpty())
        assertTrue(can.contains("LOGGER_COST"))
        assertTrue(can.contains("LOGGER_QUEUE"))
        assertTrue(performance.contains("PERF_CPU"))
        assertTrue(performance.contains("cpuUnit=one_core"))
        val combinedCpu = Regex("PERF_CPU_SAMPLE sampleElapsedMs=(\\d+) (PERF_CPU [^\\r\\n]+)")
            .find(can) ?: throw AssertionError("Combined CAN did not receive PerfProbe CPU sample")
        assertTrue(
            "Performance export must retain the exact combined CPU sample",
            performance.contains("sampleMs=${combinedCpu.groupValues[1]} ${combinedCpu.groupValues[2]}")
        )
        val exports = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            "BlackBird/CanBusLogs").listFiles()!!.filter { it.name.contains(session.id) }
        assertEquals(2, exports.size)
        exports.forEach { assertTrue(it.length() > 0) }
        instrumentation.runOnMainSync {
            controller.updateCanLogState(binding)
            assertTrue(binding.btnStartCombinedLog.isEnabled)
            assertTrue(binding.rowCanLogValue.text.contains("CAN: guardado"))
            assertTrue(binding.rowCanLogValue.text.contains("Rendimiento: guardado"))
        }
    }

    private fun canFile(): File {
        val id = sessionId ?: CombinedDiagnosticRecording.state.value.session!!.id
        return File(context.filesDir, "CanBusLogs/canbus_$id.txt")
    }

    private fun await(condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 15000
        while (SystemClock.elapsedRealtime() < deadline) {
            if (runCatching(condition).getOrDefault(false)) return
            SystemClock.sleep(50)
        }
        assertTrue("Timed out waiting for diagnostic state", condition())
    }
}
