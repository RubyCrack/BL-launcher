package com.ruben.launcherruby.ui.home

import android.app.Application
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import com.ruben.launcherruby.ui.home.telemetry.TripComputer
import io.mockk.*
import android.os.Looper
import org.robolectric.Shadows.shadowOf
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class TripBackgroundLifecycleTest {
    @Test fun theRealPeriodicLifecycleCutsTimeSpentInTheBackground() = runTest {
        var nowMillis = 1000L
        val pulses = Channel<Unit>(Channel.UNLIMITED)
        val owner = object : LifecycleOwner { override val lifecycle = LifecycleRegistry(this) }
        val trip = TripComputer()
        val port = mockk<HomePeriodicTasksController.Port>(relaxed = true)
        every { port.updatePerformanceTrip(any()) } answers {
            val now = firstArg<Long>()
            trip.tick(60, now, now)
        }
        every { port.pausePerformanceTrip() } answers { trip.pause() }
        val controller = HomePeriodicTasksController(owner, port, { nowMillis }, { pulses.receive() })
        try {
            owner.lifecycle.currentState = Lifecycle.State.RESUMED
            controller.startDashboard(HomePeriodicTasksController.Dashboard.PERFORMANCE)
            shadowOf(Looper.getMainLooper()).idle()
            nowMillis += 1000L; pulses.trySend(Unit); shadowOf(Looper.getMainLooper()).idle()
            assertEquals(1000L, trip.elapsedMillis)
            owner.lifecycle.currentState = Lifecycle.State.STARTED
            shadowOf(Looper.getMainLooper()).idle()
            verify(exactly = 1) { port.pausePerformanceTrip() }
            nowMillis += 60_000L; shadowOf(Looper.getMainLooper()).idle()
            assertEquals(1000L, trip.elapsedMillis)
            owner.lifecycle.currentState = Lifecycle.State.RESUMED
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(1000L, trip.elapsedMillis)
            nowMillis += 1000L; pulses.trySend(Unit); shadowOf(Looper.getMainLooper()).idle()
            assertEquals(2000L, trip.elapsedMillis)
            assertEquals(2.0 / 60.0, trip.distanceKm, 0.000001)
        } finally {
            controller.detach()
            owner.lifecycle.currentState = Lifecycle.State.DESTROYED
            shadowOf(Looper.getMainLooper()).idle()
            pulses.close()
        }
    }
}
