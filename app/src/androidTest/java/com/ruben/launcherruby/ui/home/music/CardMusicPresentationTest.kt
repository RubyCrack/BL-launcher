package com.ruben.launcherruby.ui.home.music

import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewStub
import android.widget.ImageView
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.material.card.MaterialCardView
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.theme.ThemeManager
import com.ruben.launcherruby.features.music.MusicManager
import com.ruben.launcherruby.ui.home.HomeViews
import com.ruben.launcherruby.ui.home.HomePhoneCardController
import com.ruben.launcherruby.core.thermal.ThermalLevel
import com.ruben.launcherruby.features.phone.CallCardMode
import com.ruben.launcherruby.features.phone.CallCardState
import com.ruben.launcherruby.ui.views.RadioWaveView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import com.ruben.launcherruby.ui.home.theme.HomeGraphicsQualityStyler
import com.ruben.launcherruby.testing.DiagnosticTestActivity
import com.ruben.launcherruby.ui.views.AnimatedGradientView
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class CardMusicPresentationTest {
    private val instrumentation=InstrumentationRegistry.getInstrumentation()
    private val themes=listOf("Light","Dark","Sky Glass","Rose Dusk","Arctic Drive","Emerald Night","Midnight Drive","Sport Red","Cyber Purple")

    @Test fun cardArtworkMetadataAndTransportFitAllThemesAndProgressStyles() {
        val activity=instrumentation.startActivitySync(Intent(instrumentation.targetContext,DiagnosticTestActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as DiagnosticTestActivity
        val art=Bitmap.createBitmap(160,160,Bitmap.Config.ARGB_8888)
        Canvas(art).apply {
            drawColor(Color.rgb(14,100,122))
            val paint=Paint().apply { color=Color.rgb(244,170,32) }; drawCircle(90f,70f,58f,paint)
            paint.color=Color.rgb(183,43,64); drawRect(0f,100f,160f,160f,paint)
        }
        try {
            instrumentation.runOnMainSync {
                for(scale in listOf(1f,1.3f)) for((width,height) in listOf(800 to 480,1024 to 600,1280 to 720))
                    for(theme in themes) for(style in listOf("line","block","ring")) {
                        val config=Configuration(activity.resources.configuration).apply { fontScale=scale }
                        val context=activity.createConfigurationContext(config)
                        val root=LayoutInflater.from(context).cloneInContext(android.view.ContextThemeWrapper(context,R.style.Theme_LauncherRuby))
                            .inflate(R.layout.activity_home_card,null)
                        activity.setContentView(root)
                        fun <T:View> find(id:Int):T = root.findViewById(id)
                        val gradient=find<AnimatedGradientView>(R.id.musicAnimatedBackground)
                        gradient.setMaxColorChannel(76); gradient.setMusicPanelPresentation(true); gradient.setStaticPresentation(true)
                        ThemeManager.applyTheme(theme,gradient)
                        HomeGraphicsQualityStyler.apply(root, "card", "standard", ThemeManager.getThemeColors(theme).accent, allowEntryFeedback = false)
                        gradient.setColores(Color.rgb(62,92,136),Color.rgb(12,24,36))
                        find<ImageView>(R.id.imgAlbum).setImageBitmap(art)
                        find<ImageView>(R.id.imgAppActual).setImageResource(R.drawable.ic_spotify_dark)
                        find<View>(R.id.btnSpotifyPlaylists).visibility=View.VISIBLE
                        find<TextView>(R.id.txtSongName).text="Una canción con título muy largo para comprobar la lectura"
                        find<TextView>(R.id.txtArtistAndAlbum).text="Artista invitado · Álbum de prueba"
                        find<TextView>(R.id.txtNextTrack).apply { text="Siguiente · Otro tema de prueba"; visibility=View.VISIBLE }
                        find<TextView>(R.id.txtTimeCurrent).text="1:10"; find<TextView>(R.id.txtTimeTotal).text="4:17"
                        find<View>(R.id.btnShuffle).visibility=View.VISIBLE; find<View>(R.id.btnRepeat).visibility=View.VISIBLE
                        val ui=HomeMusicUiController()
                        ui.bindViews(HomeMusicUiController.MusicViews(find(R.id.musicProgress),find(R.id.musicProgressBlock),find(R.id.musicProgressRing),
                            find(R.id.progressContainer),find(R.id.cardAlbum),find(R.id.txtTimeCurrent),find(R.id.txtTimeTotal),find(R.id.btnPlayPause),
                            find(R.id.controlsLayout),find(R.id.btnPrev),find(R.id.btnNext),find(R.id.btnSelectorMusica)),true)
                        ui.updateControls(false,false,true,style,257_000L,true,false)
                        val modes = HomeMusicModeControlsController(HomeViews().apply {
                            btnShuffle = find(R.id.btnShuffle); btnRepeat = find(R.id.btnRepeat)
                            musicProgress = find(R.id.musicProgress); musicProgressBlock = find(R.id.musicProgressBlock); musicProgressRing = find(R.id.musicProgressRing)
                        })
                        modes.render(MusicManager.MusicState(soportaShuffle = true, soportaRepeat = true), false, false, ThemeManager.getThemeColors(theme).accent)
                        modes.applyProgressColor(ThemeManager.getThemeColors(theme).accent)
                        find<View>(R.id.musicProgressTouch).visibility=if(style=="ring") View.GONE else View.VISIBLE
                        val density=root.resources.displayMetrics.density
                        measure(root,(width*density).toInt(),(height*density).toInt())
                        val content=find<View>(R.id.cardMusicContent)
                        val album=find<MaterialCardView>(R.id.cardAlbum)
                        assertTrue("Empty album $width/$height/$scale/$style",album.width>0 && album.height>0)
                        assertEquals(album.width,album.height)
                        assertTrue(bounds(root,content).contains(bounds(root,album)))
                        for(id in listOf(R.id.txtSongName,R.id.txtArtistAndAlbum)) {
                            val text=find<TextView>(id)
                            if (!text.isShown) continue
                            assertTrue("Metadata exceeds viewport $width/$height/$scale/$style: ${bounds(root,text)} / ${bounds(root,content)}",bounds(root,content).contains(bounds(root,text)))
                            assertTrue("Text layout clipped ${root.resources.getResourceEntryName(id)} at $width/$height/$scale/$style: h=${text.height} layout=${text.layout.height} body=${content.height} lines=${find<TextView>(R.id.txtSongName).maxLines} slot=${find<View>(R.id.cardNextTrackSlot).visibility}",text.layout.getLineBottom(text.layout.lineCount-1)<=text.height-text.compoundPaddingTop-text.compoundPaddingBottom)
                            assertTrue("Metadata stays below artwork", bounds(root,album).bottom <= bounds(root,text).top)
                        }
                        val next=find<TextView>(R.id.txtNextTrack)
                        if(next.isShown) {
                            assertTrue(bounds(root,next).top>=bounds(root,find(R.id.txtArtistAndAlbum)).bottom)
                            assertTrue(bounds(root,content).contains(bounds(root,next)))
                        }
                        val ids=listOf(R.id.btnShuffle,R.id.btnPrev,R.id.btnPlayPause,R.id.btnNext,R.id.btnRepeat)
                        for(i in ids.indices) {
                            val button=find<View>(ids[i]); assertTrue(button.width>=48*density); assertTrue(button.height>=48*density)
                            for(j in i+1 until ids.size) assertFalse("Transport overlaps at $width/$height/$style",Rect.intersects(bounds(root,button),bounds(root,find(ids[j]))))
                        }
                        assertFalse(Rect.intersects(bounds(root,find(R.id.btnSpotifyPlaylists)),bounds(root,album)))
                        assertFalse(Rect.intersects(bounds(root,find(R.id.btnSelectorMusica)),bounds(root,album)))
                        find<android.widget.ProgressBar>(R.id.musicProgress).apply { max=257_000; progress=70_000 }
                        find<com.ruben.launcherruby.ui.views.HorizontalFillProgressView>(R.id.musicProgressBlock).apply { max=257_000; progress=70_000 }
                        find<com.ruben.launcherruby.ui.views.PillProgressView>(R.id.musicProgressRing).apply { max=257_000; progress=70_000 }
                        val widget=find<View>(R.id.musicWidget)
                        if(scale==1f && theme in listOf("Light","Dark","Sky Glass")) {
                            val image=Bitmap.createBitmap(widget.width,widget.height,Bitmap.Config.ARGB_8888)
                            try {
                                widget.draw(Canvas(image))
                                val name="card-music-$width-$height-${theme.replace(' ','_')}-$style.png"
                                File(activity.externalCacheDir,name).outputStream().use { image.compress(Bitmap.CompressFormat.PNG,100,it) }
                            } finally { image.recycle() }
                        }
                        // VRadio/native stations reserve the waveform and hide the music timeline.
                        modes.render(MusicManager.MusicState(), true, false, ThemeManager.getThemeColors(theme).accent)
                        find<View>(R.id.radioWaveView).visibility = View.VISIBLE
                        ui.updateControls(true, false, true, style, 0, true, false)
                        measure(root, (width*density).toInt(), (height*density).toInt())
                        assertTrue(find<View>(R.id.radioWaveView).height > 0)
                        assertTrue(album.width > 0 && album.height > 0)
                        assertFalse(Rect.intersects(bounds(root, album), bounds(root, find(R.id.radioWaveView))))
                        assertFalse(Rect.intersects(bounds(root, find(R.id.btnPrev)), bounds(root, find(R.id.btnNext))))
                        assertEquals(View.GONE, find<View>(R.id.progressContainer).visibility)
                        assertEquals(View.GONE, find<View>(R.id.btnPlayPause).visibility)
                        find<View>(R.id.radioWaveView).visibility = View.GONE
                        ui.updateControls(false, false, true, style, 0, false, false)
                        measure(root, (width*density).toInt(), (height*density).toInt())
                        assertEquals(View.GONE, find<View>(R.id.txtTimeCurrent).visibility)
                        assertEquals(View.VISIBLE, find<View>(R.id.btnPlayPause).visibility)
                        find<ImageView>(R.id.imgAlbum).setImageDrawable(null)
                    }
            }
            for((width,height) in listOf(800 to 480,1024 to 600,1280 to 720)) for(theme in listOf("Light","Dark","Sky_Glass")) for(style in listOf("line","block","ring")) {
                val name="card-music-$width-$height-$theme-$style.png"
                android.os.ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(
                    "cp ${activity.externalCacheDir!!.absolutePath}/$name /sdcard/Download/$name")).use { it.readBytes() }
            }
        } finally {
            instrumentation.runOnMainSync { activity.finish() }; art.recycle()
        }
    }

    @Test fun cardCoverUsesAvailableWidthBetweenHeaderActionsWhenHeightPermits() {
        val activity=instrumentation.startActivitySync(Intent(instrumentation.targetContext,DiagnosticTestActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as DiagnosticTestActivity
        try {
            instrumentation.runOnMainSync {
                val root=LayoutInflater.from(activity).inflate(R.layout.activity_home_card,null)
                activity.setContentView(root)
                root.findViewById<TextView>(R.id.txtSongName).text="Nombre del tema"
                root.findViewById<TextView>(R.id.txtArtistAndAlbum).text="Artista"
                val density=root.resources.displayMetrics.density
                measure(root,(800*density).toInt(),(1200*density).toInt())
                val content=root.findViewById<View>(R.id.cardMusicContent)
                val album=root.findViewById<View>(R.id.cardAlbum)
                val selector=root.findViewById<View>(R.id.btnSelectorMusica)
                val available=content.width-2*(selector.width+(8*density+.5f).toInt())
                assertEquals("A tall viewport must use the free width between actions",available,album.width)
                assertTrue("The old percentage cap is gone",album.width>content.width*.46f)
                assertEquals(album.width,album.height)
                assertTrue(bounds(root,content).contains(bounds(root,album)))
            }
        } finally { instrumentation.runOnMainSync { activity.finish() } }
    }

    @Test fun classicLargerArtworkAndTouchTargetsFitCompactAndTallPanels() {
        val activity=instrumentation.startActivitySync(Intent(instrumentation.targetContext,DiagnosticTestActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as DiagnosticTestActivity
        try {
            instrumentation.runOnMainSync {
                for(scale in listOf(1f,1.3f)) for((width,height) in listOf(800 to 480,1024 to 600,1280 to 720))
                    for(style in listOf("line","block","ring")) {
                        val config=Configuration(activity.resources.configuration).apply { fontScale=scale }
                        val context=activity.createConfigurationContext(config)
                        val root=LayoutInflater.from(android.view.ContextThemeWrapper(context,R.style.Theme_LauncherRuby))
                            .inflate(R.layout.activity_home,null)
                        activity.setContentView(root)
                        fun <T:View> find(id:Int):T = root.findViewById(id)
                        find<TextView>(R.id.txtSongName).text="Una canción larga para comprobar el espacio"
                        find<TextView>(R.id.txtArtistAndAlbum).text="Artista invitado · Álbum"
                        find<TextView>(R.id.txtNextTrack).apply { text="Siguiente · Otra canción"; visibility=View.VISIBLE }
                        find<View>(R.id.btnSpotifyPlaylists).visibility=View.VISIBLE
                        find<TextView>(R.id.txtTimeCurrent).text="120:59"; find<TextView>(R.id.txtTimeTotal).text="180:00"
                        val ui=HomeMusicUiController()
                        ui.bindViews(HomeMusicUiController.MusicViews(find(R.id.musicProgress),find(R.id.musicProgressBlock),find(R.id.musicProgressRing),
                            find(R.id.progressContainer),find(R.id.cardAlbum),find(R.id.txtTimeCurrent),find(R.id.txtTimeTotal),find(R.id.btnPlayPause),
                            find(R.id.controlsLayout),find(R.id.btnPrev),find(R.id.btnNext),find(R.id.btnSelectorMusica)),false)
                        ui.updateControls(false,false,true,style,257_000L,true,false)
                        val density=root.resources.displayMetrics.density
                        measure(root,(width*density).toInt(),(height*density).toInt())
                        val widget=find<View>(R.id.musicWidget)
                        val album=find<MaterialCardView>(R.id.cardAlbum)
                        assertEquals(album.width,album.height)
                        assertTrue(bounds(root,widget).contains(bounds(root,album)))
                        val roomy=height==720
                        if(height>=600) assertEquals(((if(roomy) 124 else 112)*density+.5f).toInt(),album.width)
                        assertEquals(20*density,album.radius,.01f)
                        val ids=listOf(R.id.btnShuffle,R.id.btnPrev,R.id.btnPlayPause,R.id.btnNext,R.id.btnRepeat)
                        for((index,id) in ids.withIndex()) {
                            val view=find<View>(id)
                            val target = when {
                                style == "ring" && id == R.id.btnPlayPause -> 50
                                style == "ring" && (id == R.id.btnPrev || id == R.id.btnNext) -> 48
                                id == R.id.btnPlayPause -> if (roomy) 72 else 64
                                else -> if (roomy) 56 else 52
                            }
                            val label = "$width/$height/$scale/$style button $id"
                            assertEquals(label, (target*density+.5f).toInt(),view.width)
                            assertEquals(label, (target*density+.5f).toInt(),view.height)
                            assertTrue("Button outside Classic $width/$height/$scale/$style",bounds(root,widget).contains(bounds(root,view)))
                            assertFalse("Artwork overlaps transport",Rect.intersects(bounds(root,album),bounds(root,view)))
                            for(other in ids.drop(index+1)) assertFalse(Rect.intersects(bounds(root,view),bounds(root,find(other))))
                        }
                        val times=find<View>(R.id.txtTimeCurrent)
                        assertTrue(times.isShown); assertTrue(bounds(root,widget).contains(bounds(root,times)))
                        if(style!="ring") {
                            val seek=find<View>(R.id.musicProgressTouch)
                            assertTrue(seek.height>=44*density)
                            assertTrue(bounds(root,widget).contains(bounds(root,seek)))
                            for(id in ids+listOf(R.id.cardAlbum,R.id.txtSongName,R.id.txtArtistAndAlbum,R.id.txtNextTrack,R.id.btnSpotifyPlaylists,R.id.btnSelectorMusica)) {
                                val other=find<View>(id)
                                if(other.isShown) assertFalse("Seek overlaps $id at $width/$height/$scale",Rect.intersects(bounds(root,seek),bounds(root,other)))
                            }
                        }
                        for(id in listOf(R.id.txtSongName,R.id.txtArtistAndAlbum,R.id.txtNextTrack)) {
                            val text=find<TextView>(id)
                            if(text.isShown) assertTrue(bounds(root,widget).contains(bounds(root,text)))
                        }
                        if(scale==1f) {
                            val image=Bitmap.createBitmap(widget.width,widget.height,Bitmap.Config.ARGB_8888)
                            try { widget.draw(Canvas(image)); File(activity.externalCacheDir,"classic-music-$width-$height-$style.png")
                                .outputStream().use { image.compress(Bitmap.CompressFormat.PNG,100,it) } }
                            finally { image.recycle() }
                        }
                    }
            }
        } finally { instrumentation.runOnMainSync { activity.finish() } }
    }

    @Test fun classicRoomyPanelCentersProgressBelowLargerMetadata() {
        val activity=instrumentation.startActivitySync(Intent(instrumentation.targetContext,DiagnosticTestActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as DiagnosticTestActivity
        try {
            instrumentation.runOnMainSync {
                val root=LayoutInflater.from(activity).inflate(R.layout.activity_home,null)
                activity.setContentView(root)
                val widget=root.findViewById<ClassicMusicPanelLayout>(R.id.musicWidget)
                fun <T:View> find(id:Int):T = widget.findViewById(id)
                val density=widget.resources.displayMetrics.density
                find<TextView>(R.id.txtSongName).text="Ay Bendito (with Manuel)"
                find<TextView>(R.id.txtArtistAndAlbum).text="Pausado"
                find<TextView>(R.id.txtNextTrack).apply { text="Siguiente · DAALE — mvrk"; visibility=View.VISIBLE }
                find<View>(R.id.btnSpotifyPlaylists).visibility=View.VISIBLE
                find<ImageView>(R.id.imgAppActual).setImageResource(R.drawable.ic_spotify)
                find<ImageView>(R.id.imgAlbum).setImageResource(R.drawable.ic_music_note)
                val ui=HomeMusicUiController()
                ui.bindViews(HomeMusicUiController.MusicViews(find(R.id.musicProgress),find(R.id.musicProgressBlock),find(R.id.musicProgressRing),
                    find(R.id.progressContainer),find(R.id.cardAlbum),find(R.id.txtTimeCurrent),find(R.id.txtTimeTotal),find(R.id.btnPlayPause),
                    find(R.id.controlsLayout),find(R.id.btnPrev),find(R.id.btnNext),find(R.id.btnSelectorMusica)),false)
                for(style in listOf("line","block","ring")) {
                    ui.updateControls(false,false,true,style,175_000L,true,false)
                    measure(widget,(560*density).toInt(),(280*density).toInt())
                    assertEquals((124*density+.5f).toInt(),find<View>(R.id.cardAlbum).width)
                    assertEquals(((if (style == "ring") 50 else 72)*density+.5f).toInt(),find<View>(R.id.btnPlayPause).width)
                    assertEquals(((if (style == "ring") 48 else 56)*density+.5f).toInt(),find<View>(R.id.btnPrev).width)
                    assertEquals(32f*widget.resources.displayMetrics.scaledDensity,find<TextView>(R.id.txtSongName).textSize,.01f)
                    assertEquals(22f*widget.resources.displayMetrics.scaledDensity,find<TextView>(R.id.txtArtistAndAlbum).textSize,.01f)
                    assertEquals(18f*widget.resources.displayMetrics.scaledDensity,find<TextView>(R.id.txtNextTrack).textSize,.01f)
                    val lane=bounds(widget,find(R.id.classicTimeline))
                    assertTrue(lane.top>=bounds(widget,find(R.id.txtNextTrack)).bottom)
                    assertTrue(lane.bottom<=bounds(widget,find(R.id.controlsLayout)).top)
                    if(style!="ring") {
                        val bar=bounds(widget,find<View>(if(style=="line") R.id.musicProgress else R.id.musicProgressBlock))
                        assertTrue("Progress should sit below the middle: $bar",bar.centerY() in (widget.height*.55f).toInt()..(widget.height*.62f).toInt())
                        assertEquals(widget.width-widget.paddingRight,bar.right)
                        assertEquals(widget.paddingLeft,bar.left)
                        assertEquals(widget.width/2,bar.centerX())
                        assertTrue(bar.right>bounds(widget,find(R.id.txtSongName)).right)
                        val image=Bitmap.createBitmap(widget.width,widget.height,Bitmap.Config.ARGB_8888)
                        try { widget.draw(Canvas(image)); File(activity.externalCacheDir,"classic-centered-$style.png")
                            .outputStream().use { image.compress(Bitmap.CompressFormat.PNG,100,it) } }
                        finally { image.recycle() }
                    }
                    ui.updateControls(true,false,true,style,0,true,false)
                    measure(widget,(560*density).toInt(),(280*density).toInt())
                    assertEquals((64*density+.5f).toInt(),find<View>(R.id.btnPrev).width)
                }
            }
        } finally { instrumentation.runOnMainSync { activity.finish() } }
    }

    @Test fun subtitleVisibilityUsesContentAndSpaceWithoutReservingAnEmptyRow() {
        val activity=instrumentation.startActivitySync(Intent(instrumentation.targetContext,DiagnosticTestActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as DiagnosticTestActivity
        try {
            instrumentation.runOnMainSync {
                for(card in listOf(false,true)) {
                    val root=LayoutInflater.from(activity).inflate(if(card) R.layout.activity_home_card else R.layout.activity_home,null)
                    activity.setContentView(root)
                    val widget=root.findViewById<View>(R.id.musicWidget)
                    val title=root.findViewById<TextView>(R.id.txtSongName)
                    val artist=root.findViewById<TextView>(R.id.txtArtistAndAlbum)
                    val album=root.findViewById<View>(R.id.cardAlbum)
                    val text=HomeMusicTextController()
                    text.bindViews(title,artist)
                    val density=root.resources.displayMetrics.density
                    fun layout()=measure(widget,(560*density).toInt(),(280*density).toInt())
                    text.render("Canción","Artista",false,true); layout()
                    assertEquals(View.VISIBLE,artist.visibility)
                    val coverWithArtist=album.width
                    for(empty in listOf("","   ")) {
                        text.render("Canción",empty,false,true); layout()
                        repeat(3) { widget.requestLayout(); layout(); assertEquals(View.GONE,artist.visibility) }
                        assertTrue(album.width>=coverWithArtist)
                    }
                    text.render("Canción","Artista",false,true); layout()
                    assertEquals(View.VISIBLE,artist.visibility)
                    measure(widget,(300*density).toInt(),(160*density).toInt())
                    assertEquals("Subtitle must yield space in compact ${if(card) "Card" else "Classic"}",View.GONE,artist.visibility)
                    layout(); assertEquals(View.VISIBLE,artist.visibility)
                    text.clear()
                }
            }
        } finally { instrumentation.runOnMainSync { activity.finish() } }
    }

    @Test fun classicWidgetOffStopsMusicLayersAndPreservesIncomingCalls() {
        org.junit.Assume.assumeTrue(android.animation.ValueAnimator.areAnimatorsEnabled())
        org.junit.Assume.assumeTrue(com.ruben.launcherruby.utils.JancarMcuEventMonitor.state.value.powerAwake)
        val activity = instrumentation.startActivitySync(Intent(instrumentation.targetContext, DiagnosticTestActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as DiagnosticTestActivity
        try {
            instrumentation.runOnMainSync {
                val root = LayoutInflater.from(activity).inflate(R.layout.activity_home, null)
                activity.setContentView(root)
                val phone = root.findViewById<ViewStub>(R.id.classicPhoneStub).inflate()
                val music = root.findViewById<View>(R.id.classicMusicPresentation)
                val gradient = root.findViewById<AnimatedGradientView>(R.id.musicAnimatedBackground)
                val backdrop = root.findViewById<ImageView>(R.id.musicAlbumBackdrop)
                val calls = MutableStateFlow(CallCardState.HIDDEN)
                var enabled = true
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
                val controller = HomePhoneCardController(
                    { phone }, { music }, { null }, { null }, { null }, { null }, { null },
                    { false }, { ThermalLevel.NORMAL }, { false }, callStates = { calls },
                    showMusicWidget = { enabled }
                )
                try {
                    controller.start(scope)
                    gradient.reanudarAnimador()
                    assertTrue(gradient.isAnimating)
                    enabled = false
                    controller.refreshVisibility()
                    assertFalse(gradient.isShown)
                    assertFalse(gradient.isAnimating)
                    backdrop.visibility = View.VISIBLE
                    assertFalse(backdrop.isShown)
                    calls.value = CallCardState(CallCardMode.INCOMING, "Caller", "")
                    assertTrue(phone.isShown)
                    assertFalse(music.isShown)
                    calls.value = CallCardState.HIDDEN
                    assertFalse(phone.isShown)
                    assertFalse(music.isShown)
                    enabled = true
                    controller.refreshVisibility()
                    assertTrue(gradient.isAnimating)
                    assertTrue(backdrop.isShown)
                } finally {
                    gradient.pausarAnimador()
                    controller.onDestroy()
                    scope.cancel()
                }
            }
        } finally { instrumentation.runOnMainSync { activity.finish() } }
    }

    @Test fun cardRestoresTheWeightedRadioWaveHeightAfterNativeFm() = instrumentation.runOnMainSync {
        val context = android.view.ContextThemeWrapper(instrumentation.targetContext, R.style.Theme_LauncherRuby)
        val root = LayoutInflater.from(context).inflate(R.layout.activity_home_card, null)
        val wave = root.findViewById<RadioWaveView>(R.id.radioWaveView)
        val views = HomeViews().apply { radioWaveView = wave }
        val controller = HomeNativeRadioPresentationController(views, wave.resources.displayMetrics.density) { true }
        assertEquals(0, wave.layoutParams.height)
        controller.cacheDefaults()
        controller.render(MusicManager.MusicState(esRadio = true, esRadioNativaSinCaratula = true))
        assertEquals((52f * wave.resources.displayMetrics.density).toInt(), wave.layoutParams.height)
        controller.render(MusicManager.MusicState(esRadio = true))
        assertEquals(0, wave.layoutParams.height)
    }

    @Test fun staticPaletteCannotBeRestartedByLifecycleOrCanvasCallbacks() {
        val activity=instrumentation.startActivitySync(Intent(instrumentation.targetContext,DiagnosticTestActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as DiagnosticTestActivity
        lateinit var gradient:AnimatedGradientView
        try {
            instrumentation.runOnMainSync { gradient=AnimatedGradientView(activity); activity.setContentView(gradient); gradient.setStaticPresentation(true) }
            instrumentation.waitForIdleSync()
            instrumentation.runOnMainSync {
                gradient.configureCanvas(enabled = true, intensity = "medium")
                gradient.reanudarAnimador()
                val active=gradient.javaClass.getDeclaredField("animadorActivo").apply { isAccessible=true }
                assertFalse(active.getBoolean(gradient))
                gradient.setStaticPresentation(false)
                assertTrue(active.getBoolean(gradient))
                gradient.pausarAnimador(); assertFalse(active.getBoolean(gradient))
            }
        } finally { instrumentation.runOnMainSync { activity.finish() } }
    }

    private fun measure(root:View,width:Int,height:Int) {
        root.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(height,View.MeasureSpec.EXACTLY))
        root.layout(0,0,root.measuredWidth,root.measuredHeight)
    }
    private fun bounds(root:View,view:View)=Rect(0,0,view.width,view.height).also { (root as ViewGroup).offsetDescendantRectToMyCoords(view,it) }
}
