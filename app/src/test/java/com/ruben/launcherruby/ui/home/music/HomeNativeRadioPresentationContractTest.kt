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
        "src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt"
    ).readText()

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
            "visibility = if (active) View.GONE else View.VISIBLE",
            "(song as? AutoResizeTextView)?.autoResizeEnabled = true",
            "song.setTypeface(songTextNormalTypeface, Typeface.BOLD)",
            "FM_WAVE_CARD_HEIGHT_DP = 52f",
            "FM_WAVE_HEIGHT_DP = 72f",
            "radioWaveDefaultHeight.takeIf { it > 0 } ?: params.height",
            "if (params.height != targetHeight)"
        ).forEach { expected ->
            assertTrue("Missing native radio presentation: $expected", controller.contains(expected))
        }
    }

    @Test
    fun homeDelegatesNativeRadioPresentation() {
        listOf(
            "HomeNativeRadioPresentationController(",
            "density = resources.displayMetrics.density",
            "isCard = { ui is Binding.Card }",
            "nativeRadioPresentationController.cacheDefaults()",
            "updateNativeRadio = nativeRadioPresentationController::render",
            "fmTunerActive    = { nativeRadioPresentationController.isActive }",
            "nativeRadioActive = nativeRadioPresentationController.isActive"
        ).forEach { expected ->
            assertTrue("Missing Home delegation: $expected", activity.contains(expected))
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
