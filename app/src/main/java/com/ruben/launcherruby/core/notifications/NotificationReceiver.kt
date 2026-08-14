package com.ruben.launcherruby.core.notifications

import android.app.Notification
import android.content.ComponentName
import android.os.Build
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.ruben.launcherruby.features.maps.navigation.NavigationNotificationCoordinator
import com.ruben.launcherruby.features.maps.navigation.NavigationNotificationPayload
import com.ruben.launcherruby.features.maps.navigation.NavigationNotificationUpdate
import com.ruben.launcherruby.features.maps.navigation.NavigationState

class NotificationReceiver : NotificationListenerService() {

    private val navigationCoordinator = NavigationNotificationCoordinator()

    companion object {
        private val listenerState = NotificationListenerState()

        fun notificationSnapshot(): NotificationListenerSnapshot = listenerState.snapshot()
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        val active = activeNotifications.orEmpty()
        listenerState.connect(active.associate { notification ->
            notification.key to notification.packageName
        })
        applyNavigationUpdate(
            navigationCoordinator.onNotificationsInitialized(active.map(::toNavigationPayload))
        )
    }

    override fun onListenerDisconnected() {
        limpiarEstadoServicio()
        requestRebindIfSupported()
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        sbn ?: return
        listenerState.onNotificationPosted(sbn.key, sbn.packageName)
        processNavigationNotification(sbn)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        sbn?.let { notification -> listenerState.onNotificationRemoved(notification.key) }
        if (sbn != null) {
            applyNavigationUpdate(navigationCoordinator.onNotificationRemoved(sbn.key))
        }
    }

    override fun onDestroy() {
        limpiarEstadoServicio()
        super.onDestroy()
    }

    private fun limpiarEstadoServicio() {
        navigationCoordinator.clear()
        NavigationState.clear()
        listenerState.disconnect()
    }

    private fun processNavigationNotification(sbn: StatusBarNotification) {
        applyNavigationUpdate(navigationCoordinator.onNotificationUpdated(toNavigationPayload(sbn)))
    }

    private fun toNavigationPayload(sbn: StatusBarNotification): NavigationNotificationPayload {
        val notification = sbn.notification
        val extras = notification.extras
        return NavigationNotificationPayload(
            key = sbn.key,
            packageName = sbn.packageName,
            isOngoing = notification.flags and Notification.FLAG_ONGOING_EVENT != 0,
            title = extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString(),
            text = extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString(),
            sub = extras?.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString(),
            big = extras?.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString(),
            postedAtMillis = sbn.postTime
        )
    }

    private fun applyNavigationUpdate(update: NavigationNotificationUpdate) {
        when (update) {
            is NavigationNotificationUpdate.Publish -> NavigationState.publish(update.state)
            NavigationNotificationUpdate.Clear -> NavigationState.clear()
            NavigationNotificationUpdate.Ignore -> Unit
        }
    }

    private fun requestRebindIfSupported() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            runCatching {
                NotificationListenerService.requestRebind(
                    ComponentName(this, NotificationReceiver::class.java)
                )
            }
        }
    }
}
