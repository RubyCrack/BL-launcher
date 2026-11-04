package com.ruben.launcherruby.ui.home.music

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.core.graphics.ColorUtils
import org.robolectric.RuntimeEnvironment
import com.ruben.launcherruby.core.theme.ThemeManager
import com.ruben.launcherruby.features.spotify.data.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, qualifiers = "w1024dp-h600dp-mdpi")
@OptIn(ExperimentalCoroutinesApi::class)
class SpotifyBrowserArtworkTest {
    private val parent get() = FrameLayout(RuntimeEnvironment.getApplication())

    @Test fun playlistRowUsesSmallRoundedArtworkAndCurrentBadge() = runTest {
        val requests = mutableListOf<Int>()
        val adapter = SpotifyPlaylistAdapter(parent.context, Color.WHITE, ThemeManager.getThemeColors("Dark"), this,
            { _, size -> requests += size; null }, {})
        adapter.update(listOf(SpotifyPlaylist("id", "A long playlist name", "https://i.scdn.co/art")), "id", true)
        val holder = adapter.onCreateViewHolder(parent, 0)
        adapter.onBindViewHolder(holder, 0); runCurrent()
        assertRow(holder.itemView, holder.ui.spotifyAlbumArt)
        assertEquals(listOf(48), requests)
        assertEquals(View.VISIBLE, holder.ui.spotifyFolderCurrent.visibility)
        assertTrue(holder.itemView.isSelected)
        adapter.clear()
    }

    @Test fun trackRebindAndClearCancelArtworkAndRejectLateResults() = runTest {
        val pending = mutableListOf<CompletableDeferred<Bitmap?>>()
        val sizes = mutableListOf<Int>()
        val adapter = SpotifyTrackAdapter(Color.WHITE, Color.BLACK, this, { _, size ->
            sizes += size
            val result = CompletableDeferred<Bitmap?>(); pending += result
            withContext(NonCancellable) { result.await() }
        }, Color.BLACK) {}
        adapter.update(listOf(SpotifyTrackItem("first", "First", "Artist", 1000, imageUrl="https://i.scdn.co/first")), "first", true)
        val holder = adapter.onCreateViewHolder(parent, 0)
        adapter.onBindViewHolder(holder, 0); runCurrent()
        val firstJob = holder.job!!
        assertRow(holder.itemView, holder.ui.spotifyTrackArt)
        assertTrue(ColorUtils.calculateContrast(holder.ui.spotifyTrackNumber.currentTextColor, Color.rgb(20,20,20)) >= 4.5)
        adapter.update(listOf(SpotifyTrackItem("second", "Second", "Artist", 1000, imageUrl="https://i.scdn.co/second")), null, true)
        adapter.onBindViewHolder(holder, 0); runCurrent()
        assertTrue(firstJob.isCancelled)
        val secondJob = holder.job!!
        adapter.clear()
        assertTrue(secondJob.isCancelled)
        pending.forEach { it.complete(Bitmap.createBitmap(1,1,Bitmap.Config.ARGB_8888)) }; runCurrent()
        assertNull(holder.ui.spotifyTrackArt.drawable)
        assertEquals(listOf(48,48), sizes)
    }

    @Test fun queueRecycleCancelsPendingArtworkAndRejectsLateResult() = runTest {
        val pending = CompletableDeferred<Bitmap?>()
        val adapter = SpotifyQueueAdapter(Color.WHITE, Color.BLACK, this, { _, _ -> withContext(NonCancellable) { pending.await() } })
        adapter.update(listOf(SpotifyQueueItem("Song", "Artist", "https://i.scdn.co/art")))
        val holder = adapter.onCreateViewHolder(parent, 0)
        adapter.onBindViewHolder(holder, 0); runCurrent()
        assertRow(holder.itemView, holder.ui.spotifyQueueArt)
        val job = holder.job!!
        adapter.onViewRecycled(holder)
        assertTrue(job.isCancelled)
        pending.complete(Bitmap.createBitmap(1,1,Bitmap.Config.ARGB_8888)); runCurrent()
        assertNull(holder.ui.spotifyQueueArt.drawable)
        adapter.clear()
    }

    private fun assertRow(row: View, artwork: ImageView) {
        row.measure(View.MeasureSpec.makeMeasureSpec(440, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(64, View.MeasureSpec.EXACTLY))
        row.layout(0,0,440,64)
        assertEquals(64, row.height)
        assertEquals(48, artwork.width); assertEquals(48, artwork.height)
        assertTrue(artwork.clipToOutline)
        assertEquals(8f, (artwork.background as GradientDrawable).cornerRadius, .001f)
    }
}
