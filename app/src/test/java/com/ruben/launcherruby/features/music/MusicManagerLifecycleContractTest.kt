package com.ruben.launcherruby.features.music

import android.app.Application
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.PlaybackState
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.features.music.policy.MetadataOrigin
import com.ruben.launcherruby.features.music.policy.PlaybackStatus
import com.ruben.launcherruby.features.music.session.MusicSessionConnectionController
import com.ruben.launcherruby.hardware.jancar.media.JancarMediaSourceClient
import com.ruben.launcherruby.hardware.jancar.media.MediaSourceCatalog
import com.ruben.launcherruby.utils.JancarMcuEventMonitor
import com.ruben.launcherruby.utils.McuState
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.spyk
import io.mockk.unmockkObject
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
class MusicManagerLifecycleContractTest {
    private val context = RuntimeEnvironment.getApplication()
    private lateinit var sourceFlow: MutableStateFlow<Int>
    private var originalSource = MediaSourceCatalog.SOURCE_NONE
    private var manager: MusicManager? = null

    @Suppress("UNCHECKED_CAST")
    @Before
    fun setUp() {
        sourceFlow = field(JancarMediaSourceClient, "_source") as MutableStateFlow<Int>
        originalSource = sourceFlow.value
        sourceFlow.value = MediaSourceCatalog.SOURCE_NONE
    }

    @After
    fun tearDown() {
        manager?.liberar()
        sourceFlow.value = originalSource
        unmockkObject(DispatcherProvider)
    }

    @Test
    fun iniciarStartsPassiveOemObserversWithoutNotificationPermission() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        mockkObject(DispatcherProvider)
        every { DispatcherProvider.computation } returns dispatcher
        every { DispatcherProvider.main } returns dispatcher
        every { DispatcherProvider.mainImmediate } returns dispatcher

        val musicManager = MusicManager(context, ProfilePrefsManager(context)).also { manager = it }
        setField(musicManager, "paquetePreferidoCache", MusicPreferredPackageCache({ "player" }, {}))
        assertFalse(musicManager.tienePermisoNotificaciones())

        musicManager.iniciar()
        runCurrent()

        sourceFlow.value = MediaSourceCatalog.SOURCE_RADIO
        runCurrent()
        advanceTimeBy(150L)
        runCurrent()

        assertTrue(musicManager.state.value.esRadio)
    }

    @Test
    fun liberarCancelsScopeClearsOwnersIncrementsGenerationAndDropsStalePublications() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        mockkObject(DispatcherProvider)
        every { DispatcherProvider.computation } returns dispatcher
        every { DispatcherProvider.main } returns dispatcher
        every { DispatcherProvider.mainImmediate } returns dispatcher

        val musicManager = MusicManager(context, ProfilePrefsManager(context)).also { manager = it }
        setField(musicManager, "paquetePreferidoCache", MusicPreferredPackageCache({ "player" }, {}))
        musicManager.onAutoResumeReady = {}

        musicManager.iniciar()
        runCurrent()

        val generation = field(musicManager, "lifecycleGeneration") as AtomicLong
        val activeGeneration = generation.get()
        val scopeBeforeRelease = field(musicManager, "scope") as CoroutineScope
        assertTrue(scopeBeforeRelease.isActive)

        musicManager.liberar()

        assertTrue(generation.get() > activeGeneration)
        assertFalse(scopeBeforeRelease.isActive)
        assertNull(field(musicManager, "onAutoResumeReady"))
        assertNull(field(musicManager, "publicationJob") as Job?)

        sourceFlow.value = MediaSourceCatalog.SOURCE_RADIO
        val publish = MusicManager::class.java.getDeclaredMethod("publicarEstado", Long::class.javaPrimitiveType)
            .apply { isAccessible = true }
        publish.invoke(musicManager, activeGeneration)

        assertFalse(musicManager.state.value.esRadio)
    }

    @Test
    fun playingSessionFromAnUnsynchronizedProfileCannotReplaceTheNewPreference() {
        val prefs = ProfilePrefsManager(context)
        val key = Prefs.Key.MUSICA_PKG_PREF
        assertTrue(prefs.setActiveProfile("RUBEN"))
        prefs.putString(key, "player.new")
        assertTrue(prefs.setActiveProfile("PAPA"))
        prefs.putString(key, "player.old")
        val musicManager = MusicManager(context, prefs).also { manager = it }
        val session = MediaSession(context, "profile switch")
        try {
            val controller = spyk(MediaController(context, session.sessionToken))
            every { controller.packageName } returns "player.playing"
            val connection = field(musicManager, "sessionConnectionController\$delegate")
                .let { (it as Lazy<*>).value as MusicSessionConnectionController }
            setField(connection, "activeController", controller)
            connection.snapshot.playback = PlaybackState.Builder().setState(PlaybackState.STATE_PLAYING, 0L, 1f).build()
            val remember = MusicManager::class.java.getDeclaredMethod("rememberActiveSession", MediaController::class.java)
                .apply { isAccessible = true }

            val select = MusicManager::class.java.getDeclaredMethod("seleccionarSesionActiva", List::class.java)
                .apply { isAccessible = true }
            assertEquals(controller, select.invoke(musicManager, listOf(controller)))

            assertTrue(prefs.setActiveProfile("RUBEN"))
            MusicManager::class.java.getDeclaredMethod("synchronizePlaybackContext")
                .apply { isAccessible = true }.invoke(musicManager)
            remember.invoke(musicManager, controller)

            assertEquals("player.new", prefs.getNullableString(key))
            musicManager.synchronizeActiveProfile()
            assertEquals("player.new", musicManager.paquetePreferido)
            remember.invoke(musicManager, controller)
            assertEquals("player.new", prefs.getNullableString(key))

            assertEquals(controller, select.invoke(musicManager, listOf(controller)))
            remember.invoke(musicManager, controller)
            assertEquals(controller.packageName, prefs.getNullableString(key))
        } finally {
            session.release()
        }
    }

    @Test
    fun publicarEstadoAfterBackgroundProfileSwitchReconcilesPreferredPackageImmediately() {
        val prefs = ProfilePrefsManager(context)
        val key = Prefs.Key.MUSICA_PKG_PREF
        assertTrue(prefs.setActiveProfile("RUBEN"))
        prefs.putString(key, "player.new")
        assertTrue(prefs.setActiveProfile("PAPA"))
        prefs.putString(key, "player.old")
        val musicManager = MusicManager(context, prefs).also { manager = it }
        assertEquals("player.old", musicManager.paquetePreferido)

        assertTrue(prefs.setActiveProfile("RUBEN"))
        val generation = (field(musicManager, "lifecycleGeneration") as AtomicLong).get()
        val publish = MusicManager::class.java.getDeclaredMethod("publicarEstado", Long::class.javaPrimitiveType)
            .apply { isAccessible = true }
        publish.invoke(musicManager, generation)

        assertEquals("player.new", musicManager.paquetePreferido)
    }

    @Suppress("UNCHECKED_CAST")
    @Test
    fun estaReproduciendoMatchesOemBluetoothAndBufferingAndSupportsAllNativeRadioPackages() {
        val prefs = ProfilePrefsManager(context)
        val musicManager = MusicManager(context, prefs).also { manager = it }
        val stateFlow = field(musicManager, "_state") as MutableStateFlow<MusicManager.MusicState>
        stateFlow.value = MusicManager.MusicState(
            reproduciendo = true,
            metadataOrigin = MetadataOrigin.OEM_BLUETOOTH,
            playbackStatus = PlaybackStatus.PLAYING
        )
        assertTrue(musicManager.estaReproduciendo())

        val session = MediaSession(context, "buffering-check")
        val connection = field(musicManager, "sessionConnectionController\$delegate")
            .let { (it as Lazy<*>).value as MusicSessionConnectionController }
        try {
            val controller = spyk(MediaController(context, session.sessionToken))
            every { controller.packageName } returns "com.spotify.music"
            setField(connection, "activeController", controller)
            connection.snapshot.playback =
                PlaybackState.Builder().setState(PlaybackState.STATE_BUFFERING, 0L, 1f).build()
            assertTrue(musicManager.estaReproduciendo())
        } finally {
            setField(connection, "activeController", null)
            connection.snapshot.playback = null
            session.release()
        }

        val powerFlow = field(JancarMcuEventMonitor, "_state") as MutableStateFlow<McuState>
        val snapshotFlow = field(JancarMediaSourceClient, "_snapshot") as
            MutableStateFlow<JancarMediaSourceClient.MediaSourceSnapshot>
        val originalPower = powerFlow.value
        val originalSnapshot = snapshotFlow.value
        try {
            if (android.os.SystemClock.elapsedRealtime() <= 0L) {
                org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(1_000L))
            }
            powerFlow.value = McuState(powerAwake = true, powerRevision = 7L)
            snapshotFlow.value = JancarMediaSourceClient.MediaSourceSnapshot(
                source = MediaSourceCatalog.SOURCE_RADIO,
                lastSampleAtMs = android.os.SystemClock.elapsedRealtime(),
                powerRevision = 7L
            )
            assertTrue(musicManager.isPackagePlayingOrActive("com.android.car.radio", isAudioActive = false))
        } finally {
            powerFlow.value = originalPower
            snapshotFlow.value = originalSnapshot
        }
    }

    private fun field(target: Any, name: String): Any? =
        target.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(target)

    private fun setField(target: Any, name: String, value: Any?) {
        target.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(target, value)
    }
}
