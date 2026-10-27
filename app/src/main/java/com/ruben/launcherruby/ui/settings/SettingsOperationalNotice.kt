package com.ruben.launcherruby.ui.settings

import com.ruben.launcherruby.core.diagnostics.LauncherDiagnostics
import com.ruben.launcherruby.core.events.LauncherEventBus
import com.ruben.launcherruby.features.maps.MapDiagnostics

internal data class SettingsOperationalNotice(
    val id: Id,
    val severity: Severity,
    val title: String,
    val summary: String,
    val help: String,
    val action: Action? = null,
    val dismissible: Boolean
) {
    enum class Id {
        MAP_NET,
        MAP_CONFIGURATION,
        TORQUE_UNAVAILABLE,
        LOCATION_PERMISSION,
        NOTIFICATION_LISTENER,
        TELEMETRY_TIMEOUT,
        APP_NOT_LAUNCHABLE
    }

    enum class Severity { WARNING, ERROR }

    enum class Action {
        OPEN_CONNECTIVITY_SETTINGS,
        OPEN_LOCATION_SETTINGS,
        OPEN_NOTIFICATION_LISTENER_SETTINGS,
        OPEN_TORQUE,
        OPEN_MAP
    }
}

internal data class SettingsOperationalNoticeInput(
    val map: MapDiagnostics.State,
    val torqueLaunchable: Boolean,
    val telemetrySource: String,
    val locationPermissionGranted: Boolean,
    val notificationListenerEnabled: Boolean,
    val telemetryStatus: LauncherEventBus.TelemetryStatus,
    val appStates: List<LauncherDiagnostics.AppState>,
    val dismissedIds: Set<SettingsOperationalNotice.Id>,
    val obdEnabled: Boolean
)
