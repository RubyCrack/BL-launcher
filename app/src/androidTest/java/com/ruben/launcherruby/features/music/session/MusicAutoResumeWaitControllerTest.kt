package com.ruben.launcherruby.features.music.session

import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MusicAutoResumeWaitControllerTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private lateinit var mediaSession: MediaSession
    private lateinit var mediaController: MediaController
    private lateinit var decisions: MusicAutoResumeController
    private lateinit var wait: MusicAutoResumeWaitController
    private var scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val ready = java.util.concurrent.CopyOnWriteArrayList<String>()
    @Volatile private var plays = 0

    @Before fun createLocalMediaSession() {
        instrumentation.runOnMainSync {
            mediaSession = MediaSession(instrumentation.targetContext, "AutoResumeWaitTest")
            mediaSession.setCallback(object : MediaSession.Callback() {
                override fun onPlay() {
                    plays++
                    mediaSession.setPlaybackState(state(PlaybackState.STATE_PLAYING))
                }
            }, Handler(Looper.getMainLooper()))
            mediaSession.setPlaybackState(state(PlaybackState.STATE_PAUSED))
            mediaSession.isActive = true
            mediaController = MediaController(instrumentation.targetContext, mediaSession.sessionToken)
            decisions = MusicAutoResumeController(MusicAutoResumeCoordinator(30_000L, 3_000L, 5),
                SystemClock::elapsedRealtime, { null }, ready::add, {}, 60_000L)
            wait = MusicAutoResumeWaitController(decisions, { scope }, {
                assertSame(Looper.getMainLooper(), Looper.myLooper())
                val playing = mediaController.playbackState?.state == PlaybackState.STATE_PLAYING
                MusicAutoResumeSession(mediaController.packageName, playing, true, false) {
                    mediaController.transportControls.play()
                }
            })
        }
    }

    @After fun releaseSessionAndScope() {
        instrumentation.runOnMainSync { wait.clear(); scope.cancel(); mediaSession.release() }
    }

    @Test fun actualTransportCallbackConfirmsReadinessOnceOnMain() {
        instrumentation.runOnMainSync {
            decisions.mark(mediaController.packageName)
            repeat(3) { wait.ensureRunning() }
        }
        await { ready.isNotEmpty() }
        assertEquals(1, plays)
        assertEquals(listOf(mediaController.packageName), ready.toList())
        assertFalse(decisions.hasPendingRequests())
    }

    @Test fun clearCancelsWaitingConfirmationAndRestartUsesReplacementScope() {
        instrumentation.runOnMainSync { decisions.mark(mediaController.packageName); wait.ensureRunning() }
        await { plays == 1 }
        instrumentation.runOnMainSync {
            assertTrue(ready.isEmpty())
            wait.clear()
            scope.cancel()
        }
        SystemClock.sleep(1_200L)
        assertTrue(ready.isEmpty())
        assertFalse(decisions.hasPendingRequests())
        instrumentation.runOnMainSync {
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
            decisions.mark(mediaController.packageName)
            wait.ensureRunning()
        }
        await { ready.isNotEmpty() }
        assertEquals(listOf(mediaController.packageName), ready.toList())
        assertEquals(1, plays)
    }

    private fun state(value: Int) = PlaybackState.Builder().setActions(PlaybackState.ACTION_PLAY)
        .setState(value, 0L, 1f, SystemClock.elapsedRealtime()).build()

    private fun await(condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 10_000L
        while (SystemClock.elapsedRealtime() < deadline) {
            if (condition()) return
            SystemClock.sleep(20)
        }
        assertTrue("Timed out waiting for media readiness", condition())
    }
}
