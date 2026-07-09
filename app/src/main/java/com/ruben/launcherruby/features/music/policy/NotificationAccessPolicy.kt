package com.ruben.launcherruby.features.music.policy

/**
 * Chequeo EXACTO del grant de notification-listener.
 *
 * Android guarda el acceso a notificaciones por COMPONENTE (`pkg/clase`, lista separada
 * por ':' en Settings.Secure "enabled_notification_listeners"), no por paquete. El chequeo
 * antiguo (`contains(packageName)`) daba un falso positivo cuando el grant apuntaba a una
 * clase renombrada (regresión 3.6.8: core.common.NotificationReceiver →
 * core.notifications.NotificationReceiver): el permiso "parecía" concedido, getActiveSessions
 * lanzaba SecurityException en silencio y el widget quedaba en "Sin reproducción" sin mostrar
 * la guía de activación.
 *
 * Puro (sin android.content.ComponentName) para poder testearse en JVM. Soporta la forma
 * larga `pkg/com.foo.Cls` y la corta `pkg/.rel.Cls` (relativa al paquete).
 */
object NotificationAccessPolicy {

    fun isComponentEnabled(
        enabledListeners: String?,
        packageName: String,
        listenerClass: String
    ): Boolean {
        if (enabledListeners.isNullOrBlank()) return false
        return enabledListeners.split(':').any { entry ->
            val slash = entry.indexOf('/')
            if (slash <= 0) return@any false
            val entryPkg = entry.substring(0, slash)
            if (entryPkg != packageName) return@any false
            val entryCls = entry.substring(slash + 1)
            val resolved = if (entryCls.startsWith(".")) entryPkg + entryCls else entryCls
            resolved == listenerClass
        }
    }
}
