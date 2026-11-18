package com.ruben.launcherruby.hardware.canbus.diagnostics

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.os.Environment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.lifecycleScope
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.hardware.jancar.system.OemCaptureResult
import com.ruben.launcherruby.ui.settings.SettingsCanLogController
import java.io.File
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class DiagnosticFailedExportRetentionTest {
    private val context = object : ContextWrapper(RuntimeEnvironment.getApplication()) {
        override fun getApplicationContext(): Context = this
        override fun checkPermission(permission: String, pid: Int, uid: Int): Int = PackageManager.PERMISSION_DENIED
    }
    private val directory get() = File(context.filesDir, "CanBusLogs").apply { mkdirs() }

    @Test fun failedDiagnosticExportsStillBoundInternalCopies() {
        DiagnosticLogStorage.useDefaultExportFolder(context)
        seed("diagnostic_")
        repeat(3) {
            val result = CanBusDiagnosticLogger.exportDiagnosticSnapshot(context, "new report $it")
            assertTrue(result, result.startsWith("Error al exportar:"))
            assertEquals(96, logs("diagnostic_").size)
            assertTrue(logs("diagnostic_").any { file -> file.readText() == "new report $it" })
        }
    }

    @Test fun exportObdTraceCatchesExternalExportFailureGracefully() {
        val result = DiagnosticLogStorage.exportObdTrace(context, "ATZ\rELM327 v2.3\r>")
        assertFalse(result.success)
        assertTrue(result.message, result.message.contains("Error al exportar"))
    }

    @Test fun exportObdTraceCatchesInternalWriteFailureGracefully() {
        val blockedContext = object : ContextWrapper(RuntimeEnvironment.getApplication()) {
            val root = File(RuntimeEnvironment.getApplication().cacheDir, "blocked_test_${System.nanoTime()}").apply { mkdirs() }
            override fun getFilesDir(): File = root
        }
        val canBusFile = File(blockedContext.filesDir, "CanBusLogs")
        canBusFile.createNewFile()

        val result = DiagnosticLogStorage.exportObdTrace(blockedContext, "ATZ\rELM327 v2.3\r>")
        assertFalse(result.success)
        assertFalse(result.verified)
        assertEquals(DiagnosticExportDestination.DOWNLOADS, result.destination)
        assertTrue(result.message, result.message.startsWith("Error al exportar OBD:"))
    }

    @Test fun invalidReplacementKeepsThePreviousDownload() {
        val application = RuntimeEnvironment.getApplication()
        shadowOf(application).grantPermissions(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        DiagnosticLogStorage.useDefaultExportFolder(application)
        val source = File(application.cacheDir, "canbus_checkpoint.txt").apply { writeText("verified") }
        assertTrue(DiagnosticLogStorage.export(application, source).verified)

        val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val destination = File(downloads, "BlackBird/CanBusLogs/${source.name}")
        source.writeText("replacement")
        val incomplete = object : File(source.path) {
            override fun length(): Long = source.length() + 1
        }

        assertFalse(DiagnosticLogStorage.export(application, incomplete).success)
        assertEquals("verified", destination.readText())
        assertEquals(listOf(source.name), destination.parentFile!!.list()!!.toList())

        assertTrue(DiagnosticLogStorage.export(application, source).verified)
        assertEquals("replacement", destination.readText())
    }

    @Test fun legacyRetentionKeepsThePublishedDownloadWhenExistingLogsHaveLaterTimestamps() {
        val application = RuntimeEnvironment.getApplication()
        shadowOf(application).grantPermissions(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        DiagnosticLogStorage.useDefaultExportFolder(application)
        val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val directory = File(downloads, "BlackBird/CanBusLogs").apply { mkdirs() }
        val later = System.currentTimeMillis() + 86_400_000L
        for ((suffix, limit) in listOf(".txt" to 96, "_autosave.txt" to 12)) {
            val older = File(directory, "canbus_older$suffix").apply {
                writeText("older")
                assertTrue(setLastModified(later))
            }
            repeat(limit - 1) { index ->
                File(directory, "canbus_old_$index$suffix").apply {
                    writeText("old")
                    assertTrue(setLastModified(later + 60_000L))
                }
            }
            val source = File(application.cacheDir, "canbus_checkpoint$suffix").apply { writeText("verified") }

            val result = DiagnosticLogStorage.export(application, source)

            assertTrue(result.message, result.success && result.verified)
            val destination = File(directory, source.name)
            assertTrue("Verified download should survive retention", destination.isFile)
            assertEquals("verified", destination.readText())
            assertFalse(older.exists())
        }
    }

    @Test fun failedOemExportsStillBoundInternalCopiesAndPreserveCurrent() {
        DiagnosticLogStorage.useDefaultExportFolder(context)
        seed("oem_logcat_")
        val owner = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry(this).apply { currentState = Lifecycle.State.RESUMED }
        }
        try {
            val controller = SettingsCanLogController(context,
                context.getSharedPreferences("test", Context.MODE_PRIVATE), ProfilePrefsManager(context),
                owner.lifecycleScope, {}, {}, {}, {})
            val export = SettingsCanLogController::class.java.getDeclaredMethod("exportOemLogcat", File::class.java, OemCaptureResult::class.java)
                .apply { isAccessible = true }
            repeat(3) { index ->
                val current = File(directory, "oem_logcat_current_$index.txt").apply {
                    writeText("current")
                    setLastModified(0L)
                }
                val result = export.invoke(controller, current, OemCaptureResult.STOPPED) as String
                assertTrue(result, result.contains("Error al exportar:"))
                assertTrue(current.exists())
                assertEquals(96, logs("oem_logcat_").size)
            }
        } finally { owner.lifecycle.currentState = Lifecycle.State.DESTROYED }
    }

    private fun seed(prefix: String) {
        logs(prefix).forEach(File::delete)
        repeat(96) { index ->
            File(directory, "${prefix}old_$index.txt").apply {
                writeText("old")
                setLastModified(100L + index)
            }
        }
    }
    private fun logs(prefix: String) = directory.listFiles()!!.filter { it.name.startsWith(prefix) }
}
