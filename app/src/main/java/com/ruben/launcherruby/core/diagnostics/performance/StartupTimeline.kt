package com.ruben.launcherruby.core.diagnostics.performance

import java.util.EnumMap

internal enum class StartupMilestone {
    PROCESS_STARTED,
    HOME_STARTED,
    DASHBOARD_READY,
    FIRST_FRAME_PRESENTED,
    FIRST_FRAME_PRESENTED_ESTIMATED,
    MAP_INITIALIZED,
    POST_FRAME_WORK_READY,
    DEFERRED_CLIENTS_READY,
    OPERATIONAL
}

internal data class StartupTimelineSnapshot(
    private val timestamps: Map<StartupMilestone, Long>
) {
    fun timestampNanos(milestone: StartupMilestone): Long? = timestamps[milestone]

    fun elapsedMillis(milestone: StartupMilestone): Double? {
        val origin = timestamps[StartupMilestone.PROCESS_STARTED] ?: return null
        val value = timestamps[milestone] ?: return null
        return (value - origin).coerceAtLeast(0L) / NANOS_PER_MILLISECOND
    }

    private companion object {
        const val NANOS_PER_MILLISECOND = 1_000_000.0
    }
}

internal class StartupTimeline {
    private val timestamps = EnumMap<StartupMilestone, Long>(StartupMilestone::class.java)

    @Synchronized
    fun record(milestone: StartupMilestone, timestampNanos: Long): Boolean {
        if (milestone == StartupMilestone.OPERATIONAL || timestamps.containsKey(milestone)) {
            return false
        }
        timestamps[milestone] = timestampNanos
        deriveOperational()
        return true
    }

    @Synchronized
    fun snapshot(): StartupTimelineSnapshot = StartupTimelineSnapshot(timestamps.toMap())

    private fun deriveOperational() {
        val timestampsRequired = OPERATIONAL_REQUIREMENTS.map { timestamps[it] ?: return }
        timestamps[StartupMilestone.OPERATIONAL] = timestampsRequired.maxOrNull() ?: return
    }

    private companion object {
        val OPERATIONAL_REQUIREMENTS = listOf(
            StartupMilestone.DASHBOARD_READY,
            StartupMilestone.FIRST_FRAME_PRESENTED,
            StartupMilestone.MAP_INITIALIZED,
            StartupMilestone.POST_FRAME_WORK_READY,
            StartupMilestone.DEFERRED_CLIENTS_READY
        )
    }
}
