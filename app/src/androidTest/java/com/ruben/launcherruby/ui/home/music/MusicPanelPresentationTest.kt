package com.ruben.launcherruby.ui.home.music

import android.content.Intent
import androidx.lifecycle.lifecycleScope
import com.ruben.launcherruby.databinding.ActivityHomeBinding
import com.ruben.launcherruby.databinding.ActivityHomeCardBinding
import com.ruben.launcherruby.databinding.ActivityHomePerformanceBinding
import com.ruben.launcherruby.ui.home.dashboard.HomeClassicDashboardController
import com.ruben.launcherruby.ui.home.dashboard.HomeCardDashboardController
import com.ruben.launcherruby.ui.home.dashboard.HomePerformanceDashboardController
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
import com.ruben.launcherruby.ui.home.telemetry.TripComputer
import com.ruben.launcherruby.ui.views.BlurUtils
import com.ruben.launcherruby.ui.views.AnimatedGradientView
import java.io.File
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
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

    @Test fun paleArtworkPreviewsKeepSoftColorAndNoPanelBands() {
        val source = Bitmap.createBitmap(240, 240, Bitmap.Config.ARGB_8888)
        android.graphics.Canvas(source).apply {
            drawColor(Color.rgb(240, 238, 236))
            val paint = android.graphics.Paint().apply { color = Color.rgb(135, 35, 72) }
            drawRect(0f, 0f, 20f, 240f, paint)
            drawRect(220f, 0f, 240f, 240f, paint)
            paint.color = Color.rgb(32, 90, 115)
            drawCircle(28f, 20f, 26f, paint)
            drawCircle(220f, 216f, 28f, paint)
        }
        try {
            instrumentation.runOnMainSync {
                for (profile in HomeMusicBackdropProfile.entries) {
                    val layout = when (profile) {
                        HomeMusicBackdropProfile.CLASSIC -> R.layout.activity_home
                        HomeMusicBackdropProfile.CARD -> R.layout.activity_home_card
                        HomeMusicBackdropProfile.PERFORMANCE -> R.layout.activity_home_performance
                    }
                    val root = LayoutInflater.from(activity).inflate(layout, null)
                    activity.setContentView(root)
                    val views = HomeViews()
                    when (profile) {
                        HomeMusicBackdropProfile.CLASSIC -> HomeClassicDashboardController(activity, activity.lifecycleScope, ActivityHomeBinding.bind(root), views) {}.bindShell()
                        HomeMusicBackdropProfile.CARD -> HomeCardDashboardController(ActivityHomeCardBinding.bind(root), views, {}, {}, {}, {}, {}).bindShell()
                        HomeMusicBackdropProfile.PERFORMANCE -> {
                            val binding = ActivityHomePerformanceBinding.bind(root)
                            HomePerformanceDashboardController(binding, views, TripComputer()).bindShell()
                            binding.safeRouteViewPerformance.visibility = View.VISIBLE
                            binding.cruiseMusicStripPerf.visibility = View.VISIBLE
                            binding.txtTitleCruise.text = "Cosquilleo"
                            binding.txtArtistCruise.text = "Lucho RK"
                        }
                    }
                    root.findViewById<TextView>(R.id.txtSongName)?.text = "Cosquilleo"
                    root.findViewById<TextView>(R.id.txtArtistAndAlbum)?.text = "Lucho RK"
                    root.findViewById<TextView>(R.id.txtNextTrack)?.apply { text = "Siguiente · Gusto Fino — mvrk"; visibility = View.VISIBLE }
                    root.findViewById<ImageView>(R.id.imgAppActual)?.setImageResource(R.drawable.ic_spotify_dark)
                    views.imgAlbum?.setImageBitmap(source)
                    if (profile != HomeMusicBackdropProfile.PERFORMANCE) bindMusicUi(root, profile == HomeMusicBackdropProfile.CARD).updateControls(false, false, true, "line", 150_000, false, false)
                    val density = root.resources.displayMetrics.density
                    measureRoot(root, density, 1280, 720)
                    val backdrop = requireNotNull(views.musicAlbumBackdrop)
                    val parent = backdrop.parent as ViewGroup
                    val geometry = requireNotNull(HomeMusicBackdropGeometryResolver.resolve(parent, profile, requireNotNull(views.musicBackdropForegroundAnchors), density))
                    val output = requireNotNull(BlurUtils.createMusicBackdrop(source, geometry))
                    assertTrue("Colors remain visible", maxChannel(output, .08f, .5f) > 0)
                    backdrop.setImageBitmap(output)
                    backdrop.visibility = View.VISIBLE
                    views.musicAnimatedBackground?.visibility = View.GONE
                    root.findViewById<TextView>(R.id.txtTimeCurrent)?.text = "0:01"
                    root.findViewById<TextView>(R.id.txtTimeTotal)?.text = "2:30"
                    measureRoot(root, density, 1280, 720)
                    val panel = parent
                    val image = Bitmap.createBitmap(panel.width, panel.height, Bitmap.Config.ARGB_8888)
                    panel.draw(android.graphics.Canvas(image))
                    val name = "music-soft-${profile.name.lowercase()}.png"
                    File(activity.externalCacheDir, name).outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    image.recycle()
                    backdrop.setImageDrawable(null)
                    output.recycle()
                }
            }
            for (profile in HomeMusicBackdropProfile.entries) {
                val name = "music-soft-${profile.name.lowercase()}.png"
                android.os.ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand("cp ${activity.externalCacheDir!!.absolutePath}/$name /sdcard/Download/$name")).use { it.readBytes() }
            }
        } finally { source.recycle() }
    }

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

    @Test fun processedArtworkProtectsMeasuredForegroundBoundsAndKeepsImageOnlyAreasDetailed() {
        val density = instrumentation.targetContext.resources.displayMetrics.density
        val source = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
        try {
            instrumentation.runOnMainSync {
                val classicRoot = LayoutInflater.from(activity).inflate(R.layout.activity_home, null)
                activity.setContentView(classicRoot)
                val classicBinding = ActivityHomeBinding.bind(classicRoot)
                val classicViews = HomeViews()
                HomeClassicDashboardController(activity, activity.lifecycleScope, classicBinding, classicViews) {}.bindShell()
                val classicUi = bindMusicUi(classicRoot, card = false)
                setLongMusicMetadata(classicRoot)
                for (height in listOf(600, 720)) for (style in listOf("line", "block", "ring")) {
                    classicUi.updateControls(false, false, true, style, 180_000L, true, false)
                    measureRoot(classicRoot, density, 1024, height)
                    val output = assertBackdropProtectsAnchors(
                        source, classicBinding.musicAlbumBackdrop, HomeMusicBackdropProfile.CLASSIC,
                        requireNotNull(classicViews.musicBackdropForegroundAnchors), density
                    )
                    assertTrue("White Classic backdrop remains protected", maxChannel(output, 0.08f, 0.24f) <= 76)
                    output.recycle()
                }

                val cardRoot = LayoutInflater.from(activity).inflate(R.layout.activity_home_card, null)
                activity.setContentView(cardRoot)
                val cardBinding = ActivityHomeCardBinding.bind(cardRoot)
                val cardViews = HomeViews()
                HomeCardDashboardController(cardBinding, cardViews, {}, {}, {}, {}, {}).bindShell()
                val cardUi = bindMusicUi(cardRoot, card = true)
                setLongMusicMetadata(cardRoot)
                for (height in listOf(600, 720)) for (style in listOf("line", "block", "ring")) {
                    cardUi.updateControls(false, false, true, style, 180_000L, true, false)
                    measureRoot(cardRoot, density, 1024, height)
                    val output = assertBackdropProtectsAnchors(
                        source, cardBinding.musicAlbumBackdrop, HomeMusicBackdropProfile.CARD,
                        requireNotNull(cardViews.musicBackdropForegroundAnchors), density
                    )
                    assertTrue("White Card backdrop remains evenly protected", maxChannel(output, 0.5f, 0.3f) <= 76)
                    output.recycle()
                }

                val performanceRoot = LayoutInflater.from(activity).inflate(R.layout.activity_home_performance, null)
                activity.setContentView(performanceRoot)
                val performanceBinding = ActivityHomePerformanceBinding.bind(performanceRoot)
                val performanceViews = HomeViews()
                HomePerformanceDashboardController(performanceBinding, performanceViews, TripComputer()).bindShell()
                performanceBinding.safeRouteViewPerformance.visibility = View.VISIBLE
                performanceBinding.cruiseMusicStripPerf.visibility = View.VISIBLE
                performanceBinding.txtTitleCruise.text = "Título de canción excepcionalmente largo para comprobar protección"
                performanceBinding.txtArtistCruise.text = "Artista largo · álbum largo · metadata"
                for (height in listOf(600, 720)) {
                    measureRoot(performanceRoot, density, 1024, height)
                    val output = assertBackdropProtectsAnchors(
                        source, performanceBinding.musicAlbumBackdropPerf, HomeMusicBackdropProfile.PERFORMANCE,
                        requireNotNull(performanceViews.musicBackdropForegroundAnchors), density
                    )
                    assertTrue("White Performance backdrop remains protected", maxChannel(output, 0.06f, 0.5f) <= 76)
                    output.recycle()
                }
            }
        } finally {
            source.recycle()
        }
    }

    @Test fun backdropViewportUsesCurrentParentWhenGoneChildKeepsOldBounds() {
        val density = instrumentation.targetContext.resources.displayMetrics.density
        instrumentation.runOnMainSync {
            val root = LayoutInflater.from(activity).inflate(R.layout.activity_home_card, null)
            activity.setContentView(root)
            val binding = ActivityHomeCardBinding.bind(root)
            val views = HomeViews()
            HomeCardDashboardController(binding, views, {}, {}, {}, {}, {}).bindShell()
            val ui = bindMusicUi(root, card = true)
            setLongMusicMetadata(root)
            ui.updateControls(false, false, true, "line", 180_000L, true, false)
            binding.musicAlbumBackdrop.visibility = View.VISIBLE
            measureRoot(root, density, 900, 600)
            val oldChildWidth = binding.musicAlbumBackdrop.width
            val parent = binding.musicAlbumBackdrop.parent as ViewGroup
            binding.musicAlbumBackdrop.visibility = View.GONE
            measureRoot(root, density, 1024, 600)
            val currentViewportWidth = parent.width - parent.paddingLeft - parent.paddingRight
            val geometry = requireNotNull(HomeMusicBackdropGeometryResolver.resolve(
                parent, HomeMusicBackdropProfile.CARD,
                requireNotNull(views.musicBackdropForegroundAnchors), density
            ))
            assertTrue("The gone child retained its previous measured size", oldChildWidth > 0)
            assertEquals(currentViewportWidth, geometry.viewportWidth)
            assertTrue("The current parent changed size", currentViewportWidth != oldChildWidth)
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
                root.measure(View.MeasureSpec.makeMeasureSpec((1024*density).toInt(),View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec((height*density).toInt(),View.MeasureSpec.EXACTLY))
                root.layout(0,0,root.measuredWidth,root.measuredHeight)
                assertEquals(((if(card) 48 else 52) * density + 0.5f).toInt(), find<View>(R.id.btnPrev)!!.width)
                assertEquals((64*density+0.5f).toInt(),controls.layoutParams.height)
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
            assertEquals("— L/100 km", binding.txtClassicConsumption.text.toString())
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
                if (nextTrack.isShown && artist.isShown) assertTrue("Next track stays below artist in both dashboards", bounds(root,nextTrack).top >= bounds(root,artist).bottom)
                val currentTime = find<View>(R.id.txtTimeCurrent)!!
                assertTrue("$card/$style metadata crosses time lane ${bounds(root,artist)} ${bounds(root,currentTime)}", bounds(root,artist).bottom <= bounds(root,currentTime).top)
            }
        }
    }
    private fun bindMusicUi(root: View, card: Boolean): HomeMusicUiController {
        fun <T : View> find(id: Int): T? = root.findViewById(id)
        val ui = HomeMusicUiController()
        ui.bindViews(HomeMusicUiController.MusicViews(
            find(R.id.musicProgress), find(R.id.musicProgressBlock), find(R.id.musicProgressRing),
            find(R.id.progressContainer), find(R.id.cardAlbum), find(R.id.txtTimeCurrent),
            find(R.id.txtTimeTotal), find(R.id.btnPlayPause), find(R.id.controlsLayout),
            find(R.id.btnPrev), find(R.id.btnNext), find(R.id.btnSelectorMusica)
        ), card)
        return ui
    }

    private fun setLongMusicMetadata(root: View) {
        root.findViewById<TextView>(R.id.txtSongName)?.text =
            "Una canción con un título muy largo para proteger cada glifo visible"
        root.findViewById<TextView>(R.id.txtArtistAndAlbum)?.text =
            "Artista con nombre largo · álbum con nombre largo"
        root.findViewById<TextView>(R.id.txtNextTrack)?.apply {
            visibility = View.VISIBLE
            text = "Siguiente · otro título largo"
        }
        root.findViewById<TextView>(R.id.txtTimeCurrent)?.text = "120:59"
        root.findViewById<TextView>(R.id.txtTimeTotal)?.text = "180:00"
        root.findViewById<View>(R.id.btnShuffle)?.visibility = View.VISIBLE
        root.findViewById<View>(R.id.btnRepeat)?.visibility = View.VISIBLE
        root.findViewById<View>(R.id.musicProgressTouch)?.visibility = View.VISIBLE
    }

    private fun measureRoot(root: View, density: Float, widthDp: Int, heightDp: Int) {
        root.measure(
            View.MeasureSpec.makeMeasureSpec((widthDp * density + 0.5f).toInt(), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec((heightDp * density + 0.5f).toInt(), View.MeasureSpec.EXACTLY)
        )
        root.layout(0, 0, root.measuredWidth, root.measuredHeight)
    }

    private fun assertBackdropProtectsAnchors(
        source: Bitmap,
        backdrop: ImageView,
        profile: HomeMusicBackdropProfile,
        anchors: HomeMusicBackdropForegroundAnchors,
        density: Float
    ): Bitmap {
        val parent = backdrop.parent as? ViewGroup ?: error("Backdrop lacks its measured parent")
        val geometry = requireNotNull(HomeMusicBackdropGeometryResolver.resolve(parent, profile, anchors, density))
        val output = requireNotNull(BlurUtils.createMusicBackdrop(source, geometry))
        val whitePixels = IntArray(output.width * output.height)
        output.getPixels(whitePixels, 0, output.width, 0, 0, output.width, output.height)
        assertTrue("Perimeter fades preserve the global contrast bound", whitePixels.all { maxChannel(it) <= 76 })
        val scaleX = output.width / geometry.viewportWidth.toFloat()
        val scaleY = output.height / geometry.viewportHeight.toFloat()
        val foreground = (anchors.horizontalContent + anchors.headerContent + anchors.lowerContent + anchors.bottomControls)
            .distinct()
        assertTrue("Expected at least one measured foreground anchor", foreground.isNotEmpty())
        foreground.filter { it.isShown && it.width > 0 && it.height > 0 }.forEach { view ->
            val bounds = Rect().also {
                view.getDrawingRect(it)
                parent.offsetDescendantRectToMyCoords(view, it)
                it.offset(-parent.paddingLeft, -parent.paddingTop)
            }
            val left = (bounds.left * scaleX).toInt().coerceIn(0, output.width - 1)
            val top = (bounds.top * scaleY).toInt().coerceIn(0, output.height - 1)
            val right = kotlin.math.ceil(bounds.right * scaleX).toInt().coerceIn(left + 1, output.width)
            val bottom = kotlin.math.ceil(bounds.bottom * scaleY).toInt().coerceIn(top + 1, output.height)
            for (y in top until bottom) for (x in left until right) {
                assertTrue(
                    "${profile} foreground ${view.resources.getResourceEntryName(view.id)} exceeded 0x4c at $x,$y",
                    maxChannel(output.getPixel(x, y)) <= 76
                )
            }
        }
        return output
    }

    private val themes = listOf("Light", "Dark", "Sky Glass", "Rose Dusk", "Arctic Drive",
        "Emerald Night", "Midnight Drive", "Sport Red", "Cyber Purple")

    private fun bounds(root: View, view: View): Rect = Rect().also {
        view.getDrawingRect(it)
        (root as android.view.ViewGroup).offsetDescendantRectToMyCoords(view, it)
    }


    private fun maxChannel(bitmap: Bitmap, x: Float, y: Float): Int = maxChannel(
        bitmap.getPixel(
            (bitmap.width * x).toInt().coerceIn(0, bitmap.width - 1),
            (bitmap.height * y).toInt().coerceIn(0, bitmap.height - 1)
        )
    )

    private fun maxChannel(color: Int): Int = maxOf(Color.red(color), Color.green(color), Color.blue(color))
}
