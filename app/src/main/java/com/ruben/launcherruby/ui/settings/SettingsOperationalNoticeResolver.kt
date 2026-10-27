package com.ruben.launcherruby.ui.settings

import com.ruben.launcherruby.core.events.LauncherEventBus
import com.ruben.launcherruby.features.maps.MapFallbackPolicy

internal class SettingsOperationalNoticeResolver {
    fun resolve(input: SettingsOperationalNoticeInput): List<SettingsOperationalNotice> = buildList {
        addMapNotice(input)
        if (input.obdEnabled && input.telemetrySource == TORQUE_SOURCE && !input.torqueLaunchable) {
            add(torqueUnavailableNotice())
        }
        if (!input.locationPermissionGranted) add(locationPermissionNotice())
        if (!input.notificationListenerEnabled) add(notificationListenerNotice())
        if (input.telemetryStatus == LauncherEventBus.TelemetryStatus.TIMEOUT) add(telemetryTimeoutNotice())
        if (input.appStates.any { it.packageName != "--" && !it.launchable }) add(appNotLaunchableNotice())
    }.filterNot { notice -> notice.dismissible && notice.id in input.dismissedIds }

    private fun MutableList<SettingsOperationalNotice>.addMapNotice(input: SettingsOperationalNoticeInput) {
        when (MapFallbackPolicy.resolve(input.map).mode) {
            MapFallbackPolicy.Mode.FATAL -> add(mapConfigurationNotice())
            MapFallbackPolicy.Mode.NETWORK_WARNING -> add(mapNetworkNotice())
            MapFallbackPolicy.Mode.HIDDEN -> Unit
        }
    }

    private fun mapNetworkNotice() = SettingsOperationalNotice(
        id = SettingsOperationalNotice.Id.MAP_NET,
        severity = SettingsOperationalNotice.Severity.WARNING,
        title = "Conectividad del mapa sin confirmar",
        summary = "MAP_NET: Android no reportó una red activa potencialmente apta para Internet",
        help = "Esta observación puntual de Android no demuestra que Maps SDK haya fallado ni confirma " +
            "si Internet funciona. Si la radio está realmente sin conexión, activa datos móviles o Wi‑Fi, " +
            "desactiva el modo avión y comprueba la cobertura. Si Internet funciona en otras apps, revisa " +
            "restricciones de datos del launcher, VPN o DNS y vuelve a abrir el mapa. Este aviso solo informa " +
            "del estado de conectividad que Android reportó; el GPS y el contenido en caché pueden seguir funcionando.",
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
