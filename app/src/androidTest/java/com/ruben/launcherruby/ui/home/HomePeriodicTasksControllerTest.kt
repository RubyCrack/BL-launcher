package com.ruben.launcherruby.ui.home

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.utils.McuState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.CompletableDeferred
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HomePeriodicTasksControllerTest {
    @Test fun dashboardReplacementChangesOnlyItsCadenceAndDoesNotDuplicateCommonJobs() {
        val f = fixture()
        onMain {
            f.startCommon()
            f.controller.startDashboard(HomePeriodicTasksController.Dashboard.CARD)
            f.state(Lifecycle.State.RESUMED)
        }
        assertTrue(f.port.classicTicks.isEmpty())
        onMain { f.controller.startDashboard(HomePeriodicTasksController.Dashboard.CLASSIC) }
        assertEquals(listOf(100_000L), f.port.classicTicks)
        onMain { f.controller.startDashboard(HomePeriodicTasksController.Dashboard.PERFORMANCE) }
        assertEquals(listOf(100_000L), f.port.tripTicks)
        onMain { f.controller.startDashboard(HomePeriodicTasksController.Dashboard.CARD) }
        assertEquals(1, f.port.tripPauses)
        assertEquals(1, f.port.clockTicks)
        assertEquals(1, f.port.thermalTicks)
        onMain { f.pulse(1_000L) }
        assertEquals(1, f.port.classicTicks.size)
        assertEquals(1, f.port.tripTicks.size)
    }
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val fixtures = mutableListOf<Fixture>()

    private class Owner : LifecycleOwner {
        val registry = LifecycleRegistry(this)
        override val lifecycle: Lifecycle get() = registry
    }
    private class FakePort : HomePeriodicTasksController.Port {
        var clockTicks = 0
        var thermalTicks = 0
        var thermalEnabled = true
        var thermalRead: suspend () -> Unit = {}
        var tripPauses = 0
        var weatherRefreshes = 0
        var cardEnabled = true
        val classicTicks = mutableListOf<Long>()
        val cardTicks = mutableListOf<Long>()
        val tripTicks = mutableListOf<Long>()
        override fun updateClockNightModeAndMap() { clockTicks++ }
        override suspend fun checkThermalHealth() {
            if (thermalEnabled) { thermalRead(); thermalTicks++ }
        }
        override fun updateClassic(nowMillis: Long) { classicTicks += nowMillis }
        override fun shouldUpdateCard() = cardEnabled
        override fun updateCard(nowMillis: Long) { cardTicks += nowMillis }
        override fun updatePerformanceTrip(nowMillis: Long) { tripTicks += nowMillis }
        override fun pausePerformanceTrip() { tripPauses++ }
        override fun refreshWeather() { weatherRefreshes++ }
    }
    private class Fixture {
        val owner = Owner()
        val port = FakePort()
        var now = 100_000L
        val waits = mutableListOf<Long>()
        val power = MutableStateFlow(McuState())
        val pulses = listOf(30_000L, 10_000L, 1_000L, 60_000L).associateWith { Channel<Unit>(Channel.UNLIMITED) }
        val controller = HomePeriodicTasksController(owner, port, nowMillis = { now }, waitForNextTick = {
            waits += it
            pulses.getValue(it).receive()
        }, powerState = power)
        fun state(state: Lifecycle.State) { owner.registry.currentState = state }
        fun startCommon() {
            controller.startClock()
            controller.startThermalWatchdog()
        }
        fun pulse(interval: Long) { assertTrue(pulses.getValue(interval).trySend(Unit).isSuccess) }
    }

    private fun onMain(action: () -> Unit) {
        instrumentation.runOnMainSync(action)
        instrumentation.waitForIdleSync()
    }
    private fun fixture(): Fixture {
        lateinit var result: Fixture
        onMain {
            result = Fixture().also { it.state(Lifecycle.State.CREATED); fixtures += it }
        }
        return result
    }
    @After fun destroyOwners() {
        onMain { fixtures.filter { it.owner.lifecycle.currentState != Lifecycle.State.DESTROYED }
            .forEach { it.state(Lifecycle.State.DESTROYED) } }
    }

    @Test fun detachCancelsEveryCadenceWhileOwnerIsStillResumed() {
        val f = fixture()
        onMain {
            f.startCommon()
            f.controller.startWeather()
            f.controller.startDashboard(HomePeriodicTasksController.Dashboard.PERFORMANCE)
            f.state(Lifecycle.State.RESUMED)
        }
        assertEquals(1, f.port.clockTicks)
        assertEquals(1, f.port.thermalTicks)
        assertEquals(listOf(100_000L), f.port.tripTicks)
        onMain { f.controller.detach() }
        assertEquals(1, f.port.tripPauses)
        onMain {
            listOf(30_000L, 10_000L, 1_000L, 60_000L).forEach(f::pulse)
            f.startCommon()
            f.controller.startWeather()
            f.controller.startDashboard(HomePeriodicTasksController.Dashboard.PERFORMANCE)
        }
        assertEquals(Lifecycle.State.RESUMED, f.owner.lifecycle.currentState)
        assertEquals(1, f.port.clockTicks)
        assertEquals(1, f.port.thermalTicks)
        assertEquals(listOf(100_000L), f.port.tripTicks)
        assertEquals(0, f.port.weatherRefreshes)
        onMain { f.controller.detach() }
        assertEquals(1, f.port.tripPauses)
    }

    @Test fun duplicateStartupDoesNotDuplicateJobsAndCadencesRemainIndependent() {
        val f = fixture()
        onMain {
            repeat(2) {
                f.startCommon()
                f.controller.startDashboard(HomePeriodicTasksController.Dashboard.CLASSIC)
            }
        }
        assertTrue(f.waits.isEmpty())
        onMain { f.state(Lifecycle.State.STARTED) }
        assertEquals(listOf(30_000L, 10_000L), f.waits)
        assertTrue(f.port.classicTicks.isEmpty())
        onMain { f.state(Lifecycle.State.RESUMED) }
        assertEquals(listOf(100_000L), f.port.classicTicks)
        assertEquals(1, f.port.clockTicks)
        assertEquals(1, f.port.thermalTicks)
        onMain { f.now = 101_000L; f.pulse(1_000L) }
        assertEquals(listOf(100_000L, 101_000L), f.port.classicTicks)
        assertEquals(1, f.port.clockTicks)
        assertEquals(1, f.port.thermalTicks)
        onMain { f.pulse(10_000L); f.pulse(30_000L) }
        assertEquals(2, f.port.clockTicks)
        assertEquals(2, f.port.thermalTicks)
        assertEquals(2, f.waits.count { it == 1_000L })
        assertEquals(2, f.waits.count { it == 10_000L })
        assertEquals(2, f.waits.count { it == 30_000L })
    }

    @Test fun powerCycleCutsTripAndRetiresThermalReadEvenWithoutAnActivityPause() {
        val f = fixture()
        val read = CompletableDeferred<Unit>()
        onMain {
            f.port.thermalRead = { read.await() }
            f.startCommon()
            f.controller.startDashboard(HomePeriodicTasksController.Dashboard.PERFORMANCE)
            f.state(Lifecycle.State.RESUMED)
        }
        onMain { f.power.value = McuState(powerAwake = false, powerRevision = 1L) }
        onMain { read.complete(Unit) }
        assertEquals(0, f.port.thermalTicks)
        assertEquals(1, f.port.tripPauses)
        onMain { f.now += 60_000L; f.power.value = McuState(powerRevision = 1L) }
        assertEquals(1, f.port.thermalTicks)
        assertEquals(listOf(100_000L, 160_000L), f.port.tripTicks)
        // StateFlow can deliver just the final awake value of a fast OFF/ON.
        onMain { f.now += 500L; f.power.value = McuState(powerRevision = 2L) }
        assertEquals(2, f.port.tripPauses)
        assertEquals(listOf(100_000L, 160_000L, 160_500L), f.port.tripTicks)
    }

    @Test fun stoppingScreenCancelsThermalDeliveryAndResumeCanReadAgain() {
        val f = fixture()
        val read = CompletableDeferred<Unit>()
        onMain {
            f.port.thermalRead = { read.await() }
            f.controller.startThermalWatchdog()
            f.state(Lifecycle.State.STARTED)
        }
        assertEquals(0, f.port.thermalTicks)
        onMain { f.state(Lifecycle.State.CREATED); read.complete(Unit) }
        assertEquals(0, f.port.thermalTicks)
        onMain { f.state(Lifecycle.State.STARTED) }
        assertEquals(1, f.port.thermalTicks)
    }

    @Test fun pauseStopsDashboardWhileStopAndDestroyCancelAllTasks() {
        val f = fixture()
        onMain { f.startCommon(); f.controller.startDashboard(HomePeriodicTasksController.Dashboard.CLASSIC); f.state(Lifecycle.State.RESUMED) }
        onMain { f.state(Lifecycle.State.STARTED) }
        onMain { f.pulse(30_000L); f.pulse(10_000L) }
        assertEquals(1, f.port.classicTicks.size)
        assertEquals(2, f.port.clockTicks)
        onMain { f.state(Lifecycle.State.CREATED) }
        assertEquals(2, f.port.thermalTicks)
        onMain { f.state(Lifecycle.State.RESUMED) }
        assertEquals(2, f.port.classicTicks.size)
        assertEquals(3, f.port.clockTicks)
        assertEquals(3, f.port.thermalTicks)
        onMain { f.state(Lifecycle.State.DESTROYED) }
        onMain { f.pulse(1_000L); f.pulse(10_000L); f.pulse(30_000L); f.startCommon() }
        assertEquals(2, f.port.classicTicks.size)
        assertEquals(3, f.port.clockTicks)
        assertEquals(3, f.port.thermalTicks)
        assertEquals(0, f.port.tripPauses)
    }

    @Test fun performanceTripPausesOnEveryExitAndRestartsWithFreshTimestamp() {
        val f = fixture()
        onMain { f.controller.startDashboard(HomePeriodicTasksController.Dashboard.PERFORMANCE); f.state(Lifecycle.State.RESUMED) }
        onMain { f.now = 101_000L; f.pulse(1_000L) }
        assertEquals(listOf(100_000L, 101_000L), f.port.tripTicks)
        onMain { f.state(Lifecycle.State.STARTED) }
        assertEquals(1, f.port.tripPauses)
        onMain { f.now = 150_000L; f.state(Lifecycle.State.RESUMED) }
        assertEquals(listOf(100_000L, 101_000L, 150_000L), f.port.tripTicks)
        onMain { f.state(Lifecycle.State.DESTROYED) }
        assertEquals(2, f.port.tripPauses)
        assertTrue(f.port.classicTicks.isEmpty())
    }

    @Test fun cardTicksWhileStartedAndStopsWhenHidden() {
        val f = fixture()
        onMain { f.startCommon(); f.controller.startDashboard(HomePeriodicTasksController.Dashboard.CARD); f.state(Lifecycle.State.STARTED) }
        assertEquals(listOf(100_000L), f.port.cardTicks)
        onMain { f.now = 101_000L; f.pulse(1_000L) }
        assertEquals(listOf(100_000L, 101_000L), f.port.cardTicks)
        onMain { f.state(Lifecycle.State.CREATED); f.pulse(1_000L) }
        assertEquals(2, f.port.cardTicks.size)
        assertTrue(f.port.classicTicks.isEmpty())
        assertTrue(f.port.tripTicks.isEmpty())
        assertEquals(1, f.port.clockTicks)
        assertEquals(1, f.port.thermalTicks)
    }

    @Test fun thermalPreferenceIsReadAgainWithoutRestartingClockOrWatchdog() {
        val f = fixture()
        onMain { f.port.thermalEnabled = false; f.startCommon(); f.state(Lifecycle.State.STARTED) }
        assertEquals(0, f.port.thermalTicks)
        onMain { f.port.thermalEnabled = true; f.pulse(10_000L) }
        assertEquals(1, f.port.thermalTicks)
        onMain { f.port.thermalEnabled = false; f.pulse(10_000L) }
        assertEquals(1, f.port.thermalTicks)
        assertEquals(1, f.port.clockTicks)
        assertEquals(3, f.waits.count { it == 10_000L })
    }

    @Test fun replacementLifecycleCannotKeepOldPeriodicJobsRunning() {
        val old = fixture()
        onMain { old.startCommon(); old.controller.startDashboard(HomePeriodicTasksController.Dashboard.PERFORMANCE); old.state(Lifecycle.State.RESUMED) }
        onMain { old.state(Lifecycle.State.DESTROYED) }
        val replacement = fixture()
        onMain { replacement.startCommon(); replacement.controller.startDashboard(HomePeriodicTasksController.Dashboard.CLASSIC); replacement.state(Lifecycle.State.RESUMED) }
        onMain {
            old.pulse(1_000L); old.pulse(10_000L); old.pulse(30_000L)
            replacement.pulse(1_000L); replacement.pulse(10_000L); replacement.pulse(30_000L)
        }
        assertEquals(1, old.port.clockTicks)
        assertEquals(1, old.port.thermalTicks)
        assertEquals(1, old.port.tripTicks.size)
        assertEquals(1, old.port.tripPauses)
        assertEquals(2, replacement.port.clockTicks)
        assertEquals(2, replacement.port.thermalTicks)
        assertEquals(2, replacement.port.classicTicks.size)
    }

    @Test fun weatherStartsOnceAfterDelayAndStopsWhilePausedOrDestroyed() {
        val f = fixture()
        onMain { repeat(2) { f.controller.startWeather() }; f.state(Lifecycle.State.STARTED) }
        assertTrue(f.waits.isEmpty())
        onMain { f.state(Lifecycle.State.RESUMED) }
        assertEquals(listOf(60_000L), f.waits)
        assertEquals(0, f.port.weatherRefreshes)
        onMain { f.pulse(60_000L) }
        assertEquals(1, f.port.weatherRefreshes)
        onMain { f.state(Lifecycle.State.STARTED) }
        assertEquals(2, f.waits.size)
        onMain { f.state(Lifecycle.State.RESUMED); f.pulse(60_000L) }
        assertEquals(2, f.port.weatherRefreshes)
        onMain { f.state(Lifecycle.State.DESTROYED); f.pulse(60_000L) }
        assertEquals(2, f.port.weatherRefreshes)
    }
}
