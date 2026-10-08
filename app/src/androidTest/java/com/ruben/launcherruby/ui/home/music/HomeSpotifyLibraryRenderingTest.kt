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
        override suspend fun playlists(accessToken:String,offset:Int):SpotifyPlaylistPage {
            reads++; return SpotifyPlaylistPage(offset,7,(offset until 7).map {
                if(it==1) null else SpotifyPlaylist(it.toString().padStart(22,'0'),"Playlist $it · Un nombre muy largo para comprobar la lectura y el ajuste")
            },false)
        }
        override suspend fun playback(accessToken:String):SpotifyPlaybackContext { reads++; return SpotifyPlaybackContext(true,true,"1111111111111111111111") }
        override suspend fun playlistName(accessToken:String,playlistId:String):String { reads++; return "Mi playlist actual" }
        override suspend fun play(accessToken:String,playlistId:String) { plays++ }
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
            for(theme in listOf("Light","Dark")) {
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
                    .check(androidx.test.espresso.assertion.ViewAssertions.matches(androidx.test.espresso.matcher.ViewMatchers.withText("Playlist actual: Mi playlist actual")))
                instrumentation.runOnMainSync {
                    assertEquals(1,providers); assertEquals(3,gateway.reads); assertEquals(5,model.state.value.rows.size)
                    val popupField=controller.javaClass.getDeclaredField("popup").apply { isAccessible=true }
                    val popup=popupField.get(controller) as android.widget.PopupWindow
                    val content=popup.contentView; val contentPos=IntArray(2); val anchorPos=IntArray(2)
                    content.getLocationOnScreen(contentPos); access.getLocationOnScreen(anchorPos)
                    if(card) assertTrue("Card opens left",contentPos[0]+content.width<=anchorPos[0])
                    else assertTrue("Classic opens below",contentPos[1]>=anchorPos[1]+access.height)
                }
                androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withId(R.id.spotifyPlaylistNext))
                    .perform(androidx.test.espresso.action.ViewActions.click())
                instrumentation.waitForIdleSync()
                instrumentation.runOnMainSync { assertEquals(2,model.state.value.rows.size); assertEquals(3,gateway.reads) }
                androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withId(R.id.spotifyPlaylistPrevious))
                    .perform(androidx.test.espresso.action.ViewActions.click())
                instrumentation.waitForIdleSync()
                android.os.ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(
                    "screencap -p /sdcard/Download/BL-spotify-playlists-${if(card)"card" else "classic"}-$theme.png")).use { it.readBytes() }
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
