package com.ruben.launcherruby.features.music

import android.media.session.MediaController
import android.media.session.MediaSession
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.features.music.packageinfo.*
import com.ruben.launcherruby.features.music.policy.OptimisticPlayPausePolicy
import com.ruben.launcherruby.hardware.jancar.media.JancarMediaSourceClient
import com.ruben.launcherruby.hardware.jancar.media.MediaSourceCatalog
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicLong

@RunWith(AndroidJUnit4::class)
class MusicManagerSourceTransitionsTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private lateinit var manager: MusicManager
    private lateinit var source: MutableStateFlow<Int>
    private var originalSource = MediaSourceCatalog.SOURCE_NONE

    @Suppress("UNCHECKED_CAST")
    @Before fun setUp() = onMain {
        val context = instrumentation.targetContext
        source = field(JancarMediaSourceClient, "_source") as MutableStateFlow<Int>
        originalSource = source.value
        source.value = MediaSourceCatalog.SOURCE_NONE
        manager = MusicManager(context, ProfilePrefsManager(context))
        setField(manager, "paquetePreferidoCache", MusicPreferredPackageCache({ "player" }, {}))
    }

    @After fun tearDown() = onMain {
        manager.liberar()
        source.value = originalSource
    }

    @Test fun nativeRadioWithoutSessionDispatchesBothStationDirections() = onMain {
        source.value = MediaSourceCatalog.SOURCE_RADIO
        val backend = RecordingTransport()
        var nowMs = 1000L
        setField(manager, "transportController", MusicTransportController(backend, 600L) { nowMs })
        assertTrue(manager.esRadioActiva())
        manager.siguiente()
        nowMs += 601L
        manager.anterior()
        assertEquals(listOf(true, false), backend.seeks)
        assertEquals(0, backend.skips)
    }

    @Test fun pendingFallbackCannotReplaceNewSession() = onMain {
        val runner = queueFallback()
        val session = MediaSession(instrumentation.targetContext, "fallback-transition")
        try {
            val connection = field(manager, "sessionConnectionController\$delegate") as Lazy<*>
            setField(connection.value!!, "activeController", MediaController(instrumentation.targetContext, session.sessionToken))
            publishTrack("New session")
            runner.drain()
            assertEquals("New session", manager.state.value.titulo)
            assertTrue(manager.state.value.reproduciendo)
        } finally {
            session.release()
        }
    }

    @Test fun pendingFallbackCannotReplaceNewOemSource() = onMain {
        val runner = queueFallback()
        source.value = MediaSourceCatalog.SOURCE_BT_MUSIC
        publishTrack("Bluetooth track")
        runner.drain()
        assertEquals("Bluetooth track", manager.state.value.titulo)
    }

    @Test fun pendingFallbackCannotPublishForPreviousPreferredPackage() = onMain {
        val runner = queueFallback()
        manager.paquetePreferido = "another.player"
        publishTrack("Current preference")
        runner.drain()
        assertEquals("Current preference", manager.state.value.titulo)
    }

    @Test fun sessionChangeDiscardsPendingPauseExpectation() = onMain {
        val policy = field(manager, "optimisticPlayPause") as OptimisticPlayPausePolicy
        val nowMs = SystemClock.elapsedRealtime()
        policy.onToggleRequested(displayedPlaying = true, nowMs = nowMs)
        MusicManager::class.java.getDeclaredMethod("onSessionControllerChanged", MediaController::class.java)
            .apply { isAccessible = true }.invoke(manager, null)
        assertTrue(policy.resolveDisplayedPlaying(realPlaying = true, nowMs = nowMs + 1L))
    }

    private fun queueFallback(): ManualRunner {
        val runner = ManualRunner()
        val generation = field(manager, "lifecycleGeneration") as AtomicLong
        setField(manager, "packageMetadataResolver", MusicPackageMetadataResolver(
            MusicPackageBackend { "Player" }, runner, { it == generation.get() }
        ))
        MusicManager::class.java.getDeclaredMethod("publicarEstadoSinControlador", Long::class.javaPrimitiveType)
            .apply { isAccessible = true }.invoke(manager, generation.get())
        return runner
    }

    @Suppress("UNCHECKED_CAST")
    private fun publishTrack(title: String) {
        (field(manager, "_state") as MutableStateFlow<MusicManager.MusicState>).value =
            MusicManager.MusicState(titulo = title, reproduciendo = true)
    }

    private class ManualRunner : MusicPackageTaskRunner {
        private val background = mutableListOf<() -> Unit>()
        private val foreground = mutableListOf<() -> Unit>()
        override fun background(task: () -> Unit) { background += task }
        override fun foreground(task: () -> Unit) { foreground += task }
        fun drain() {
            while (background.isNotEmpty()) background.removeAt(0)()
            while (foreground.isNotEmpty()) foreground.removeAt(0)()
        }
    }

    private class RecordingTransport : MusicTransportController.Backend {
        override val shuffleMode: Int? = null
        override val repeatMode: Int? = null
        override val supportsSeek: Boolean? = false
        val seeks = mutableListOf<Boolean>()
        var skips = 0
        override fun togglePlayPause(beforeDispatch: () -> Unit) = false
        override fun skipToNext() { skips++ }
        override fun skipToPrevious() { skips++ }
        override fun setShuffleMode(mode: Int) {}
        override fun setRepeatMode(mode: Int) {}
        override fun seekTo(positionMs: Long) {}
        override fun seekNativeRadio(forward: Boolean) { seeks += forward }
        override fun requestRefresh() {}
    }

    private fun field(owner: Any, name: String): Any? = owner.javaClass.getDeclaredField(name)
        .apply { isAccessible = true }.get(owner)
    private fun setField(owner: Any, name: String, value: Any?) = owner.javaClass.getDeclaredField(name)
        .apply { isAccessible = true }.set(owner, value)
    private fun onMain(block: () -> Unit) = instrumentation.runOnMainSync(block)
}
