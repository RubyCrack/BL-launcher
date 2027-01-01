package com.ruben.launcherruby.ui.home.dashboard

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.location.Location
import android.os.Looper
import android.os.SystemClock
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.widget.ImageView
import android.widget.TextView
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.lifecycleScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.R
import com.ruben.launcherruby.databinding.ActivityHomeBinding
import com.ruben.launcherruby.features.maps.location.GnssFixQuality
import com.ruben.launcherruby.features.maps.location.GnssSignalSnapshot
import com.ruben.launcherruby.testing.MotionTestActivity
import com.ruben.launcherruby.ui.activities.HomeActivity
import com.ruben.launcherruby.ui.home.HomeViews
import com.ruben.launcherruby.ui.home.map.HomeGpsStatus
import com.ruben.launcherruby.ui.views.ClassicSpeedometerView
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class ClassicGpsValidityTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = ContextThemeWrapper(instrumentation.targetContext, R.style.Theme_LauncherRuby)
    private val signal = GnssSignalSnapshot(GnssFixQuality.LOCKED, 7, 35f)

    @Test fun initialAndClearedCompassHaveNoDirectionalInkWhileZeroIsValidNorth() = instrumentation.runOnMainSync {
        val view = ClassicSpeedometerView(context)
        view.layout(0, 0, 400, 260)
        fun pixels(): IntArray {
            val bitmap = Bitmap.createBitmap(400, 260, Bitmap.Config.ARGB_8888)
            return try {
                view.draw(Canvas(bitmap))
                IntArray(400 * 260).also { bitmap.getPixels(it, 0, 400, 0, 0, 400, 260) }
            } finally { bitmap.recycle() }
        }
        assertNull(field(view, "targetBearing"))
        assertNull(field(view, "renderedBearing"))
        val absent = pixels()
        view.setBearing(0f)
        assertEquals(0f, field(view, "targetBearing"))
        assertFalse("Real North must draw the tape and pointer", absent.contentEquals(pixels()))
        view.setBearing(null)
        assertNull(field(view, "renderedBearing"))
        assertArrayEquals("Clearing heading must erase both tape and pointer", absent, pixels())
    }

    @Test fun unavailableBearingCancelsAnAttachedAnimatorImmediately() {
        val activity = instrumentation.startActivitySync(Intent(instrumentation.targetContext, MotionTestActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MotionTestActivity
        lateinit var view: ClassicSpeedometerView
        try {
            instrumentation.runOnMainSync {
                view = ClassicSpeedometerView(activity)
                activity.setContentView(view)
            }
            instrumentation.waitForIdleSync()
            instrumentation.runOnMainSync {
                view.setBearing(90f)
                view.setBearing(180f)
                assertEquals(true, field(view, "bearingAnimActive"))
                view.setBearing(null)
                assertEquals(false, field(view, "bearingAnimActive"))
                assertNull(field(view, "targetBearing"))
                assertNull(field(view, "renderedBearing"))
            }
            SystemClock.sleep(350L)
            instrumentation.runOnMainSync {
                assertNull(field(view, "renderedBearing"))
                view.setBearing(0f)
                assertEquals(0f, field(view, "renderedBearing"))
                assertEquals("Recovery must not animate from a fictitious heading", false, field(view, "bearingAnimActive"))
            }
        } finally { instrumentation.runOnMainSync { activity.finish() } }
    }

    @Test fun nonFiniteHeadingClearsAFormerlyValidDirection() = instrumentation.runOnMainSync {
        val view = ClassicSpeedometerView(context)
        for (invalid in listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)) {
            view.setBearing(90f)
            view.setBearing(invalid)
            assertNull(field(view, "targetBearing"))
            assertNull(field(view, "renderedBearing"))
        }
    }

    @Test fun speedAndAccessibilityRemainImmediateAcrossBearingInvalidation() = instrumentation.runOnMainSync {
        val view = ClassicSpeedometerView(context)
        view.setSpeed(42)
        view.setBearing(90f)
        view.setBearing(null)
        assertEquals("42", (field(view, "state") as ClassicSpeedometerState).displayText)
        assertTrue(view.contentDescription.toString().contains("42"))
        view.setSpeedUnit(false)
        assertEquals("26", (field(view, "state") as ClassicSpeedometerState).displayText)
        assertTrue(view.contentDescription.toString().contains("millas"))
        view.setSpeed(null)
        assertEquals(context.getString(R.string.classic_speedometer_no_data), view.contentDescription)
    }

    @Test fun freshnessInvalidatesTheVisibleRowAndHeadingEvenAfterPause() = instrumentation.runOnMainSync {
        val binding = ActivityHomeBinding.inflate(LayoutInflater.from(context))
        val owner = Owner()
        val controller = HomeClassicDashboardController(context, owner.lifecycleScope, binding, HomeViews()) {}
        try {
            controller.bindShell()
            controller.onGnssSignal(signal)
            assertEquals("Sin fix", binding.txtGpsDetail.text.toString())
            val unavailable = mapOf(
                HomeGpsStatus.STALE to "Sin fix",
                HomeGpsStatus.INACTIVE to "Sin fix",
                HomeGpsStatus.WAITING to "Sin fix",
                HomeGpsStatus.DISABLED to "Desactivado",
                HomeGpsStatus.PERMISSION_REQUIRED to "Sin permiso",
                HomeGpsStatus.PROVIDERS_DISABLED to "Ubicación apagada",
                HomeGpsStatus.UNAVAILABLE to "Sin servicio"
            )
            for ((status, expected) in unavailable) {
                controller.onGpsStatus(HomeGpsStatus.FRESH)
                controller.renderBearing(90f)
                assertTrue(binding.txtGpsDetail.text.toString().contains("7 sat"))
                controller.onGpsStatus(status)
                assertEquals(expected, binding.txtGpsDetail.text.toString())
                assertNull(field(binding.classicSpeedometer, "targetBearing"))
            }
            controller.onGpsStatus(HomeGpsStatus.FRESH)
            controller.renderBearing(0f)
            controller.pause()
            assertNull(field(binding.classicSpeedometer, "renderedBearing"))
            assertEquals("Sin fix", binding.txtGpsDetail.text.toString())
            controller.onGnssSignal(signal)
            assertEquals("Sin fix", binding.txtGpsDetail.text.toString())
        } finally { controller.destroy(); owner.lifecycleScope.cancel() }
    }

    @Test fun coordinatorForwardsMissingBearingAndStatusToTheSelectedClassic() = instrumentation.runOnMainSync {
        val home = HomeActivity()
        val coordinator = home.dashboardCoordinator
        coordinator.attach(home)
        val owner = Owner()
        val binding = ActivityHomeBinding.inflate(LayoutInflater.from(context))
        val controller = HomeClassicDashboardController(context, owner.lifecycleScope, binding, HomeViews()) {}
        setField(coordinator, "activeDashboard", controller)
        try {
            controller.bindShell()
            invoke(coordinator, "onGnssSignalChanged", GnssSignalSnapshot::class.java, signal)
            invoke(coordinator, "onGpsStatusChanged", HomeGpsStatus::class.java, HomeGpsStatus.FRESH)
            val location = Location("test").apply { bearing = 0f; speed = 1f }
            invoke(coordinator, "onGpsLocationChanged", Location::class.java, location)
            assertEquals(0f, field(binding.classicSpeedometer, "targetBearing"))
            location.speed = 0f
            invoke(coordinator, "onGpsLocationChanged", Location::class.java, location)
            assertNull("Stationary GPS must not display a heading", field(binding.classicSpeedometer, "targetBearing"))
            location.speed = 0.5f
            invoke(coordinator, "onGpsLocationChanged", Location::class.java, location)
            assertNull("The movement threshold is exclusive", field(binding.classicSpeedometer, "targetBearing"))
            location.speed = 0.51f
            invoke(coordinator, "onGpsLocationChanged", Location::class.java, location)
            assertEquals(0f, field(binding.classicSpeedometer, "targetBearing"))
            location.removeSpeed()
            invoke(coordinator, "onGpsLocationChanged", Location::class.java, location)
            assertNull("A bearing without GPS speed must not be displayed", field(binding.classicSpeedometer, "targetBearing"))
            location.speed = 1f
            location.removeBearing()
            invoke(coordinator, "onGpsLocationChanged", Location::class.java, location)
            assertNull(field(binding.classicSpeedometer, "targetBearing"))
            location.bearing = 90f
            invoke(coordinator, "onGpsLocationChanged", Location::class.java, location)
            invoke(coordinator, "onGpsStatusChanged", HomeGpsStatus::class.java, HomeGpsStatus.STALE)
            assertEquals("Sin fix", binding.txtGpsDetail.text.toString())
            assertNull(field(binding.classicSpeedometer, "renderedBearing"))
            coordinator.prepareDestroy()
            invoke(coordinator, "onGpsLocationChanged", Location::class.java, location)
            assertNull(field(binding.classicSpeedometer, "targetBearing"))
        } finally { coordinator.detach(); owner.lifecycleScope.cancel() }
    }

    @Test fun slowIoCannotRestoreExpiredGps() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val calls = AtomicInteger()
        val gpsWrites = AtomicInteger()
        lateinit var owner: Owner
        lateinit var controller: HomeClassicConnectivityController
        lateinit var gps: HomeClassicConnectivityController.RowViews
        lateinit var bluetooth: HomeClassicConnectivityController.RowViews
        instrumentation.runOnMainSync {
            owner = Owner()
            fun row() = HomeClassicConnectivityController.RowViews(ImageView(context), TextView(context), TextView(context))
            gps = row(); bluetooth = row()
            gps.detail.doAfterTextChanged { gpsWrites.incrementAndGet() }
            controller = HomeClassicConnectivityController(context, owner.lifecycleScope, bluetooth, row(), gps) {
                assertNotSame(Looper.getMainLooper(), Looper.myLooper())
                val call = calls.incrementAndGet()
                if (call == 1) {
                    entered.countDown()
                    check(release.await(3, TimeUnit.SECONDS))
                }
                ClassicConnectionRow("Bluetooth", "sample $call", ClassicSignalLevel.GOOD) to
                    ClassicConnectionRow("Wi-Fi", "sample $call", ClassicSignalLevel.GOOD)
            }
            controller.onGnssSignal(signal)
            controller.onGpsStatus(HomeGpsStatus.FRESH)
            controller.start()
        }
        try {
            assertTrue(entered.await(3, TimeUnit.SECONDS))
            instrumentation.runOnMainSync {
                gpsWrites.set(0)
                controller.onGpsStatus(HomeGpsStatus.STALE)
                repeat(5) { controller.onGnssSignal(signal) }
                assertEquals("Sin fix", gps.detail.text.toString())
            }
            release.countDown()
            await { bluetooth.detail.text.toString() == "sample 1" }
            instrumentation.runOnMainSync {
                assertEquals("Sin fix", gps.detail.text.toString())
                assertEquals("Only the change to stale should redraw GPS", 1, gpsWrites.get())
                controller.stop()
                owner.lifecycleScope.cancel()
            }
            val stoppedCalls = calls.get()
            SystemClock.sleep(100L)
            assertEquals(stoppedCalls, calls.get())
        } finally {
            release.countDown()
            instrumentation.runOnMainSync { controller.stop(); owner.lifecycleScope.cancel() }
        }
    }

    @Test fun destroyStillReleasesConnectivityAndVolumeWhenGpsRenderingFails() {
        lateinit var worker: Thread
        instrumentation.runOnMainSync {
            val owner = Owner()
            val binding = ActivityHomeBinding.inflate(LayoutInflater.from(context))
            val controller = HomeClassicDashboardController(context, owner.lifecycleScope, binding, HomeViews()) {}
            val volume = field(controller, "volumeController") as HomeMediaVolumeController
            val connectivity = requireNotNull(field(controller, "connectivityController"))
            val failure = IllegalStateException("GPS row failed")
            try {
                controller.bindShell()
                controller.start()
                worker = field(volume, "workerThread") as Thread
                assertEquals(true, field(volume, "receiverRegistered"))
                controller.onGpsStatus(HomeGpsStatus.DISABLED)
                binding.txtGpsDetail.doAfterTextChanged { throw failure }
                assertSame(failure, runCatching { controller.destroy() }.exceptionOrNull())
                assertEquals(false, field(volume, "receiverRegistered"))
                assertEquals(true, field(volume, "released"))
                assertNull(field(volume, "workerThread"))
                assertNull(field(connectivity, "periodicJob"))
                assertNull(field(connectivity, "gpsViews"))
                assertFalse(binding.rowWifi.hasOnClickListeners())
            } finally {
                volume.release()
                owner.lifecycleScope.cancel()
            }
        }
        worker.join(3_000)
        assertFalse("Volume thread survived destruction", worker.isAlive)
    }

    @Test fun releaseDuringIoDropsRowsAndPreventsRestartOrLatePublication() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        lateinit var owner: Owner
        lateinit var controller: HomeClassicConnectivityController
        lateinit var bluetooth: HomeClassicConnectivityController.RowViews
        instrumentation.runOnMainSync {
            owner = Owner()
            fun row() = HomeClassicConnectivityController.RowViews(ImageView(context), TextView(context), TextView(context))
            bluetooth = row()
            controller = HomeClassicConnectivityController(context, owner.lifecycleScope, bluetooth, row(), row()) {
                entered.countDown()
                check(release.await(5, TimeUnit.SECONDS))
                val sample = ClassicConnectionRow("Bluetooth", "obsolete", ClassicSignalLevel.GOOD)
                sample to sample
            }
            controller.start()
        }
        try {
            assertTrue(entered.await(3, TimeUnit.SECONDS))
            instrumentation.runOnMainSync {
                controller.release()
                controller.start()
                for (name in listOf("bluetoothViews", "wifiViews", "gpsViews", "periodicJob")) {
                    assertNull(name, field(controller, name))
                }
            }
            release.countDown()
            await { owner.lifecycleScope.coroutineContext[Job]!!.children.none() }
            instrumentation.runOnMainSync { assertEquals("", bluetooth.detail.text.toString()) }
        } finally {
            release.countDown()
            instrumentation.runOnMainSync { owner.lifecycleScope.cancel() }
        }
    }

    @Test fun restartingDuringIoRejectsOldPublicationWithoutOverlappingSamples() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val calls = AtomicInteger()
        val publications = mutableListOf<String>()
        lateinit var owner: Owner
        lateinit var controller: HomeClassicConnectivityController
        lateinit var bluetooth: HomeClassicConnectivityController.RowViews
        instrumentation.runOnMainSync {
            owner = Owner()
            fun row() = HomeClassicConnectivityController.RowViews(ImageView(context), TextView(context), TextView(context))
            bluetooth = row()
            bluetooth.detail.addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { publications += s.toString() }
                override fun afterTextChanged(s: android.text.Editable?) {}
            })
            controller = HomeClassicConnectivityController(context, owner.lifecycleScope, bluetooth, row(), row()) {
                val call = calls.incrementAndGet()
                if (call == 1) {
                    entered.countDown()
                    check(release.await(3, TimeUnit.SECONDS))
                }
                ClassicConnectionRow("Bluetooth", "sample $call", ClassicSignalLevel.GOOD) to
                    ClassicConnectionRow("Wi-Fi", "sample $call", ClassicSignalLevel.GOOD)
            }
            controller.start()
        }
        try {
            assertTrue(entered.await(3, TimeUnit.SECONDS))
            instrumentation.runOnMainSync { controller.stop(); controller.start() }
            assertEquals("Restart must wait for the in-flight Binder sample", 1, calls.get())
            release.countDown()
            await { bluetooth.detail.text.toString() == "sample 2" }
            instrumentation.runOnMainSync {
                assertEquals(listOf("sample 2"), publications)
                owner.lifecycleScope.cancel()
            }
            SystemClock.sleep(3_100L)
            assertEquals("Lifecycle cancellation must stop the cadence", 2, calls.get())
        } finally {
            release.countDown()
            instrumentation.runOnMainSync { controller.stop(); owner.lifecycleScope.cancel() }
        }
    }

    private fun await(condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 3_000L
        var satisfied = false
        while (!satisfied && SystemClock.uptimeMillis() < deadline) {
            instrumentation.runOnMainSync { satisfied = condition() }
            if (!satisfied) SystemClock.sleep(20L)
        }
        assertTrue("Timed out waiting for a controller publication", satisfied)
    }

    private class Owner : LifecycleOwner {
        override val lifecycle = LifecycleRegistry(this).apply { currentState = Lifecycle.State.RESUMED }
    }
    private fun field(owner: Any, name: String): Any? = owner.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(owner)
    private fun setField(owner: Any, name: String, value: Any) = owner.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(owner, value)
    private fun invoke(owner: HomeDashboardCoordinator, name: String, type: Class<*>, value: Any) {
        owner.javaClass.getDeclaredMethod("${name}\$app", type).apply { isAccessible = true }.invoke(owner, value)
    }
}
