package com.ruben.launcherruby.ui.home.music

import android.os.SystemClock
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.support.v4.media.session.MediaControllerCompat
import android.support.v4.media.session.MediaSessionCompat
import android.view.MotionEvent
import android.view.View
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.FrameLayout
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.lifecycleScope
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.features.music.MusicManager
import com.ruben.launcherruby.features.music.MusicTransportController
import com.ruben.launcherruby.features.music.policy.PlaybackStatus
import com.ruben.launcherruby.features.music.policy.PendingSeekTracker
import com.ruben.launcherruby.ui.home.HomeViews
import com.ruben.launcherruby.ui.views.HorizontalFillProgressView
import com.ruben.launcherruby.ui.views.PillProgressView
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HomeMusicProgressRuntimeTest {
    @Test fun newTrackClearsPendingSeekAndBoundsDisplay() = onMain {
        publish(track(duration = 300_000L).copy(titulo = "A"))
        val pending = controller.javaClass.getDeclaredField("pendingSeek").apply { isAccessible = true }
            .get(controller) as PendingSeekTracker
        pending.start(200_000L, SystemClock.elapsedRealtime())
        publish(current)
        assertEquals("3:20", views.txtTimeCurrent!!.text.toString())
        publish(track(duration = 30_000L).copy(titulo = "B", posicion = 0L, playbackStatus = PlaybackStatus.PAUSED))
        assertEquals("0:00", views.txtTimeCurrent!!.text.toString())
        assertNull(pending.displayOverride(0L, SystemClock.elapsedRealtime()))
    }

    @Test fun contextChangeDuringDragCancelsDispatchAndIntercept() = onMain {
        controller.configurarSeekProgreso()
        val backend = SeekRecorder()
        manager.javaClass.getDeclaredField("transportController").apply { isAccessible = true }
            .set(manager, MusicTransportController(backend, 600L) { 1_000L })
        @Suppress("UNCHECKED_CAST")
        val sink = manager.javaClass.getDeclaredField("_state").apply { isAccessible = true }
            .get(manager) as MutableStateFlow<MusicManager.MusicState>
        for (replacement in listOf(track().copy(titulo = "B"), track().copy(playbackContextRevision = 1L),
            track().copy(soportaSeek = false), track().copy(esRadio = true))) {
            publish(track())
            sink.value = current
            touch(MotionEvent.ACTION_DOWN, 800f)
            assertTrue(touchParent.blocked)
            publish(replacement)
            sink.value = current
            assertFalse(touchParent.blocked)
            touch(MotionEvent.ACTION_UP, 800f)
            val seeking = controller.javaClass.getDeclaredField("progressSeekingByUser")
                .apply { isAccessible = true }.getBoolean(controller)
            assertFalse(seeking)
            val pending = controller.javaClass.getDeclaredField("pendingSeek").apply { isAccessible = true }
                .get(controller) as PendingSeekTracker
            assertNull(pending.displayOverride(0L, SystemClock.elapsedRealtime()))
            assertTrue(backend.positions.isEmpty())
        }
    }

    @Test fun accessibleSeekDoesNotCarryPendingTargetIntoNextTrack() = runBlocking(Dispatchers.Main.immediate) {
        val context = instrumentation.targetContext
        val session = MediaSession(context, "accessible-seek-identity")
        try {
            fun metadata(id: String) = MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_MEDIA_ID, id)
                .putString(MediaMetadata.METADATA_KEY_TITLE, id)
                .putLong(MediaMetadata.METADATA_KEY_DURATION, 300_000L).build()
            session.setMetadata(metadata("A"))
            // Keep time fixed: this verifies seek ownership across tracks, not clock progression.
            session.setPlaybackState(PlaybackState.Builder().setActions(PlaybackState.ACTION_SEEK_TO)
                .setState(PlaybackState.STATE_PAUSED, 0L, 0f).build())
            val connection = (manager.javaClass.getDeclaredField("sessionConnectionController\$delegate")
                .apply { isAccessible = true }.get(manager) as Lazy<*>).value!!
            val nativeController = MediaController(context, session.sessionToken)
            val compatController = MediaControllerCompat(context, MediaSessionCompat.Token.fromToken(session.sessionToken))
            connection.javaClass.getDeclaredField("activeController").apply { isAccessible = true }
                .set(connection, nativeController)
            connection.javaClass.getDeclaredField("compatController").apply { isAccessible = true }
                .set(connection, compatController)
            @Suppress("UNCHECKED_CAST")
            (connection.javaClass.getDeclaredField("warmedTokens").apply { isAccessible = true }
                .get(connection) as MutableSet<android.media.session.MediaSession.Token>).add(session.sessionToken)
            val snapshot = com.ruben.launcherruby.features.music.session.MusicSessionSnapshot.read(nativeController, compatController)
            connection.javaClass.getDeclaredField("snapshot").apply { isAccessible = true }.set(connection, snapshot)
            val backend = SeekRecorder()
            manager.javaClass.getDeclaredField("transportController").apply { isAccessible = true }
                .set(manager, MusicTransportController(backend, 600L) { 1_000L })
            val update = manager.javaClass.getDeclaredMethod("publicarEstado", Long::class.javaPrimitiveType)
                .apply { isAccessible = true }
            update.invoke(manager, 0L)
            publish(manager.state.value)
            controller.configurarSeekProgreso()
            backend.acceptSeek = false
            val pending = controller.javaClass.getDeclaredField("pendingSeek").apply { isAccessible = true }
                .get(controller) as PendingSeekTracker
            assertTrue(ViewCompat.performAccessibilityAction(views.musicProgressTouch!!,
                AccessibilityNodeInfoCompat.ACTION_SCROLL_FORWARD, null))
            seekJob()?.join()
            assertEquals(listOf(15_000L), backend.positions)
            assertNull(pending.displayOverride(0L, SystemClock.elapsedRealtime()))
            assertEquals("0:00", views.txtTimeCurrent!!.text.toString())
            backend.positions.clear()
            backend.acceptSeek = true
            assertTrue(ViewCompat.performAccessibilityAction(views.musicProgressTouch!!,
                AccessibilityNodeInfoCompat.ACTION_SCROLL_FORWARD, null))
            seekJob()?.join()
            assertEquals(listOf(15_000L), backend.positions)
            assertEquals(15_000L, pending.displayOverride(0L, SystemClock.elapsedRealtime()))
            session.setMetadata(metadata("B"))
            snapshot.metadata = metadata("B")
            update.invoke(manager, 0L)
            publish(manager.state.value)
            assertNull(pending.displayOverride(0L, SystemClock.elapsedRealtime()))
        } finally { session.release() }
    }
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private lateinit var owner: TestOwner
    private lateinit var manager: MusicManager
    private lateinit var controller: HomeMusicProgressController
    private lateinit var views: HomeViews
    private var current = MusicManager.MusicState()
    private var gone = false
    private var style = "line"
    private var timestamp = 0L
    private lateinit var touchParent: InterceptParent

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
        touchParent = InterceptParent(context).apply { addView(views.musicProgressTouch) }
        controller = HomeMusicProgressController(views, owner.lifecycleScope,
            { style }, { current }, { timestamp }, { gone }, manager::seekTo)
    }

    @After fun tearDown() = onMain {
        controller.detener()
        owner.lifecycleScope.cancel()
        manager.liberar()
    }

    @Test fun hiddenProgressStopsAndRestoresLatestPositionWhenShown() = onMain {
        val widget = View(instrumentation.targetContext)
        views.musicBackdropHost = widget
        publish(track())
        val first = job()!!
        val beforeHiding = views.musicProgress!!.progress
        widget.visibility = View.GONE
        publish(current.copy(posicion = 18_000L))
        assertTrue(first.isCancelled)
        assertNull(job())
        assertEquals(beforeHiding, views.musicProgress!!.progress)

        widget.visibility = View.VISIBLE
        publish(current.copy(playbackStatus = PlaybackStatus.PAUSED))
        assertEquals(18_000, views.musicProgress!!.progress)
        assertEquals("0:18", views.txtTimeCurrent!!.text)
    }

    @Test fun hiddenTrackChangeAndSeekLossClearPendingSeekState() = onMain {
        val widget = View(instrumentation.targetContext)
        views.musicBackdropHost = widget
        controller.configurarSeekProgreso()
        val first = track().copy(playbackStatus = PlaybackStatus.PAUSED, soportaSeek = true, posicion = 5_000L)
        publish(first)
        assertTrue(views.musicProgressTouch!!.isEnabled)
        val pendingField = HomeMusicProgressController::class.java.getDeclaredField("pendingSeek").apply { isAccessible = true }
        val tracker = pendingField.get(controller) as PendingSeekTracker
        tracker.start(40_000L, SystemClock.elapsedRealtime())
        publish(first)
        assertEquals(40_000, views.musicProgress!!.progress)

        widget.visibility = View.GONE
        // Track B while still seekable must clear pendingSeek from Track A.
        publish(first.copy(titulo = "Track B", posicion = 22_000L, soportaSeek = true))
        assertNull(tracker.displayOverride(22_000L, SystemClock.elapsedRealtime()))

        // Losing seek while hidden must disable touch targets immediately.
        publish(first.copy(titulo = "Track C", posicion = 25_000L, soportaSeek = false))
        assertFalse(views.musicProgressTouch!!.isEnabled)
        assertFalse(views.musicProgressTouch!!.isClickable)
        widget.visibility = View.VISIBLE
        publish(current)
        assertEquals(25_000, views.musicProgress!!.progress)
        assertEquals("0:25", views.txtTimeCurrent!!.text)
    }

    @Test fun ringTapsFollowThePaintedPerimeter() = onMain {
        style = "ring"
        val ring = views.musicProgressRing!!
        val density = ring.resources.displayMetrics.density
        val width = (260f * density).toInt()
        val height = (72f * density).toInt()
        ring.layout(0, 0, width, height)
        val strokeHalf = (10f * density) / 2f
        val bounds = android.graphics.RectF(strokeHalf, strokeHalf, width - strokeHalf, height - strokeHalf)
        val path = android.graphics.Path().apply {
            addRoundRect(bounds, bounds.height() / 2f, bounds.height() / 2f, android.graphics.Path.Direction.CW)
        }
        val measure = android.graphics.PathMeasure(path, true)
        val pos = FloatArray(2)
        val expectedFractions = listOf(0f, 0.25f, 0.5f, 0.75f)
        val seeks = mutableListOf<Long>()
        val ringController = HomeMusicProgressController(views, owner.lifecycleScope,
            { style }, { current }, { timestamp }, { gone }, { position, _ -> seeks += position; true })
        current = track().copy(playbackStatus = PlaybackStatus.PAUSED, soportaSeek = true)
        ringController.configurarSeekProgreso()
        ringController.actualizarProgreso(current)
        try {
            for (fraction in expectedFractions) {
                measure.getPosTan(measure.length * fraction, pos, null)
                if (fraction == 0.25f) {
                    assertTrue("Orientation probe fraction=0.25 pos=(${pos[0]},${pos[1]}) mid=${height / 2f}",
                        pos[1] < height / 2f)
                }
                for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                    val now = SystemClock.uptimeMillis()
                    val event = MotionEvent.obtain(now, now, action, pos[0], pos[1], 0)
                    try { assertTrue("Tap missed at fraction=$fraction (${pos[0]},${pos[1]})", ring.dispatchTouchEvent(event)) } finally { event.recycle() }
                }
            }
            assertEquals(expectedFractions.size, seeks.size)
            for ((index, fraction) in expectedFractions.withIndex()) {
                assertEquals("Fraction mismatch at $fraction",
                    (current.duracion * fraction).toDouble(), seeks[index].toDouble(), 150.0)
            }
        } finally { ringController.detach() }
    }

    @Test fun performanceWithoutTimelineNeverStartsProgress() = onMain {
        views.clearMusicViews()
        publish(track())
        assertNull(job())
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

    private fun seekJob(): Job? = HomeMusicProgressController::class.java.getDeclaredField("seekJob")
        .apply { isAccessible = true }.get(controller) as Job?

    private fun onMain(block: () -> Unit) = instrumentation.runOnMainSync(block)

    private class TestOwner : LifecycleOwner {
        override val lifecycle = LifecycleRegistry(this).apply { currentState = Lifecycle.State.RESUMED }
    }

    private class InterceptParent(context: Context) : FrameLayout(context) {
        var blocked = false
        override fun requestDisallowInterceptTouchEvent(disallowIntercept: Boolean) {
            blocked = disallowIntercept
            super.requestDisallowInterceptTouchEvent(disallowIntercept)
        }
    }

    private class SeekRecorder : MusicTransportController.Backend {
        val positions = mutableListOf<Long>()
        var acceptSeek = true
        override val shuffleMode: Int? = null
        override val repeatMode: Int? = null
        override fun togglePlayPause(targetPlaying: () -> Boolean) = false
        override fun skipToNext() {}
        override fun skipToPrevious() {}
        override fun setShuffleMode(mode: Int) {}
        override fun setRepeatMode(mode: Int) {}
        override fun seekCommand(positionMs: Long): () -> Boolean = {
            positions += positionMs
            acceptSeek
        }
        override fun seekNativeRadio(forward: Boolean) {}
        override fun requestRefresh() {}
    }
}
