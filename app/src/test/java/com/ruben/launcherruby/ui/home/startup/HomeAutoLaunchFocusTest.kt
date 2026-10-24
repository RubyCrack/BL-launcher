package com.ruben.launcherruby.ui.home.startup

import kotlinx.coroutines.Job
import org.junit.Assert.*
import org.junit.Test
import sun.misc.Unsafe

class HomeAutoLaunchFocusTest {
    @Test fun modalFocusLossCancelsOnlyTheInitialCountdown() {
        val (controller, countdown) = controller(waiting = true)
        controller.onStartupFocusChanged(false)
        assertTrue(countdown.isCancelled)
        assertNull(field(controller, "launchJob"))
        assertEquals(false, field(controller, "launchDelayPending"))
    }

    @Test fun firstAutomaticAppLosingHomeFocusDoesNotCancelItsSequence() {
        val (controller, sequence) = controller(waiting = false)
        try {
            controller.onStartupFocusChanged(false)
            assertTrue(sequence.isActive)
            assertSame(sequence, field(controller, "launchJob"))
        } finally { sequence.cancel() }
    }

    private fun controller(waiting: Boolean): Pair<HomeAutoLaunchController, Job> {
        val unsafe = Unsafe::class.java.getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null) as Unsafe
        val controller = unsafe.allocateInstance(HomeAutoLaunchController::class.java) as HomeAutoLaunchController
        val job = Job()
        for ((name, value) in listOf("launchJob" to job, "launchDelayPending" to waiting)) {
            controller.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(controller, value)
        }
        return controller to job
    }

    private fun field(target: Any, name: String): Any? =
        target.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(target)
}
