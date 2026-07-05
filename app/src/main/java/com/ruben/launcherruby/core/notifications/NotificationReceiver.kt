package com.ruben.launcherruby.core.notifications

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.ruben.launcherruby.features.maps.navigation.NavigationNotificationParser
import com.ruben.launcherruby.features.maps.navigation.NavigationState
import java.lang.ref.WeakReference

class NotificationReceiver : NotificationListenerService() {

    // Clave (String, sin Context → sin leak) de la notificación de navegación que publicamos,
    // para limpiar el estado SOLO cuando esa misma notificación desaparece.
    private var navKey: String? = null

    companion object {
        private const val PKG_MAPS = "com.google.android.apps.maps"

        // FIX-A: @Volatile garantiza visibilidad entre hilos sin synchronized.
        // El NotificationManagerService puede llamar onCreate/onDestroy desde
        // hilos distintos al Main en algunas ROMs de head unit chinas.
        // Sin @Volatile, otro hilo podría leer una referencia stale (no null
        // aunque ya se hubiera limpiado, o null aunque ya se hubiera asignado).
        @Volatile
        private var weakInstance: WeakReference<NotificationReceiver>? = null

        fun getInstance(): NotificationReceiver? = weakInstance?.get()
    }

    override fun onCreate() {
        super.onCreate()
        weakInstance = WeakReference(this)
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        limpiarEstadoServicio()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        // No cachear sbn: retiene un Context interno → leak garantizado.
        // Solo extraemos strings de la notificación de navegación de Google Maps.
        sbn ?: return
        if (sbn.packageName != PKG_MAPS) return
        val n = sbn.notification ?: return
        // La notificación de navegación es persistente; ignoramos avisos puntuales de Maps.
        if (n.flags and Notification.FLAG_ONGOING_EVENT == 0) return

        val ex = n.extras ?: return
        val parsed = NavigationNotificationParser.parse(
            title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString(),
            text = ex.getCharSequence(Notification.EXTRA_TEXT)?.toString(),
            sub = ex.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString(),
            big = ex.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
        )
        if (parsed != null) {
            navKey = sbn.key
            NavigationState.publish(parsed)
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        // Limpiar el banner solo cuando desaparece LA notificación de navegación que publicamos.
        if (sbn != null && sbn.key == navKey) {
            navKey = null
            NavigationState.clear()
        }
    }

    override fun onDestroy() {
        // FIX-B: requestUnbind() con reintento y limpieza total de instancia.
        // En algunas radios Android 9, el sistema retiene el wrapper nativo.
        // Llamar a requestUnbind() es la única forma oficial de soltar esa referencia.
        try {
            requestUnbind()
        } catch (_: Exception) {
            // Silencioso: el canal ya puede estar cerrado
        }

        limpiarEstadoServicio()
        super.onDestroy()
    }

    private fun limpiarEstadoServicio() {
        navKey = null
        NavigationState.clear()
        weakInstance?.clear()
        weakInstance = null
    }
}
