package com.ruben.launcherruby.ui.home

import android.os.SystemClock
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.ruben.launcherruby.utils.JancarMcuEventMonitor
import com.ruben.launcherruby.utils.McuState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** One controller per Home lifecycle. Owns cadence and cancellation, not rendering or hardware. */
internal class HomePeriodicTasksController(
    private val owner: LifecycleOwner,
    private val port: Port,
    private val nowMillis: () -> Long = SystemClock::elapsedRealtime,
    private val waitForNextTick: suspend (Long) -> Unit = { delay(it) },
    private val powerState: StateFlow<McuState> = JancarMcuEventMonitor.state
) {
    enum class Dashboard { CARD, CLASSIC, PERFORMANCE }
    interface Port {
        fun updateClockNightModeAndMap()
        suspend fun checkThermalHealth()
        fun updateClassic(nowMillis: Long)
        fun shouldUpdateCard(): Boolean = false
        fun updateCard(nowMillis: Long) {}
        fun updatePerformanceTrip(nowMillis: Long)
        fun pausePerformanceTrip()
        fun refreshWeather()
    }
    private var clockJob: Job? = null
    private var thermalJob: Job? = null
    private var weatherJob: Job? = null
    private var detached = false
    private var dashboard: Dashboard? = null
    private var dashboardJob: Job? = null

    fun detach() {
        detached = true
        clockJob?.cancel()
        thermalJob?.cancel()
        weatherJob?.cancel()
        dashboardJob?.cancel()
    }

    private fun launchWhileAwake(
        minimumState: Lifecycle.State,
        task: suspend CoroutineScope.() -> Unit
    ): Job = owner.lifecycleScope.launch {
        owner.repeatOnLifecycle(minimumState) {
            // A quick OFF/ON can arrive as one awake state with a new revision.
            powerState.distinctUntilChanged { old, new ->
                old.powerAwake == new.powerAwake && old.powerRevision == new.powerRevision
            }.collectLatest { power ->
                if (power.powerAwake) coroutineScope(task)
            }
        }
    }

    fun startWeather() {
        if (detached || weatherJob != null) return
        weatherJob = launchWhileAwake(Lifecycle.State.RESUMED) {
            while (isActive) {
                waitForNextTick(WEATHER_INTERVAL_MS)
                port.refreshWeather()
            }
        }
    }

    fun startClock() {
        if (detached || clockJob != null) return
        clockJob = launchWhileAwake(Lifecycle.State.STARTED) {
            while (isActive) {
                port.updateClockNightModeAndMap()
                waitForNextTick(CLOCK_INTERVAL_MS)
            }
        }
    }

    fun startThermalWatchdog() {
        if (detached || thermalJob != null) return
        thermalJob = launchWhileAwake(Lifecycle.State.STARTED) {
            while (isActive) {
                port.checkThermalHealth()
                waitForNextTick(THERMAL_INTERVAL_MS)
            }
        }
    }

    /** Replace only the dashboard cadence; clock, thermal and weather keep their owners. */
    fun startDashboard(dashboard: Dashboard) {
        if (detached) return
        if (dashboard == Dashboard.CARD && !port.shouldUpdateCard()) {
            this.dashboard = null
            dashboardJob?.cancel()
            dashboardJob = null
            return
        }
        if (this.dashboard == dashboard) return
        this.dashboard = dashboard
        dashboardJob?.cancel()
        val minimumState = if (dashboard == Dashboard.CARD) Lifecycle.State.STARTED else Lifecycle.State.RESUMED
        dashboardJob = launchWhileAwake(minimumState) {
            try {
                while (isActive) {
                    val now = nowMillis()
                    when (dashboard) {
                        Dashboard.CLASSIC -> port.updateClassic(now)
                        Dashboard.PERFORMANCE -> port.updatePerformanceTrip(now)
                        Dashboard.CARD -> if (port.shouldUpdateCard()) port.updateCard(now)
                    }
                    waitForNextTick(DASHBOARD_INTERVAL_MS)
                }
            } finally {
                if (dashboard == Dashboard.PERFORMANCE) port.pausePerformanceTrip()
            }
        }
    }

    private companion object {
        const val CLOCK_INTERVAL_MS = 30_000L
        const val THERMAL_INTERVAL_MS = 10_000L
        const val DASHBOARD_INTERVAL_MS = 1_000L
        const val WEATHER_INTERVAL_MS = 60_000L
    }
}
