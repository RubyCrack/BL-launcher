package com.ruben.launcherruby.ui.home.music

import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.widget.ProgressBar
import android.widget.TextView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.lifecycleScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.features.music.MusicManager
import com.ruben.launcherruby.features.music.policy.PlaybackStatus
import com.ruben.launcherruby.ui.home.HomeViews
import com.ruben.launcherruby.ui.views.HorizontalFillProgressView
import com.ruben.launcherruby.ui.views.PillProgressView
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HomeMusicProgressRuntimeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private lateinit var owner: TestOwner
    private lateinit var manager: MusicManager
    private lateinit var controller: HomeMusicProgressController
    private lateinit var views: HomeViews
    private var current = MusicManager.MusicState()
    private var gone = false
    private var style = "line"
    private var timestamp = 0L

    @Before fun setUp() = onMain {
        val context = instrumentation.targetContext
        owner = TestOwner()
        manager = MusicManager(context, ProfilePrefsManager(context))
        views = HomeViews().apply {
            musicProgress = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal)
            musicProgressBlock = HorizontalFillProgressView(context)
            musicProgressRing = PillProgressView(context)
            musicProgressTouch = View(context).apply { layout(0, 0, 1000, 100) }
            txtTimeCurrent = TextView(context)
            txtTimeTotal = TextView(context)
        }
        controller = HomeMusicProgressController(views, owner.lifecycleScope, manager,
            { style }, { current }, { timestamp }, { gone })
    }

    @After fun tearDown() = onMain {
        controller.detener()
        owner.lifecycleScope.cancel()
        manager.liberar()
    }

    @Test fun callbacksReuseJobWhilePauseAndStopCancelItAndResumeCreatesOne() = onMain {
        publish(track())
        val first = job()!!
        repeat(30) { publish(current.copy(posicion = 1000L + it, positionUpdatedAtMs = SystemClock.elapsedRealtime())) }
        assertSame(first, job())
        assertTrue(first.isActive)
        publish(current.copy(playbackStatus = PlaybackStatus.PAUSED))
        assertFalse(first.isActive)
        assertNull(job())
        publish(current.copy(playbackStatus = PlaybackStatus.PLAYING))
        assertNotSame(first, job())
        val resumed = job()!!
        controller.detener()
        assertFalse(resumed.isActive)
        assertNull(job())
        publish(track(duration = 120_000L))
        assertEquals(120_000, views.musicProgress!!.max)
        assertEquals("2:00", views.txtTimeTotal!!.text.toString())
    }

    @Test fun radioAndUnknownDurationNeverCreateProgressLoop() = onMain {
        publish(track())
        val first = job()!!
        publish(track(duration = 0L).copy(esRadio = true))
        assertFalse(first.isActive)
        assertNull(job())
        assertEquals("", views.txtTimeCurrent!!.text.toString())
        repeat(30) { publish(current.copy(titulo = "Emisora $it")) }
        assertNull(job())
        publish(track(duration = 60_000L).copy(esRadio = true))
        assertNull(job())
        publish(track(duration = 0L))
        assertNull(job())
    }

    @Test fun tickReadsLatestStateAndDoesNotPublishAfterHostIsGone() {
        onMain {
            publish(track())
            publish(track().copy(posicion = 20_000L))
        }
        SystemClock.sleep(1150L)
        var progress = 0
        onMain {
            assertTrue(views.musicProgress!!.progress >= 21_000)
            progress = views.musicProgress!!.progress
            gone = true
        }
        SystemClock.sleep(1150L)
        onMain {
            assertEquals(progress, views.musicProgress!!.progress)
            assertFalse(job()!!.isActive)
        }
    }

    @Test fun seekPreviewSurvivesIncomingStateAndCancelRestoresLatestTimeline() = onMain {
        publish(track())
        controller.configurarSeekProgreso()
        val first = job()
        touch(MotionEvent.ACTION_DOWN, 500f)
        assertEquals(30_000, views.musicProgress!!.progress)
        publish(track().copy(posicion = 10_000L))
        assertEquals(30_000, views.musicProgress!!.progress)
        assertSame(first, job())
        touch(MotionEvent.ACTION_CANCEL, 500f)
        assertTrue(views.musicProgress!!.progress in 10_000..10_100)
        assertSame(first, job())
    }

    @Test fun onlySelectedSurfaceChangesAndSwitchingStyleUsesLatestDurationAndPosition() = onMain {
        views.musicProgressBlock!!.max = 999
        views.musicProgressBlock!!.progress = 55
        views.musicProgressRing!!.max = 999
        views.musicProgressRing!!.progress = 55
        publish(track().copy(playbackStatus = PlaybackStatus.PAUSED))
        assertEquals(999, views.musicProgressBlock!!.max)
        assertEquals(55, views.musicProgressBlock!!.progress)
        assertEquals(999, views.musicProgressRing!!.max)
        assertEquals(55, views.musicProgressRing!!.progress)
        style = "block"
        publish(track(120_000L).copy(posicion = 20_000L, playbackStatus = PlaybackStatus.PAUSED))
        assertEquals(120_000, views.musicProgressBlock!!.max)
        assertEquals(20_000, views.musicProgressBlock!!.progress)
        assertEquals(60_000, views.musicProgress!!.max)
        assertEquals(1000, views.musicProgress!!.progress)
        assertEquals(999, views.musicProgressRing!!.max)
        style = "ring"
        publish(current)
        assertEquals(120_000, views.musicProgressRing!!.max)
        assertEquals(20_000, views.musicProgressRing!!.progress)
        style = "line"
        publish(current)
        assertEquals(120_000, views.musicProgress!!.max)
        assertEquals(20_000, views.musicProgress!!.progress)
    }

    @Test fun blockSeekPreviewDoesNotWriteHiddenLineOrRing() = onMain {
        style = "block"
        publish(track())
        controller.configurarSeekProgreso()
        val line = views.musicProgress!!.progress
        val ring = views.musicProgressRing!!.progress
        touch(MotionEvent.ACTION_DOWN, 500f)
        assertEquals(30_000, views.musicProgressBlock!!.progress)
        assertEquals(line, views.musicProgress!!.progress)
        assertEquals(ring, views.musicProgressRing!!.progress)
        touch(MotionEvent.ACTION_CANCEL, 500f)
        assertTrue(views.musicProgressBlock!!.progress in 1000..1100)
    }

    private fun touch(action: Int, x: Float) {
        val time = SystemClock.uptimeMillis()
        MotionEvent.obtain(time, time, action, x, 50f, 0).also {
            views.musicProgressTouch!!.dispatchTouchEvent(it)
            it.recycle()
        }
    }

    private fun publish(state: MusicManager.MusicState) {
        current = state
        timestamp = SystemClock.elapsedRealtime()
        controller.actualizarProgreso(state)
    }

    private fun track(duration: Long = 60_000L) = MusicManager.MusicState(
        duracion = duration, posicion = 1000L, playbackStatus = PlaybackStatus.PLAYING,
        playbackSpeed = 1f, positionUpdatedAtMs = SystemClock.elapsedRealtime(), soportaSeek = true
    )

    private fun job(): Job? = HomeMusicProgressController::class.java.getDeclaredField("progressJob")
        .apply { isAccessible = true }.get(controller) as Job?

    private fun onMain(block: () -> Unit) = instrumentation.runOnMainSync(block)

    private class TestOwner : LifecycleOwner {
        override val lifecycle = LifecycleRegistry(this).apply { currentState = Lifecycle.State.RESUMED }
    }
}
