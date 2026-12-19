package com.ruben.launcherruby.ui.home.music

import android.graphics.Color
import android.widget.ImageView
import com.ruben.launcherruby.ui.views.AnimatedGradientView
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
        var style = MusicBackgroundStylePolicy.GRADIENT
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
            decorativeEffectsAllowed = { decorative }, reapplyBackdrop = { calls += "backdrop" }, backgroundStyle = { style })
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

    @Test fun wallpaperKeepsItsScrimAndDisabledGlobalBackgroundRemovesAlbumTint() {
        instrumentation.runOnMainSync {
            val f = Fixture()
            f.controller.apply(f.result, true)
            f.wallpaper = true
            f.views.backgroundGradient!!.setColorFilter(
                Color.argb(120, 0, 0, 0), android.graphics.PorterDuff.Mode.SRC_ATOP
            )
            val scrim = f.views.backgroundGradient!!.colorFilter
            f.controller.apply(f.result, true)
            assertSame(scrim, f.views.backgroundGradient!!.colorFilter)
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

    @Test fun independentGlobalBackgroundRetainsItsStaticPolicyAcrossMusicStyles() {
        instrumentation.runOnMainSync {
            val f = Fixture()
            val global = AnimatedGradientView(instrumentation.targetContext)
            val local = AnimatedGradientView(instrumentation.targetContext)
            f.views.animatedBackground = global
            f.views.musicAnimatedBackground = local
            global.setStaticPresentation(true)
            for (style in listOf(MusicBackgroundStylePolicy.PALETTE,
                MusicBackgroundStylePolicy.GRADIENT, MusicBackgroundStylePolicy.ARTWORK)) {
                f.style = style
                f.controller.apply(f.result, true)
                assertTrue("Global background must retain its independent policy", isStatic(global))
                assertEquals(style == MusicBackgroundStylePolicy.PALETTE, isStatic(local))
            }
            assertEquals(listOf(Color.RED, Color.RED, Color.RED), f.leds)
        }
    }

    @Test fun sharedClassicAndCardGradientFollowsMusicPresentation() {
        instrumentation.runOnMainSync {
            val f = Fixture()
            val gradient = AnimatedGradientView(instrumentation.targetContext)
            f.views.animatedBackground = gradient
            f.views.musicAnimatedBackground = gradient
            f.style = MusicBackgroundStylePolicy.PALETTE
            f.controller.apply(f.result, true)
            assertTrue(isStatic(gradient))
            f.style = MusicBackgroundStylePolicy.GRADIENT
            f.controller.apply(f.result, true)
            assertFalse(isStatic(gradient))
        }
    }

    @Test fun sharedClassicAndCardGradientRetainsMusicColorsEvenWhenGlobalDynamicIsTheme() {
        instrumentation.runOnMainSync {
            val f = Fixture()
            val gradient = AnimatedGradientView(instrumentation.targetContext)
            f.views.animatedBackground = gradient
            f.views.musicAnimatedBackground = gradient
            f.global = false // "Tema" seleccionado para el fondo global
            f.controller.apply(f.result, true)

            assertEquals(f.result.vibrant, colorPrincipal(gradient))
            assertEquals(f.result.dimmed, colorFondo(gradient))
            assertTrue(f.reports.isEmpty())
        }
    }

    @Test fun performanceDashboardDecouplesGlobalBackgroundFromMusicPanel() {
        instrumentation.runOnMainSync {
            val f = Fixture()
            val global = AnimatedGradientView(instrumentation.targetContext)
            val local = AnimatedGradientView(instrumentation.targetContext)
            f.views.animatedBackground = global
            f.views.musicAnimatedBackground = local
            f.global = false // "Tema"
            f.controller.apply(f.result, true)

            assertEquals(f.result.vibrant, colorPrincipal(local))
            assertEquals(f.result.dimmed, colorFondo(local))
            assertNotEquals(f.result.vibrant, colorPrincipal(global))
        }
    }

    private fun isStatic(view: AnimatedGradientView) =
        view.javaClass.getDeclaredField("staticPresentation").apply { isAccessible = true }.getBoolean(view)

    private fun colorPrincipal(view: AnimatedGradientView): Int =
        view.javaClass.getDeclaredField("sourcePrincipal").apply { isAccessible = true }.getInt(view)

    private fun colorFondo(view: AnimatedGradientView): Int =
        view.javaClass.getDeclaredField("sourceFondo").apply { isAccessible = true }.getInt(view)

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
