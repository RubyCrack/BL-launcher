package com.ruben.launcherruby.ui.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.PrintWriter
import java.io.StringWriter
import java.util.spi.ToolProvider

class HomeLifecycleContractTest {

    @Test
    fun onStop_releasesInvisibleWorkBeforeSuper() {
        JavapBytecode.assertInOrder(
            homeMethod("protected void onStop();"),
            "HomeStagedStartupController.onStopped:",
            "HomeMusicProgressController.detener:",
            "HomeViewModel.desregistrarTelemetria:",
            "MapManager.detener:",
            "AppCompatActivity.onStop:"
        )
    }

    @Test
    fun onPause_preservesControllerOrderingAroundSuper() {
        JavapBytecode.assertInOrder(
            homeMethod("protected void onPause();"),
            "HomeStagedStartupController.onPaused:",
            "MusicManager.onHomeForegroundChanged:",
            "AppCompatActivity.onPause:",
            "HomeVinylController.onPause:",
            "HomeAlbumArtController.onPause:",
            "HomeMapFusionController.stop:",
            "HomePhoneCardController.stop:",
            "HomeRadioWaveController.detener:",
            "MapManager.pausar:"
        )
    }

    @Test
    fun onTrimMemory_releasesUiResourcesOnlyInsideHiddenGate() {
        JavapBytecode.assertInOrder(
            homeMethod("public void onTrimMemory(int);"),
            "AppCompatActivity.onTrimMemory:",
            "MapManager.bajaMemoria:",
            "if_icmplt",
            "BlurUtils.release:",
            "AppIconCache.trim:",
            "HomeAlbumArtController.onTrimMemory:"
        )
    }

    @Test
    fun onDestroy_releasesOwnersAroundSuper() {
        JavapBytecode.assertInOrder(
            homeMethod("protected void onDestroy();"),
            "HomeStagedStartupController.onDestroyed:",
            "View.removeCallbacks:",
            "PerfProbe.cancelStartupMapTrace\$app:",
            "HomeNeedleSweepController.cancel:",
            "AppCompatActivity.onDestroy:",
            "HomeVinylController.onDestroy:",
            "HomeAlbumArtController.onDestroy:",
            "MapManager.liberar:",
            "HomeMapPresentationController.clear:",
            "HomeMusicAppSelectorController.dismiss:",
            "HomeStartupPermissionsController.dismissDialogs:",
            "MusicManager.setOnAutoResumeReady:",
            "HomeAutoLaunchController.destroy:"
        )
    }

    @Test
    fun onLowMemory_releasesRegenerableResourcesAfterSuper() {
        JavapBytecode.assertInOrder(
            homeMethod("public void onLowMemory();"),
            "AppCompatActivity.onLowMemory:",
            "MapManager.bajaMemoria:",
            "BlurUtils.release:",
            "AppIconCache.trim:",
            "HomeAlbumArtController.onTrimMemory:"
        )
    }

    private fun homeMethod(signature: String) =
        JavapBytecode.method(HOME_ACTIVITY, signature)

    private companion object {
        const val HOME_ACTIVITY = "com.ruben.launcherruby.ui.activities.HomeActivity"
    }
}

internal object JavapBytecode {
    fun method(className: String, signature: String): String {
        val output = StringWriter()
        val errors = StringWriter()
        val outWriter = PrintWriter(output)
        val errorWriter = PrintWriter(errors)
        val javap = ToolProvider.findFirst("javap")
            .orElseThrow { IllegalStateException("The JDK javap tool is unavailable") }
        val exitCode = javap.run(
            outWriter,
            errorWriter,
            "-c",
            "-p",
            "-classpath",
            System.getProperty("java.class.path"),
            className
        )
        outWriter.flush()
        errorWriter.flush()
        check(exitCode == 0) { "javap failed for $className: $errors" }

        val lines = output.toString().lines()
        val start = lines.indexOfFirst { it.trim() == signature }
        check(start >= 0) { "Missing compiled method '$signature' in $className\n$output" }
        val end = ((start + 1) until lines.size).firstOrNull { isMethodDeclaration(lines[it]) }
            ?: lines.size
        return lines.subList(start, end).joinToString("\n")
    }

    fun assertInOrder(method: String, vararg tokens: String) {
        val positions = tokens.map { token ->
            method.indexOf(token).also {
                assertTrue("Missing '$token' in compiled method:\n$method", it >= 0)
            }
        }
        assertEquals("Invocation order changed in:\n$method", positions.sorted(), positions)
    }

    private fun isMethodDeclaration(line: String): Boolean =
        line.startsWith("  ") &&
            !line.startsWith("   ") &&
            line.trimEnd().endsWith(";")
}
