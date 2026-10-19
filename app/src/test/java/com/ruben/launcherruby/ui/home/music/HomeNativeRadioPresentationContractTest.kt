package com.ruben.launcherruby.ui.home.music

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class HomeNativeRadioPresentationContractTest {
    private val controller = File(
        "src/main/java/com/ruben/launcherruby/ui/home/music/HomeNativeRadioPresentationController.kt"
    ).readText()
    private val activity = File(
        "src/main/java/com/ruben/launcherruby/ui/home/dashboard/HomeDashboardCoordinator.kt"
    ).readText()

    private val media = File("src/main/java/com/ruben/launcherruby/ui/home/music/HomeMediaCoordinator.kt").readText()

    @Test
    fun androidAdapterCapturesOnlyValidMissingDefaults() {
        listOf(
            "private class AndroidHomeNativeRadioPresentationViewPort(",
            "private var radioWaveDefaultHeight = 0",
            "private var songTextNormalSizePx = 0f",
            "private var artistTextNormalSizePx = 0f",
            "private var songTextNormalTypeface: Typeface? = null",
            "if (radioWaveDefaultHeight <= 0 && waveHeight > 0)",
            "if (songTextNormalSizePx <= 0f)",
            "if (artistTextNormalSizePx <= 0f)"
        ).forEach { expected ->
            assertTrue("Missing default capture: $expected", controller.contains(expected))
        }
    }

    @Test
    fun androidAdapterPreservesNativeRadioPresentation() {
        listOf(
            "views.albumCard?.apply { animate().cancel(); visibility = View.VISIBLE; alpha = 1f }",
            "views.imgAlbum?.apply { animate().cancel(); visibility = View.VISIBLE; alpha = 1f }",
            "visibility = if (active && text.isNullOrBlank()) View.GONE else View.VISIBLE",
            "(song as? AutoResizeTextView)?.autoResizeEnabled = true",
            "song.setTypeface(songTextNormalTypeface, Typeface.BOLD)",
            "FM_WAVE_CARD_HEIGHT_DP = 52f",
            "FM_WAVE_HEIGHT_DP = 52f",
            "radioWaveDefaultHeight.takeIf { it > 0 } ?: params.height",
            "if (params.height != targetHeight)"
        ).forEach { expected ->
            assertTrue("Missing native radio presentation: $expected", controller.contains(expected))
        }
    }

    @Test
    fun homeDelegatesNativeRadioPresentation() {
        assertTrue(activity.contains("mediaCoordinator.nativeRadioPresentationController.cacheDefaults()"))
        assertTrue(activity.contains("mediaCoordinator.bindViews()"))
        listOf(
            "HomeNativeRadioPresentationController(",
            "density = resources.displayMetrics.density",
            "isCard = { host.dashboardCoordinator.dashboardActual == \"card\" }",
            "updateNativeRadio = nativeRadioPresentationController::render",
            "fmTunerActive    = { nativeRadioPresentationController.isActive }"
        ).forEach { expected ->
            assertTrue("Missing media delegation: $expected", media.contains(expected))
        }
    }

    @Test
    fun homeNoLongerOwnsNativeRadioVisualState() {
        listOf(
            "radioWaveDefaultHeight",
            "songTextNormalSizePx",
            "artistTextNormalSizePx",
            "songTextNormalTypeface",
            "fmTunerModeActive",
            "actualizarModoRadioFmNativa",
            "restablecerTextoCancion",
            "configurarRadioWaveSintonizador",
            "FM_WAVE_HEIGHT_DP",
            "FM_WAVE_CARD_HEIGHT_DP"
        ).forEach { removed ->
            assertFalse("Home still owns $removed", activity.contains(removed))
        }
    }
}
