package com.ruben.launcherruby.hardware.canbus.diagnostics

import android.Manifest
import android.app.Application
import android.net.Uri
import android.os.Environment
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class DiagnosticLogStorageHardeningTest {

    @Test
    fun requiresLegacyWritePermissionShortCircuitsWhenPermissionAlreadyGranted() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app).grantPermissions(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        // Configure an invalid/unreachable SAF tree URI — must NOT be queried or cause false true.
        DiagnosticLogStorage.setExportFolder(app, Uri.parse("content://unreachable.provider/tree/missing"))
        try {
            assertFalse(DiagnosticLogStorage.requiresLegacyWritePermission(app))
        } finally {
            DiagnosticLogStorage.useDefaultExportFolder(app)
        }
    }

    @Test
    fun exportLegacyPrunesPerformanceLogsToTenWhilePreservingCurrentExport() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app).grantPermissions(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        DiagnosticLogStorage.useDefaultExportFolder(app)

        @Suppress("DEPRECATION")
        val downloadDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val destDir = File(downloadDir, "BlackBird/CanBusLogs").apply {
            deleteRecursively()
            mkdirs()
        }
        val futureMs = System.currentTimeMillis() + 86_400_000L
        repeat(12) { index ->
            File(destDir, "performance_old_$index.txt").apply {
                writeText("old perf $index")
                setLastModified(futureMs + index * 1000L)
            }
        }

        val source = File(app.cacheDir, "performance_current.txt").apply {
            writeText("fresh performance report")
            setLastModified(1_000L)
        }

        val result = DiagnosticLogStorage.export(app, source, preferredTree = null)
        assertTrue(result.message, result.success && result.verified)
        val remaining = destDir.listFiles { f -> f.name.startsWith("performance_") && f.name.endsWith(".txt") }
            ?.map { it.name }
            .orEmpty()
        assertEquals("Legacy Downloads must retain at most 10 performance logs", 10, remaining.size)
        assertTrue("Newly exported performance log must be preserved", "performance_current.txt" in remaining)
    }
}
