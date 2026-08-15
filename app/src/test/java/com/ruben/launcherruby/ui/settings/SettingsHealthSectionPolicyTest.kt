package com.ruben.launcherruby.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SettingsHealthSectionPolicyTest {
    private val anchors = SettingsHealthSectionAnchors(1, 5, 10, 14, 18, 22)

    @Test
    fun statusShowsStatusRange() {
        assertEquals(
            listOf(SettingsHealthIndexRange(1, 5)),
            SettingsHealthSectionPolicy.visibleRanges(
                SettingsHealthStatusController.AdvancedPage.STATUS,
                anchors
            )
        )
    }

    @Test
    fun telemetryShowsTelemetryRange() {
        assertEquals(
            listOf(SettingsHealthIndexRange(5, 10)),
            SettingsHealthSectionPolicy.visibleRanges(
                SettingsHealthStatusController.AdvancedPage.TELEMETRY,
                anchors
            )
        )
    }

    @Test
    fun logsShowsLogsRange() {
        assertEquals(
            listOf(SettingsHealthIndexRange(14, 18)),
            SettingsHealthSectionPolicy.visibleRanges(
                SettingsHealthStatusController.AdvancedPage.LOGS,
                anchors
            )
        )
    }

    @Test
    fun diagnosticsShowsServiceAndActionRanges() {
        assertEquals(
            listOf(SettingsHealthIndexRange(10, 14), SettingsHealthIndexRange(18, 22)),
            SettingsHealthSectionPolicy.visibleRanges(
                SettingsHealthStatusController.AdvancedPage.DIAGNOSTICS,
                anchors
            )
        )
    }

    @Test
    fun invalidAnchorsFailWithoutChangingViews() {
        assertNull(SettingsHealthSectionPolicy.visibleRanges(
            SettingsHealthStatusController.AdvancedPage.STATUS,
            anchors.copy(telemetry = 0)
        ))
        assertNull(SettingsHealthSectionPolicy.visibleRanges(
            SettingsHealthStatusController.AdvancedPage.STATUS,
            anchors.copy(childCount = 17)
        ))
    }

    @Test
    fun nonFunctionalRangesAreRejected() {
        assertNull(SettingsHealthSectionPolicy.visibleRanges(
            SettingsHealthStatusController.AdvancedPage.TELEMETRY,
            anchors.copy(diagnostics = anchors.telemetry)
        ))
        assertNull(SettingsHealthSectionPolicy.visibleRanges(
            SettingsHealthStatusController.AdvancedPage.DIAGNOSTICS,
            anchors.copy(diagnosticActions = anchors.logs)
        ))
    }
}
