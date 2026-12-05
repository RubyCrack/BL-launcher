package com.ruben.launcherruby.ui.home

import android.os.SystemClock
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.utils.JancarMcuEventMonitor
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** One controller per Home lifecycle. Owns cadence and cancellation, not rendering or hardware. */
internal class HomePeriodicTasksController(
    private val owner: LifecycleOwner,
    private val port: Port,
    private val nowMillis: () -> Long = SystemClock::elapsedRealtime,
    private val waitForNextTick: suspend (Long) -> Unit = { delay(it) },
    private val isPowerAwake: () -> Boolean = { JancarMcuEventMonitor.state.value.powerAwake }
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
    private val jobs = ArrayList<Job>(4)
    private var detached = false
    private var dashboard: Dashboard? = null
    private var dashboardJob: Job? = null

    fun detach() {
        detached = true
        dashboardJob?.cancel()
        dashboardJob = null
        jobs.forEach { it.cancel() }
        jobs.clear()
    }

    private var clockStarted = false
    private var thermalStarted = false
    private var weatherStarted = false

    fun startWeather() {
        if (detached || weatherStarted) return
        weatherStarted = true
        jobs += owner.lifecycleScope.launch {
            owner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (isActive) {
                    waitForNextTick(WEATHER_INTERVAL_MS)
                    if (isPowerAwake()) port.refreshWeather()
                }
            }
        }
    }

    fun startClock() {
        if (detached || clockStarted) return
        clockStarted = true
        jobs += owner.lifecycleScope.launch {
            owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (isActive) {
                    if (isPowerAwake()) port.updateClockNightModeAndMap()
                    waitForNextTick(CLOCK_INTERVAL_MS)
                }
            }
        }
    }

    fun startThermalWatchdog() {
        if (detached || thermalStarted) return
        thermalStarted = true
        jobs += owner.lifecycleScope.launch {
            owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (isActive) {
                    port.checkThermalHealth()
                    waitForNextTick(THERMAL_INTERVAL_MS)
                }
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
        dashboardJob = null
        dashboardJob = owner.lifecycleScope.launch(DispatcherProvider.mainImmediate) {
            val minimumState = if (dashboard == Dashboard.CARD) Lifecycle.State.STARTED else Lifecycle.State.RESUMED
            owner.repeatOnLifecycle(minimumState) {
                try {
                    while (isActive) {
                        val now = nowMillis()
                        when (dashboard) {
                            Dashboard.CLASSIC -> if (isPowerAwake()) port.updateClassic(now)
                            Dashboard.PERFORMANCE -> port.updatePerformanceTrip(now)
                            Dashboard.CARD -> if (isPowerAwake() && port.shouldUpdateCard()) port.updateCard(now)
                        }
                        waitForNextTick(DASHBOARD_INTERVAL_MS)
                    }
                } finally {
                    if (dashboard == Dashboard.PERFORMANCE) port.pausePerformanceTrip()
                }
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
