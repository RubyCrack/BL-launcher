package com.ruben.launcherruby.ui.home.map

import android.content.Context
import android.location.GnssStatus
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.core.events.LauncherEventBus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(AndroidJUnit4::class)
class HomeGpsIoRuntimeTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)

    @Test fun coldAssistanceNeverRunsOnMainThread() {
        val completed = CountDownLatch(2)
        val commands = CopyOnWriteArrayList<Pair<String, Boolean>>()
        Fixture(sendCommand = { _, command ->
            commands += command to (Looper.myLooper() == Looper.getMainLooper())
            completed.countDown()
        }).use { f ->
            main { f.inject(LocationManager.GPS_PROVIDER) }
            assertTrue(completed.await(3, TimeUnit.SECONDS))
            assertEquals(listOf("force_xtra_injection", "force_time_injection"), commands.map { it.first })
            assertFalse("Assistance IPC must not stall Home resume", commands.any { it.second })
        }
    }

    @Test fun screenStopMakesListenersInertAndReleasesNativeResourcesOffMain() {
        val released = CountDownLatch(1)
        var releasedOnMain = true
        var releasedListener: LocationListener? = null
        Fixture(releaseResources = { _, listener, _ ->
            if (listener != null) {
                releasedOnMain = Looper.myLooper() == Looper.getMainLooper()
                releasedListener = listener
                released.countDown()
            }
        }).use { f ->
            val listener = Class.forName("${HomeLocationStatusController::class.java.name}\$SafeLocationListener")
                .getDeclaredConstructor(HomeLocationStatusController::class.java).apply { isAccessible = true }
                .newInstance(f.controller) as LocationListener
            main {
                f.field("locationManager").set(f.controller, f.manager)
                f.field("locationListener").set(f.controller, listener)
                f.controller.stopGpsForScreenStop()
                assertFalse(listener.javaClass.getDeclaredField("active").apply { isAccessible = true }.getBoolean(listener))
                assertNull(f.field("locationListener").get(f.controller))
            }
            assertTrue(released.await(3, TimeUnit.SECONDS))
            assertSame(listener, releasedListener)
            assertFalse("GPS teardown must not stall dock navigation", releasedOnMain)
        }
    }

    @Test fun pausingDuringAssistancePreventsTheSecondCommand() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val commands = CopyOnWriteArrayList<String>()
        try {
            Fixture(sendCommand = { _, command ->
                commands += command
                if (command == "force_xtra_injection") {
                    entered.countDown()
                    check(release.await(5, TimeUnit.SECONDS))
                }
            }).use { f ->
                main { f.inject(LocationManager.GPS_PROVIDER) }
                assertTrue(entered.await(3, TimeUnit.SECONDS))
                lateinit var job: Job
                main {
                    job = f.field("agpsJob").get(f.controller) as Job
                    f.controller.stopGpsForScreenStop()
                    assertTrue(job.isCancelled)
                }
                release.countDown()
                runBlocking { withTimeout(5_000L) { job.join() } }
                assertEquals(listOf("force_xtra_injection"), commands.toList())
            }
        } finally { release.countDown() }
    }

    @Test fun lateCleanupReleasesOnlyRetiredListenersAfterAReplacement() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val completed = CountDownLatch(1)
        val retired = CopyOnWriteArrayList<LocationListener>()
        try {
            Fixture(releaseResources = { _, listener, _ ->
                if (listener != null) {
                    retired += listener
                    entered.countDown()
                    check(release.await(5, TimeUnit.SECONDS))
                    completed.countDown()
                }
            }).use { f ->
                val old = f.listener()
                val replacement = f.listener()
                main {
                    f.field("locationManager").set(f.controller, f.manager)
                    f.field("locationListener").set(f.controller, old)
                    f.controller.stopGpsForScreenStop()
                }
                assertTrue(entered.await(3, TimeUnit.SECONDS))
                main { f.field("locationListener").set(f.controller, replacement) }
                release.countDown()
                assertTrue(completed.await(3, TimeUnit.SECONDS))
                main {
                    assertEquals(listOf(old), retired.toList())
                    assertSame(replacement, f.field("locationListener").get(f.controller))
                    assertTrue(replacement.javaClass.getDeclaredField("active").apply { isAccessible = true }.getBoolean(replacement))
                }
            }
        } finally { release.countDown() }
    }

    @Test fun assistanceStaysDisabledForNetworkOrAnExistingFix() {
        val commands = CopyOnWriteArrayList<String>()
        Fixture(sendCommand = { _, command -> commands += command }).use { f ->
            main {
                f.inject(LocationManager.NETWORK_PROVIDER)
                f.setFixAt(1L)
                f.inject(LocationManager.GPS_PROVIDER)
                assertNull(f.field("agpsJob").get(f.controller))
            }
            assertTrue(commands.isEmpty())
        }
    }

    private inner class Fixture(
        sendCommand: (LocationManager, String) -> Unit = { _, _ -> },
        releaseResources: (LocationManager, LocationListener?, GnssStatus.Callback?) -> Unit = { _, _, _ -> }
    ) : AutoCloseable {
        private val context = instrumentation.targetContext.applicationContext
        private val prefsName = "gps-io-${UUID.randomUUID()}"
        @Suppress("UNCHECKED_CAST")
        private val health = LauncherEventBus.javaClass.getDeclaredField("_health").apply { isAccessible = true }
            .get(LauncherEventBus) as MutableStateFlow<LauncherEventBus.HealthState>
        private val previousHealth = health.value
        val manager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val controller = HomeLocationStatusController(
            context, context.getSharedPreferences(prefsName, Context.MODE_PRIVATE),
            isActivityDestroyed = { false }, updateGpsSpeed = {}, updateMapPosition = {},
            updateWeatherPosition = {}, updateGnssQuality = {}, onFixExpired = {},
            sendAgpsCommand = sendCommand, releaseGpsResources = releaseResources
        )
        init { main { health.value = previousHealth.copy(lastGpsFixAtMs = 0L) } }
        fun field(name: String) = controller.javaClass.getDeclaredField(name).apply { isAccessible = true }
        fun setFixAt(time: Long) { health.value = health.value.copy(lastGpsFixAtMs = time) }
        fun listener(): LocationListener = Class.forName("${HomeLocationStatusController::class.java.name}\$SafeLocationListener")
            .getDeclaredConstructor(HomeLocationStatusController::class.java).apply { isAccessible = true }
            .newInstance(controller) as LocationListener
        fun inject(provider: String) {
            controller.javaClass.getDeclaredMethod("inyectarAyudaAGpsSiArranqueFrio", LocationManager::class.java, String::class.java)
                .apply { isAccessible = true }.invoke(controller, manager, provider)
        }
        override fun close() {
            main { controller.detach(); health.value = previousHealth }
            context.deleteSharedPreferences(prefsName)
        }
    }
}
