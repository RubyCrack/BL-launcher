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
    @Test fun cardCadenceFollowsFreeformPreferenceChanges() = runTest {
        val pulses = Channel<Unit>(Channel.UNLIMITED)
        val owner = object : LifecycleOwner { override val lifecycle = LifecycleRegistry(this) }
        val port = mockk<HomePeriodicTasksController.Port>(relaxed = true)
        var enabled = false
        every { port.shouldUpdateCard() } answers { enabled }
        val controller = HomePeriodicTasksController(owner, port, { 1000L }, { pulses.receive() }, { true })
        try {
            owner.lifecycle.currentState = Lifecycle.State.STARTED
            controller.startDashboard(HomePeriodicTasksController.Dashboard.CARD)
            shadowOf(Looper.getMainLooper()).idle()
            verify(exactly = 0) { port.updateCard(any()) }
            enabled = true
            controller.startDashboard(HomePeriodicTasksController.Dashboard.CARD)
            shadowOf(Looper.getMainLooper()).idle()
            verify(exactly = 1) { port.updateCard(any()) }
            enabled = false
            controller.startDashboard(HomePeriodicTasksController.Dashboard.CARD)
            pulses.trySend(Unit)
            shadowOf(Looper.getMainLooper()).idle()
            verify(exactly = 1) { port.updateCard(any()) }
        } finally {
            controller.detach()
            owner.lifecycle.currentState = Lifecycle.State.DESTROYED
            shadowOf(Looper.getMainLooper()).idle()
            pulses.close()
        }
    }
    @Test fun cardTicksWhileStartedOnlyWhenPoweredAndStopsOnDashboardChange() = runTest {
        var awake = true
        val pulses = Channel<Unit>(Channel.UNLIMITED)
        val owner = object : LifecycleOwner { override val lifecycle = LifecycleRegistry(this) }
        val port = mockk<HomePeriodicTasksController.Port>(relaxed = true)
        var enabled = true
        every { port.shouldUpdateCard() } answers { enabled }
        val controller = HomePeriodicTasksController(owner, port, { 1000L }, { pulses.receive() }, { awake })
        try {
            owner.lifecycle.currentState = Lifecycle.State.STARTED
            controller.startDashboard(HomePeriodicTasksController.Dashboard.CARD)
            shadowOf(Looper.getMainLooper()).idle()
            verify(exactly = 1) { port.updateCard(1000L) }

            awake = false
            pulses.trySend(Unit); shadowOf(Looper.getMainLooper()).idle()
            verify(exactly = 1) { port.updateCard(any()) }
            awake = true
            pulses.trySend(Unit); shadowOf(Looper.getMainLooper()).idle()
            verify(exactly = 2) { port.updateCard(any()) }
            enabled = false
            pulses.trySend(Unit); shadowOf(Looper.getMainLooper()).idle()
            verify(exactly = 2) { port.updateCard(any()) }

            controller.startDashboard(HomePeriodicTasksController.Dashboard.CLASSIC)
            shadowOf(Looper.getMainLooper()).idle()
            verify(exactly = 2) { port.updateCard(any()) }
            verify(exactly = 0) { port.updateClassic(any()) }
            owner.lifecycle.currentState = Lifecycle.State.RESUMED
            shadowOf(Looper.getMainLooper()).idle()
            verify(exactly = 1) { port.updateClassic(any()) }
            pulses.trySend(Unit); shadowOf(Looper.getMainLooper()).idle()
            verify(exactly = 2) { port.updateClassic(any()) }
            verify(exactly = 2) { port.updateCard(any()) }
        } finally {
            controller.detach()
            owner.lifecycle.currentState = Lifecycle.State.DESTROYED
            shadowOf(Looper.getMainLooper()).idle()
            pulses.close()
        }
    }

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

    @Test fun sleepingMcuSkipsWeatherClockAndClassicPeriodicTicks() = runTest {
        var nowMillis = 1000L
        var awake = false
        val weatherPulses = Channel<Unit>(Channel.UNLIMITED)
        val owner = object : LifecycleOwner { override val lifecycle = LifecycleRegistry(this) }
        val port = mockk<HomePeriodicTasksController.Port>(relaxed = true)
        val controller = HomePeriodicTasksController(
            owner = owner,
            port = port,
            nowMillis = { nowMillis },
            waitForNextTick = { weatherPulses.receive() },
            isPowerAwake = { awake }
        )
        try {
            owner.lifecycle.currentState = Lifecycle.State.RESUMED
            controller.startClock()
            controller.startWeather()
            controller.startDashboard(HomePeriodicTasksController.Dashboard.CLASSIC)
            shadowOf(Looper.getMainLooper()).idle()

            weatherPulses.trySend(Unit); weatherPulses.trySend(Unit); weatherPulses.trySend(Unit)
            shadowOf(Looper.getMainLooper()).idle()
            verify(exactly = 0) { port.updateClockNightModeAndMap() }
            verify(exactly = 0) { port.refreshWeather() }
            verify(exactly = 0) { port.updateClassic(any()) }

            awake = true
            nowMillis += 1000L
            weatherPulses.trySend(Unit); weatherPulses.trySend(Unit); weatherPulses.trySend(Unit)
            shadowOf(Looper.getMainLooper()).idle()
            verify(atLeast = 1) { port.updateClockNightModeAndMap() }
            verify(atLeast = 1) { port.refreshWeather() }
            verify(atLeast = 1) { port.updateClassic(any()) }
        } finally {
            controller.detach()
            owner.lifecycle.currentState = Lifecycle.State.DESTROYED
            shadowOf(Looper.getMainLooper()).idle()
            weatherPulses.close()
        }
    }
}
