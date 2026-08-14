package com.ruben.launcherruby.core.notifications

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.ruben.launcherruby.features.maps.navigation.NavigationNotificationParser
import com.ruben.launcherruby.features.maps.navigation.NavigationState

class NotificationReceiver : NotificationListenerService() {

    private var navKey: String? = null

    companion object {
        private const val PKG_MAPS = "com.google.android.apps.maps"
        private val listenerState = NotificationListenerState()

        fun notificationSnapshot(): NotificationListenerSnapshot = listenerState.snapshot()
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        val active = activeNotifications.orEmpty()
        listenerState.connect(active.associate { notification ->
            notification.key to notification.packageName
        })
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        limpiarEstadoServicio()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        sbn ?: return
        listenerState.onNotificationPosted(sbn.key, sbn.packageName)
        if (sbn.packageName != PKG_MAPS) return
        val notification = sbn.notification ?: return
        if (notification.flags and Notification.FLAG_ONGOING_EVENT == 0) return

        val extras = notification.extras ?: return
        val parsed = NavigationNotificationParser.parse(
            title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString(),
            text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString(),
            sub = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString(),
            big = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
        )
        if (parsed != null) {
            navKey = sbn.key
            NavigationState.publish(parsed)
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        sbn?.let { notification -> listenerState.onNotificationRemoved(notification.key) }
        if (sbn != null && sbn.key == navKey) {
            navKey = null
            NavigationState.clear()
        }
    }

    override fun onDestroy() {
        limpiarEstadoServicio()
        super.onDestroy()
    }

    private fun limpiarEstadoServicio() {
        navKey = null
        NavigationState.clear()
        listenerState.disconnect()
    }
}
