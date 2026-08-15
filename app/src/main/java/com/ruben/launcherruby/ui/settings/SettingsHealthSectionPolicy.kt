package com.ruben.launcherruby.ui.settings

internal data class SettingsHealthSectionAnchors(
    val status: Int,
    val telemetry: Int,
    val diagnostics: Int,
    val logs: Int,
    val diagnosticActions: Int,
    val childCount: Int
)

internal data class SettingsHealthIndexRange(
    val startInclusive: Int,
    val endExclusive: Int
)

internal object SettingsHealthSectionPolicy {
    fun visibleRanges(
        page: SettingsHealthStatusController.AdvancedPage,
        anchors: SettingsHealthSectionAnchors
    ): List<SettingsHealthIndexRange>? {
        if (!anchors.valid()) return null

        val status = SettingsHealthIndexRange(anchors.status, anchors.telemetry)
        val telemetry = SettingsHealthIndexRange(anchors.telemetry, anchors.diagnostics)
        val services = SettingsHealthIndexRange(anchors.diagnostics, anchors.logs)
        val logs = SettingsHealthIndexRange(anchors.logs, anchors.diagnosticActions)
        val actions = SettingsHealthIndexRange(anchors.diagnosticActions, anchors.childCount)

        return when (page) {
            SettingsHealthStatusController.AdvancedPage.STATUS -> listOf(status)
            SettingsHealthStatusController.AdvancedPage.TELEMETRY -> listOf(telemetry)
            SettingsHealthStatusController.AdvancedPage.LOGS -> listOf(logs)
            SettingsHealthStatusController.AdvancedPage.DIAGNOSTICS -> listOf(services, actions)
        }
    }

    private fun SettingsHealthSectionAnchors.valid(): Boolean =
        status >= 0 &&
            status < telemetry &&
            telemetry < diagnostics &&
            diagnostics < logs &&
            logs < diagnosticActions &&
            diagnosticActions < childCount
}
