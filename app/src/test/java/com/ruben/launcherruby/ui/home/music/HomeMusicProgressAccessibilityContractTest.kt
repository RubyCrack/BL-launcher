package com.ruben.launcherruby.ui.home.music

import android.app.Application
import android.content.Context
import android.os.SystemClock
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.lifecycleScope
import com.ruben.launcherruby.features.music.MusicManager
import com.ruben.launcherruby.features.music.policy.PlaybackStatus
import com.ruben.launcherruby.ui.home.HomeViews
import com.ruben.launcherruby.ui.views.PillProgressView
import kotlinx.coroutines.CompletableDeferred
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class HomeMusicProgressAccessibilityContractTest {
    private val owner = object : LifecycleOwner {
        override val lifecycle = LifecycleRegistry(this)
    }
    private lateinit var controller: HomeMusicProgressController
    private lateinit var views: HomeViews
    private lateinit var parent: InterceptParent
    private val seeks = mutableListOf<Long>()
    private var seekReply: CompletableDeferred<Boolean>? = null
    private var state = MusicManager.MusicState(
        duracion = 60_000, posicion = 1_000, soportaSeek = true,
        playbackStatus = PlaybackStatus.PAUSED
    )

    @Before fun setUp() {
        val context = RuntimeEnvironment.getApplication()
        owner.lifecycle.currentState = Lifecycle.State.RESUMED
        views = HomeViews().apply {
            musicProgressRing = PillProgressView(context)
            txtTimeCurrent = TextView(context)
            txtTimeTotal = TextView(context)
        }
        parent = InterceptParent(context).apply { addView(views.musicProgressRing) }
        views.musicProgressRing!!.layout(0, 0, 300, 100)
        controller = HomeMusicProgressController(
            views, owner.lifecycleScope, { "ring" }, { state },
            { SystemClock.elapsedRealtime() }, { false },
            seekTo = { position, expected ->
                assertEquals(state, expected)
                seeks += position
                seekReply?.await() ?: true
            }
        )
        controller.configurarSeekProgreso()
        controller.actualizarProgreso(state)
    }

    @After fun tearDown() {
        controller.detach()
        owner.lifecycle.currentState = Lifecycle.State.DESTROYED
    }

    @Test fun ringDragEndingInInteriorSeeksAndReleasesTracking() {
        val ring = views.musicProgressRing!!
        assertTrue(ring.isTrackHit(30f, 2f))
        assertFalse(ring.isTrackHit(150f, 50f))
        assertTrue(touch(MotionEvent.ACTION_DOWN, 30f, 2f))
        assertTrue(parent.blocked)
        assertTrue(touch(MotionEvent.ACTION_MOVE, 150f, 50f))
        assertTrue(touch(MotionEvent.ACTION_UP, 150f, 50f))
        assertFalse(parent.blocked)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf(30_000L), seeks)
        // A subsequent publication must advance: a stuck tracking flag suppresses this render.
        publish(30_000)
        publish(40_000)
        assertEquals(40_000, ring.progress)
    }

    @Test fun cancellationOutsideTrackRestoresLatestPositionWithoutSeeking() {
        touch(MotionEvent.ACTION_DOWN, 30f, 2f)
        publish(10_000)
        touch(MotionEvent.ACTION_MOVE, 150f, 50f)
        touch(MotionEvent.ACTION_CANCEL, -20f, -20f)
        assertFalse(parent.blocked)
        assertTrue(seeks.isEmpty())
        assertEquals(10_000, views.musicProgressRing!!.progress)
    }

    @Test fun interiorDownDoesNotStartSeeking() {
        assertFalse(touch(MotionEvent.ACTION_DOWN, 150f, 50f))
        touch(MotionEvent.ACTION_UP, 150f, 50f)
        assertFalse(parent.blocked)
        assertTrue(seeks.isEmpty())
    }

    @Test fun pillViewAcceptsTerminalEventsOutsideTrackOnceDownWasAccepted() {
        val pill = PillProgressView(RuntimeEnvironment.getApplication()).apply {
            isClickable = true
            layout(0, 0, 300, 100)
        }
        for ((action, x, y) in listOf(
            Triple(MotionEvent.ACTION_DOWN, 30f, 2f),
            Triple(MotionEvent.ACTION_MOVE, 150f, 50f),
            Triple(MotionEvent.ACTION_UP, 150f, 50f)
        )) {
            event(action, x, y) { assertTrue(pill.dispatchTouchEvent(it)) }
        }
    }

    @Test fun accessibilityExposesRangeAndDispatchesSeek() {
        val ring = views.musicProgressRing!!
        val info = AccessibilityNodeInfoCompat.obtain()
        try {
            ViewCompat.onInitializeAccessibilityNodeInfo(ring, info)
            assertEquals(SeekBar::class.java.name, info.className)
            assertEquals(60_000f, info.rangeInfo!!.max)
            assertEquals(1_000f, info.rangeInfo!!.current)
            assertTrue(info.actionList.any { it.id == AccessibilityNodeInfoCompat.ACTION_SCROLL_FORWARD })
            assertTrue(ViewCompat.performAccessibilityAction(ring,
                AccessibilityNodeInfoCompat.ACTION_SCROLL_FORWARD, null))
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(listOf(6_000L), seeks)
        } finally { info.recycle() }
    }

    @Test fun unsupportedTimelineRejectsAccessibleSeek() {
        state = state.copy(soportaSeek = false)
        controller.actualizarProgreso(state)
        assertFalse(ViewCompat.performAccessibilityAction(views.musicProgressRing!!,
            AccessibilityNodeInfoCompat.ACTION_SCROLL_FORWARD, null))
        assertTrue(seeks.isEmpty())
    }

    @Test fun accessibilityReturnsWhileSeekIsPendingAndRejectedSendRestoresPosition() {
        val ring = views.musicProgressRing!!
        val reply = CompletableDeferred<Boolean>()
        seekReply = reply
        assertTrue(ViewCompat.performAccessibilityAction(ring,
            AccessibilityNodeInfoCompat.ACTION_SCROLL_FORWARD, null))
        assertEquals(6_000, ring.progress)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf(6_000L), seeks)
        reply.complete(false)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1_000, ring.progress)
    }

    @Test fun unconfirmedPausedSeekRestoresReportedPositionWithoutAnotherPublication() {
        val ring = views.musicProgressRing!!
        assertTrue(ViewCompat.performAccessibilityAction(ring,
            AccessibilityNodeInfoCompat.ACTION_SCROLL_FORWARD, null))
        assertEquals(6_000, ring.progress)
        shadowOf(Looper.getMainLooper()).idleFor(2_499, TimeUnit.MILLISECONDS)
        assertEquals(6_000, ring.progress)
        shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.MILLISECONDS)
        assertEquals(1_000, ring.progress)
    }

    @Test fun consecutiveAccessibleSeeksStartFromTheDisplayedPosition() {
        val ring = views.musicProgressRing!!
        val main = shadowOf(Looper.getMainLooper())
        assertTrue(ViewCompat.performAccessibilityAction(ring,
            AccessibilityNodeInfoCompat.ACTION_SCROLL_FORWARD, null))
        main.idleFor(1_000, TimeUnit.MILLISECONDS)
        assertTrue(ViewCompat.performAccessibilityAction(ring,
            AccessibilityNodeInfoCompat.ACTION_SCROLL_FORWARD, null))
        main.idle()
        assertEquals(listOf(6_000L, 11_000L), seeks)
        main.idleFor(1_500, TimeUnit.MILLISECONDS)
        assertEquals(11_000, ring.progress)
        main.idleFor(1_000, TimeUnit.MILLISECONDS)
        assertEquals(1_000, ring.progress)
    }

    @Test fun primaryPointerLiftMustNotSeekWithAnotherFinger() {
        fun dispatch(action: Int, ids: IntArray, xs: FloatArray) {
            val props = Array(ids.size) { index -> MotionEvent.PointerProperties().apply {
                id = ids[index]; toolType = MotionEvent.TOOL_TYPE_FINGER
            } }
            val coords = Array(ids.size) { index -> MotionEvent.PointerCoords().apply {
                x = xs[index]; y = if (index == 0 && ids[index] == 0) 2f else 50f
                pressure = 1f; size = 1f
            } }
            val now = SystemClock.uptimeMillis()
            val event = MotionEvent.obtain(now, now, action, ids.size, props, coords,
                0, 0, 1f, 1f, 0, 0, android.view.InputDevice.SOURCE_TOUCHSCREEN, 0)
            try { views.musicProgressRing!!.dispatchTouchEvent(event) } finally { event.recycle() }
        }
        dispatch(MotionEvent.ACTION_DOWN, intArrayOf(0), floatArrayOf(30f))
        dispatch(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            intArrayOf(0, 1), floatArrayOf(30f, 250f))
        dispatch(MotionEvent.ACTION_POINTER_UP, intArrayOf(0, 1), floatArrayOf(30f, 250f))
        dispatch(MotionEvent.ACTION_MOVE, intArrayOf(1), floatArrayOf(250f))
        dispatch(MotionEvent.ACTION_UP, intArrayOf(1), floatArrayOf(250f))
        assertFalse(parent.blocked)
        assertTrue("Seek inherited by another pointer: $seeks", seeks.isEmpty())
        publish(10_000)
        assertEquals(10_000, views.musicProgressRing!!.progress)
        touch(MotionEvent.ACTION_DOWN, 30f, 2f)
        touch(MotionEvent.ACTION_UP, 150f, 50f)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf(30_000L), seeks)
    }

    @Test fun interiorDownNeverReachesTouchListener() {
        val pill = PillProgressView(RuntimeEnvironment.getApplication()).apply { layout(0, 0, 300, 100) }
        var calls = 0
        pill.setOnTouchListener { _, _ -> calls++; true }
        event(MotionEvent.ACTION_DOWN, 150f, 50f) { assertFalse(pill.dispatchTouchEvent(it)) }
        assertEquals(0, calls)
    }

    @Test fun hugeDurationPreservesTheProgressFraction() {
        state = state.copy(duracion = Long.MAX_VALUE, posicion = Long.MAX_VALUE / 2)
        controller.actualizarProgreso(state)
        assertEquals(Int.MAX_VALUE, views.musicProgressRing!!.max)
        val progressBar = requireNotNull(views.musicProgressRing)
        assertEquals(0.5, progressBar.progress.toDouble() / progressBar.max, 1e-8)
    }

    private fun publish(position: Long) {
        state = state.copy(posicion = position)
        controller.actualizarProgreso(state)
    }

    private fun touch(action: Int, x: Float, y: Float): Boolean {
        var consumed = false
        event(action, x, y) { consumed = views.musicProgressRing!!.dispatchTouchEvent(it) }
        return consumed
    }

    private fun event(action: Int, x: Float, y: Float, block: (MotionEvent) -> Unit) {
        val now = SystemClock.uptimeMillis()
        val event = MotionEvent.obtain(now, now, action, x, y, 0)
        try { block(event) } finally { event.recycle() }
    }

    private class InterceptParent(context: Context) : FrameLayout(context) {
        var blocked = false
        override fun requestDisallowInterceptTouchEvent(disallowIntercept: Boolean) {
            blocked = disallowIntercept
            super.requestDisallowInterceptTouchEvent(disallowIntercept)
        }
    }
}
