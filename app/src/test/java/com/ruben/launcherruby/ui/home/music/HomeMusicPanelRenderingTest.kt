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
    @Test fun dashboardControlsFitBothHeadUnitSizes() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_LauncherRuby)
        for ((width, height) in listOf(800 to 480, 1024 to 600)) {
            for (layout in listOf(R.layout.activity_home, R.layout.activity_home_card, R.layout.activity_home_performance)) {
                for (style in listOf("line", "block", "ring")) {
                    val root = LayoutInflater.from(context).inflate(layout, null) as android.view.ViewGroup
                    fun find(id: Int): View = root.findViewById(id)
                    fun bounds(view: View) = android.graphics.Rect(0, 0, view.width, view.height).also {
                        root.offsetDescendantRectToMyCoords(view, it)
                    }
                    val performance = layout == R.layout.activity_home_performance
                    val ids = if (performance) listOf(R.id.btnPrevCruise, R.id.btnNextCruise, R.id.btnShuffleCruise, R.id.btnRepeatCruise)
                        else listOf(R.id.btnPrev, R.id.btnPlayPause, R.id.btnNext, R.id.btnShuffle, R.id.btnRepeat, R.id.btnSelectorMusica, R.id.btnSpotifyPlaylists)
                    val title = find(if (performance) R.id.txtTitleCruise else R.id.txtSongName) as TextView
                    title.text = "Una canción muy larga de un álbum con un título largo"
                    val artist = find(if (performance) R.id.txtArtistCruise else R.id.txtArtistAndAlbum) as TextView
                    artist.text = "Nombre del artista y el álbum"
                    ids.forEach { find(it).visibility = View.VISIBLE }
                    if (performance) {
                        listOf(R.id.safeRouteViewPerformance, R.id.cruiseMusicStripPerf, R.id.musicExtraControlsCruise)
                            .forEach { find(it).visibility = View.VISIBLE }
                    } else {
                        val ui = HomeMusicUiController()
                        ui.bindViews(HomeMusicUiController.MusicViews(
                            root.findViewById(R.id.musicProgress), root.findViewById(R.id.musicProgressBlock),
                            root.findViewById(R.id.musicProgressRing), find(R.id.progressContainer), find(R.id.cardAlbum),
                            root.findViewById(R.id.txtTimeCurrent), root.findViewById(R.id.txtTimeTotal),
                            root.findViewById(R.id.btnPlayPause), find(R.id.controlsLayout),
                            root.findViewById(R.id.btnPrev), root.findViewById(R.id.btnNext), find(R.id.btnSelectorMusica)
                        ), layout == R.layout.activity_home_card)
                        ui.updateControls(false, false, true, style, 257_000L, true, false)
                        find(R.id.musicProgressTouch).visibility = if (style == "ring") View.GONE else View.VISIBLE
                    }
                    root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
                    root.layout(0, 0, width, height)
                    val label = "$width/$layout/$style"
                    assertTrue("$label title ${title.width}", title.width >= if (performance) 160 else 70)
                    if (performance) {
                        assertEquals(android.text.TextUtils.TruncateAt.END, title.ellipsize)
                        assertTrue("$label metadata overlaps transport", bounds(artist).bottom <= bounds(find(R.id.btnPrevCruise)).top)
                    } else if (layout == R.layout.activity_home_card) {
                        val content = bounds(find(R.id.cardMusicContent))
                        assertTrue("$label title ${bounds(title)} outside $content", content.contains(bounds(title)))
                        val album = find(R.id.cardAlbum)
                        assertTrue("$label album ${album.width}×${album.height}", album.width >= 24 && album.height >= 24)
                    }
                    ids.forEachIndexed { index, id ->
                        val button = find(id)
                        assertTrue("$label button $id ${button.width}×${button.height}", button.width >= 56 && button.height >= 56)
                        ids.drop(index + 1).forEach { other ->
                            assertFalse("$label $id overlaps $other", android.graphics.Rect.intersects(bounds(button), bounds(find(other))))
                        }
                    }
                    if (!performance && style != "ring") {
                        val seek = find(R.id.musicProgressTouch)
                        assertTrue("$label seek height ${seek.height}", seek.height >= 56)
                        (ids + R.id.txtSongName).forEach { id ->
                            assertFalse("$label seek ${bounds(seek)} overlaps ${root.resources.getResourceEntryName(id)} ${bounds(find(id))}", android.graphics.Rect.intersects(bounds(seek), bounds(find(id))))
                        }
                    }
                    if (!performance && style == "ring") {
                        val track = bounds(find(R.id.musicProgressRing))
                        val play = bounds(find(R.id.btnPlayPause))
                        assertTrue("$label ring $track play $play", play.top - track.top >= 10 && track.bottom - play.bottom >= 10)
                        val controls = find(R.id.controlsLayout) as android.view.ViewGroup
                        val ring = find(R.id.musicProgressRing) as com.ruben.launcherruby.ui.views.PillProgressView
                        var seekTaps = 0
                        var playTaps = 0
                        ring.setOnTouchListener { _, event ->
                            if (ring.isTrackHit(event.x, event.y)) {
                                if (event.action == android.view.MotionEvent.ACTION_UP) seekTaps++
                                true
                            } else false
                        }
                        find(R.id.btnPlayPause).setOnTouchListener { _, event ->
                            if (event.action == android.view.MotionEvent.ACTION_UP) playTaps++
                            true
                        }
                        fun tap(x: Float, y: Float) {
                            for (action in listOf(android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_UP)) {
                                val event = android.view.MotionEvent.obtain(0L, 10L, action, x, y, 0)
                                try { controls.dispatchTouchEvent(event) } finally { event.recycle() }
                            }
                        }
                        tap(ring.x + ring.width / 2f, ring.y + 3f)
                        val playButton = find(R.id.btnPlayPause)
                        tap(playButton.x + playButton.width / 2f, playButton.y + playButton.height / 2f)
                        assertEquals("$label ring hit", 1, seekTaps)
                        assertEquals("$label play hit", 1, playTaps)
                    }
                    if (!performance) {
                        assertEquals(16f, (find(R.id.txtTimeCurrent) as TextView).textSize, .01f)
                    }
                }
            }
        }
    }

    @Test fun compactClassicMinimalSeparatesTimelineFromMetadataAndActions() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_LauncherRuby)
        for ((width, height) in listOf(560 to 124, 690 to 160)) {
            val root = LayoutInflater.from(context).inflate(R.layout.activity_home, null)
            val panel = root.findViewById<ClassicMusicPanelLayout>(R.id.musicWidget)
            fun find(id: Int): View = panel.findViewById(id)
            fun bounds(view: View) = android.graphics.Rect(0, 0, view.width, view.height).also {
                panel.offsetDescendantRectToMyCoords(view, it)
            }
            find(R.id.btnSpotifyPlaylists).visibility = View.VISIBLE
            (find(R.id.txtSongName) as TextView).text = "Título largo de la pista"
            (find(R.id.txtTimeCurrent) as TextView).text = "120:59"
            (find(R.id.txtTimeTotal) as TextView).text = "180:00"
            for (block in listOf(false, true)) {
                find(R.id.musicProgressBlock).visibility = if (block) View.VISIBLE else View.GONE
                find(R.id.musicProgress).visibility = if (block) View.GONE else View.VISIBLE
                panel.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
                panel.layout(0, 0, width, height)
                val seek = find(R.id.musicProgressTouch)
                assertEquals(56, seek.height)
                val obstacles = listOf(R.id.btnSelectorMusica, R.id.btnSpotifyPlaylists, R.id.txtSongName,
                    R.id.controlsLayout, R.id.cardAlbum)
                for (id in obstacles) {
                    assertFalse("$width seek ${bounds(seek)} overlaps ${panel.resources.getResourceEntryName(id)} ${bounds(find(id))}",
                        android.graphics.Rect.intersects(bounds(seek), bounds(find(id))))
                }
                assertFalse(android.graphics.Rect.intersects(bounds(find(R.id.txtTimeCurrent)), bounds(find(R.id.txtTimeTotal))))
            }
        }
    }

    @Test fun performanceControlsAnnounceShuffleAndRepeatState() {
        val activity = org.robolectric.Robolectric.buildActivity(
            com.ruben.launcherruby.testing.MapSettingsTestActivity::class.java
        ).setup()
        val binding = com.ruben.launcherruby.databinding.ActivityHomePerformanceBinding.inflate(activity.get().layoutInflater)
        val controller = com.ruben.launcherruby.ui.home.dashboard.HomeCruisePanelController(binding, io.mockk.mockk(relaxed = true))
        try {
            for ((shuffle, repeat) in listOf(
                false to android.support.v4.media.session.PlaybackStateCompat.REPEAT_MODE_NONE,
                true to android.support.v4.media.session.PlaybackStateCompat.REPEAT_MODE_ONE,
                true to android.support.v4.media.session.PlaybackStateCompat.REPEAT_MODE_ALL
            )) {
                controller.onMusicState(com.ruben.launcherruby.features.music.MusicManager.MusicState(
                    soportaShuffle = true, soportaRepeat = true, shuffleOn = shuffle, repeatMode = repeat
                ))
                assertEquals(shuffle, binding.btnShuffleCruise.isSelected)
                assertEquals(binding.root.context.getString(if (shuffle) R.string.music_shuffle_on else R.string.music_shuffle_off),
                    binding.btnShuffleCruise.contentDescription)
                assertEquals(repeat != android.support.v4.media.session.PlaybackStateCompat.REPEAT_MODE_NONE, binding.btnRepeatCruise.isSelected)
                val label = when (repeat) {
                    android.support.v4.media.session.PlaybackStateCompat.REPEAT_MODE_ONE -> R.string.music_repeat_one
                    android.support.v4.media.session.PlaybackStateCompat.REPEAT_MODE_ALL -> R.string.music_repeat_all
                    else -> R.string.music_repeat_off
                }
                assertEquals(binding.root.context.getString(label), binding.btnRepeatCruise.contentDescription)
            }
        } finally { activity.pause().stop().destroy() }
    }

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
        assertTrue(wave.left >= panel.findViewById<View>(R.id.cardAlbum).right)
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
