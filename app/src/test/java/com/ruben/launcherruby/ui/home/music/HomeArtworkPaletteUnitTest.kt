package com.ruben.launcherruby.ui.home.music

import android.app.Application
import android.graphics.Color
import android.view.View
import android.widget.ImageView
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.ui.home.HomeViews
import com.ruben.launcherruby.ui.views.AnimatedGradientView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class HomeArtworkPaletteUnitTest {

    @Test
    fun disabledGlobalDynamicUsesRestoreGlobalBackgroundAndKeepsCanvasActive() {
        val context = RuntimeEnvironment.getApplication()
        val views = HomeViews().apply {
            backgroundGradient = ImageView(context)
            animatedBackground = AnimatedGradientView(context)
            musicAnimatedBackground = AnimatedGradientView(context)
        }
        val calls = mutableListOf<String>()
        val controller = HomeArtworkPaletteController(
            views = views,
            animatedBackgroundMode = { Prefs.BG_MODE_MUSIC },
            globalDynamicBackground = { false },
            wallpaperActive = { false },
            isActivityDestroyed = { false },
            onApplyTheme = { calls += "fullTheme" },
            onApplyCanvasMode = { calls += "canvas:${calls.size}" },
            onApplyProgressColor = {},
            onSyncLeds = {},
            accentColor = { Color.GREEN },
            onArtworkThemeColorsChanged = { _, _ -> },
            decorativeEffectsAllowed = { false },
            reapplyBackdrop = { calls += "backdrop" },
            onRestoreGlobalBackground = { calls += "restoreGlobal" }
        )
        val palette = HomePaletteExtractor.Result(Color.CYAN, Color.BLUE, Color.RED, Color.BLUE, Color.CYAN)

        controller.apply(palette, acceptedRealArtwork = true)

        assertTrue(controller.dynamicMusicPaletteApplied)
        assertFalse(calls.contains("fullTheme"))
        assertTrue(calls.contains("restoreGlobal"))
        assertEquals("backdrop", calls.last())
    }

    @Test
    fun backdropTrimMemorySkipsFallbackWhenActivityAlreadyDestroyed() {
        val context = RuntimeEnvironment.getApplication()
        val animated = AnimatedGradientView(context).apply { visibility = View.GONE }
        val views = HomeViews().apply {
            musicAnimatedBackground = animated
        }
        var destroyed = false
        val controller = HomeMusicBackdropController(
            views = views,
            animatedBackgroundMode = { Prefs.BG_MODE_MUSIC },
            backgroundStyle = { MusicBackgroundStylePolicy.GRADIENT },
            isActivityDestroyed = { destroyed }
        )

        destroyed = true
        controller.onTrimMemory()

        assertEquals(View.GONE, animated.visibility)
    }
}
