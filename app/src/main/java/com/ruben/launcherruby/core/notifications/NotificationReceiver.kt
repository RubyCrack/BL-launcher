package com.ruben.launcherruby.core.notifications

import android.app.Notification
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.ruben.launcherruby.features.maps.navigation.NavigationMalformedMetadata
import com.ruben.launcherruby.features.maps.navigation.NavigationCoordinatorDecision
import com.ruben.launcherruby.features.maps.navigation.NavigationParseDiagnosticGate
import com.ruben.launcherruby.features.maps.navigation.NavigationNotificationCoordinator
import com.ruben.launcherruby.features.maps.navigation.NavigationNotificationPayload
import com.ruben.launcherruby.features.maps.navigation.NavigationNotificationUpdate
import com.ruben.launcherruby.features.maps.navigation.NavigationState
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger

class NotificationReceiver : NotificationListenerService() {

    private val navigationCoordinator = NavigationNotificationCoordinator()
    private val navigationParseDiagnosticGate = NavigationParseDiagnosticGate()
    private val navigationExpiryHandler = Handler(Looper.getMainLooper())
    private val navigationExpiryCallback = Runnable {
        applyNavigationDecision(
            navigationCoordinator.onGraceExpired(SystemClock.elapsedRealtime())
        )
    }
    private var pendingNavigationExpiryAtMs: Long? = null
    private var screenOnReceiverRegistered = false
    private val screenOnReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != Intent.ACTION_SCREEN_ON) return
            reconcileNavigationExpiryOnScreenOn()
        }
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
        registerScreenOnReceiver()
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
        unregisterScreenOnReceiver()
        navigationParseDiagnosticGate.reset()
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
        decision.malformedMetadata?.let(::logMalformedNavigationDiagnostic)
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

    private fun logMalformedNavigationDiagnostic(metadata: NavigationMalformedMetadata) {
        if (!CanBusDiagnosticLogger.isAcceptingEvents) return
        val diagnostic = navigationParseDiagnosticGate.accept(
            provider = metadata.provider,
            reason = metadata.reason,
            fieldShape = metadata.fieldShape,
            nowMs = SystemClock.elapsedRealtime()
        ) ?: return
        CanBusDiagnosticLogger.log(diagnostic)
    }

    private fun scheduleNavigationExpiry(expiresAtMs: Long) {
        navigationExpiryHandler.removeCallbacks(navigationExpiryCallback)
        pendingNavigationExpiryAtMs = expiresAtMs
        val delayMs = (expiresAtMs - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
        navigationExpiryHandler.postDelayed(navigationExpiryCallback, delayMs)
    }

    private fun cancelNavigationExpiry() {
        navigationExpiryHandler.removeCallbacks(navigationExpiryCallback)
        pendingNavigationExpiryAtMs = null
    }

    private fun reconcileNavigationExpiryOnScreenOn() {
        if (pendingNavigationExpiryAtMs == null) return
        navigationExpiryHandler.removeCallbacks(navigationExpiryCallback)
        navigationExpiryHandler.post(navigationExpiryCallback)
    }

    private fun registerScreenOnReceiver() {
        if (screenOnReceiverRegistered) return
        val filter = IntentFilter(Intent.ACTION_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(screenOnReceiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(screenOnReceiver, filter)
        }
        screenOnReceiverRegistered = true
    }

    private fun unregisterScreenOnReceiver() {
        if (!screenOnReceiverRegistered) return
        screenOnReceiverRegistered = false
        runCatching { unregisterReceiver(screenOnReceiver) }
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
