package com.ruben.launcherruby.ui.home.map

import android.app.Application
import android.location.Location
import android.os.SystemClock
import android.view.View
import android.widget.FrameLayout
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.thermal.ThermalLevel
import com.ruben.launcherruby.features.maps.MapDiagnostics
import com.ruben.launcherruby.features.maps.MapManager
import com.ruben.launcherruby.ui.activities.HomeActivity
import com.ruben.launcherruby.utils.JancarMcuEventMonitor
import com.ruben.launcherruby.utils.McuState
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class HomeMapPresentationControllerStartupTest {

    @Test
    fun initializeIfSafeEnforcesPreconditionsBeforeProceeding() {
        val context = RuntimeEnvironment.getApplication()
        val testScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        var finishing = false
        var destroyed = false
        val home = mockk<HomeActivity>(relaxed = true) {
            every { applicationContext } returns context
            every { homeScope } returns testScope
            every { isFinishing } answers { finishing }
            every { isDestroyed } answers { destroyed }
        }
        val lifecycle = LifecycleRegistry(home)
        every { home.lifecycle } returns lifecycle

        val controller = HomeMapPresentationController {
            MapDiagnostics.Environment(
                apiKeyPresent = true,
                playServicesOk = true,
                playServicesStatus = "OK",
                internetLikelyOk = true
            )
        }
        try {
            controller.attach(
                activity = home,
                root = FrameLayout(context),
                dashboardType = "performance",
                cardMapEnabled = false,
                inflateCardMap = { false },
                onPanelBound = {},
                onMapSubmitted = {},
                onPhase = { _, _ -> },
                onInitialized = {},
                motionAllowed = { false },
                thermalLevel = { ThermalLevel.NORMAL },
                radarRecords = { emptyList() },
                applyMotion = {}
            )

            // Missing firstFrameReached / initializationPending / STARTED lifecycle.
            assertFalse(controller.initializeIfSafe())

            setFlag(controller, "firstFrameReached", true)
            setFlag(controller, "initializationPending", true)
            lifecycle.currentState = Lifecycle.State.CREATED
            assertFalse(controller.initializeIfSafe())

            lifecycle.currentState = Lifecycle.State.STARTED
            finishing = true
            assertFalse(controller.initializeIfSafe())

            finishing = false
            destroyed = true
            assertFalse(controller.initializeIfSafe())

            destroyed = false
            setFlag(controller, "initializationPending", false)
            assertFalse(controller.initializeIfSafe())

            setFlag(controller, "initializationPending", true)
            assertTrue(controller.initializeIfSafe())
            // Second attempt is rejected because initializationPending was consumed.
            assertFalse(controller.initializeIfSafe())
        } finally {
            controller.detach()
            testScope.cancel()
        }
    }

    @Test
    fun resumePresentationRechecksReverseAndPowerBeforeReactivatingMap() {
        val context = RuntimeEnvironment.getApplication()
        val testScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val home = mockk<HomeActivity>(relaxed = true) {
            every { applicationContext } returns context
            every { homeScope } returns testScope
        }
        val lifecycle = LifecycleRegistry(home).apply { currentState = Lifecycle.State.RESUMED }
        every { home.lifecycle } returns lifecycle
        val root = FrameLayout(context)
        val shield = View(context).apply {
            id = R.id.mapFlashbangShield
            visibility = View.VISIBLE
            alpha = 0.4f
        }
        root.addView(shield)
        var initialized = 0
        val controller = HomeMapPresentationController {
            MapDiagnostics.Environment(true, true, "OK", true)
        }
        @Suppress("UNCHECKED_CAST")
        val mcu = JancarMcuEventMonitor.javaClass.getDeclaredField("_state")
            .apply { isAccessible = true }.get(JancarMcuEventMonitor) as MutableStateFlow<McuState>
        val originalMcu = mcu.value
        val forward = originalMcu.copy(powerAwake = true, reverseActive = false)
        try {
            mcu.value = forward
            controller.attach(
                activity = home,
                root = root,
                dashboardType = "performance",
                cardMapEnabled = false,
                inflateCardMap = { false },
                onPanelBound = {},
                onMapSubmitted = {},
                onPhase = { _, _ -> },
                onInitialized = { initialized++ },
                motionAllowed = { false },
                thermalLevel = { ThermalLevel.NORMAL },
                radarRecords = { emptyList() },
                applyMotion = {}
            )
            setFlag(controller, "firstFrameReached", true)
            setFlag(controller, "initializationPending", true)
            controller.resumePresentation()
            assertEquals(1, initialized)

            val mockManager = mockk<MapManager>(relaxed = true)
            HomeMapPresentationController::class.java.getDeclaredField("manager")
                .apply { isAccessible = true }.set(controller, mockManager)

            // Pause while initialization is still active cancels timeout; resume re-arms it.
            controller.startMapInitialization(
                MapDiagnostics.State(MapDiagnostics.Environment(true, true, "OK", true), null, null)
            )
            val timeoutField = HomeMapPresentationController::class.java.getDeclaredField("mapLoadTimeoutRunnable")
                .apply { isAccessible = true }
            assertNotNull(timeoutField.get(controller))
            controller.pauseTransientWork()
            assertNull(timeoutField.get(controller))

            // The caller was already allowed to resume when it sampled forward gear.
            mcu.value = forward.copy(reverseActive = true)
            controller.resumePresentation()
            verify(exactly = 0) { mockManager.reanudar() }
            verify(exactly = 0) { mockManager.expireLocation() }
            assertNull(timeoutField.get(controller))

            mcu.value = forward
            controller.resumePresentation()
            assertNotNull(timeoutField.get(controller))
            verify(exactly = 1) { mockManager.reanudar() }
            verify(exactly = 1) { mockManager.expireLocation() }

            controller.pauseTransientWork()
            mcu.value = JancarMcuEventMonitor.applyPowerSignal(forward.copy(reverseActive = true), false)
            mcu.value = mcu.value.copy(reverseActive = false)
            controller.resumePresentation()
            verify(exactly = 1) { mockManager.reanudar() }
            verify(exactly = 1) { mockManager.expireLocation() }
            assertNull(timeoutField.get(controller))

            mcu.value = JancarMcuEventMonitor.applyPowerSignal(mcu.value, true)
            controller.resumePresentation()
            assertNotNull(timeoutField.get(controller))
            verify(exactly = 2) { mockManager.reanudar() }

            // Pause after map load completed hides an in-flight fade shield instead of leaving it stuck.
            controller.onMapLoaded()
            shield.visibility = View.VISIBLE
            shield.alpha = 0.5f
            controller.pauseTransientWork()
            assertEquals(View.GONE, shield.visibility)
        } finally {
            mcu.value = originalMcu
            controller.detach()
            testScope.cancel()
        }
    }

    @Test
    fun updateRealPosition_buffersFixReceivedDuringMapSubmissionBeforeAnimationTick() {
        val context = RuntimeEnvironment.getApplication()
        val testScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val home = mockk<HomeActivity>(relaxed = true) {
            every { applicationContext } returns context
            every { homeScope } returns testScope
        }
        val controller = HomeMapPresentationController()
        var bufferedDuringSubmit: Location? = null
        val fix = Location("gps").apply {
            latitude = 40.4168
            longitude = -3.7038
            elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
        }
        try {
            controller.attach(
                activity = home,
                root = FrameLayout(context),
                dashboardType = "card",
                cardMapEnabled = true,
                inflateCardMap = { false },
                onPanelBound = {},
                onMapSubmitted = {
                    controller.updateRealPosition(fix)
                    bufferedDuringSubmit = HomeMapPresentationController::class.java
                        .getDeclaredField("lastRealPosition")
                        .apply { isAccessible = true }
                        .get(controller) as Location?
                },
                onPhase = { _, _ -> },
                onInitialized = {},
                motionAllowed = { false },
                thermalLevel = { ThermalLevel.NORMAL },
                radarRecords = { emptyList() },
                applyMotion = {}
            )
            val postRunnable = HomeMapPresentationController::class.java
                .getDeclaredField("postMapStartupRunnable")
                .apply { isAccessible = true }
                .get(controller) as Runnable
            postRunnable.run()

            assertNotNull(bufferedDuringSubmit)
            assertEquals(fix.latitude, bufferedDuringSubmit!!.latitude, 1e-6)

            var fixFresh = false
            val fakeManager = mockk<MapManager>(relaxed = true)
            controller.attach(
                activity = home,
                root = FrameLayout(context),
                dashboardType = "card",
                cardMapEnabled = true,
                inflateCardMap = { false },
                onPanelBound = {},
                onMapSubmitted = {},
                onPhase = { _, _ -> },
                onInitialized = {},
                motionAllowed = { false },
                thermalLevel = { ThermalLevel.NORMAL },
                radarRecords = { emptyList() },
                applyMotion = {},
                isRealPositionFresh = { fixFresh }
            )
            HomeMapPresentationController::class.java.getDeclaredField("manager")
                .apply { isAccessible = true }.set(controller, fakeManager)
            controller.updateRealPosition(fix)
            controller.resumePresentation()
            val afterExpiredResume = HomeMapPresentationController::class.java
                .getDeclaredField("lastRealPosition")
                .apply { isAccessible = true }
                .get(controller) as Location?
            assertNull(afterExpiredResume)
            verify(exactly = 1) { fakeManager.expireLocation() }

            fixFresh = true
            controller.updateRealPosition(fix)
            controller.resumePresentation()
            val afterFreshResume = HomeMapPresentationController::class.java
                .getDeclaredField("lastRealPosition")
                .apply { isAccessible = true }
                .get(controller) as Location?
            assertNotNull(afterFreshResume)
            verify(exactly = 1) { fakeManager.expireLocation() }

            for ((index, status) in listOf(
                HomeGpsStatus.DISABLED,
                HomeGpsStatus.PERMISSION_REQUIRED,
                HomeGpsStatus.PROVIDERS_DISABLED,
                HomeGpsStatus.UNAVAILABLE
            ).withIndex()) {
                controller.updateRealPosition(fix)
                controller.updateGpsStatus(status)
                val afterStatus = HomeMapPresentationController::class.java
                    .getDeclaredField("lastRealPosition")
                    .apply { isAccessible = true }
                    .get(controller) as Location?
                assertNull(afterStatus)
                verify(exactly = 2 + index) { fakeManager.expireLocation() }
            }

            // Reattaching a parked map when freshRealPosition is false must expire the retained fix.
            val parkedClass = Class.forName("com.ruben.launcherruby.ui.home.map.HomeMapPresentationController\$ParkedMap")
            val parkedCtor = parkedClass.getDeclaredConstructor(
                com.google.android.gms.maps.MapView::class.java,
                MapManager::class.java,
                Long::class.javaPrimitiveType
            ).apply { isAccessible = true }
            val parkedManager = mockk<MapManager>(relaxed = true)
            val parkedView = com.google.android.gms.maps.MapView(context)
            val container = FrameLayout(context).apply { id = R.id.mapContainerRoot }
            val wrapper = FrameLayout(context).apply { addView(container) }
            val lifecycle = androidx.lifecycle.LifecycleRegistry(home).apply {
                currentState = androidx.lifecycle.Lifecycle.State.CREATED
            }
            every { home.lifecycle } returns lifecycle
            every { home.profilePrefs } returns mockk(relaxed = true) {
                every { activeProfile } returns "PAPA"
                every { getString(any(), any()) } returns "auto"
            }
            fixFresh = false
            controller.attach(
                activity = home, root = wrapper, dashboardType = "card", cardMapEnabled = true,
                inflateCardMap = { false }, onPanelBound = {}, onMapSubmitted = {},
                onPhase = { _, _ -> }, onInitialized = {}, motionAllowed = { false },
                thermalLevel = { ThermalLevel.NORMAL }, radarRecords = { emptyList() },
                applyMotion = {}, isRealPositionFresh = { fixFresh }
            )
            HomeMapPresentationController::class.java.getDeclaredField("manager")
                .apply { isAccessible = true }.set(controller, null)
            HomeMapPresentationController::class.java.getDeclaredField("parkedMap")
                .apply { isAccessible = true }.set(controller, parkedCtor.newInstance(parkedView, parkedManager, SystemClock.elapsedRealtime() + 30_000L))
            HomeMapPresentationController::class.java.getDeclaredField("lastRealPosition")
                .apply { isAccessible = true }.set(controller, fix)
            HomeMapPresentationController::class.java.getDeclaredMethod("initializeMap", android.os.Bundle::class.java)
                .apply { isAccessible = true }.invoke(controller, null)
            verify(exactly = 1) { parkedManager.expireLocation() }
            assertNull(HomeMapPresentationController::class.java.getDeclaredField("lastRealPosition").apply { isAccessible = true }.get(controller))
        } finally {
            controller.detach()
            testScope.cancel()
        }
    }

    private fun setFlag(controller: HomeMapPresentationController, name: String, value: Boolean) {
        HomeMapPresentationController::class.java.getDeclaredField(name)
            .apply { isAccessible = true }
            .setBoolean(controller, value)
    }
}
