package com.ruben.launcherruby.ui.home.music

import android.content.Intent
import android.graphics.Color
import android.os.SystemClock
import android.view.LayoutInflater
import android.view.View
import androidx.lifecycle.lifecycleScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.safety.DrivingActionSignals
import com.ruben.launcherruby.features.spotify.auth.*
import com.ruben.launcherruby.features.spotify.data.*
import com.ruben.launcherruby.testing.DiagnosticTestActivity
import com.ruben.launcherruby.ui.home.HomeViews
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HomeSpotifyLibraryRenderingTest {
    private val instrumentation=InstrumentationRegistry.getInstrumentation()
    private class Gateway : SpotifyLibraryGateway {
        var reads=0; var plays=0
        var deviceName: String? = null
        var trackReads=0; val trackPlays=mutableListOf<Int>()
        var imageUrl:String?=null
        val offsets=mutableListOf<Int>()
        var queueCalls=0; var skips=0
        var skipGate:kotlinx.coroutines.CompletableDeferred<Unit>?=null
        var queueFailure:SpotifyRequestException?=null
        var queueValue=SpotifyQueue(SpotifyQueueItem("Suena ahora","Artista actual"),
            (1..12).map { SpotifyQueueItem("Canción $it · Título muy largo para comprobar el ajuste","Artista $it") })
        override suspend fun playlists(accessToken:String,offset:Int):SpotifyPlaylistPage {
            reads++; offsets+=offset
            return SpotifyPlaylistPage(offset,43,(offset until minOf(offset+20,43)).map {
                if(it==1) null else SpotifyPlaylist(it.toString().padStart(22,'0'),"Playlist $it · Un nombre muy largo para comprobar la lectura y el ajuste",imageUrl,"Una selección para conducir")
            },offset+20<43)
        }
        override suspend fun playback(accessToken:String):SpotifyPlaybackContext { reads++; return SpotifyPlaybackContext(true,true,"0000000000000000000000", deviceName = deviceName) }
        override suspend fun playlistName(accessToken:String,playlistId:String):String { reads++; return "Mi playlist actual" }
        override suspend fun play(accessToken:String,playlistId:String) { plays++ }
        override suspend fun tracks(accessToken:String,playlistId:String,offset:Int):SpotifyTrackPage {
            trackReads++
            return SpotifyTrackPage(offset,43,(offset until minOf(offset+20,43)).map {
                if(it==1) null else SpotifyTrackItem(it.toString().padStart(22,'0'),"Canción $it · Título largo","Artista $it",183_000)
            },offset+20<43)
        }
        override suspend fun playTrack(accessToken:String,playlistId:String,position:Int) { trackPlays+=position }
        override suspend fun queue(accessToken:String):SpotifyQueue { queueCalls++; queueFailure?.let { throw it }; return queueValue }
        override suspend fun skipNext(accessToken:String) {
            skips++; skipGate?.await(); queueValue=SpotifyQueue(queueValue.upcoming.firstOrNull(),queueValue.upcoming.drop(1))
        }
    }
    private fun accounts() = SpotifyAccountRepository(object : SpotifyCredentialStore {
        override suspend fun read(profileId:String)=SpotifyCredentials("fake","refresh",SpotifyConfig.SCOPES.split(' ').toSet(),Long.MAX_VALUE)
        override suspend fun write(profileId:String,credentials:SpotifyCredentials) { }
        override suspend fun clear(profileId:String) { }
    },object : SpotifyAccountGateway {
        override suspend fun exchange(callback:SpotifyCallbackResult.Accepted):SpotifyCredentials=error("unexpected exchange")
        override suspend fun refresh(previous:SpotifyCredentials):SpotifyCredentials=error("unexpected refresh")
        override suspend fun profile(accessToken: String): SpotifyUserProfile = SpotifyUserProfile("test-user", "Conductor", null, null)
        override suspend fun probe(accessToken:String):SpotifyPlaybackProbe=error("unexpected probe")
    })
    private fun assertActionContrast(action:android.widget.TextView) {
        assertNull(action.backgroundTintList)
        assertNull((action as? androidx.core.view.TintableBackgroundView)?.supportBackgroundTintList)
        val surface=((action.background as android.graphics.drawable.RippleDrawable).getDrawable(0)
            as android.graphics.drawable.GradientDrawable).color!!.defaultColor
        assertTrue(androidx.core.graphics.ColorUtils.calculateContrast(action.currentTextColor,surface)>=4.5)
        val icon=action.compoundDrawablesRelative[0]!!
        val image=android.graphics.Bitmap.createBitmap(icon.bounds.width(),icon.bounds.height(),android.graphics.Bitmap.Config.ARGB_8888)
        try {
            icon.draw(android.graphics.Canvas(image))
            val pixels=IntArray(image.width*image.height)
            image.getPixels(pixels,0,image.width,0,0,image.width,image.height)
            assertEquals(action.currentTextColor,pixels.first { Color.alpha(it)==255 })
        } finally { image.recycle() }
    }
    @Test fun actionTextAndIconFollowLightAndDarkSurfacesDespiteThemeTints() {
        val activity=instrumentation.startActivitySync(Intent(instrumentation.targetContext,DiagnosticTestActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as DiagnosticTestActivity
        lateinit var controller:HomeSpotifyLibraryController
        try {
            instrumentation.runOnMainSync {
                controller=HomeSpotifyLibraryController(activity,activity.lifecycleScope,HomeViews(),{"PAPA"},SpotifyPopupDirection.LEFT,
                    { error("No model needed for styling") },{"Cyber Purple"})
                val style=controller.javaClass.getDeclaredMethod("styleActionButton",View::class.java,
                    com.ruben.launcherruby.core.theme.ThemeManager.ThemeColors::class.java,Int::class.javaPrimitiveType,Boolean::class.javaPrimitiveType).apply { isAccessible=true }
                val icon=controller.javaClass.getDeclaredMethod("actionIcon",android.widget.TextView::class.java,
                    Int::class.javaPrimitiveType,Int::class.javaPrimitiveType).apply { isAccessible=true }
                for(surface in listOf(0xFFDDD0F0.toInt(),0xFF0A192F.toInt(),0xFF1A0C2E.toInt())) {
                    for(primary in listOf(false,true)) {
                        val button=androidx.appcompat.widget.AppCompatButton(activity)
                        button.backgroundTintList=android.content.res.ColorStateList.valueOf(0xFFE8DAFF.toInt())
                        button.supportBackgroundTintList=android.content.res.ColorStateList.valueOf(0xFFE8DAFF.toInt())
                        icon.invoke(controller,button,R.drawable.ic_radio_next,Color.WHITE)
                        val colors=com.ruben.launcherruby.core.theme.ThemeManager.ThemeColors(surface,surface,0xFFAF52DE.toInt())
                        style.invoke(controller,button,colors,Color.WHITE,primary)
                        icon.invoke(controller,button,R.drawable.ic_radio_next,button.currentTextColor)
                        assertActionContrast(button)
                        assertEquals(if(surface==0xFFDDD0F0.toInt()) Color.BLACK else Color.WHITE,button.currentTextColor)
                    }
                }
            }
        } finally { instrumentation.runOnMainSync { controller.destroy(); activity.finish() } }
    }
    @Test fun classicDropdownRendersAndCancelsAcrossLightAndDark() = check(false)
    @Test fun cardDropdownRendersAndCancelsAcrossLightAndDark() = check(true)
    @Test fun queueTabIsAvailableInTheExistingPanel() {
        for(card in listOf(false,true)) {
        val activity=instrumentation.startActivitySync(Intent(instrumentation.targetContext,DiagnosticTestActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as DiagnosticTestActivity
        lateinit var controller:HomeSpotifyLibraryController
        try {
            instrumentation.runOnMainSync {
                val root=LayoutInflater.from(activity).inflate(if(card) R.layout.activity_home_card else R.layout.activity_home,null)
                activity.setContentView(root)
                val views=HomeViews().apply { btnSpotifyPlaylists=root.findViewById(R.id.btnSpotifyPlaylists) }
                val accounts=accounts()
                val model=HomeSpotifyLibraryModel(activity.lifecycleScope,SpotifyLibraryRepository(accounts,Gateway()),accounts)
                controller=HomeSpotifyLibraryController(activity,activity.lifecycleScope,views,{"PAPA"},
                    if(card) SpotifyPopupDirection.LEFT else SpotifyPopupDirection.BELOW,{model},{"Dark"})
                controller.bind(); controller.onEnvironmentChanged("PAPA","com.spotify.music")
                DrivingActionSignals.updateVehicle(0,SystemClock.elapsedRealtime()); DrivingActionSignals.updateGps(0,SystemClock.elapsedRealtime())
            }
            instrumentation.waitForIdleSync()
            instrumentation.runOnMainSync { activity.findViewById<View>(R.id.btnSpotifyPlaylists).performClick() }
            instrumentation.waitForIdleSync()
            fun checkSpacing() {
                val popup=controller.javaClass.getDeclaredField("popup").apply { isAccessible=true }.get(controller) as android.widget.PopupWindow
                val content=popup.contentView.findViewById<View>(R.id.spotifyBrowserContent)
                val density=content.resources.displayMetrics.density
                val navigation=content.findViewById<View>(R.id.spotifyBrowserNavigation)
                val header=content.findViewById<View>(R.id.spotifyBrowserHeader)
                val actions=content.findViewById<View>(R.id.spotifyPlaylistActions)
                val rows=content.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.spotifyPlaylistRows)
                assertTrue(content.paddingTop>=4*density)
                assertTrue(content.paddingBottom>=4*density)
                assertTrue(navigation.top>=content.paddingTop)
                assertTrue(header.top-navigation.bottom>=4*density)
                assertTrue(actions.top-rows.bottom>=8*density)
                assertTrue(actions.bottom<=content.height-content.paddingBottom)
                assertTrue(rows.canScrollVertically(1))
                val frame=android.graphics.Rect(); activity.window.decorView.getWindowVisibleDisplayFrame(frame)
                val location=IntArray(2); content.getLocationOnScreen(location)
                assertTrue(location[1]+content.height<=frame.bottom)
            }
            instrumentation.runOnMainSync {
                checkSpacing()
                val popup=controller.javaClass.getDeclaredField("popup").apply { isAccessible=true }.get(controller) as android.widget.PopupWindow
                val rows=popup.contentView.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.spotifyPlaylistRows)
                val first=rows.findViewHolderForAdapterPosition(0)!!.itemView
                val second=rows.findViewHolderForAdapterPosition(1)!!.itemView
                assertTrue(second.top>=first.bottom)
                popup.contentView.findViewById<View>(R.id.spotifyQueueTab).performClick()
            }
            instrumentation.waitForIdleSync()
            instrumentation.runOnMainSync { checkSpacing() }
            androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withText("Cola"))
                .check(androidx.test.espresso.assertion.ViewAssertions.matches(androidx.test.espresso.matcher.ViewMatchers.isDisplayed()))
        } finally { instrumentation.runOnMainSync { controller.destroy(); activity.finish() } }
        }
    }
    @Test fun classicQueueRendersRefreshesSkipsAndCloses() = checkQueue(false)
    @Test fun cardQueueRendersRefreshesSkipsAndCloses() = checkQueue(true)
    private fun checkQueue(card:Boolean) {
        val activity=instrumentation.startActivitySync(Intent(instrumentation.targetContext,DiagnosticTestActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as DiagnosticTestActivity
        try {
            for(theme in listOf("Light","Dark","Sky Glass","Rose Dusk","Arctic Drive","Emerald Night","Midnight Drive","Sport Red","Cyber Purple")) {
                val gateway=Gateway().apply { deviceName = "Móvil" }; val accounts=accounts()
                lateinit var controller:HomeSpotifyLibraryController
                lateinit var model:HomeSpotifyLibraryModel
                lateinit var access:View
                instrumentation.runOnMainSync {
                    val root=LayoutInflater.from(activity).inflate(if(card) R.layout.activity_home_card else R.layout.activity_home,null)
                    activity.setContentView(root)
                    val views=HomeViews().apply { btnSpotifyPlaylists=root.findViewById(R.id.btnSpotifyPlaylists) }
                    access=views.btnSpotifyPlaylists!!
                    model=HomeSpotifyLibraryModel(activity.lifecycleScope,SpotifyLibraryRepository(accounts,gateway),accounts)
                    controller=HomeSpotifyLibraryController(activity,activity.lifecycleScope,views,{"PAPA"},
                        if(card) SpotifyPopupDirection.LEFT else SpotifyPopupDirection.BELOW,{model},{theme})
                    controller.bind(); controller.onEnvironmentChanged("PAPA","com.spotify.music")
                    DrivingActionSignals.updateVehicle(0,SystemClock.elapsedRealtime()); DrivingActionSignals.updateGps(0,SystemClock.elapsedRealtime())
                }
                instrumentation.waitForIdleSync()
                instrumentation.runOnMainSync { access.performClick() }
                instrumentation.waitForIdleSync()
                var folderWidth=0
                fun popup()=controller.javaClass.getDeclaredField("popup").apply { isAccessible=true }.get(controller) as android.widget.PopupWindow
                instrumentation.runOnMainSync {
                    assertEquals(0,gateway.queueCalls); folderWidth=popup().contentView.width
                }
                androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withId(R.id.spotifyQueueTab))
                    .perform(androidx.test.espresso.action.ViewActions.click())
                instrumentation.waitForIdleSync()
                instrumentation.runOnMainSync {
                    assertEquals(1,gateway.queueCalls); assertEquals(SpotifyLibraryTab.QUEUE,model.state.value.tab)
                    val content=popup().contentView
                    assertTrue(content.width>=312*activity.resources.displayMetrics.density); assertTrue(content.height>=292*activity.resources.displayMetrics.density)
                    assertEquals("Suena ahora",content.findViewById<android.widget.TextView>(R.id.spotifyPlaylistContext).text.toString())
                    assertEquals("Artista actual",content.findViewById<android.widget.TextView>(R.id.spotifyQueueArtist).text.toString())
                    val destination=content.findViewById<android.widget.TextView>(R.id.spotifyCurrentLabel)
                    assertTrue(destination.isShown)
                    assertTrue(destination.text.toString().contains("Destino: Móvil"))
                    val list=content.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.spotifyPlaylistRows)
                    assertTrue(list.layoutManager is androidx.recyclerview.widget.LinearLayoutManager)
                    val item=list.findViewHolderForAdapterPosition(0)!!.itemView
                    val title=item.findViewById<android.widget.TextView>(R.id.spotifyQueueTitle)
                    val artist=item.findViewById<android.widget.TextView>(R.id.spotifyQueueSubtitle)
                    val surface=com.ruben.launcherruby.core.theme.ThemeManager.getThemeColors(theme).primary
                    assertTrue(androidx.core.graphics.ColorUtils.calculateContrast(title.currentTextColor,surface)>=7)
                    assertTrue(androidx.core.graphics.ColorUtils.calculateContrast(artist.currentTextColor,surface)>=4.5)
                    assertEquals(16f,title.textSize/activity.resources.displayMetrics.scaledDensity,.01f)
                    assertEquals(14f,artist.textSize/activity.resources.displayMetrics.scaledDensity,.01f)
                    assertEquals((64*activity.resources.displayMetrics.density+.5f).toInt(),item.height)
                    assertTrue(artist.top-title.bottom>=4*activity.resources.displayMetrics.density)
                    assertTrue(artist.bottom<=item.height); assertTrue(content.findViewById<View>(R.id.spotifyQueueTab).isSelected)
                    assertEquals("Actual · Destino: Móvil",content.findViewById<android.widget.TextView>(R.id.spotifyCurrentLabel).text.toString())
                    assertEquals("01",item.findViewById<android.widget.TextView>(R.id.spotifyQueueNumber).text.toString())
                    val inter=activity.resources.getFont(R.font.inter)
                    val libraryTab=content.findViewById<android.widget.TextView>(R.id.spotifyLibraryTab)
                    val queueTab=content.findViewById<android.widget.TextView>(R.id.spotifyQueueTab)
                    assertEquals(android.graphics.Typeface.create(inter,android.graphics.Typeface.NORMAL),libraryTab.typeface)
                    assertEquals(android.graphics.Typeface.create(inter,android.graphics.Typeface.BOLD),queueTab.typeface)
                    val number=item.findViewById<android.widget.TextView>(R.id.spotifyQueueNumber)
                    assertTrue(androidx.core.graphics.ColorUtils.calculateContrast(number.currentTextColor,surface)>=4.5)
                    for(id in listOf(R.id.spotifyPlaylistRefresh,R.id.spotifyQueueNext)) {
                        val action=content.findViewById<android.widget.Button>(id)
                        assertFalse(action.isSelected)
                        assertActionContrast(action)
                        assertEquals((60*activity.resources.displayMetrics.density+.5f).toInt(),action.height)
                        val shape=(action.background as android.graphics.drawable.RippleDrawable).getDrawable(0) as android.graphics.drawable.GradientDrawable
                        assertTrue(androidx.core.graphics.ColorUtils.calculateContrast(action.currentTextColor,shape.color!!.defaultColor)>=7)
                        assertTrue(action.paddingStart>=12*activity.resources.displayMetrics.density)
                        val icon=action.compoundDrawablesRelative[0]!!
                        val available=action.width-action.paddingStart-action.paddingEnd-icon.bounds.width()-action.compoundDrawablePadding
                        assertTrue("Action text clipped",action.paint.measureText(action.text.toString())<=available)
                    }
                    val navigation=content.findViewById<View>(R.id.spotifyBrowserNavigation)
                    val header=content.findViewById<View>(R.id.spotifyBrowserHeader)
                    val actions=content.findViewById<View>(R.id.spotifyPlaylistActions)
                    assertTrue(navigation.bottom<=header.top)
                    assertTrue(header.bottom<=list.top)
                    assertTrue(list.bottom<=actions.top)
                    assertTrue(list.top-content.findViewById<View>(R.id.spotifyPlaylistStatus).bottom>=8*activity.resources.displayMetrics.density)
                    val metadata=content.findViewById<android.widget.TextView>(R.id.spotifyPlaylistContext)
                    assertTrue(metadata.height>=metadata.lineHeight)
                    assertTrue(metadata.bottom<=header.height)
                    assertTrue(artist.height>=artist.lineHeight)
                    for(id in listOf(R.id.spotifyLibraryTab,R.id.spotifyQueueTab,R.id.spotifyPlaylistRefresh,R.id.spotifyPlaylistClose,R.id.spotifyQueueNext)) {
                        val target=content.findViewById<View>(id)
                        assertTrue(target.width>=48*activity.resources.displayMetrics.density)
                        assertTrue(target.height>=48*activity.resources.displayMetrics.density)
                    }
                    val name="spotify-queue-${if(card)"card" else "classic"}-${theme.replace(' ','_')}.png"
                    val image=android.graphics.Bitmap.createBitmap(content.width,content.height,android.graphics.Bitmap.Config.ARGB_8888)
                    try {
                        content.draw(android.graphics.Canvas(image))
                        java.io.FileOutputStream(java.io.File(activity.externalCacheDir,name)).use { image.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it) }
                    } finally { image.recycle() }
                }
                val snapshot="spotify-queue-${if(card)"card" else "classic"}-${theme.replace(' ','_')}.png"
                // UiAutomation executes argv directly; these fixture paths have no spaces.
                android.os.ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(
                    "cp ${activity.externalCacheDir!!.absolutePath}/$snapshot /sdcard/Download/$snapshot")).use { it.readBytes() }
                androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withId(R.id.spotifyPlaylistRows))
                    .perform(androidx.test.espresso.action.ViewActions.swipeUp())
                instrumentation.waitForIdleSync()
                instrumentation.runOnMainSync { assertEquals(1,gateway.queueCalls) }
                androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withId(R.id.spotifyPlaylistRefresh))
                    .perform(androidx.test.espresso.action.ViewActions.click())
                instrumentation.waitForIdleSync()
                instrumentation.runOnMainSync {
                    assertEquals(2,gateway.queueCalls); gateway.skipGate=kotlinx.coroutines.CompletableDeferred()
                    val next=popup().contentView.findViewById<View>(R.id.spotifyQueueNext)
                    next.performClick(); next.performClick()
                }
                instrumentation.waitForIdleSync()
                instrumentation.runOnMainSync { assertEquals(1,gateway.skips); gateway.skipGate!!.complete(Unit) }
                instrumentation.waitForIdleSync()
                instrumentation.runOnMainSync { assertEquals(3,gateway.queueCalls); assertTrue(model.state.value.skipAccepted) }
                instrumentation.runOnMainSync { gateway.queueFailure=SpotifyRequestException(SpotifyFailure.NETWORK) }
                androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withId(R.id.spotifyPlaylistRefresh))
                    .perform(androidx.test.espresso.action.ViewActions.click())
                instrumentation.waitForIdleSync()
                instrumentation.runOnMainSync {
                    assertEquals(4,gateway.queueCalls); assertEquals(1,gateway.skips)
                    val content=popup().contentView
                    assertTrue(content.findViewById<android.widget.TextView>(R.id.spotifyCurrentLabel).text.toString()=="Última lectura · Destino: Móvil")
                    assertFalse(content.findViewById<View>(R.id.spotifyQueueNext).isEnabled)
                    gateway.queueFailure=null
                }
                androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withId(R.id.spotifyPlaylistRefresh))
                    .perform(androidx.test.espresso.action.ViewActions.click())
                instrumentation.waitForIdleSync()
                instrumentation.runOnMainSync { assertEquals(5,gateway.queueCalls); assertEquals(1,gateway.skips); assertFalse(model.state.value.showPreviousData) }
                androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withId(R.id.spotifyLibraryTab))
                    .perform(androidx.test.espresso.action.ViewActions.click())
                instrumentation.waitForIdleSync()
                instrumentation.runOnMainSync {
                    assertEquals(5,gateway.queueCalls); assertEquals(SpotifyLibraryTab.PLAYLISTS,model.state.value.tab)
                    assertEquals(folderWidth,popup().contentView.width)
                    // System bars can finish hiding after the first popup; use the current viewport.
                    val frame=android.graphics.Rect(); activity.window.decorView.getWindowVisibleDisplayFrame(frame)
                    val anchor=IntArray(2); access.getLocationOnScreen(anchor)
                    val expected=SpotifyPopupGeometry.calculate(SpotifyPopupRect(anchor[0],anchor[1],anchor[0]+access.width,anchor[1]+access.height),
                        SpotifyPopupRect(frame.left,frame.top,frame.right,frame.bottom),
                        if(card) SpotifyPopupDirection.LEFT else SpotifyPopupDirection.BELOW,activity.resources.displayMetrics.density)!!
                    assertEquals(expected.height,popup().contentView.height)
                    val inter=activity.resources.getFont(R.font.inter)
                    assertEquals(android.graphics.Typeface.create(inter,android.graphics.Typeface.BOLD),
                        popup().contentView.findViewById<android.widget.TextView>(R.id.spotifyLibraryTab).typeface)
                    assertEquals(android.graphics.Typeface.create(inter,android.graphics.Typeface.NORMAL),
                        popup().contentView.findViewById<android.widget.TextView>(R.id.spotifyQueueTab).typeface)
                }
                androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withId(R.id.spotifyQueueTab))
                    .perform(androidx.test.espresso.action.ViewActions.click())
                instrumentation.waitForIdleSync()
                instrumentation.runOnMainSync { controller.onPause(); assertFalse(model.state.value.visible) }
                instrumentation.runOnMainSync { access.performClick() }
                instrumentation.waitForIdleSync()
                instrumentation.runOnMainSync {
                    DrivingActionSignals.updateVehicle(30,SystemClock.elapsedRealtime()); controller.onDrivingStateChanged()
                    assertFalse(model.state.value.visible); DrivingActionSignals.updateVehicle(0,SystemClock.elapsedRealtime())
                    controller.onEnvironmentChanged("PAPA","com.vradio.app"); assertEquals(View.GONE,access.visibility)
                    controller.destroy()
                }
            }
        } finally { instrumentation.runOnMainSync { activity.finish() } }
    }
    @Test fun artworkAndDetailRequestsAreClearedWhenThePopupCloses() {
        val activity=instrumentation.startActivitySync(Intent(instrumentation.targetContext,DiagnosticTestActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as DiagnosticTestActivity
        lateinit var controller:HomeSpotifyLibraryController
        val image=android.graphics.Bitmap.createBitmap(128,128,android.graphics.Bitmap.Config.RGB_565).apply { eraseColor(Color.rgb(12,96,128)) }
        var gate=kotlinx.coroutines.CompletableDeferred<android.graphics.Bitmap?>()
        var cancelled=0
        try {
            val gateway=Gateway().apply { imageUrl="https://i.scdn.co/image/fixture" }; val accounts=accounts()
            lateinit var model:HomeSpotifyLibraryModel
            lateinit var access:View
            instrumentation.runOnMainSync {
                val root=LayoutInflater.from(activity).inflate(R.layout.activity_home_card,null); activity.setContentView(root)
                val views=HomeViews().apply { btnSpotifyPlaylists=root.findViewById(R.id.btnSpotifyPlaylists) }; access=views.btnSpotifyPlaylists!!
                model=HomeSpotifyLibraryModel(activity.lifecycleScope,SpotifyLibraryRepository(accounts,gateway),accounts)
                controller=HomeSpotifyLibraryController(activity,activity.lifecycleScope,views,{"PAPA"},SpotifyPopupDirection.LEFT,{model},{"Dark"},
                    artwork={ _,_,_ -> try { gate.await() } catch(e:kotlinx.coroutines.CancellationException) { cancelled++; throw e } })
                controller.bind(); controller.onEnvironmentChanged("PAPA","com.spotify.music")
                DrivingActionSignals.updateVehicle(0,SystemClock.elapsedRealtime()); DrivingActionSignals.updateGps(0,SystemClock.elapsedRealtime())
            }
            fun popup()=controller.javaClass.getDeclaredField("popup").apply { isAccessible=true }.get(controller) as android.widget.PopupWindow
            instrumentation.waitForIdleSync()
            instrumentation.runOnMainSync { access.performClick() }
            instrumentation.waitForIdleSync()
            instrumentation.runOnMainSync { gate.complete(image) }
            instrumentation.waitForIdleSync()
            instrumentation.runOnMainSync {
                val rows=popup().contentView.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.spotifyPlaylistRows)
                val first=rows.findViewHolderForAdapterPosition(0)!!.itemView
                val art=first.findViewById<android.widget.ImageView>(R.id.spotifyAlbumArt)
                assertSame(image,(art.drawable as android.graphics.drawable.BitmapDrawable).bitmap)
                assertNull(art.imageTintList)
                first.performClick()
            }
            instrumentation.waitForIdleSync()
            lateinit var hero:android.widget.ImageView
            instrumentation.runOnMainSync {
                assertEquals(0,gateway.plays)
                val content=popup().contentView
                hero=content.findViewById(R.id.spotifyDetailArt)
                assertSame(image,(hero.drawable as android.graphics.drawable.BitmapDrawable).bitmap)
                assertNull(hero.imageTintList)
                val list=content.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.spotifyPlaylistRows)
                list.findViewHolderForAdapterPosition(2)!!.itemView.performClick()
            }
            instrumentation.waitForIdleSync()
            instrumentation.runOnMainSync {
                assertEquals(listOf(2),gateway.trackPlays)
                val content=popup().contentView
                val capture=android.graphics.Bitmap.createBitmap(content.width,content.height,android.graphics.Bitmap.Config.ARGB_8888)
                try {
                    content.draw(android.graphics.Canvas(capture))
                    java.io.FileOutputStream(java.io.File(activity.externalCacheDir,"spotify-detail-card-Dark.png")).use {
                        capture.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)
                    }
                } finally { capture.recycle() }
                gate=kotlinx.coroutines.CompletableDeferred()
                content.findViewById<View>(R.id.spotifyDetailBack).performClick()
            }
            instrumentation.waitForIdleSync()
            lateinit var pendingArt:android.widget.ImageView
            instrumentation.runOnMainSync {
                assertNull(hero.drawable)
                val rows=popup().contentView.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.spotifyPlaylistRows)
                pendingArt=rows.findViewHolderForAdapterPosition(0)!!.itemView.findViewById(R.id.spotifyAlbumArt)
                controller.onEnvironmentChanged("RUBEN","com.spotify.music")
                assertFalse(model.state.value.visible)
            }
            instrumentation.waitForIdleSync()
            instrumentation.runOnMainSync {
                assertNull(pendingArt.drawable); assertTrue(cancelled>0); assertFalse(image.isRecycled)
            }
        } finally {
            instrumentation.runOnMainSync { controller.destroy(); activity.finish() }
            image.recycle()
        }
    }
    @Test fun playlistAccessDoesNotOverlapArtworkInNarrowCard() {
        val activity=instrumentation.startActivitySync(Intent(instrumentation.targetContext,DiagnosticTestActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as DiagnosticTestActivity
        try {
            instrumentation.runOnMainSync {
                val root=LayoutInflater.from(activity).inflate(R.layout.activity_home_card,null)
                val access=root.findViewById<View>(R.id.btnSpotifyPlaylists); access.visibility=View.VISIBLE
                val album=root.findViewById<View>(R.id.cardAlbum)
                val density=root.resources.displayMetrics.density
                for(percent in listOf(.30f,.38f)) {
                    (album.layoutParams as androidx.constraintlayout.widget.ConstraintLayout.LayoutParams).matchConstraintPercentWidth=percent
                    root.measure(View.MeasureSpec.makeMeasureSpec((800*density).toInt(),View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec((600*density).toInt(),View.MeasureSpec.EXACTLY))
                    root.layout(0,0,root.measuredWidth,root.measuredHeight)
                    fun bounds(view:View)=android.graphics.Rect(0,0,view.width,view.height).also { (root as android.view.ViewGroup).offsetDescendantRectToMyCoords(view,it) }
                    assertFalse("Playlist access covers artwork at $percent",android.graphics.Rect.intersects(bounds(access),bounds(album)))
                }
            }
        } finally { instrumentation.runOnMainSync { activity.finish() } }
    }
    private fun check(card:Boolean) {
        val activity=instrumentation.startActivitySync(Intent(instrumentation.targetContext,DiagnosticTestActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as DiagnosticTestActivity
        try {
            for(theme in listOf("Light","Dark","Sky Glass","Rose Dusk","Arctic Drive","Emerald Night","Midnight Drive","Sport Red","Cyber Purple")) {
                val snapshotName="spotify-folders-${if(card)"card" else "classic"}-${theme.replace(' ','_')}.png"
                val gateway=Gateway(); val accounts=accounts()
                lateinit var controller:HomeSpotifyLibraryController
                lateinit var model:HomeSpotifyLibraryModel
                lateinit var access:View
                var providers=0
                var libraryOffset=0
                instrumentation.runOnMainSync {
                    val root=LayoutInflater.from(activity).inflate(if(card)R.layout.activity_home_card else R.layout.activity_home,null)
                    activity.setContentView(root)
                    val views=HomeViews().apply { btnSpotifyPlaylists=root.findViewById(R.id.btnSpotifyPlaylists) }
                    access=views.btnSpotifyPlaylists!!
                    model=HomeSpotifyLibraryModel(activity.lifecycleScope,SpotifyLibraryRepository(accounts,gateway),accounts)
                    controller=HomeSpotifyLibraryController(activity,activity.lifecycleScope,views,{"PAPA"},
                        if(card)SpotifyPopupDirection.LEFT else SpotifyPopupDirection.BELOW,{ providers++; model },{theme})
                    controller.bind(); controller.onEnvironmentChanged("PAPA","com.spotify.music")
                    assertEquals(0,providers); assertEquals(0,gateway.reads)
                }
                instrumentation.waitForIdleSync()
                instrumentation.runOnMainSync {
                    assertTrue(access.width>=48*activity.resources.displayMetrics.density)
                    val icon=access as android.widget.ImageView
                    assertTrue(androidx.core.graphics.ColorUtils.calculateContrast(icon.imageTintList!!.defaultColor,MusicPanelContrastPolicy.WORST_MUSIC_SURFACE)>=4.5)
                    DrivingActionSignals.updateVehicle(0,SystemClock.elapsedRealtime()); DrivingActionSignals.updateGps(0,SystemClock.elapsedRealtime())
                    access.performClick()
                }
                instrumentation.waitForIdleSync()
                androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withId(R.id.spotifyPlaylistContext))
                    .check(androidx.test.espresso.assertion.ViewAssertions.matches(androidx.test.espresso.matcher.ViewMatchers.withText(
                        "Playlist actual: Playlist 0 · Un nombre muy largo para comprobar la lectura y el ajuste")))
                instrumentation.runOnMainSync {
                    assertEquals(1,providers); assertEquals(2,gateway.reads); assertEquals(20,model.state.value.rows.size)
                    val popupField=controller.javaClass.getDeclaredField("popup").apply { isAccessible=true }
                    val popup=popupField.get(controller) as android.widget.PopupWindow
                    val content=popup.contentView; val contentPos=IntArray(2); val anchorPos=IntArray(2)
                    content.getLocationOnScreen(contentPos); access.getLocationOnScreen(anchorPos)
                    if(card) assertTrue("Card opens left",contentPos[0]+content.width<=anchorPos[0])
                    else assertTrue("Classic opens below",contentPos[1]>=anchorPos[1]+access.height)
                    val list=content.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.spotifyPlaylistRows)
                    assertTrue(list.layoutManager is androidx.recyclerview.widget.LinearLayoutManager)
                    val first=list.findViewHolderForAdapterPosition(0)!!.itemView
                    assertTrue(first.width>=124*activity.resources.displayMetrics.density)
                    val art=first.findViewById<android.widget.ImageView>(R.id.spotifyAlbumArt)
                    assertEquals((48*activity.resources.displayMetrics.density+.5f).toInt(),art.width)
                    assertEquals(art.width,art.height)
                    assertTrue(art.clipToOutline)
                    assertEquals((64*activity.resources.displayMetrics.density+.5f).toInt(),first.height)
                    assertTrue(first.isSelected)
                    assertEquals(View.VISIBLE,first.findViewById<View>(R.id.spotifyFolderCurrent).visibility)
                    val name=first.findViewById<android.widget.TextView>(R.id.spotifyFolderName)
                    val shape=(first.background as android.graphics.drawable.RippleDrawable).getDrawable(0) as android.graphics.drawable.GradientDrawable
                    assertTrue(androidx.core.graphics.ColorUtils.calculateContrast(name.currentTextColor,shape.color!!.defaultColor)>=7)
                    assertTrue(name.bottom<=first.height-first.paddingBottom)
                    assertEquals(16f,name.textSize/activity.resources.displayMetrics.scaledDensity,.01f)
                    assertEquals(activity.resources.getFont(R.font.inter_bold),name.typeface)
                    assertEquals(android.view.Gravity.CENTER_VERTICAL or android.view.Gravity.START, name.gravity)
                    assertEquals(2,name.maxLines)
                    val badge=first.findViewById<android.widget.TextView>(R.id.spotifyFolderCurrent)
                    assertTrue(badge.paint.measureText(badge.text.toString())<=badge.width)
                    val unavailable=list.findViewHolderForAdapterPosition(1)!!.itemView
                    assertFalse(unavailable.isEnabled)
                    val image=android.graphics.Bitmap.createBitmap(content.width,content.height,android.graphics.Bitmap.Config.ARGB_8888)
                    try {
                        content.draw(android.graphics.Canvas(image))
                        java.io.FileOutputStream(java.io.File(activity.externalCacheDir,snapshotName)).use {
                            image.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)
                        }
                    } finally { image.recycle() }
                }
                android.os.ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(
                    "cp ${activity.externalCacheDir!!.absolutePath}/$snapshotName /sdcard/Download/$snapshotName")).use { it.readBytes() }
                android.os.ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(
                    "screencap -p /sdcard/Download/BL-spotify-playlists-${if(card)"card" else "classic"}-${theme.replace(' ','_')}.png")).use { it.readBytes() }
                val listMatcher=androidx.test.espresso.matcher.ViewMatchers.withId(R.id.spotifyPlaylistRows)
                androidx.test.espresso.Espresso.onView(listMatcher).perform(
                    androidx.test.espresso.action.ViewActions.actionWithAssertions(
                        androidx.test.espresso.action.GeneralSwipeAction(
                            androidx.test.espresso.action.Swipe.SLOW,
                            androidx.test.espresso.action.CoordinatesProvider { view ->
                                val pos = IntArray(2).also { view.getLocationOnScreen(it) }
                                floatArrayOf(pos[0] + view.width / 2f, pos[1] + view.height * 0.65f)
                            },
                            androidx.test.espresso.action.CoordinatesProvider { view ->
                                val pos = IntArray(2).also { view.getLocationOnScreen(it) }
                                floatArrayOf(pos[0] + view.width / 2f, pos[1] + view.height * 0.35f)
                            },
                            androidx.test.espresso.action.Press.FINGER
                        )
                    )
                )
                instrumentation.waitForIdleSync()
                instrumentation.runOnMainSync { assertEquals(listOf(0),gateway.offsets) }
                // A programmatic jump must never fetch; only a user gesture reaching the end does.
                instrumentation.runOnMainSync {
                    val popup=controller.javaClass.getDeclaredField("popup").apply { isAccessible=true }.get(controller) as android.widget.PopupWindow
                    val list=popup.contentView.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.spotifyPlaylistRows)
                    list.stopScroll() // Finish the preceding gesture before testing a programmatic jump.
                    assertEquals(androidx.recyclerview.widget.RecyclerView.SCROLL_STATE_IDLE,list.scrollState)
                    val density=activity.resources.displayMetrics.density
                    val visibleRows=(list.height/(64*density)).toInt().coerceAtLeast(1)
                    val target=((list.adapter?.itemCount ?: 0)-visibleRows).coerceAtLeast(0)
                    (list.layoutManager as androidx.recyclerview.widget.LinearLayoutManager)
                        .scrollToPositionWithOffset(target,(24*density+.5f).toInt())
                }
                instrumentation.waitForIdleSync()
                instrumentation.runOnMainSync {
                    assertEquals(listOf(0),gateway.offsets)
                    val popup=controller.javaClass.getDeclaredField("popup").apply { isAccessible=true }.get(controller) as android.widget.PopupWindow
                    assertTrue(popup.contentView.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.spotifyPlaylistRows).canScrollVertically(1))
                }
                androidx.test.espresso.Espresso.onView(listMatcher).perform(androidx.test.espresso.action.ViewActions.swipeUp())
                instrumentation.waitForIdleSync()
                instrumentation.runOnMainSync { assertEquals(listOf(0,20),gateway.offsets); assertEquals(40,model.state.value.rows.size) }
                instrumentation.runOnMainSync {
                    val popup=controller.javaClass.getDeclaredField("popup").apply { isAccessible=true }.get(controller) as android.widget.PopupWindow
                    val list=popup.contentView.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.spotifyPlaylistRows)
                    list.stopScroll()
                    (list.layoutManager as androidx.recyclerview.widget.LinearLayoutManager).scrollToPositionWithOffset(12,-12)
                }
                instrumentation.waitForIdleSync()
                instrumentation.runOnMainSync {
                    val popup=controller.javaClass.getDeclaredField("popup").apply { isAccessible=true }.get(controller) as android.widget.PopupWindow
                    val manager=popup.contentView.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.spotifyPlaylistRows).layoutManager as androidx.recyclerview.widget.LinearLayoutManager
                    assertEquals(12,manager.findFirstVisibleItemPosition())
                    libraryOffset=manager.getDecoratedTop(manager.findViewByPosition(12)!!)
                }
                androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withText("Playlist 12 · Un nombre muy largo para comprobar la lectura y el ajuste"))
                    .perform(androidx.test.espresso.action.ViewActions.click())
                instrumentation.waitForIdleSync()
                instrumentation.runOnMainSync {
                    assertEquals(0,gateway.plays); assertTrue(model.state.value.visible)
                    assertEquals(1,gateway.trackReads); assertNotNull(model.state.value.selectedPlaylist)
                    val window=controller.javaClass.getDeclaredField("popup").apply { isAccessible=true }.get(controller) as android.widget.PopupWindow
                    val content=window.contentView
                    assertEquals(View.VISIBLE,content.findViewById<View>(R.id.spotifyDetailHeader).visibility)
                    assertEquals(if(theme=="Light") Color.BLACK else Color.WHITE,
                        content.findViewById<android.widget.ImageView>(R.id.spotifyDetailArt).imageTintList!!.defaultColor)
                    val tracks=content.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.spotifyPlaylistRows)
                    val row=tracks.findViewHolderForAdapterPosition(0)!!.itemView
                    assertEquals((64*activity.resources.displayMetrics.density+.5f).toInt(),row.height)
                    val title=row.findViewById<android.widget.TextView>(R.id.spotifyTrackTitle)
                    val artist=row.findViewById<android.widget.TextView>(R.id.spotifyTrackArtist)
                    assertEquals(16f,title.textSize/activity.resources.displayMetrics.scaledDensity,.01f)
                    assertEquals(14f,artist.textSize/activity.resources.displayMetrics.scaledDensity,.01f)
                    assertTrue(artist.top-title.bottom>=4*activity.resources.displayMetrics.density)
                    assertTrue(tracks.top-content.findViewById<View>(R.id.spotifyPlaylistStatus).bottom>=8*activity.resources.displayMetrics.density)
                    assertEquals("3:03",row.findViewById<android.widget.TextView>(R.id.spotifyTrackDuration).text.toString())
                    assertFalse(tracks.findViewHolderForAdapterPosition(1)!!.itemView.isEnabled)
                    content.findViewById<View>(R.id.spotifyDetailPlay).performClick()
                }
                instrumentation.waitForIdleSync()
                instrumentation.runOnMainSync {
                    assertEquals(1,gateway.plays); assertTrue(model.state.value.visible)
                    val window=controller.javaClass.getDeclaredField("popup").apply { isAccessible=true }.get(controller) as android.widget.PopupWindow
                    window.contentView.findViewById<View>(R.id.spotifyDetailBack).performClick()
                }
                instrumentation.waitForIdleSync()
                instrumentation.runOnMainSync {
                    assertNull(model.state.value.selectedPlaylist); assertTrue(model.state.value.visible)
                    val popup=controller.javaClass.getDeclaredField("popup").apply { isAccessible=true }.get(controller) as android.widget.PopupWindow
                    val manager=popup.contentView.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.spotifyPlaylistRows).layoutManager as androidx.recyclerview.widget.LinearLayoutManager
                    assertEquals(12,manager.findFirstVisibleItemPosition())
                    assertEquals(libraryOffset,manager.getDecoratedTop(manager.findViewByPosition(12)!!))
                }
                instrumentation.waitForIdleSync()
                instrumentation.runOnMainSync {
                    DrivingActionSignals.updateVehicle(30,SystemClock.elapsedRealtime()); controller.onDrivingStateChanged()
                    assertFalse(model.state.value.visible)
                    DrivingActionSignals.updateVehicle(0,SystemClock.elapsedRealtime()); access.performClick()
                }
                instrumentation.waitForIdleSync()
                instrumentation.runOnMainSync {
                    controller.onPause(); assertFalse(model.state.value.visible)
                    val count=gateway.reads
                    controller.onEnvironmentChanged("PAPA","com.spotify.music"); assertEquals(count,gateway.reads)
                    controller.onEnvironmentChanged("PAPA","com.vradio.app"); assertEquals(View.GONE,access.visibility)
                    controller.destroy()
                }
            }
        } finally { instrumentation.runOnMainSync { activity.finish() } }
    }
}
