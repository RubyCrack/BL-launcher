package com.ruben.launcherruby.ui.home.music

import android.content.Intent
import androidx.lifecycle.lifecycleScope
import com.ruben.launcherruby.databinding.ActivityHomeBinding
import com.ruben.launcherruby.ui.home.dashboard.HomeClassicDashboardController
import com.ruben.launcherruby.hardware.canbus.CarTelemetryManager
import com.ruben.launcherruby.hardware.canbus.state.InstantConsumptionReading
import com.ruben.launcherruby.hardware.canbus.state.ConsumptionSource
import android.graphics.Rect
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import com.ruben.launcherruby.ui.home.HomeViews
import com.ruben.launcherruby.features.music.MusicManager
import com.ruben.launcherruby.core.theme.ThemeManager
import com.ruben.launcherruby.ui.home.theme.HomeGraphicsQualityStyler
import com.ruben.launcherruby.ui.views.BlurUtils
import com.ruben.launcherruby.ui.views.AnimatedGradientView
import java.io.File
import android.view.LayoutInflater
import android.view.View
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.R
import com.ruben.launcherruby.testing.DiagnosticTestActivity
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MusicPanelPresentationTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private lateinit var activity: DiagnosticTestActivity
    @Before fun open() {
        activity = instrumentation.startActivitySync(Intent(instrumentation.targetContext,
            DiagnosticTestActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as DiagnosticTestActivity
    }
    @After fun close() = instrumentation.runOnMainSync { activity.finish() }

    @Test fun classicTimelineDoesNotOverlapTransport() = checkPanel(false)
    @Test fun cardModeButtonsAndMetadataKeepTheirOwnSpace() = checkPanel(true)

    @Test fun musicGradientStaysReadableAcrossThemesAndIntensityChanges() {
        instrumentation.runOnMainSync {
            val gradient = AnimatedGradientView(activity)
            gradient.pausarAnimador()
            gradient.setMaxColorChannel(76)
            gradient.layout(0, 0, 64, 64)
            val bitmap = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
            for (theme in themes) for (intensity in listOf(1f, 0.4f, 1f)) {
                ThemeManager.applyTheme(theme, gradient)
                gradient.setColorIntensity(intensity)
                gradient.draw(Canvas(bitmap))
                for (y in 0 until 64) for (x in 0 until 64) {
                    val pixel = bitmap.getPixel(x, y)
                    assertTrue("$theme exceeded music contrast surface", maxOf(Color.red(pixel), Color.green(pixel), Color.blue(pixel)) <= 76)
                }
            }
            bitmap.recycle()
        }
    }

    @Test fun processedArtworkKeepsMusicSurfaceWithinContrastBudget() {
        for (color in listOf(Color.WHITE, Color.BLACK, Color.RED, Color.GREEN, Color.BLUE, Color.YELLOW)) {
            val source = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
            val backdrop = BlurUtils.createMusicBackdrop(instrumentation.targetContext, source)
            assertNotNull("Android 9 artwork processing failed", backdrop)
            for (y in 0 until 64) for (x in 0 until 64) {
                val pixel = backdrop!!.getPixel(x, y)
                assertTrue("Artwork exceeded music contrast surface", maxOf(Color.red(pixel), Color.green(pixel), Color.blue(pixel)) <= 76)
            }
            backdrop!!.recycle()
            source.recycle()
        }
    }

    @Test fun classicRadioUsesAvailableCenterSpaceAndLargerStationButtons() = checkRadioPanel(false)
    @Test fun cardRadioUsesAvailableCenterSpaceAndLargerStationButtons() = checkRadioPanel(true)

    private fun checkRadioPanel(card: Boolean) {
        instrumentation.runOnMainSync {
            val root = LayoutInflater.from(activity).inflate(if (card) R.layout.activity_home_card else R.layout.activity_home, null)
            activity.setContentView(root)
            fun <T : View> find(id: Int): T? = root.findViewById(id)
            val ui = HomeMusicUiController()
            ui.bindViews(HomeMusicUiController.MusicViews(find(R.id.musicProgress), find(R.id.musicProgressBlock),
                find(R.id.musicProgressRing), find(R.id.progressContainer), find(R.id.cardAlbum),
                find(R.id.txtTimeCurrent), find(R.id.txtTimeTotal), find(R.id.btnPlayPause),
                find(R.id.controlsLayout), find(R.id.btnPrev), find(R.id.btnNext), find(R.id.btnSelectorMusica)), card)
            find<TextView>(R.id.txtSongName)!!.text = "VRadio"
            find<TextView>(R.id.txtArtistAndAlbum)!!.text = "Reproduciendo"
            find<View>(R.id.btnShuffle)!!.visibility = View.GONE
            find<View>(R.id.btnRepeat)!!.visibility = View.GONE
            val wave = find<com.ruben.launcherruby.ui.views.RadioWaveView>(R.id.radioWaveView)!!
            wave.visibility = View.VISIBLE
            wave.iniciar()
            val density = root.resources.displayMetrics.density
            for (height in listOf(600, 720)) {
                ui.updateControls(true, false, true, "line", 0, true, false)
                root.measure(View.MeasureSpec.makeMeasureSpec((1024 * density).toInt(), View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec((height * density).toInt(), View.MeasureSpec.EXACTLY))
                root.layout(0, 0, root.measuredWidth, root.measuredHeight)
                val header = find<View>(if (card) R.id.txtArtistAndAlbum else R.id.cardAlbum)!!
                val controls = find<View>(R.id.controlsLayout)!!
                assertTrue(bounds(root, wave).top >= bounds(root, header).bottom)
                assertTrue(bounds(root, wave).bottom <= bounds(root, controls).top)
                assertTrue("Wave viewport stays visible", wave.height > 0)
                for (id in listOf(R.id.btnPrev, R.id.btnNext)) {
                    val button = find<View>(id)!!
                    assertEquals((64 * density + 0.5f).toInt(), button.width)
                    assertEquals((64 * density + 0.5f).toInt(), button.height)
                }
                val widget = find<View>(R.id.musicWidget)!!
                val image = Bitmap.createBitmap(widget.width, widget.height, Bitmap.Config.ARGB_8888)
                val area = bounds(root, widget)
                val canvas = Canvas(image)
                canvas.translate(-area.left.toFloat(), -area.top.toFloat())
                root.draw(canvas)
                File(activity.filesDir, "radio-${if(card) "card" else "classic"}-$height.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
                image.recycle()
                ui.updateControls(false, false, true, "line", 180_000, false, false)
                assertEquals((48 * density + 0.5f).toInt(), find<View>(R.id.btnPrev)!!.layoutParams.width)
                assertEquals((56 * density + 0.5f).toInt(), controls.layoutParams.height)
            }
            wave.detener()
        }
    }

    @Test fun classicConnectivityAndVehicleReadingsStayInSeparateColumns() {
        instrumentation.runOnMainSync {
            val root = LayoutInflater.from(activity).inflate(R.layout.activity_home, null)
            activity.setContentView(root)
            val density = root.resources.displayMetrics.density
            val binding = ActivityHomeBinding.bind(root)
            val controller = HomeClassicDashboardController(activity, activity.lifecycleScope, binding, HomeViews()) {}
            controller.bindShell()
            controller.renderVehicleReadings(750, InstantConsumptionReading(6.5f, ConsumptionSource.RAISE_PSA))
            assertEquals("750 km", binding.txtClassicRange.text.toString())
            assertTrue(binding.txtClassicConsumption.text.toString().startsWith("≈"))
            assertTrue(binding.classicConsumptionCell.tooltipText.toString().contains("sin conversión por velocidad"))
            assertFalse(binding.classicConsumptionCell.tooltipText.toString().contains("L/h"))
            binding.safeRouteViewClassic.setData(null, null, false, false, rangeKm = 750)
            assertFalse(binding.safeRouteViewClassic.contentDescription.toString().contains("Autonomía"))
            controller.renderVehicleReadings(750, InstantConsumptionReading(6.5f, ConsumptionSource.TORQUE))
            assertTrue(binding.txtClassicConsumption.text.toString().startsWith("≈"))
            assertTrue(binding.classicConsumptionCell.tooltipText.toString().contains("Torque"))
            assertTrue(binding.classicConsumptionCell.tooltipText.toString().contains("pendiente de validar"))
            controller.renderVehicleReadings(CarTelemetryManager.UNKNOWN_INT, null)
            assertEquals("— km", binding.txtClassicRange.text.toString())
            assertEquals("—", binding.txtClassicConsumption.text.toString())
            controller.renderVehicleReadings(750, InstantConsumptionReading(6.5f, ConsumptionSource.RAISE_PSA))
            root.measure(View.MeasureSpec.makeMeasureSpec((1024 * density).toInt(), View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec((600 * density).toInt(), View.MeasureSpec.EXACTLY))
            root.layout(0, 0, root.measuredWidth, root.measuredHeight)
            val connectivity = root.findViewById<View>(R.id.connectivityContainer)
            val readings = root.findViewById<View>(R.id.classicVehicleReadings)
            assertTrue(bounds(root, connectivity).right < bounds(root, readings).left)
            for (id in listOf(R.id.rowBluetooth, R.id.rowWifi, R.id.rowGps)) {
                val row = root.findViewById<View>(id)
                assertTrue("Connectivity row keeps 48dp: ${row.height / density}dp ${bounds(root, row)}", row.height >= (48 * density).toInt())
            }
            val widget = root.findViewById<View>(R.id.classicWeatherCard)
            val image = Bitmap.createBitmap(widget.width, widget.height, Bitmap.Config.ARGB_8888)
            val area = bounds(root, widget)
            val canvas = Canvas(image)
            canvas.translate(-area.left.toFloat(), -area.top.toFloat())
            root.draw(canvas)
            File(activity.filesDir, "classic-vehicle-readings.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
            image.recycle()
        }
    }

    @Test fun cardPlaylistHeaderKeepsTimelineClear() = checkPanel(true, playlistVisible = true)
    @Test fun classicPlaylistHeaderKeepsTimelineClearAt720() = checkPanel(false, playlistVisible = true, heightDp = 720)

    private fun checkPanel(card: Boolean, playlistVisible: Boolean = false, heightDp: Int = 600) {
        instrumentation.runOnMainSync {
            for (theme in themes) for (quality in listOf("standard", "enhanced")) for (style in listOf("line", "block", "ring")) {
                val root = LayoutInflater.from(activity).inflate(if (card) R.layout.activity_home_card else R.layout.activity_home, null)
                activity.setContentView(root)
                root.findViewById<View>(R.id.btnSpotifyPlaylists)?.visibility = if (playlistVisible) View.VISIBLE else View.GONE
                val gradient = root.findViewById<AnimatedGradientView>(R.id.musicAnimatedBackground)
                gradient.setMaxColorChannel(76)
                ThemeManager.applyTheme(theme, gradient)
                HomeGraphicsQualityStyler.apply(root, if (card) "card" else "classic", quality,
                    ThemeManager.getThemeColors(theme).accent, allowEntryFeedback = false)
                fun <T : View> find(id: Int): T? = root.findViewById(id)
                val ui = HomeMusicUiController()
                ui.bindViews(HomeMusicUiController.MusicViews(find(R.id.musicProgress), find(R.id.musicProgressBlock),
                    find(R.id.musicProgressRing), find(R.id.progressContainer), find(R.id.cardAlbum),
                    find(R.id.txtTimeCurrent), find(R.id.txtTimeTotal), find(R.id.btnPlayPause),
                    find(R.id.controlsLayout), find(R.id.btnPrev), find(R.id.btnNext), find(R.id.btnSelectorMusica)), card)
                ui.updateControls(false, false, true, style, 180_000L, true, false)
                find<TextView>(R.id.txtSongName)?.text = "Una canción con un título muy largo para comprobar el espacio disponible"
                find<TextView>(R.id.txtArtistAndAlbum)?.text = "Artista con nombre largo · Álbum con nombre largo"
                find<TextView>(R.id.txtNextTrack)?.apply { visibility = View.VISIBLE; text = "Siguiente · Otro título muy largo" }
                find<TextView>(R.id.txtTimeCurrent)?.text = "120:59"
                find<TextView>(R.id.txtTimeTotal)?.text = "180:00"
                find<View>(R.id.btnShuffle)?.visibility = View.VISIBLE
                find<View>(R.id.btnRepeat)?.visibility = View.VISIBLE
                val modes = HomeMusicModeControlsController(HomeViews().apply {
                    btnShuffle = find(R.id.btnShuffle); btnRepeat = find(R.id.btnRepeat)
                    musicProgress = find(R.id.musicProgress); musicProgressBlock = find(R.id.musicProgressBlock); musicProgressRing = find(R.id.musicProgressRing)
                })
                modes.render(MusicManager.MusicState(soportaShuffle = true, soportaRepeat = true, shuffleOn = true, repeatMode = 2), false, !card, ThemeManager.getThemeColors(theme).accent)
                modes.applyProgressColor(ThemeManager.getThemeColors(theme).accent)
                find<View>(R.id.musicProgressTouch)?.visibility = View.VISIBLE
                val density = root.resources.displayMetrics.density
                root.measure(View.MeasureSpec.makeMeasureSpec((1024 * density).toInt(), View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec((heightDp * density).toInt(), View.MeasureSpec.EXACTLY))
                root.layout(0, 0, root.measuredWidth, root.measuredHeight)
                val buttons = listOf(R.id.btnShuffle, R.id.btnPrev, R.id.btnPlayPause, R.id.btnNext, R.id.btnRepeat)
                for (i in buttons.indices) for (j in i + 1 until buttons.size) {
                    val a = find<View>(buttons[i])!!; val b = find<View>(buttons[j])!!
                    assertFalse("$card/$style button overlap ${a.resources.getResourceEntryName(a.id)} ${b.resources.getResourceEntryName(b.id)} ${bounds(root,a)} ${bounds(root,b)}",
                        Rect.intersects(bounds(root,a), bounds(root,b)))
                }
                if (style != "ring") {
                    val progress = find<View>(if (style == "line") R.id.musicProgress else R.id.musicProgressBlock)!!
                    for (id in buttons) assertFalse("$card/$style progress overlaps transport", Rect.intersects(bounds(root,progress), bounds(root,find<View>(id)!!)))
                }
                if (style != "ring") {
                    val seek = find<View>(R.id.musicProgressTouch)!!
                    assertTrue("Seek target must remain 48dp", seek.height >= (48 * density).toInt())
                    for (id in listOf(R.id.txtSongName, R.id.txtArtistAndAlbum, R.id.txtNextTrack) + buttons) {
                        assertFalse("$card/$style seek overlaps ${root.resources.getResourceEntryName(id)} ${bounds(root, seek)} ${bounds(root, find<View>(id)!!)}",
                            Rect.intersects(bounds(root, seek), bounds(root, find<View>(id)!!)))
                    }
                }
                if (theme == "Light" && quality == "enhanced") {
                    val widget = find<View>(R.id.musicWidget)!!
                    val image = Bitmap.createBitmap(widget.width, widget.height, Bitmap.Config.ARGB_8888)
                    val area = bounds(root, widget)
                    val canvas = Canvas(image)
                    canvas.translate(-area.left.toFloat(), -area.top.toFloat())
                    root.draw(canvas)
                    File(activity.filesDir, "music-${if(card) "card" else "classic"}-$style.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    image.recycle()
                }
                for (radio in listOf(false, true)) {
                    ui.updateControls(radio, radio, true, style, 0, false, radio)
                    assertEquals(View.GONE, find<View>(R.id.progressContainer)!!.visibility)
                    assertEquals(View.GONE, find<View>(R.id.musicProgressRing)!!.visibility)
                    assertEquals(View.GONE, find<View>(R.id.txtTimeCurrent)!!.visibility)
                    assertEquals(if (radio) View.GONE else View.VISIBLE, find<View>(R.id.btnPlayPause)!!.visibility)
                }
                ui.updateControls(false, false, true, style, 180_000L, true, false)
                val nextTrack = find<View>(R.id.txtNextTrack)!!
                val artist = find<View>(R.id.txtArtistAndAlbum)!!
                assertTrue("Next track stays below artist in both dashboards", bounds(root,nextTrack).top >= bounds(root,artist).bottom)
                val currentTime = find<View>(R.id.txtTimeCurrent)!!
                assertTrue("$card/$style metadata crosses time lane ${bounds(root,artist)} ${bounds(root,currentTime)}", bounds(root,artist).bottom <= bounds(root,currentTime).top)
            }
        }
    }
    private val themes = listOf("Light", "Dark", "Sky Glass", "Rose Dusk", "Arctic Drive",
        "Emerald Night", "Midnight Drive", "Sport Red", "Cyber Purple")

    private fun bounds(root: View, view: View): Rect = Rect().also {
        view.getDrawingRect(it)
        (root as android.view.ViewGroup).offsetDescendantRectToMyCoords(view, it)
    }
}
