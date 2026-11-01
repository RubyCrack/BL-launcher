package com.ruben.launcherruby.ui.settings

import android.Manifest
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.location.Location
import android.location.LocationManager
import android.os.Looper
import android.os.SystemClock
import android.widget.FrameLayout
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.R
import com.ruben.launcherruby.databinding.TabDisplayGpsBinding
import com.ruben.launcherruby.testing.MapSettingsTestActivity
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.lang.reflect.Proxy
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

@RunWith(AndroidJUnit4::class)
class SettingsGpsLocationRuntimeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test fun loadingCoordinatesDoesNotPersistThemUntilSaveIsPressed() {
        withFixture({ fix() }) { f, scenario ->
            var requests = emptySet<Job>()
            scenario.onActivity {
                f.profiles.putCoordinate(Prefs.Key.LAT_DEFAULT, Prefs.Key.LAT_DEFAULT_STR, 1.0)
                f.profiles.putCoordinate(Prefs.Key.LON_DEFAULT, Prefs.Key.LON_DEFAULT_STR, 2.0)
                requests = f.click()
            }
            joinRequests(requests)
            awaitCoordinates(scenario, f, "40.5", "-3.2")
            scenario.onActivity {
                assertEquals(1.0, f.profiles.getCoordinate(Prefs.Key.LAT_DEFAULT, Prefs.Key.LAT_DEFAULT_STR, 0f), 0.0)
                assertEquals(2.0, f.profiles.getCoordinate(Prefs.Key.LON_DEFAULT, Prefs.Key.LON_DEFAULT_STR, 0f), 0.0)
                f.binding.btnGuardarCoordenadas.performClick()
                assertEquals(40.5, f.profiles.getCoordinate(Prefs.Key.LAT_DEFAULT, Prefs.Key.LAT_DEFAULT_STR, 0f), 0.0)
                assertEquals(-3.2, f.profiles.getCoordinate(Prefs.Key.LON_DEFAULT, Prefs.Key.LON_DEFAULT_STR, 0f), 0.0)
            }
        }
    }

    @Test fun locationLookupRunsOutsideMainAndKeepsGpsPriority() {
        withFixture({ fix() }) { fixture, scenario ->
            scenario.onActivity { fixture.binding.btnObtenerActuales.performClick() }
            awaitCoordinates(scenario, fixture, "40.5", "-3.2")
            assertEquals(1, fixture.reads.get())
            assertEquals(listOf(LocationManager.GPS_PROVIDER), fixture.providers.toList())
        }
    }

    @Test fun missingGpsFallsBackToNetworkWithoutBlockingMain() {
        withFixture({ index -> if (index == 0) null else fix() }) { fixture, scenario ->
            scenario.onActivity { fixture.binding.btnObtenerActuales.performClick() }
            awaitCoordinates(scenario, fixture, "40.5", "-3.2")
            assertEquals(2, fixture.reads.get())
            assertEquals(listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER), fixture.providers.toList())
        }
    }

    @Test fun repeatedTapsShareOneLookupAndUserEditsSurviveItsResult() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        withFixture({ entered.countDown(); check(release.await(5, TimeUnit.SECONDS)); fix() }) { f, scenario ->
            try {
                var requests = emptySet<Job>()
                scenario.onActivity { requests = f.click(); f.click() }
                assertTrue(entered.await(5, TimeUnit.SECONDS))
                scenario.onActivity { f.binding.etLatDefault.setText("12.345") }
                release.countDown()
                joinRequests(requests)
                scenario.onActivity {
                    assertEquals("12.345", f.binding.etLatDefault.text.toString())
                    assertEquals("2.0", f.binding.etLonDefault.text.toString())
                }
                assertEquals(1, f.reads.get())
            } finally { release.countDown() }
        }
    }

    @Test fun leavingTheTabCancelsTheRequestAndCachedReentryStillWorks() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        withFixture({ index ->
            if (index == 0) { entered.countDown(); check(release.await(5, TimeUnit.SECONDS)); null }
            else fix()
        }) { f, scenario ->
            try {
                var requests = emptySet<Job>()
                scenario.onActivity { requests = f.click() }
                assertTrue(entered.await(5, TimeUnit.SECONDS))
                scenario.onActivity { f.hide() }
                release.countDown()
                joinRequests(requests)
                scenario.onActivity {
                    assertEquals("1.0", f.binding.etLatDefault.text.toString())
                    assertEquals("2.0", f.binding.etLonDefault.text.toString())
                    assertEquals("Cancellation must skip the network fallback", 1, f.reads.get())
                    f.show()
                    requests = f.click()
                }
                joinRequests(requests)
                awaitCoordinates(scenario, f, "40.5", "-3.2")
            } finally { release.countDown() }
        }
    }

    @Test fun immediateReentryKeepsItsListenersWhenThePreviousIpcFinishes() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        withFixture({ index ->
            if (index == 0) { entered.countDown(); check(release.await(5, TimeUnit.SECONDS)); null }
            else fix()
        }) { f, scenario ->
            try {
                var oldRequest = emptySet<Job>()
                var replacement = emptySet<Job>()
                scenario.onActivity { oldRequest = f.click() }
                assertTrue(entered.await(5, TimeUnit.SECONDS))
                scenario.onActivity {
                    f.hide()
                    f.show()
                    replacement = f.click()
                }
                joinRequests(replacement)
                awaitCoordinates(scenario, f, "40.5", "-3.2")
                release.countDown()
                joinRequests(oldRequest)
                scenario.onActivity {
                    f.binding.etLatDefault.setText("1.0")
                    f.binding.etLonDefault.setText("2.0")
                    replacement = f.click()
                }
                joinRequests(replacement)
                awaitCoordinates(scenario, f, "40.5", "-3.2")
                assertEquals("The cancelled GPS read must not query network", 3, f.reads.get())
            } finally { release.countDown() }
        }
    }

    @Test fun pausedActivityDiscardsTheLateResultAndResumesItsButton() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        withFixture({ entered.countDown(); check(release.await(5, TimeUnit.SECONDS)); fix() }) { f, scenario ->
            try {
                var requests = emptySet<Job>()
                scenario.onActivity { requests = f.click() }
                assertTrue(entered.await(5, TimeUnit.SECONDS))
                scenario.moveToState(Lifecycle.State.CREATED)
                release.countDown()
                joinRequests(requests)
                scenario.onActivity { assertEquals("1.0", f.binding.etLatDefault.text.toString()) }
                scenario.moveToState(Lifecycle.State.RESUMED)
                scenario.onActivity { requests = f.click() }
                joinRequests(requests)
                awaitCoordinates(scenario, f, "40.5", "-3.2")
            } finally { release.countDown() }
        }
    }

    @Test fun deniedPermissionDoesNotQueryTheLocationService() {
        withFixture({ error("Permission must be checked before location IPC") }) { f, scenario ->
            scenario.onActivity {
                f.permissionGranted = false
                f.click()
                assertEquals("1.0", f.binding.etLatDefault.text.toString())
            }
            assertEquals(0, f.reads.get())
        }
    }

    @Test fun savingCoordinatesCancelsThePendingLookupAndPreservesTheSavedValues() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        withFixture({ entered.countDown(); check(release.await(5, TimeUnit.SECONDS)); fix() }) { f, scenario ->
            try {
                var requests = emptySet<Job>()
                scenario.onActivity { requests = f.click() }
                assertTrue(entered.await(5, TimeUnit.SECONDS))
                scenario.onActivity { f.binding.btnGuardarCoordenadas.performClick() }
                release.countDown()
                joinRequests(requests)
                scenario.onActivity {
                    assertEquals("1.0", f.binding.etLatDefault.text.toString())
                    assertEquals("2.0", f.binding.etLonDefault.text.toString())
                    assertEquals(1.0, f.profiles.getCoordinate(Prefs.Key.LAT_DEFAULT, Prefs.Key.LAT_DEFAULT_STR, 0f), 0.0)
                    assertEquals(2.0, f.profiles.getCoordinate(Prefs.Key.LON_DEFAULT, Prefs.Key.LON_DEFAULT_STR, 0f), 0.0)
                }
            } finally { release.countDown() }
        }
    }

    @Test fun revokedPermissionLeavesTheEditorIntactAndAllowsRetry() {
        withFixture({ index -> if (index == 0) throw SecurityException("permission revoked") else fix() }) { f, scenario ->
            var requests = emptySet<Job>()
            scenario.onActivity { requests = f.click() }
            joinRequests(requests)
            scenario.onActivity {
                assertEquals("1.0", f.binding.etLatDefault.text.toString())
                requests = f.click()
            }
            joinRequests(requests)
            awaitCoordinates(scenario, f, "40.5", "-3.2")
        }
    }

    @Test fun noCachedLocationLeavesTheEditorIntact() {
        withFixture({ null }) { f, scenario ->
            var requests = emptySet<Job>()
            scenario.onActivity { requests = f.click() }
            joinRequests(requests)
            scenario.onActivity {
                assertEquals("1.0", f.binding.etLatDefault.text.toString())
                assertEquals("2.0", f.binding.etLonDefault.text.toString())
            }
            assertEquals(2, f.reads.get())
        }
    }

    private fun fix() = Location(LocationManager.GPS_PROVIDER).apply {
        latitude = 40.5
        longitude = -3.2
        time = System.currentTimeMillis()
    }

    private fun awaitCoordinates(scenario: ActivityScenario<MapSettingsTestActivity>, fixture: Fixture,
                                 latitude: String, longitude: String) {
        val deadline = SystemClock.elapsedRealtime() + 5_000L
        var matches = false
        while (!matches && SystemClock.elapsedRealtime() < deadline) {
            scenario.onActivity {
                matches = fixture.binding.etLatDefault.text.toString() == latitude &&
                    fixture.binding.etLonDefault.text.toString() == longitude
            }
            if (!matches) SystemClock.sleep(10L)
        }
        assertTrue("Location result did not reach the visible editor", matches)
    }

    private inner class Fixture(val activity: MapSettingsTestActivity, read: (Int) -> Location?) : AutoCloseable {
        val reads = AtomicInteger()
        val providers = CopyOnWriteArrayList<String>()
        var permissionGranted = true
        lateinit var profiles: ProfilePrefsManager
            private set
        private val prefix = "gps_location_${System.nanoTime()}_"
        private val originalBase = activity.baseContext
        private val baseField = ContextWrapper::class.java.getDeclaredField("mBase").apply { isAccessible = true }
        lateinit var binding: TabDisplayGpsBinding
            private set
        private lateinit var lease: Job
        private lateinit var host: SettingsTabHostController
        private lateinit var controller: SettingsGpsController
        private val container = FrameLayout(activity)

        init {
            val serviceType = Class.forName("android.location.ILocationManager")
            val service = Proxy.newProxyInstance(serviceType.classLoader, arrayOf(serviceType)) { _, method, args ->
                check(method.name == "getLastLocation") { "Unexpected location IPC: ${method.name}" }
                assertNotEquals("Location IPC must not block Main", Looper.getMainLooper(), Looper.myLooper())
                val request = requireNotNull(args?.firstOrNull())
                providers += request.javaClass.getMethod("getProvider").invoke(request) as String
                read(reads.getAndIncrement())
            }
            val manager = activity.createConfigurationContext(Configuration())
                .getSystemService(Context.LOCATION_SERVICE) as LocationManager
            LocationManager::class.java.getDeclaredField("mService").apply { isAccessible = true }.set(manager, service)
            val scopedContext = object : ContextWrapper(originalBase) {
                override fun getApplicationContext(): Context = this
                override fun getSharedPreferences(name: String, mode: Int) =
                    super.getSharedPreferences(prefix + name, mode)
                override fun getSystemService(name: String): Any? =
                    if (name == LOCATION_SERVICE) manager else super.getSystemService(name)
                override fun checkPermission(permission: String, pid: Int, uid: Int): Int =
                    if (permission == Manifest.permission.ACCESS_FINE_LOCATION)
                        if (permissionGranted) PackageManager.PERMISSION_GRANTED else PackageManager.PERMISSION_DENIED
                    else super.checkPermission(permission, pid, uid)
            }
            baseField.set(activity, scopedContext)
            try {
                activity.setContentView(container)
                profiles = ProfilePrefsManager(activity)
                controller = SettingsGpsController(activity, profiles) { _, _ -> }
                host = SettingsTabHostController(activity, profiles, SettingsUiStyler(activity, profiles))
                show()
                binding.etLatDefault.setText("1.0")
                binding.etLonDefault.setText("2.0")
            } catch (error: Throwable) {
                baseField.set(activity, originalBase)
                deletePreferences()
                throw error
            }
        }

        fun show() = host.show(container, "gps", R.layout.tab_display_gps,
            onShow = { lease = controller.onShow(TabDisplayGpsBinding.bind(it)); lease },
            init = { binding = TabDisplayGpsBinding.bind(it); controller.bind(binding) })

        fun hide() { host.cancelActiveJob(); container.removeAllViews() }

        fun click(): Set<Job> {
            val before = descendants(lease)
            binding.btnObtenerActuales.performClick()
            return descendants(lease) - before
        }

        override fun close() {
            try { host.clear() } finally {
                baseField.set(activity, originalBase)
                deletePreferences()
            }
        }

        private fun deletePreferences() {
            for (name in listOf(Prefs.FILE, "${Prefs.FILE}_profile_papa", "${Prefs.FILE}_profile_ruben")) {
                originalBase.deleteSharedPreferences(prefix + name)
            }
        }
    }

    private fun withFixture(read: (Int) -> Location?, test: (Fixture, ActivityScenario<MapSettingsTestActivity>) -> Unit) {
        ActivityScenario.launch(MapSettingsTestActivity::class.java).use { scenario ->
            lateinit var fixture: Fixture
            scenario.onActivity { fixture = Fixture(it, read) }
            try { test(fixture, scenario) } finally { scenario.onActivity { fixture.close() } }
        }
    }

    private fun descendants(job: Job): Set<Job> = job.children.flatMap { sequenceOf(it) + descendants(it).asSequence() }.toSet()

    private fun joinRequests(requests: Set<Job>) = runBlocking {
        withTimeout(5_000L) { requests.forEach { it.join() } }
    }
}
