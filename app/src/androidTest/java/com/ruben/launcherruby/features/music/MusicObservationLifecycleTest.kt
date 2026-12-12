package com.ruben.launcherruby.features.music

import android.app.Application
import android.content.ContentResolver
import android.content.Context
import android.content.ContextWrapper
import android.os.SystemClock
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.ui.home.HomeViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

@RunWith(AndroidJUnit4::class)
class MusicObservationLifecycleTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test fun deniedAndUnavailableSessionRetriesKeepOemObserversUntilRelease() = instrumentation.runOnMainSync {
        var attempts = 0
        var failure = 0
        val context = object : ContextWrapper(instrumentation.targetContext) {
            override fun getApplicationContext(): Context = this
            override fun getSystemService(name: String): Any? {
                if (name == Context.MEDIA_SESSION_SERVICE) {
                    attempts++
                    when (failure) {
                        0 -> throw SecurityException("test: permission absent")
                        1 -> throw IllegalStateException("test: OEM service unavailable")
                    }
                }
                return super.getSystemService(name)
            }
        }
        val manager = MusicManager(context, ProfilePrefsManager(context))
        // Selecting a real session must not persist test preferences.
        setField(manager, "paquetePreferidoCache", MusicPreferredPackageCache({ "player" }, {}))
        try {
            manager.iniciar()
            val generation = (field(manager, "lifecycleGeneration") as AtomicLong).get()
            val publisher = field(manager, "publicationJob") as Job
            val native = field(manager, "nativeSourceCoordinator")!!
            val sourceObserver = field(native, "sourceJob") as Job
            for (nextFailure in listOf(1, 0, 2)) {
                failure = nextFailure
                manager.iniciar()
                assertEquals(generation, (field(manager, "lifecycleGeneration") as AtomicLong).get())
                assertSame(publisher, field(manager, "publicationJob"))
                assertSame(sourceObserver, field(native, "sourceJob"))
                assertTrue(publisher.isActive)
                assertTrue(sourceObserver.isActive)
            }
            assertEquals(4, attempts)
            manager.liberar()
            assertTrue(publisher.isCancelled)
            assertTrue(sourceObserver.isCancelled)
            failure = 0
            manager.iniciar()
            assertTrue((field(manager, "lifecycleGeneration") as AtomicLong).get() > generation)
            assertNotSame(publisher, field(manager, "publicationJob"))
            assertNotSame(sourceObserver, field(native, "sourceJob"))
        } finally { manager.liberar() }
    }

    @Test fun viewModelDoesNotFormatOrReadNotificationAccessWithoutPresentationConsumer() {
        val application = CountingApplication(instrumentation.targetContext)
        val store = ViewModelStore()
        lateinit var model: HomeViewModel
        try {
            instrumentation.runOnMainSync {
                model = HomeViewModel(application)
                store.put("music-observation", model)
            }
            instrumentation.waitForIdleSync()
            SystemClock.sleep(100)
            val baseline = application.resolverReads.get()
            instrumentation.runOnMainSync {
                @Suppress("UNCHECKED_CAST")
                val state = field(model.musicManager, "_state") as MutableStateFlow<MusicManager.MusicState>
                repeat(100) { state.value = MusicManager.MusicState(titulo = "Track $it", paqueteApp = "player", posicion = it.toLong()) }
            }
            instrumentation.waitForIdleSync()
            SystemClock.sleep(100)
            assertEquals(baseline, application.resolverReads.get())
            instrumentation.runOnMainSync {
                assertEquals("Track 99", model.musicPresentation(model.musicManager.state.value).tituloMostrable)
                assertEquals(baseline, application.resolverReads.get())
                model.musicPresentation(MusicManager.MusicState())
            }
            assertTrue(application.resolverReads.get() > baseline)
        } finally { instrumentation.runOnMainSync { store.clear() } }
    }

    private class CountingApplication(context: Context) : Application() {
        val resolverReads = AtomicInteger()
        init { attachBaseContext(context) }
        override fun getApplicationContext(): Context = this
        override fun getContentResolver(): ContentResolver {
            resolverReads.incrementAndGet()
            return super.getContentResolver()
        }
    }

    private fun field(owner: Any, name: String): Any? = owner.javaClass.getDeclaredField(name)
        .apply { isAccessible = true }.get(owner)

    private fun setField(owner: Any, name: String, value: Any) {
        owner.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(owner, value)
    }
}
