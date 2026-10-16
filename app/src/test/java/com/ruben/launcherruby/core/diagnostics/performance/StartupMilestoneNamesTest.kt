package com.ruben.launcherruby.core.diagnostics.performance

import org.junit.Assert.assertEquals
import org.junit.Test

class StartupMilestoneNamesTest {

    @Test
    fun `milestone report names are stable`() {
        val expected = listOf(
            "process_started",
            "home_started",
            "dashboard_ready",
            "first_frame_presented",
            "first_frame_presented_estimated",
            "map_initialized",
            "home_essentials_ready",
            "secondary_startup_released",
            "permission_flow_ready",
            "decorative_startup_ready",
            "post_frame_work_ready",
            "deferred_client_requests_submitted",
            "deferred_clients_degraded",
            "deferred_clients_ready",
            "operational"
        )

        assertEquals(expected, StartupMilestone.values().map { it.reportName })
    }
}
