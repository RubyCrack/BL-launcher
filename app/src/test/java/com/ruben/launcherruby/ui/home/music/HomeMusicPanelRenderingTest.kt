package com.ruben.launcherruby.ui.home.music

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.theme.ThemeManager
import com.ruben.launcherruby.ui.home.theme.HomeGraphicsQualityStyler
import com.ruben.launcherruby.ui.views.AnimatedGradientView
import java.io.File
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, qualifiers = "w1024dp-h600dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeMusicPanelRenderingTest {
    @Test fun classicPanoramicRadioReservesRoomForTheWave() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_LauncherRuby)
        val root = LayoutInflater.from(context).inflate(R.layout.activity_home, null)
        val wave = root.findViewById<View>(R.id.radioWaveView)
        val panel = wave.parent as ClassicMusicPanelLayout
        panel.findViewById<View>(R.id.btnPlayPause).visibility = View.GONE
        wave.visibility = View.VISIBLE
        panel.measure(View.MeasureSpec.makeMeasureSpec(640, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(160, View.MeasureSpec.EXACTLY))
        panel.layout(0, 0, 640, 160)

        assertTrue("Radio wave height: ${wave.height}", wave.height >= 16)
        assertTrue(wave.top >= panel.findViewById<View>(R.id.cardAlbum).bottom)
        assertTrue(wave.bottom <= panel.findViewById<View>(R.id.controlsLayout).top)
    }

    @Test fun renderRealMusicLayoutsWithLongMetadataAndEveryAvailableProgressStyle() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_LauncherRuby)
        val source = Bitmap.createBitmap(160, 160, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(25, 90, 120))
            Canvas(this).drawCircle(75f, 70f, 55f, Paint().apply { color = Color.rgb(240, 165, 30) })
        }
        try {
            for (dashboard in listOf("classic", "card", "performance")) {
                val layout = when (dashboard) {
                    "classic" -> R.layout.activity_home
                    "card" -> R.layout.activity_home_card
                    else -> R.layout.activity_home_performance
                }
                for (theme in listOf("Light", "Dark")) {
                    val styles = if (dashboard == "performance") listOf("none") else listOf("line", "block", "ring")
                    for (style in styles) {
                        val root = LayoutInflater.from(context).inflate(layout, null)
                        fun <T : View> find(id: Int): T? = root.findViewById(id)
                        val performance = dashboard == "performance"
                        val gradient = find<AnimatedGradientView>(if (performance) R.id.musicAnimatedBackgroundPerf else R.id.musicAnimatedBackground)!!
                        gradient.setMusicPanelPresentation(true)
                        gradient.setMaxColorChannel(76)
                        gradient.setStaticPresentation(true)
                        ThemeManager.applyTheme(theme, gradient)
                        HomeGraphicsQualityStyler.apply(root, dashboard, "standard", ThemeManager.getThemeColors(theme).accent, allowEntryFeedback = false)
                        val title = find<TextView>(if (performance) R.id.txtTitleCruise else R.id.txtSongName)!!
                        title.text = "Canción muy larga · ¿Dónde estás? — 東京 / Edición especial"
                        find<TextView>(if (performance) R.id.txtArtistCruise else R.id.txtArtistAndAlbum)!!.text =
                            if (theme == "Light") "" else "Artista invitado · Álbum de prueba"
                        find<ImageView>(if (performance) R.id.albumArtCruise else R.id.imgAlbum)!!.setImageBitmap(source)
                        val panel = find<View>(when (dashboard) {
                            "classic" -> R.id.classicMusicCard
                            "card" -> R.id.musicWidget
                            else -> R.id.cruiseMusicStripPerf
                        })!!
                        panel.visibility = View.VISIBLE
                        if (performance) {
                            find<View>(R.id.safeRouteViewPerformance)!!.visibility = View.VISIBLE
                        } else {
                            find<TextView>(R.id.txtTimeCurrent)!!.text = "1:10"
                            find<TextView>(R.id.txtTimeTotal)!!.text = "4:17"
                            val ui = HomeMusicUiController()
                            ui.bindViews(HomeMusicUiController.MusicViews(find(R.id.musicProgress), find(R.id.musicProgressBlock),
                                find(R.id.musicProgressRing), find(R.id.progressContainer), find(R.id.cardAlbum),
                                find(R.id.txtTimeCurrent), find(R.id.txtTimeTotal), find(R.id.btnPlayPause),
                                find(R.id.controlsLayout), find(R.id.btnPrev), find(R.id.btnNext), find(R.id.btnSelectorMusica)), dashboard == "card")
                            ui.updateControls(false, false, true, style, 257_000L, true, false)
                        }
                        root.measure(View.MeasureSpec.makeMeasureSpec(1024, View.MeasureSpec.EXACTLY),
                            View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.EXACTLY))
                        root.layout(0, 0, 1024, 600)
                        assertTrue("Empty panel $dashboard/$theme/$style", panel.width > 0 && panel.height > 0)
                        assertTrue(title.width > 0 && title.height > 0)
                        if (!performance) {
                            for (id in listOf(R.id.txtTimeCurrent, R.id.txtTimeTotal)) {
                                val time = find<TextView>(id)!!
                                val needed = time.paint.measureText(time.text.toString())
                                assertTrue("Clipped time $dashboard/$theme/$style: ${time.text}, width=${time.width}, needed=$needed",
                                    time.width - time.compoundPaddingLeft - time.compoundPaddingRight >= needed)
                                assertEquals("Wrapped time $dashboard/$theme/$style: ${time.text}, layoutWidth=${time.layout.width}",
                                    1, time.lineCount)
                            }
                        }
                        if (dashboard == "card") {
                            assertEquals(22f, title.textSize, .01f)
                            assertEquals(Color.WHITE, title.currentTextColor)
                            assertTrue(title.typeface.isBold)
                            val artist = find<TextView>(R.id.txtArtistAndAlbum)!!
                            assertEquals(16f, artist.textSize, .01f)
                            val art = find<AlbumArtCardView>(R.id.cardAlbum)!!
                            assertEquals(16f, art.radius, .01f)
                            assertTrue(art.width >= 64 && art.height >= 64)
                            val backdrop = find<ImageView>(R.id.musicAlbumBackdrop)!!
                            val bitmap = requireNotNull(com.ruben.launcherruby.ui.views.BlurUtils.createMusicBackdrop(source,
                                HomeMusicBackdropGeometry(HomeMusicBackdropProfile.CARD, panel.width, panel.height)))
                            backdrop.setImageBitmap(bitmap)
                            backdrop.visibility = View.VISIBLE
                            backdrop.alpha = 1f
                            gradient.visibility = View.GONE
                            root.measure(View.MeasureSpec.makeMeasureSpec(1024, View.MeasureSpec.EXACTLY),
                                View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.EXACTLY))
                            root.layout(0, 0, 1024, 600)
                            assertEquals(panel.width, backdrop.width)
                            assertEquals(panel.height, backdrop.height)
                        }
                        val image = Bitmap.createBitmap(panel.width, panel.height, Bitmap.Config.ARGB_8888)
                        try {
                            panel.draw(Canvas(image))
                            // Capture a second static frame after the initial draw has settled.
                            image.eraseColor(Color.TRANSPARENT)
                            panel.draw(Canvas(image))
                            val file = File("build/reports/music-panel/$dashboard-$theme-$style.png")
                            requireNotNull(file.parentFile).mkdirs()
                            file.outputStream().use { assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                        } finally {
                            image.recycle()
                            if (dashboard == "card") {
                                val backdrop = find<ImageView>(R.id.musicAlbumBackdrop)!!
                                val rendered = (backdrop.drawable as android.graphics.drawable.BitmapDrawable).bitmap
                                backdrop.setImageDrawable(null)
                                rendered.recycle()
                            }
                        }
                    }
                }
            }
        } finally { source.recycle() }
    }
}
