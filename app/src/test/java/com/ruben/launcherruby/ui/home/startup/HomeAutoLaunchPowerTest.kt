package com.ruben.launcherruby.ui.home.startup

import com.ruben.launcherruby.utils.McuState
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test
import sun.misc.Unsafe

class HomeAutoLaunchPowerTest {
    @Test fun sleepRetiresCountdownSequenceReturnAndOverlay() {
        for (countdown in listOf(true, false)) Fixture(countdown).use { f ->
            f.overlay.start()
            f.publish(McuState(accActive = false, powerAwake = false, powerRevision = 1))
            assertTrue(f.launch.isCancelled)
            assertTrue(f.returnJob.isCancelled)
            assertNull(f.field("launchJob"))
            assertNull(f.field("selectionTarget"))
            assertFalse(f.overlay.isActive)
            assertEquals(1, f.overlayStops)
            assertEquals(0, f.startupReadyReads)
        }
    }

    @Test fun conflatedOffOnRetiresTheOldSessionAndRetriesThroughStartupReadiness() = Fixture(false).use { f ->
        f.publish(McuState(powerRevision = 1))
        assertTrue(f.launch.isCancelled)
        assertTrue(f.returnJob.isCancelled)
        assertNull(f.field("selectionTarget"))
        assertEquals(1, f.startupReadyReads)
    }

    @Test fun liveSleepAndUnobservedNewRevisionRejectDelayedActions() = Fixture(false).use { f ->
        assertTrue(f.hostAvailable())
        f.power.value = McuState(accActive = false, powerAwake = false, powerRevision = 1)
        assertFalse(f.hostAvailable())
        f.power.value = McuState(powerRevision = 1)
        assertFalse(f.hostAvailable())
        f.publish(f.power.value)
        assertTrue(f.hostAvailable())
    }

    @Test fun normalAwakeUpdatesKeepAPausedHomesSequenceAndInitialCollectionDoesNotAutostart() = Fixture(false).use { f ->
        f.publish(McuState())
        f.publish(McuState(reverseActive = true))
        assertTrue(f.launch.isActive)
        assertTrue(f.returnJob.isActive)
        assertNotNull(f.field("selectionTarget"))
        assertTrue(f.hostAvailable())
        assertEquals(0, f.startupReadyReads)
    }

    @Test fun actualWakeRetriesThroughTheExistingStartupReadinessGate() = Fixture(false).use { f ->
        f.publish(McuState(accActive = false, powerAwake = false, powerRevision = 1))
        f.publish(McuState(powerRevision = 1))
        assertEquals(1, f.startupReadyReads)
    }

    private class Fixture(countdown: Boolean) : AutoCloseable {
        val power = MutableStateFlow(McuState())
        val launch = Job()
        val returnJob = Job()
        var overlayStops = 0
        var startupReadyReads = 0
        val overlay = AutoResumeOverlayReturnController(
            showOverlay = { true }, stopOverlay = { overlayStops++ },
            canReturnHome = { true }, returnHome = {}, fallback = {}
        )
        val controller: HomeAutoLaunchController
        init {
            val unsafe = Unsafe::class.java.getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null) as Unsafe
            controller = unsafe.allocateInstance(HomeAutoLaunchController::class.java) as HomeAutoLaunchController
            for ((name, value) in listOf(
                "powerState" to power,
                "observedPowerState" to power.value,
                "launchJob" to launch,
                "launchDelayPending" to countdown,
                "returnJob" to returnJob,
                "selectionTarget" to AutoLaunchTarget("player", 1),
                "overlayReturnController" to overlay,
                "isActivityUnavailable" to { false },
                "isUserBusyInSettings" to { false },
                "isStartupUiReady" to { startupReadyReads++; false }
            )) controller.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(controller, value)
        }
        fun publish(state: McuState) {
            power.value = state
            controller.javaClass.getDeclaredMethod("onPowerStateChanged", McuState::class.java)
                .apply { isAccessible = true }.invoke(controller, state)
        }
        fun hostAvailable() = controller.javaClass.getDeclaredMethod("hostAvailable")
            .apply { isAccessible = true }.invoke(controller) as Boolean
        fun field(name: String): Any? = controller.javaClass.getDeclaredField(name)
            .apply { isAccessible = true }.get(controller)
        override fun close() { launch.cancel(); returnJob.cancel() }
    }
}
