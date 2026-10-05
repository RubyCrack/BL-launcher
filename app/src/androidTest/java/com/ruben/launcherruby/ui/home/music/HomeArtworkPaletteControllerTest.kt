package com.ruben.launcherruby.ui.home.music

import android.graphics.Color
import android.widget.ImageView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.ui.home.HomeViews
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HomeArtworkPaletteControllerTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private class Fixture {
        val views = HomeViews().apply {
            backgroundGradient = ImageView(InstrumentationRegistry.getInstrumentation().targetContext)
        }
        var mode = Prefs.BG_MODE_MUSIC
        var global = true
        var wallpaper = false
        var destroyed = false
        var decorative = true
        val calls = mutableListOf<String>()
        val reports = mutableListOf<Pair<Int?, Int?>>()
        val leds = mutableListOf<Int?>()
        val controller = HomeArtworkPaletteController(views,
            animatedBackgroundMode = { mode }, globalDynamicBackground = { global },
            wallpaperActive = { wallpaper }, isActivityDestroyed = { destroyed },
            onApplyTheme = { calls += "theme" }, onApplyCanvasMode = { calls += "canvas" },
            onApplyProgressColor = { calls += "progress:$it" },
            onSyncLeds = { leds += it; calls += "led" }, accentColor = { Color.GREEN },
            onArtworkThemeColorsChanged = { dominant, vibrant -> reports += dominant to vibrant; calls += "report" },
            decorativeEffectsAllowed = { decorative }, reapplyBackdrop = { calls += "backdrop" })
        val result = HomePaletteExtractor.Result(Color.CYAN, Color.BLUE, Color.RED, Color.BLUE, Color.CYAN)
    }

    @Test fun realArtworkAppliesColorsAndReappliesBackdropLast() {
        instrumentation.runOnMainSync {
            val f = Fixture()
            f.controller.apply(f.result, true)
            assertTrue(f.controller.dynamicMusicPaletteApplied)
            assertEquals(listOf(Color.BLUE to Color.CYAN), f.reports)
            assertEquals(listOf("report", "canvas", "progress:${Color.CYAN}", "led", "backdrop"), f.calls)
            assertNotNull(f.views.backgroundGradient!!.colorFilter)
            assertEquals(listOf(Color.RED), f.leds)
            f.controller.apply(f.result, true)
            assertEquals(1, f.reports.size)
        }
    }

    @Test fun wallpaperAndDisabledGlobalBackgroundRemoveAlbumTint() {
        instrumentation.runOnMainSync {
            val f = Fixture()
            f.controller.apply(f.result, true)
            f.wallpaper = true
            f.controller.apply(f.result, true)
            assertNull(f.views.backgroundGradient!!.colorFilter)
            f.wallpaper = false
            f.controller.apply(f.result, true)
            assertNotNull(f.views.backgroundGradient!!.colorFilter)
            f.global = false
            f.controller.apply(f.result, true)
            assertNull(f.views.backgroundGradient!!.colorFilter)
        }
    }

    @Test fun snapshotsAndSuppressedArtworkCannotPublishDashboardAccent() {
        instrumentation.runOnMainSync {
            val f = Fixture()
            f.controller.apply(f.result, true)
            f.controller.apply(f.result, false)
            assertEquals(listOf(Color.BLUE to Color.CYAN, null to null), f.reports)
            f.controller.clearArtworkThemeColors()
            f.controller.clearArtworkThemeColors()
            assertEquals(2, f.reports.size)
            f.controller.apply(f.result, true)
            assertEquals(Color.BLUE to Color.CYAN, f.reports.last())
            f.controller.resetDynamicPalette()
            assertFalse(f.controller.dynamicMusicPaletteApplied)
        }
    }

    @Test fun staticAndOffModesRestoreThemeWithDecorativeGateRespected() {
        instrumentation.runOnMainSync {
            for (mode in listOf(Prefs.BG_MODE_OFF, Prefs.BG_MODE_THEME)) {
                val f = Fixture()
                f.controller.apply(f.result, true)
                f.calls.clear()
                f.leds.clear()
                f.mode = mode
                f.decorative = false
                f.controller.apply(f.result, true)
                assertFalse(f.controller.dynamicMusicPaletteApplied)
                assertEquals(listOf("report", "theme", "progress:${Color.GREEN}", "backdrop"), f.calls)
                assertTrue(f.leds.isEmpty())
                f.decorative = true
                f.controller.apply(f.result, true)
                assertEquals(listOf(Color.GREEN), f.leds)
            }
        }
    }

    @Test fun destroyedOwnerDoesNotApplyOrPublishColors() {
        instrumentation.runOnMainSync {
            val f = Fixture()
            f.destroyed = true
            f.controller.apply(f.result, true)
            assertTrue(f.calls.isEmpty())
            assertTrue(f.reports.isEmpty())
            assertNull(f.views.backgroundGradient!!.colorFilter)
            assertFalse(f.controller.dynamicMusicPaletteApplied)
        }
    }
}
