package com.ruben.launcherruby.ui.settings

import com.ruben.launcherruby.core.diagnostics.LauncherDiagnostics
import com.ruben.launcherruby.core.events.LauncherEventBus
import com.ruben.launcherruby.features.maps.MapDiagnostics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsOperationalNoticeResolverTest {
    private val resolver = SettingsOperationalNoticeResolver()

    @Test fun disabledObdSuppressesMissingTorqueButPreservesOtherNotices() {
        val notices = resolver.resolve(input(obdEnabled = false, torqueLaunchable = false,
            telemetrySource = "torque", locationPermissionGranted = false))
        assertEquals(listOf(SettingsOperationalNotice.Id.LOCATION_PERMISSION), notices.map { it.id })
        assertEquals(SettingsOperationalNotice.Action.OPEN_APP_PERMISSIONS, notices.single().action)
    }

    @Test fun pendingEnvironmentDoesNotHideFatalRuntimeEvidenceOrInventANetworkIssue() {
        val pending = mapState().copy(environment = null)
        assertTrue(resolver.resolve(input(map = pending)).isEmpty())
        val notices = resolver.resolve(input(map = pending.copy(lastError = "SDK failure", lastErrorFatal = true)))
        assertEquals(listOf(SettingsOperationalNotice.Id.MAP_CONFIGURATION), notices.map { it.id })
    }

    @Test
    fun networkWithoutConfigurationFailureCreatesOneMapNetWarning() {
        val notices = resolver.resolve(input(map = mapState(internetLikelyOk = false)))

        assertEquals(listOf(SettingsOperationalNotice.Id.MAP_NET), notices.map { it.id })
        assertEquals(SettingsOperationalNotice.Action.OPEN_CONNECTIVITY_SETTINGS, notices.single().action)
        assertTrue(notices.single().dismissible)
        assertTrue(notices.single().summary.contains("Android no reportó una red activa"))
        assertTrue(notices.single().help.contains("no demuestra que Maps SDK haya fallado"))
        assertTrue(notices.single().help.contains("Si la radio está realmente sin conexión"))
        assertTrue(notices.single().help.contains("Si Internet funciona en otras apps"))
    }

    @Test
    fun mapConfigurationFailureDoesNotMasqueradeAsMapNet() {
        val notices = resolver.resolve(
            input(map = mapState(apiKeyPresent = false, internetLikelyOk = false))
        )

        assertTrue(notices.any { it.id == SettingsOperationalNotice.Id.MAP_CONFIGURATION })
        assertTrue(notices.none { it.id == SettingsOperationalNotice.Id.MAP_NET })
        assertFalse(notices.first { it.id == SettingsOperationalNotice.Id.MAP_CONFIGURATION }.dismissible)
    }

    @Test
    fun missingTorqueIsDismissibleForTheCurrentSession() {
        val notices = resolver.resolve(input(torqueLaunchable = false, telemetrySource = "torque"))

        assertTrue(notices.single { it.id == SettingsOperationalNotice.Id.TORQUE_UNAVAILABLE }.dismissible)
        assertTrue(
            resolver.resolve(
                input(
                    torqueLaunchable = false,
                    telemetrySource = "torque",
                    dismissedIds = setOf(SettingsOperationalNotice.Id.TORQUE_UNAVAILABLE)
                )
            ).none { it.id == SettingsOperationalNotice.Id.TORQUE_UNAVAILABLE }
        )
    }

    @Test
    fun missingTorqueIsIgnoredWhenAnotherTelemetrySourceIsSelected() {
        val notices = resolver.resolve(input(torqueLaunchable = false, telemetrySource = "icar"))

        assertTrue(notices.none { it.id == SettingsOperationalNotice.Id.TORQUE_UNAVAILABLE })
    }

    @Test
    fun healthyInputHasNoOperationalNotices() {
        assertTrue(resolver.resolve(input()).isEmpty())
    }

    @Test
    fun explicitOperationalIssuesRemainIndividuallyActionable() {
        val notices = resolver.resolve(
            input(
                locationPermissionGranted = false,
                notificationListenerEnabled = false,
                telemetryStatus = LauncherEventBus.TelemetryStatus.TIMEOUT,
                appStates = listOf(
                    LauncherDiagnostics.AppState(
                        label = "Navegación",
                        packageName = "com.example.nav",
                        installed = true,
                        launchable = false
                    )
                )
            )
        )

        assertEquals(
            listOf(
                SettingsOperationalNotice.Id.LOCATION_PERMISSION,
                SettingsOperationalNotice.Id.NOTIFICATION_LISTENER,
                SettingsOperationalNotice.Id.TELEMETRY_TIMEOUT,
                SettingsOperationalNotice.Id.APP_NOT_LAUNCHABLE
            ),
            notices.map { it.id }
        )
    }

    private fun input(
        map: MapDiagnostics.State = mapState(),
        torqueLaunchable: Boolean = true,
        telemetrySource: String = "auto",
        locationPermissionGranted: Boolean = true,
        notificationListenerEnabled: Boolean = true,
        telemetryStatus: LauncherEventBus.TelemetryStatus = LauncherEventBus.TelemetryStatus.UNKNOWN,
        appStates: List<LauncherDiagnostics.AppState> = emptyList(),
        dismissedIds: Set<SettingsOperationalNotice.Id> = emptySet(),
        obdEnabled: Boolean = true
    ) = SettingsOperationalNoticeInput(
        map = map,
        torqueLaunchable = torqueLaunchable,
        telemetrySource = telemetrySource,
        locationPermissionGranted = locationPermissionGranted,
        notificationListenerEnabled = notificationListenerEnabled,
        telemetryStatus = telemetryStatus,
        appStates = appStates,
        dismissedIds = dismissedIds,
        obdEnabled = obdEnabled
    )

    private fun mapState(
        apiKeyPresent: Boolean = true,
        playServicesOk: Boolean = true,
        internetLikelyOk: Boolean = true,
        lastMapReadyAgeMs: Long? = 1_000L,
        lastError: String? = null,
        lastErrorFatal: Boolean = false
    ) = MapDiagnostics.State(
        environment = MapDiagnostics.Environment(
            apiKeyPresent = apiKeyPresent,
            playServicesOk = playServicesOk,
            playServicesStatus = if (playServicesOk) "OK" else "SERVICE_MISSING",
            internetLikelyOk = internetLikelyOk
        ),
        lastMapReadyAgeMs = lastMapReadyAgeMs,
        lastError = lastError,
        lastErrorFatal = lastErrorFatal
    )
}
