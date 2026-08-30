package com.ruben.launcherruby.ui.settings

import com.ruben.launcherruby.core.events.LauncherEventBus

internal class SettingsOperationalNoticeResolver {
    fun resolve(input: SettingsOperationalNoticeInput): List<SettingsOperationalNotice> = buildList {
        addMapNotice(input)
        if (input.telemetrySource == TORQUE_SOURCE && !input.torqueLaunchable) {
            add(torqueUnavailableNotice())
        }
        if (!input.locationPermissionGranted) add(locationPermissionNotice())
        if (!input.notificationListenerEnabled) add(notificationListenerNotice())
        if (input.telemetryStatus == LauncherEventBus.TelemetryStatus.TIMEOUT) add(telemetryTimeoutNotice())
        if (input.appStates.any { it.packageName != "--" && !it.launchable }) add(appNotLaunchableNotice())
    }.filterNot { notice -> notice.dismissible && notice.id in input.dismissedIds }

    private fun MutableList<SettingsOperationalNotice>.addMapNotice(input: SettingsOperationalNoticeInput) {
        val map = input.map
        when {
            !map.apiKeyPresent || !map.playServicesOk || map.lastErrorFatal ||
                (map.lastError != null && map.lastMapReadyAgeMs == null) -> add(mapConfigurationNotice())
            !map.internetLikelyOk -> add(mapNetworkNotice())
        }
    }

    private fun mapNetworkNotice() = SettingsOperationalNotice(
        id = SettingsOperationalNotice.Id.MAP_NET,
        severity = SettingsOperationalNotice.Severity.WARNING,
        title = "Mapa sin conexión",
        summary = "MAP_NET: no hay una red activa",
        help = "Las teselas del mapa y la actualización online de radares pueden fallar sin datos, " +
            "con cobertura débil, un portal cautivo, DNS/VPN o un servicio temporalmente caído. " +
            "El GPS, la interfaz local y el contenido en caché pueden seguir funcionando.",
        action = SettingsOperationalNotice.Action.OPEN_CONNECTIVITY_SETTINGS,
        dismissible = true
    )

    private fun mapConfigurationNotice() = SettingsOperationalNotice(
        id = SettingsOperationalNotice.Id.MAP_CONFIGURATION,
        severity = SettingsOperationalNotice.Severity.ERROR,
        title = "Mapa no disponible",
        summary = "Falta configuración, Play Services o falló el arranque",
        help = "Este aviso no es MAP_NET. Indica una clave de Maps ausente, Google Play Services " +
            "no disponible o un error al iniciar el mapa. Revisar la conexión no corrige por sí solo " +
            "un problema de configuración.",
        action = SettingsOperationalNotice.Action.OPEN_MAP,
        dismissible = false
    )

    private fun torqueUnavailableNotice() = SettingsOperationalNotice(
        id = SettingsOperationalNotice.Id.TORQUE_UNAVAILABLE,
        severity = SettingsOperationalNotice.Severity.WARNING,
        title = "Torque Pro no instalado",
        summary = "La app Torque no se puede abrir",
        help = "Instala Torque Pro y configura su adaptador OBD. Elegir Torque como fuente de " +
            "telemetría no instala la app ni conecta automáticamente el adaptador.",
        dismissible = true
    )

    private fun locationPermissionNotice() = SettingsOperationalNotice(
        id = SettingsOperationalNotice.Id.LOCATION_PERMISSION,
        severity = SettingsOperationalNotice.Severity.WARNING,
        title = "Sin permiso de ubicación",
        summary = "El launcher no puede leer la posición GPS",
        help = "Concede el permiso de ubicación en Android para actualizar mapa, velocidad GPS y " +
            "funciones que dependen de la posición.",
        action = SettingsOperationalNotice.Action.OPEN_LOCATION_SETTINGS,
        dismissible = true
    )

    private fun notificationListenerNotice() = SettingsOperationalNotice(
        id = SettingsOperationalNotice.Id.NOTIFICATION_LISTENER,
        severity = SettingsOperationalNotice.Severity.WARNING,
        title = "Acceso a notificaciones desactivado",
        summary = "La música puede no actualizar metadatos",
        help = "Activa el acceso a notificaciones del launcher para recibir los cambios de canción " +
            "de aplicaciones que los publican por MediaSession.",
        action = SettingsOperationalNotice.Action.OPEN_NOTIFICATION_LISTENER_SETTINGS,
        dismissible = true
    )

    private fun telemetryTimeoutNotice() = SettingsOperationalNotice(
        id = SettingsOperationalNotice.Id.TELEMETRY_TIMEOUT,
        severity = SettingsOperationalNotice.Severity.WARNING,
        title = "Telemetría sin respuesta",
        summary = "No llegan datos recientes del vehículo",
        help = "La fuente seleccionada no ha enviado datos a tiempo. Comprueba el adaptador OBD, " +
            "la conexión CAN y la fuente de telemetría elegida.",
        dismissible = true
    )

    private fun appNotLaunchableNotice() = SettingsOperationalNotice(
        id = SettingsOperationalNotice.Id.APP_NOT_LAUNCHABLE,
        severity = SettingsOperationalNotice.Severity.WARNING,
        title = "Aplicación configurada no disponible",
        summary = "Un acceso configurado no se puede abrir",
        help = "Revisa la aplicación seleccionada en Ajustes. Puede haberse desinstalado, desactivado " +
            "o no exponer una actividad de inicio compatible.",
        dismissible = true
    )

    private companion object {
        private const val TORQUE_SOURCE = "torque"
    }
}
