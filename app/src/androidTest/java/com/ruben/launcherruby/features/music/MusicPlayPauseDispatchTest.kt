package com.ruben.launcherruby.features.music

import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.features.music.playback.MusicOptimisticPlaybackCoordinator
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class MusicPlayPauseDispatchTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test fun rapidTogglesDispatchPauseThenPlay() {
        lateinit var session: MediaSession
        lateinit var manager: MusicManager
        val commands = Collections.synchronizedList(mutableListOf<String>())
        val delivered = CountDownLatch(2)
        instrumentation.runOnMainSync {
            session = MediaSession(instrumentation.targetContext, "play-pause-regression")
            session.setCallback(object : MediaSession.Callback() {
                override fun onPause() { commands += "pause"; delivered.countDown() }
                override fun onPlay() { commands += "play"; delivered.countDown() }
            }, Handler(Looper.getMainLooper()))
            session.setPlaybackState(PlaybackState.Builder().setState(PlaybackState.STATE_PLAYING, 0L, 1f).build())
            manager = manager(session)
            manager.togglePlayPause()
            manager.togglePlayPause()
            assertTrue(manager.state.value.reproduciendo)
        }
        try {
            assertTrue(delivered.await(2L, TimeUnit.SECONDS))
            assertEquals(listOf("pause", "play"), commands)
        } finally { instrumentation.runOnMainSync { manager.liberar(); session.release() } }
    }

    @Test fun failedDispatchClearsExpectation() = instrumentation.runOnMainSync {
        val session = MediaSession(instrumentation.targetContext, "failed-dispatch")
        val manager = manager(session)
        try {
            val transport = field(manager, "transportController") as MusicTransportController
            val backend = field(transport, "backend") as MusicTransportController.Backend
            val failing = object : MusicTransportController.Backend by backend {
                override fun togglePlayPause(targetPlaying: () -> Boolean): Boolean {
                    targetPlaying()
                    throw IllegalStateException("Retired session")
                }
            }
            set(manager, "transportController", MusicTransportController(failing, 600L) { 1_000L })
            manager.togglePlayPause()
            assertTrue(manager.state.value.reproduciendo)
            val coordinator = field(manager, "optimisticPlaybackCoordinator") as MusicOptimisticPlaybackCoordinator
            assertTrue(coordinator.applyOptimism(true))
        } finally { manager.liberar(); session.release() }
    }

    @Test fun failedSecondDispatchClearsFirstToggleExpectation() = instrumentation.runOnMainSync {
        val session = MediaSession(instrumentation.targetContext, "failed-second-dispatch")
        val manager = manager(session)
        try {
            val transport = field(manager, "transportController") as MusicTransportController
            val backend = field(transport, "backend") as MusicTransportController.Backend
            var count = 0
            val secondFails = object : MusicTransportController.Backend by backend {
                override fun togglePlayPause(targetPlaying: () -> Boolean): Boolean {
                    if (++count == 1) return backend.togglePlayPause(targetPlaying)
                    targetPlaying()
                    return false
                }
            }
            set(manager, "transportController", MusicTransportController(secondFails, 600L) { 1_000L })
            manager.togglePlayPause()
            assertFalse(manager.state.value.reproduciendo)
            manager.togglePlayPause()
            assertTrue(manager.state.value.reproduciendo)
            val coordinator = field(manager, "optimisticPlaybackCoordinator") as MusicOptimisticPlaybackCoordinator
            // A cleared expectation follows either real state, including a late first pause.
            assertFalse(coordinator.applyOptimism(false))
        } finally { manager.liberar(); session.release() }
    }

    @Suppress("UNCHECKED_CAST")
    private fun manager(session: MediaSession): MusicManager {
        val context = instrumentation.targetContext
        val manager = MusicManager(context, ProfilePrefsManager(context))
        val connection = (field(manager, "sessionConnectionController\$delegate") as Lazy<*>).value!!
        set(connection, "activeController", MediaController(context, session.sessionToken))
        (field(manager, "_state") as MutableStateFlow<MusicManager.MusicState>).value =
            MusicManager.MusicState(reproduciendo = true)
        (field(manager, "optimisticPlaybackCoordinator") as MusicOptimisticPlaybackCoordinator).applyOptimism(true)
        return manager
    }

    private fun field(owner: Any, name: String) = owner.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(owner)
    private fun set(owner: Any, name: String, value: Any?) = owner.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(owner, value)
}
