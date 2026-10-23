package com.ruben.launcherruby.ui.home.map

import android.content.Context
import android.content.ContextWrapper
import android.content.res.ColorStateList
import android.graphics.Color
import android.widget.ImageView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.ui.home.telemetry.HomeStatusIconsController
import com.ruben.launcherruby.ui.home.telemetry.HomeStatusIconsState
import com.ruben.launcherruby.hardware.jancar.bluetooth.JancarBluetoothClient
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HomeStatusIconsRuntimeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test fun gpsIconAndCruiseShareOneProviderRead() = withFixture { f ->
        instrumentation.uiAutomation.grantRuntimePermission(
            f.context.packageName, android.Manifest.permission.ACCESS_FINE_LOCATION
        )
        onMain {
            bluetoothSnapshot().value = bluetoothSnapshot().value.copy(a2dpConnected = true)
            f.controller.bindIcons(f.icon, null) {}
        }
        f.joinSample()
        assertEquals("GPS icon and Cruise must use the same provider sample", 1, f.context.gpsReads.get())
    }

    @Test fun gpsIconWithoutPermissionDoesNotReadProvider() = withFixture { f ->
        onMain {
            f.context.denyLocationPermission = true
            f.controller.bindIcons(f.icon, null)
        }
        f.joinSample()
        assertEquals(0, f.context.gpsReads.get())
        assertEquals(Color.parseColor("#555555"), f.icon.imageTintList!!.defaultColor)
    }

    @Test fun cruiseUsesTheSameOffMainOemSampleAndClearsItsRendererOnDetach() = withFixture { f ->
        var sample: HomeStatusIconsState? = null
        onMain {
            bluetoothSnapshot().value = bluetoothSnapshot().value.copy(a2dpConnected = true)
            f.controller.bindIcons(null, null) {
                assertEquals(android.os.Looper.getMainLooper(), android.os.Looper.myLooper())
                sample = it
            }
        }
        f.joinSample()
        assertEquals(com.ruben.launcherruby.hardware.jancar.bluetooth.BluetoothConnectionState.CONNECTED, sample?.bluetooth)
        assertEquals(0, f.context.bluetoothReads.get())
        assertEquals(1, f.context.gpsReads.get())
        onMain {
            f.controller.detach()
            assertNull(f.field("onStatusIconsSampled"))
        }
    }

    @Test fun missingIconsDoNotReadServicesAndBluetoothOnlyDoesNotReadGps() = withFixture { f ->
        onMain { repeat(10) { f.controller.updateStatusIcons() } }
        assertEquals(0, f.context.bluetoothReads.get())
        assertEquals(0, f.context.gpsReads.get())
        onMain { f.controller.bindIcons(null, f.icon) }
        assertTrue(f.context.started[0].await(3, TimeUnit.SECONDS))
        f.context.release[0].countDown()
        f.joinSample()
        assertEquals(1, f.context.bluetoothReads.get())
        assertEquals(0, f.context.gpsReads.get())
        assertNotEquals(Color.MAGENTA, f.icon.imageTintList!!.defaultColor)
        onMain { f.controller.bindIcons(f.icon, null) }
        f.joinSample()
        assertEquals(1, f.context.bluetoothReads.get())
    }

    @Test fun oemConnectionColorsBluetoothWithoutConsultingAndroid() = withFixture { f ->
        onMain {
            val snapshot = bluetoothSnapshot()
            snapshot.value = snapshot.value.copy(a2dpConnected = true)
            f.controller.bindIcons(null, f.icon)
        }
        f.joinSample()
        assertEquals(0, f.context.bluetoothReads.get())
        assertEquals(Color.parseColor("#2196F3"), f.icon.imageTintList!!.defaultColor)
    }

    @Test fun slowBinderCoalescesRequestsAndRebindingRejectsOldDelivery() = withFixture { f ->
        onMain { f.controller.bindIcons(null, f.icon) }
        assertTrue(f.context.started[0].await(3, TimeUnit.SECONDS))
        lateinit var replacement: ImageView
        onMain {
            repeat(20) { f.controller.updateStatusIcons() }
            replacement = ImageView(f.context).apply { imageTintList = ColorStateList.valueOf(Color.MAGENTA) }
            f.controller.bindIcons(null, replacement)
        }
        assertEquals(1, f.context.bluetoothReads.get())
        f.context.release[0].countDown()
        assertTrue(f.context.started[1].await(3, TimeUnit.SECONDS))
        onMain {
            assertEquals(Color.MAGENTA, f.icon.imageTintList!!.defaultColor)
            assertEquals(Color.MAGENTA, replacement.imageTintList!!.defaultColor)
        }
        f.context.release[1].countDown()
        f.joinSample()
        assertEquals(2, f.context.bluetoothReads.get())
        assertNotEquals(Color.MAGENTA, replacement.imageTintList!!.defaultColor)
        assertEquals(Color.MAGENTA, f.icon.imageTintList!!.defaultColor)
    }

    @Test fun stoppedScreenRejectsPendingDeliveryAndResumesWithoutOverlappingBinder() = withFixture { f ->
        onMain { f.controller.bindIcons(null, f.icon) }
        assertTrue(f.context.started[0].await(3, TimeUnit.SECONDS))
        onMain {
            f.owner.registry.currentState = Lifecycle.State.CREATED
            f.controller.invalidate()
            repeat(10) { f.controller.updateStatusIcons() }
        }
        f.context.release[0].countDown()
        f.joinSample()
        assertEquals(1, f.context.bluetoothReads.get())
        assertEquals(Color.MAGENTA, f.icon.imageTintList!!.defaultColor)
        onMain {
            f.owner.registry.currentState = Lifecycle.State.RESUMED
            f.controller.updateStatusIcons()
        }
        assertTrue(f.context.started[1].await(3, TimeUnit.SECONDS))
        f.context.release[1].countDown()
        f.joinSample()
        assertNotEquals(Color.MAGENTA, f.icon.imageTintList!!.defaultColor)
    }

    @Test fun stoppingDuringPermissionReadSkipsAllServices() = withFixture { f ->
        f.context.blockPermission = true
        f.context.release.forEach { it.countDown() }
        onMain { f.controller.bindIcons(f.icon, null) {} }
        assertTrue(f.context.permissionStarted.await(3, TimeUnit.SECONDS))
        onMain { f.owner.registry.currentState = Lifecycle.State.CREATED }
        f.context.permissionRelease.countDown()
        f.joinSample()
        assertEquals(0, f.context.gpsReads.get())
        assertEquals(0, f.context.bluetoothReads.get())
        assertEquals(0, f.context.wifiReads.get())
        assertEquals(Color.MAGENTA, f.icon.imageTintList!!.defaultColor)
    }

    @Test fun stoppingDuringGpsReadSkipsRemainingServicesAndPublication() = withFixture { f ->
        var rendered = 0
        f.context.blockGps = true
        f.context.release.forEach { it.countDown() }
        onMain { f.controller.bindIcons(null, null) { rendered++ } }
        assertTrue(f.context.gpsStarted.await(3, TimeUnit.SECONDS))
        onMain { f.owner.registry.currentState = Lifecycle.State.CREATED }
        f.context.gpsRelease.countDown()
        f.joinSample()
        assertEquals(0, f.context.bluetoothReads.get())
        assertEquals(0, f.context.wifiReads.get())
        assertEquals(0, rendered)
    }

    @Test fun stoppingDuringBluetoothReadSkipsWifiAndPublication() = withFixture { f ->
        var rendered = 0
        onMain { f.controller.bindIcons(null, null) { rendered++ } }
        assertTrue(f.context.started[0].await(3, TimeUnit.SECONDS))
        onMain { f.owner.registry.currentState = Lifecycle.State.CREATED }
        f.context.release[0].countDown()
        f.joinSample()
        assertEquals(0, f.context.wifiReads.get())
        assertEquals(0, rendered)
    }

    @Test fun rebindDuringGpsReadSkipsRetiredServicesAndStillSamplesTheNewBinding() = withFixture { f ->
        f.context.blockGps = true
        f.context.release.forEach { it.countDown() }
        var retiredRenders = 0
        onMain { f.controller.bindIcons(null, null) { retiredRenders++ } }
        assertTrue(f.context.gpsStarted.await(3, TimeUnit.SECONDS))
        onMain { f.controller.bindIcons(null, f.icon) }
        f.context.gpsRelease.countDown()
        f.joinSample()
        assertEquals(1, f.context.gpsReads.get())
        assertEquals("Only the new Bluetooth binding should query Android", 1, f.context.bluetoothReads.get())
        assertEquals(0, f.context.wifiReads.get())
        assertEquals(0, retiredRenders)
        assertNotEquals(Color.MAGENTA, f.icon.imageTintList!!.defaultColor)
    }

    private class Owner : LifecycleOwner {
        val registry = LifecycleRegistry(this)
        override val lifecycle: Lifecycle get() = registry
    }

    private class BlockingContext(base: Context) : ContextWrapper(base) {
        var denyLocationPermission = false
        val bluetoothReads = AtomicInteger()
        val gpsReads = AtomicInteger()
        val wifiReads = AtomicInteger()
        @Volatile var blockGps = false
        @Volatile var blockPermission = false
        val permissionStarted = CountDownLatch(1)
        val permissionRelease = CountDownLatch(1)
        val gpsStarted = CountDownLatch(1)
        val gpsRelease = CountDownLatch(1)
        val started = List(2) { CountDownLatch(1) }
        val release = List(2) { CountDownLatch(1) }
        override fun checkPermission(permission: String, pid: Int, uid: Int): Int {
            if (blockPermission && permission == android.Manifest.permission.ACCESS_FINE_LOCATION) {
                permissionStarted.countDown()
                check(permissionRelease.await(5, TimeUnit.SECONDS))
            }
            return if (denyLocationPermission && permission == android.Manifest.permission.ACCESS_FINE_LOCATION)
                android.content.pm.PackageManager.PERMISSION_DENIED
            else super.checkPermission(permission, pid, uid)
        }

        override fun getSystemService(name: String): Any? {
            if (name in listOf(BLUETOOTH_SERVICE, LOCATION_SERVICE, CONNECTIVITY_SERVICE))
                assertNotEquals(android.os.Looper.getMainLooper(), android.os.Looper.myLooper())
            if (name == BLUETOOTH_SERVICE) {
                val index = bluetoothReads.getAndIncrement()
                if (index < 2) {
                    started[index].countDown()
                    check(release[index].await(5, TimeUnit.SECONDS))
                }
                return null
            }
            if (name == LOCATION_SERVICE) {
                gpsReads.incrementAndGet()
                if (blockGps) {
                    gpsStarted.countDown()
                    check(gpsRelease.await(5, TimeUnit.SECONDS))
                }
            }
            if (name == CONNECTIVITY_SERVICE) wifiReads.incrementAndGet()
            return super.getSystemService(name)
        }
    }

    private inner class Fixture {
        val owner = Owner().apply { registry.currentState = Lifecycle.State.RESUMED }
        val context = BlockingContext(instrumentation.targetContext)
        val icon = ImageView(context).apply { imageTintList = ColorStateList.valueOf(Color.MAGENTA) }
        val controller = HomeStatusIconsController(
            context, context.getSharedPreferences("status-icons-test", Context.MODE_PRIVATE), owner,
            isActivityDestroyed = { false }, gpsQuality = {
                assertEquals(android.os.Looper.getMainLooper(), android.os.Looper.myLooper())
                null
            }
        )
        fun field(name: String): Any? = controller.javaClass.getDeclaredField(name)
            .apply { isAccessible = true }.get(controller)

        fun joinSample() {
            var job: Job? = null
            onMain {
                job = field("statusIconJob") as? Job
            }
            runBlocking { withTimeout(5_000L) { job?.join() } }
            instrumentation.waitForIdleSync()
        }
    }

    private fun withFixture(block: (Fixture) -> Unit) {
        val snapshot = bluetoothSnapshot()
        val saved = snapshot.value
        lateinit var fixture: Fixture
        onMain { snapshot.value = saved.copy(a2dpConnected = false); fixture = Fixture() }
        try { block(fixture) } finally {
            fixture.context.permissionRelease.countDown()
            fixture.context.gpsRelease.countDown()
            fixture.context.release.forEach { it.countDown() }
            fixture.joinSample()
            onMain {
                fixture.controller.detach()
                fixture.owner.registry.currentState = Lifecycle.State.DESTROYED
                snapshot.value = saved
            }
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun bluetoothSnapshot() = JancarBluetoothClient.javaClass.getDeclaredField("_snapshot")
        .apply { isAccessible = true }.get(JancarBluetoothClient) as MutableStateFlow<JancarBluetoothClient.BtSnapshot>

    private fun onMain(block: () -> Unit) {
        instrumentation.runOnMainSync(block)
        instrumentation.waitForIdleSync()
    }
}
