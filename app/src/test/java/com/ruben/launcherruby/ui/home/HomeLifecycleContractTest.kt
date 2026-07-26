package com.ruben.launcherruby.ui.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class HomeLifecycleContractTest {
    private val source = File(
        "src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt"
    ).readText()

    @Test
    fun onStop_releasesInvisibleWorkBeforeSuper() {
        assertInOrder(
            section("onStop()", "onResume()"),
            "stagedStartupController.onStopped()",
            "musicProgressController.detener()",
            "viewModel.desregistrarTelemetria()",
            "mapManager?.detener()",
            "super.onStop()"
        )
    }

    @Test
    fun onPause_preservesControllerOrderingAroundSuper() {
        assertInOrder(
            section("onPause()", "onTrimMemory(level: Int)"),
            "stagedStartupController.onPaused()",
            "musicManager.onHomeForegroundChanged(false)",
            "super.onPause()",
            "vinylController.onPause()",
            "albumArtController.onPause()",
            "mapFusionController.stop()",
            "phoneCardController.stop()",
            "radioWaveController.detener()",
            "mapManager?.pausar()"
        )
    }

    @Test
    fun onTrimMemory_releasesUiResourcesOnlyInsideHiddenGate() {
        assertInOrder(
            section("onTrimMemory(level: Int)", "onDestroy()"),
            "super.onTrimMemory(level)",
            "mapManager?.bajaMemoria()",
            "if (level >= TRIM_MEMORY_UI_HIDDEN)",
            "BlurUtils.release()",
            "AppIconCache.trim()",
            "albumArtController.onTrimMemory()"
        )
    }

    @Test
    fun onDestroy_releasesOwnersAroundSuper() {
        assertInOrder(
            section("onDestroy()", "onLowMemory()"),
            "stagedStartupController.onDestroyed()",
            "window.decorView.removeCallbacks(mapInitializationRunnable)",
            "PerfProbe.cancelStartupMapTrace()",
            "needleSweepController.cancel()",
            "super.onDestroy()",
            "vinylController.onDestroy()",
            "albumArtController.onDestroy()",
            "mapManager?.liberar()",
            "mapPresentationController.clear()",
            "musicAppSelectorController.dismiss()",
            "startupPermissionsController.dismissDialogs()",
            "musicManager.onAutoResumeReady = null",
            "autoLaunchController.destroy()"
        )
    }

    @Test
    fun onLowMemory_releasesRegenerableResourcesAfterSuper() {
        assertInOrder(
            section("onLowMemory()", "onRequestPermissionsResult("),
            "super.onLowMemory()",
            "mapManager?.bajaMemoria()",
            "BlurUtils.release()",
            "AppIconCache.trim()",
            "albumArtController.onTrimMemory()"
        )
    }

    private fun section(start: String, end: String): String {
        val startMarker = "\n    override fun $start"
        val endMarker = "\n    override fun $end"
        assertTrue("Missing $startMarker", source.contains(startMarker))
        assertTrue("Missing $endMarker after $start", source.substringAfter(startMarker).contains(endMarker))
        return source.substringAfter(startMarker).substringBefore(endMarker)
    }

    private fun assertInOrder(section: String, vararg calls: String) {
        val positions = calls.map { call ->
            section.indexOf(call).also { assertTrue("Missing $call", it >= 0) }
        }
        assertEquals("Lifecycle calls are out of order", positions.sorted(), positions)
    }
}
