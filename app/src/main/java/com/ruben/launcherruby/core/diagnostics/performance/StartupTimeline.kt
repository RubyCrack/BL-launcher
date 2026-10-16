package com.ruben.launcherruby.core.diagnostics.performance

import java.util.EnumMap
import java.util.Locale

internal enum class StartupMilestone(val reportName: String) {
    PROCESS_STARTED("process_started"),
    HOME_STARTED("home_started"),
    DASHBOARD_READY("dashboard_ready"),
    FIRST_FRAME_PRESENTED("first_frame_presented"),
    FIRST_FRAME_PRESENTED_ESTIMATED("first_frame_presented_estimated"),
    MAP_INITIALIZED("map_initialized"),
    HOME_ESSENTIALS_READY("home_essentials_ready"),
    SECONDARY_STARTUP_RELEASED("secondary_startup_released"),
    PERMISSION_FLOW_READY("permission_flow_ready"),
    DECORATIVE_STARTUP_READY("decorative_startup_ready"),
    POST_FRAME_WORK_READY("post_frame_work_ready"),
    DEFERRED_CLIENT_REQUESTS_SUBMITTED("deferred_client_requests_submitted"),
    DEFERRED_CLIENTS_DEGRADED("deferred_clients_degraded"),
    DEFERRED_CLIENTS_READY("deferred_clients_ready"),
    OPERATIONAL("operational")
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

internal enum class StartupHealthStatus {
    HEALTHY,
    DEGRADED,
    SLOW,
    INCOMPLETE
}

internal data class StartupHealthSummary(
    val status: StartupHealthStatus,
    val firstFrameMs: Double?,
    val essentialsMs: Double?,
    val mapMs: Double?,
    val missingMilestones: List<StartupMilestone>
)

internal object StartupHealthSummaryPolicy {
    private const val FIRST_FRAME_SLOW_MS = 1_500.0
    private const val ESSENTIALS_SLOW_MS = 2_500.0
    private const val MAP_SLOW_MS = 5_000.0

    fun resolve(snapshot: StartupTimelineSnapshot): StartupHealthSummary {
        val firstFrameMs = snapshot.elapsedMillis(StartupMilestone.FIRST_FRAME_PRESENTED)
        val essentialsMs = snapshot.elapsedMillis(StartupMilestone.HOME_ESSENTIALS_READY)
        val mapMs = snapshot.elapsedMillis(StartupMilestone.MAP_INITIALIZED)
        val missing = buildList {
            if (firstFrameMs == null) add(StartupMilestone.FIRST_FRAME_PRESENTED)
            if (essentialsMs == null) add(StartupMilestone.HOME_ESSENTIALS_READY)
            if (mapMs == null) add(StartupMilestone.MAP_INITIALIZED)
            if (snapshot.timestampNanos(StartupMilestone.DEFERRED_CLIENT_REQUESTS_SUBMITTED) != null &&
                snapshot.timestampNanos(StartupMilestone.DEFERRED_CLIENTS_READY) == null &&
                snapshot.timestampNanos(StartupMilestone.DEFERRED_CLIENTS_DEGRADED) == null) {
                add(StartupMilestone.DEFERRED_CLIENTS_READY)
            }
        }
        val slow = firstFrameMs?.let { it > FIRST_FRAME_SLOW_MS } == true ||
            essentialsMs?.let { it > ESSENTIALS_SLOW_MS } == true ||
            mapMs?.let { it > MAP_SLOW_MS } == true
        val status = when {
            missing.isNotEmpty() -> StartupHealthStatus.INCOMPLETE
            snapshot.timestampNanos(StartupMilestone.DEFERRED_CLIENTS_DEGRADED) != null -> StartupHealthStatus.DEGRADED
            slow -> StartupHealthStatus.SLOW
            else -> StartupHealthStatus.HEALTHY
        }
        return StartupHealthSummary(
            status = status,
            firstFrameMs = firstFrameMs,
            essentialsMs = essentialsMs,
            mapMs = mapMs,
            missingMilestones = missing
        )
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

internal object StartupTimelineReport {
    fun lines(snapshot: StartupTimelineSnapshot): List<String> {
        val exactFrame = snapshot.timestampNanos(StartupMilestone.FIRST_FRAME_PRESENTED) != null
        val estimatedFrame = snapshot.timestampNanos(
            StartupMilestone.FIRST_FRAME_PRESENTED_ESTIMATED
        ) != null
        val firstFrameSource = when {
            exactFrame -> "exact"
            estimatedFrame -> "estimated"
            else -> "missing"
        }
        val operational = snapshot.elapsedMillis(StartupMilestone.OPERATIONAL)
            ?.let { String.format(Locale.US, "%.1f", it) }
            ?: "incomplete"
        val milestoneRows = StartupMilestone.values()
            .filterNot { it == StartupMilestone.OPERATIONAL }
            .map { milestone -> formatMilestone(snapshot, milestone) }

        return listOf(
            "firstFrameSource=$firstFrameSource",
            "operationalMs=$operational"
        ) + milestoneRows
    }

    private fun formatMilestone(
        snapshot: StartupTimelineSnapshot,
        milestone: StartupMilestone
    ): String {
        if (snapshot.timestampNanos(milestone) == null) {
            return "${milestone.reportName}=missing"
        }
        val elapsed = snapshot.elapsedMillis(milestone)
            ?: return "${milestone.reportName}=n/a"
        return "${milestone.reportName}=${String.format(Locale.US, "%.1fms", elapsed)}"
    }
}
