package com.ruben.launcherruby.core.notifications

import android.app.Notification
import android.content.ComponentName
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.ruben.launcherruby.features.maps.navigation.NavigationCoordinatorDecision
import com.ruben.launcherruby.features.maps.navigation.NavigationNotificationCoordinator
import com.ruben.launcherruby.features.maps.navigation.NavigationNotificationPayload
import com.ruben.launcherruby.features.maps.navigation.NavigationNotificationUpdate
import com.ruben.launcherruby.features.maps.navigation.NavigationState

class NotificationReceiver : NotificationListenerService() {

    private val navigationCoordinator = NavigationNotificationCoordinator()
    private val navigationExpiryHandler = Handler(Looper.getMainLooper())
    private val navigationExpiryCallback = Runnable {
        applyNavigationDecision(
            navigationCoordinator.onGraceExpired(SystemClock.elapsedRealtime())
        )
    }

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
        applyNavigationDecision(
            navigationCoordinator.onNotificationsInitialized(
                active.map(::toNavigationPayload),
                SystemClock.elapsedRealtime()
            )
        )
    }

    override fun onListenerDisconnected() {
        limpiarEstadoServicio()
        requestRebindIfSupported()
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        sbn ?: return
        if (!listenerState.onNotificationPosted(sbn.key, sbn.packageName)) return
        processNavigationNotification(sbn)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        sbn ?: return
        if (!listenerState.onNotificationRemoved(sbn.key)) return
        applyNavigationDecision(navigationCoordinator.onNotificationRemoved(sbn.key))
    }

    override fun onDestroy() {
        limpiarEstadoServicio()
        super.onDestroy()
    }

    private fun limpiarEstadoServicio() {
        cancelNavigationExpiry()
        navigationCoordinator.clear()
        NavigationState.clear()
        listenerState.disconnect()
    }

    private fun processNavigationNotification(sbn: StatusBarNotification) {
        applyNavigationDecision(
            navigationCoordinator.onNotificationUpdated(
                toNavigationPayload(sbn),
                SystemClock.elapsedRealtime()
            )
        )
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

    private fun applyNavigationDecision(decision: NavigationCoordinatorDecision) {
        if (decision.cancelExpiry) {
            cancelNavigationExpiry()
        }
        decision.expiresAtMs?.let(::scheduleNavigationExpiry)

        when (val update = decision.update) {
            is NavigationNotificationUpdate.Publish -> NavigationState.publish(update.state)
            NavigationNotificationUpdate.Clear -> NavigationState.clear()
            NavigationNotificationUpdate.Ignore -> Unit
        }
    }

    private fun scheduleNavigationExpiry(expiresAtMs: Long) {
        navigationExpiryHandler.removeCallbacks(navigationExpiryCallback)
        val delayMs = (expiresAtMs - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
        navigationExpiryHandler.postDelayed(navigationExpiryCallback, delayMs)
    }

    private fun cancelNavigationExpiry() {
        navigationExpiryHandler.removeCallbacks(navigationExpiryCallback)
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
