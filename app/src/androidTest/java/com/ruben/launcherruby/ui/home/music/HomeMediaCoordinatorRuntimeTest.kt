package com.ruben.launcherruby.ui.home.music

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import android.view.ContextThemeWrapper
import android.view.MotionEvent
import android.view.View
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.lifecycleScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.features.music.MusicManager
import com.ruben.launcherruby.features.music.policy.PlaybackStatus
import com.ruben.launcherruby.ui.activities.HomeActivity
import com.ruben.launcherruby.ui.home.HomePrefsCache
import com.ruben.launcherruby.ui.views.AnimatedGradientView
import com.ruben.launcherruby.ui.views.MiniEqualizerView
import com.ruben.launcherruby.ui.views.PillProgressView
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HomeMediaCoordinatorRuntimeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test fun directDetachReleasesInitializedVinylDrawablesAndBoundViews() = instrumentation.runOnMainSync {
        val context = ContextThemeWrapper(instrumentation.targetContext, R.style.Theme_LauncherRuby)
        val home = HomeActivity()
        val views = home.views
        val bitmap = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        val album = ImageView(context).apply { setImageBitmap(bitmap) }
        val backdrop = ImageView(context).apply { setImageBitmap(bitmap) }
        val icon = ImageView(context).apply { setImageBitmap(bitmap) }
        val dock = ImageView(context).apply { setImageBitmap(bitmap) }
        val equalizer = MiniEqualizerView(context).apply { setAnimationBudget(33L) }
        val background = AnimatedGradientView(context)
        views.imgAlbum = album
        views.musicAlbumBackdrop = backdrop
        views.imgAppActual = icon
        views.btnMusic = dock
        views.albumCard = AlbumArtCardView(context)
        views.btnPlayPause = View(context).apply { setOnClickListener {} }
        views.txtSongName = TextView(context)
        views.txtArtistAndAlbum = TextView(context)
        views.btnSelectorMusica = equalizer
        views.musicAnimatedBackground = background
        setField(home, "prefsCache\$delegate", lazyOf(HomePrefsCache(
            ProfilePrefsManager(context), context.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
        )))
        val media = HomeMediaCoordinator().apply { attach(home); bindViews() }
        val vinyl = media.vinylController // Constructed, never resumed: teardown must still resolve its card.
        val controls = media.musicUiController
        try {
            media.detach()
            assertTrue(field(vinyl, "destroyed") as Boolean)
            assertNull(album.drawable)
            assertNull(backdrop.drawable)
            assertNull(icon.drawable)
            assertNull(dock.drawable)
            assertNull(field(equalizer, "frameIntervalMs"))
            assertFalse(field(equalizer, "frameScheduled") as Boolean)
            assertFalse(field(background, "animadorDeseado") as Boolean)
            assertNull(field(media, "activity"))
            assertNull(field(media, "viewRefs"))
            assertNull(field(media, "vinylControllerRef"))
            listOf("imgAlbum", "musicAlbumBackdrop", "imgAppActual", "albumCard", "musicWidget",
                "txtSongName", "txtArtistAndAlbum", "btnPlayPause", "btnSelectorMusica",
                "musicAnimatedBackground").forEach { assertNull(it, field(views, it)) }
            listOf("btnPlayPause", "albumCard", "btnSelectorMusica", "musicProgress", "controlsLayout")
                .forEach { assertNull(it, field(controls, it)) }
            media.detach()
        } finally {
            media.detach()
            home.lifecycleScope.cancel()
            bitmap.recycle()
        }
    }

    @Test fun directDetachRemovesSeekListenersAndJobsWithoutReleasingPlayback() = instrumentation.runOnMainSync {
        val context = instrumentation.targetContext
        val manager = MusicManager(context, ProfilePrefsManager(context))
        val owner = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry(this).apply { currentState = Lifecycle.State.RESUMED }
        }
        val home = HomeActivity()
        val views = home.views
        val target = View(context).apply { layout(0, 0, 1000, 40) }
        val ring = PillProgressView(context)
        views.musicProgressTouch = target
        views.musicProgress = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal)
        views.musicProgressRing = ring
        val state = MusicManager.MusicState(
            duracion = 60_000L, posicion = 1000L, soportaSeek = true,
            playbackStatus = PlaybackStatus.PLAYING, playbackSpeed = 1f,
            positionUpdatedAtMs = SystemClock.elapsedRealtime()
        )
        var stateReads = 0
        val progress = HomeMusicProgressController(
            views, owner.lifecycleScope, { "line" }, { stateReads++; state },
            { state.positionUpdatedAtMs }, { false }, manager::seekTo
        )
        val media = HomeMediaCoordinator().apply { attach(home) }
        setField(media, "musicProgressControllerRef", progress)
        val generation = field(manager, "lifecycleGeneration") as AtomicLong
        val before = generation.get()
        val managerScope = field(manager, "scope") as CoroutineScope
        try {
            progress.configurarSeekProgreso()
            progress.actualizarProgreso(state)
            assertTrue(ViewCompat.hasAccessibilityDelegate(target))
            assertTrue(ViewCompat.hasAccessibilityDelegate(ring))
            val job = field(progress, "progressJob") as Job
            assertTrue(touch(target))
            assertTrue(field(progress, "progressSeekingByUser") as Boolean)

            media.detach()
            assertTrue(job.isCancelled)
            assertNull(field(progress, "progressJob"))
            assertNull(field(progress, "gestureView"))
            assertFalse(field(progress, "progressSeekingByUser") as Boolean)
            assertFalse(ViewCompat.hasAccessibilityDelegate(target))
            assertFalse(ViewCompat.hasAccessibilityDelegate(ring))
            target.isClickable = false
            val readsAfterDetach = stateReads
            assertFalse(touch(target))
            assertEquals(readsAfterDetach, stateReads)
            assertTrue(owner.lifecycleScope.isActive)
            assertTrue(managerScope.isActive)
            assertEquals(before, generation.get())
            assertNull(views.musicProgressTouch)
            assertNull(views.musicProgressRing)
        } finally {
            media.detach()
            owner.lifecycleScope.cancel()
            home.lifecycleScope.cancel()
            manager.liberar() // This fixture owns its manager; the UI coordinator must not release it.
        }
    }

    private fun touch(view: View): Boolean {
        val now = SystemClock.uptimeMillis()
        val event = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, 500f, 20f, 0)
        return try { view.dispatchTouchEvent(event) } finally { event.recycle() }
    }

    private fun field(target: Any, name: String): Any? =
        target.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(target)

    private fun setField(target: Any, name: String, value: Any) =
        target.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(target, value)
}
