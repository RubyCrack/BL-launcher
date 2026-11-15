package com.ruben.launcherruby.features.music

import android.app.Application
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.hardware.jancar.media.JancarMediaSourceClient
import com.ruben.launcherruby.hardware.jancar.media.MediaSourceCatalog
import io.mockk.every
import io.mockk.mockkObject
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

    private fun field(target: Any, name: String): Any? =
        target.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(target)

    private fun setField(target: Any, name: String, value: Any?) {
        target.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(target, value)
    }
}
