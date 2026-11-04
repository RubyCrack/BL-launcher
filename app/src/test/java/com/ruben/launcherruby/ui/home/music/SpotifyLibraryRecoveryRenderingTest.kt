package com.ruben.launcherruby.ui.home.music

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.SystemClock
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.PopupWindow
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.recyclerview.widget.RecyclerView
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.safety.DrivingActionSignals
import com.ruben.launcherruby.features.spotify.auth.SpotifyFailure
import com.ruben.launcherruby.features.spotify.auth.SpotifyRequestException
import com.ruben.launcherruby.features.spotify.data.SpotifyLibraryRepository
import com.ruben.launcherruby.features.spotify.data.SpotifyLibraryRepositoryTest
import com.ruben.launcherruby.ui.home.HomeViews
import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.TestScope
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28], application=Application::class, qualifiers="w1024dp-h600dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(ExperimentalCoroutinesApi::class)
class SpotifyLibraryRecoveryRenderingTest {
    @Test fun offlineRefreshKeepsRowsAndManualOpenClosesWithoutPlaybackCommands() = runTest {
        checkRecovery(1024,600,SpotifyPopupDirection.LEFT)
    }

    @Test @Config(qualifiers="w800dp-h480dp-mdpi")
    fun compactClassicKeepsQueueContextAndRecoveryActionsReadable() = runTest {
        checkRecovery(800,480,SpotifyPopupDirection.BELOW)
    }

    private suspend fun TestScope.checkRecovery(width: Int,height: Int,direction: SpotifyPopupDirection) {
        for(theme in listOf("Light", "Dark")) {
            val host=Robolectric.buildActivity(ComponentActivity::class.java)
            host.get().setTheme(R.style.Theme_LauncherRuby)
            val activity=host.setup().get()
            val root=FrameLayout(activity)
            val access=ImageButton(activity)
            root.addView(access,FrameLayout.LayoutParams(48,48).apply { leftMargin=width-124; topMargin=102 })
            activity.setContentView(root)
            root.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(height,View.MeasureSpec.EXACTLY))
            root.layout(0,0,width,height)
            val gateway=SpotifyLibraryRepositoryTest.Gateway()
            val accounts=SpotifyLibraryRepositoryTest().accounts()
            val model=HomeSpotifyLibraryModel(this,SpotifyLibraryRepository(accounts,gateway),accounts)
            val launches=mutableListOf<String>()
            val controller=HomeSpotifyLibraryController(activity,this,HomeViews().apply { btnSpotifyPlaylists=access },
                {"PAPA"},direction,{model},{theme},openApp={ launches+=it; true },artwork={ _,_,_ -> null })
            fun popup(): PopupWindow? = controller.javaClass.getDeclaredField("popup").apply { isAccessible=true }.get(controller) as PopupWindow?
            try {
                controller.bind(); controller.onEnvironmentChanged("PAPA","com.spotify.music")
                DrivingActionSignals.updateVehicle(0,SystemClock.elapsedRealtime())
                DrivingActionSignals.updateGps(0,SystemClock.elapsedRealtime())
                access.performClick(); runCurrent()
                val window=requireNotNull(popup())
                val content=window.contentView
                val refresh=content.findViewById<TextView>(R.id.spotifyPlaylistRefresh)
                val open=content.findViewById<View>(R.id.spotifyOpenApp)
                assertEquals(View.GONE,open.visibility)
                content.findViewById<View>(R.id.spotifyQueueTab).performClick(); runCurrent()
                val queueWindow=requireNotNull(popup())
                val queueContent=queueWindow.contentView
                queueContent.measure(View.MeasureSpec.makeMeasureSpec(queueWindow.width,View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(queueWindow.height,View.MeasureSpec.EXACTLY))
                queueContent.layout(0,0,queueWindow.width,queueWindow.height)
                val context=queueContent.findViewById<TextView>(R.id.spotifyPlaylistContext)
                assertTrue("Clipped current title",context.height>=context.lineHeight)
                assertTrue(queueContent.findViewById<RecyclerView>(R.id.spotifyPlaylistRows).height>=64)
                queueContent.findViewById<View>(R.id.spotifyLibraryTab).performClick(); runCurrent()
                gateway.failure=SpotifyRequestException(SpotifyFailure.NETWORK)
                refresh.performClick(); runCurrent()
                assertEquals(View.VISIBLE,open.visibility)
                assertEquals(activity.getString(R.string.spotify_resume_library),refresh.text.toString())
                val rows=content.findViewById<RecyclerView>(R.id.spotifyPlaylistRows)
                assertEquals(20,rows.adapter!!.itemCount)
                content.measure(View.MeasureSpec.makeMeasureSpec(window.width,View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(window.height,View.MeasureSpec.EXACTLY))
                content.layout(0,0,window.width,window.height)
                assertTrue(refresh.height>=60); assertTrue(open.height>=60)
                assertTrue(rows.height>=64)
                val first=rows.findViewHolderForAdapterPosition(0)!!.itemView
                assertEquals(64,first.height)
                val status=content.findViewById<TextView>(R.id.spotifyPlaylistStatus)
                assertTrue(status.height>=status.lineHeight*2)
                val image=Bitmap.createBitmap(content.width,content.height,Bitmap.Config.ARGB_8888)
                try {
                    content.draw(Canvas(image))
                    val file=File("build/reports/spotify-hmi/recovery-$width-$theme.png")
                    requireNotNull(file.parentFile).mkdirs()
                    file.outputStream().use { assertTrue(image.compress(Bitmap.CompressFormat.PNG,100,it)) }
                } finally { image.recycle() }
                refresh.performClick(); runCurrent()
                assertEquals(listOf(0,0,0),gateway.offsets)
                open.performClick(); runCurrent()
                assertEquals(listOf("com.spotify.music"),launches)
                assertNull(popup()); assertFalse(model.state.value.visible)
                assertEquals(0,gateway.plays); assertEquals(0,gateway.skips); assertTrue(gateway.trackPlays.isEmpty())
            } finally { controller.destroy(); host.pause().stop().destroy() }
        }
    }
}
