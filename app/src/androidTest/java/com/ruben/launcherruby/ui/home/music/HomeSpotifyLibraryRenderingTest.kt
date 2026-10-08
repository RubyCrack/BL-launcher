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
        val offsets=mutableListOf<Int>()
        var queueCalls=0; var skips=0
        var skipGate:kotlinx.coroutines.CompletableDeferred<Unit>?=null
        var queueFailure:SpotifyRequestException?=null
        var queueValue=SpotifyQueue(SpotifyQueueItem("Suena ahora","Artista actual"),
            (1..12).map { SpotifyQueueItem("Canción $it · Título muy largo para comprobar el ajuste","Artista $it") })
        override suspend fun playlists(accessToken:String,offset:Int):SpotifyPlaylistPage {
            reads++; offsets+=offset
            return SpotifyPlaylistPage(offset,43,(offset until minOf(offset+20,43)).map {
                if(it==1) null else SpotifyPlaylist(it.toString().padStart(22,'0'),"Playlist $it · Un nombre muy largo para comprobar la lectura y el ajuste")
            },offset+20<43)
        }
        override suspend fun playback(accessToken:String):SpotifyPlaybackContext { reads++; return SpotifyPlaybackContext(true,true,"0000000000000000000000") }
        override suspend fun playlistName(accessToken:String,playlistId:String):String { reads++; return "Mi playlist actual" }
        override suspend fun play(accessToken:String,playlistId:String) { plays++ }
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
        override suspend fun probe(accessToken:String):SpotifyPlaybackProbe=error("unexpected probe")
    })
    @Test fun classicDropdownRendersAndCancelsAcrossLightAndDark() = check(false)
    @Test fun cardDropdownRendersAndCancelsAcrossLightAndDark() = check(true)
    @Test fun queueTabIsAvailableInTheExistingPanel() {
        val activity=instrumentation.startActivitySync(Intent(instrumentation.targetContext,DiagnosticTestActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as DiagnosticTestActivity
        lateinit var controller:HomeSpotifyLibraryController
        try {
            instrumentation.runOnMainSync {
                val root=LayoutInflater.from(activity).inflate(R.layout.activity_home_card,null)
                activity.setContentView(root)
                val views=HomeViews().apply { btnSpotifyPlaylists=root.findViewById(R.id.btnSpotifyPlaylists) }
                val accounts=accounts()
                val model=HomeSpotifyLibraryModel(activity.lifecycleScope,SpotifyLibraryRepository(accounts,Gateway()),accounts)
                controller=HomeSpotifyLibraryController(activity,activity.lifecycleScope,views,{"PAPA"},SpotifyPopupDirection.LEFT,{model},{"Dark"})
                controller.bind(); controller.onEnvironmentChanged("PAPA","com.spotify.music")
                DrivingActionSignals.updateVehicle(0,SystemClock.elapsedRealtime()); DrivingActionSignals.updateGps(0,SystemClock.elapsedRealtime())
            }
            instrumentation.waitForIdleSync()
            instrumentation.runOnMainSync { activity.findViewById<View>(R.id.btnSpotifyPlaylists).performClick() }
            instrumentation.waitForIdleSync()
            androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withText("Cola"))
                .check(androidx.test.espresso.assertion.ViewAssertions.matches(androidx.test.espresso.matcher.ViewMatchers.isDisplayed()))
        } finally { instrumentation.runOnMainSync { controller.destroy(); activity.finish() } }
    }
    @Test fun classicQueueRendersRefreshesSkipsAndCloses() = checkQueue(false)
    @Test fun cardQueueRendersRefreshesSkipsAndCloses() = checkQueue(true)
    private fun checkQueue(card:Boolean) {
        val activity=instrumentation.startActivitySync(Intent(instrumentation.targetContext,DiagnosticTestActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as DiagnosticTestActivity
        try {
            for(theme in listOf("Light","Dark","Sky Glass","Rose Dusk","Arctic Drive","Emerald Night","Midnight Drive","Sport Red","Cyber Purple")) {
                val gateway=Gateway(); val accounts=accounts()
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
                var folderWidth=0; var folderHeight=0
                fun popup()=controller.javaClass.getDeclaredField("popup").apply { isAccessible=true }.get(controller) as android.widget.PopupWindow
                instrumentation.runOnMainSync {
                    assertEquals(0,gateway.queueCalls); folderWidth=popup().contentView.width; folderHeight=popup().contentView.height
                }
                androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withId(R.id.spotifyQueueTab))
                    .perform(androidx.test.espresso.action.ViewActions.click())
                instrumentation.waitForIdleSync()
                instrumentation.runOnMainSync {
                    assertEquals(1,gateway.queueCalls); assertEquals(SpotifyLibraryTab.QUEUE,model.state.value.tab)
                    val content=popup().contentView
                    assertTrue(content.width<folderWidth); assertTrue(content.height<folderHeight)
                    assertEquals("Suena ahora",content.findViewById<android.widget.TextView>(R.id.spotifyPlaylistContext).text.toString())
                    assertEquals("Artista actual",content.findViewById<android.widget.TextView>(R.id.spotifyQueueArtist).text.toString())
                    val list=content.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.spotifyPlaylistRows)
                    assertTrue(list.layoutManager is androidx.recyclerview.widget.LinearLayoutManager)
                    val item=list.findViewHolderForAdapterPosition(0)!!.itemView
                    val title=item.findViewById<android.widget.TextView>(R.id.spotifyQueueTitle)
                    val artist=item.findViewById<android.widget.TextView>(R.id.spotifyQueueSubtitle)
                    val surface=com.ruben.launcherruby.core.theme.ThemeManager.getThemeColors(theme).primary
                    assertTrue(androidx.core.graphics.ColorUtils.calculateContrast(title.currentTextColor,surface)>=7)
                    assertTrue(androidx.core.graphics.ColorUtils.calculateContrast(artist.currentTextColor,surface)>=4.5)
                    assertTrue(artist.bottom<=item.height); assertTrue(content.findViewById<View>(R.id.spotifyQueueTab).isSelected)
                    assertEquals("Actual",content.findViewById<android.widget.TextView>(R.id.spotifyCurrentLabel).text.toString())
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
                    assertTrue(content.findViewById<android.widget.TextView>(R.id.spotifyCurrentLabel).text.toString()=="Última lectura")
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
                    assertEquals(folderWidth,popup().contentView.width); assertEquals(folderHeight,popup().contentView.height)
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
                    assertEquals(2,(list.layoutManager as androidx.recyclerview.widget.GridLayoutManager).spanCount)
                    val first=list.findViewHolderForAdapterPosition(0)!!.itemView
                    assertTrue(first.width>=140*activity.resources.displayMetrics.density)
                    assertTrue(first.height>=84*activity.resources.displayMetrics.density)
                    assertTrue(first.isSelected)
                    assertEquals(View.VISIBLE,first.findViewById<View>(R.id.spotifyFolderCurrent).visibility)
                    val name=first.findViewById<android.widget.TextView>(R.id.spotifyFolderName)
                    val shape=(first.background as android.graphics.drawable.RippleDrawable).getDrawable(0) as android.graphics.drawable.GradientDrawable
                    assertTrue(androidx.core.graphics.ColorUtils.calculateContrast(name.currentTextColor,shape.color!!.defaultColor)>=7)
                    assertTrue(name.bottom<=first.height-first.paddingBottom)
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
                androidx.test.espresso.Espresso.onView(listMatcher).perform(androidx.test.espresso.action.ViewActions.swipeUp())
                instrumentation.waitForIdleSync()
                instrumentation.runOnMainSync { assertEquals(listOf(0),gateway.offsets) }
                // A programmatic jump must never fetch; only a user gesture reaching the end does.
                instrumentation.runOnMainSync {
                    val popup=controller.javaClass.getDeclaredField("popup").apply { isAccessible=true }.get(controller) as android.widget.PopupWindow
                    popup.contentView.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.spotifyPlaylistRows).scrollToPosition(14)
                }
                instrumentation.waitForIdleSync()
                instrumentation.runOnMainSync { assertEquals(listOf(0),gateway.offsets) }
                androidx.test.espresso.Espresso.onView(listMatcher).perform(androidx.test.espresso.action.ViewActions.swipeUp())
                instrumentation.waitForIdleSync()
                instrumentation.runOnMainSync { assertEquals(listOf(0,20),gateway.offsets); assertEquals(40,model.state.value.rows.size) }
                instrumentation.runOnMainSync {
                    val popup=controller.javaClass.getDeclaredField("popup").apply { isAccessible=true }.get(controller) as android.widget.PopupWindow
                    popup.contentView.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.spotifyPlaylistRows).scrollToPosition(0)
                }
                instrumentation.waitForIdleSync()
                androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withText("Playlist 0 · Un nombre muy largo para comprobar la lectura y el ajuste"))
                    .perform(androidx.test.espresso.action.ViewActions.click())
                instrumentation.waitForIdleSync()
                instrumentation.runOnMainSync { assertEquals(1,gateway.plays); assertFalse(model.state.value.visible); access.performClick() }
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
