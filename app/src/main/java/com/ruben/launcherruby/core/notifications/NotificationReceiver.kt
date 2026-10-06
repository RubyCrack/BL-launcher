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
import com.ruben.launcherruby.features.maps.navigation.NavigationNotificationRouter
import com.ruben.launcherruby.features.maps.navigation.NavigationNotificationUpdate
import com.ruben.launcherruby.features.maps.navigation.NavigationState
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger

internal const val NAVIGATION_PAYLOAD_FIELD_MAX_CHARS = 512

internal fun boundedNavigationPayloadText(value: CharSequence?): String? {
    val stringValue = value?.toString() ?: return null
    return if (stringValue.length <= NAVIGATION_PAYLOAD_FIELD_MAX_CHARS) {
        stringValue
    } else {
        stringValue.substring(0, NAVIGATION_PAYLOAD_FIELD_MAX_CHARS)
    }
}

class NotificationReceiver : NotificationListenerService() {

    private val navigationCoordinator = NavigationNotificationCoordinator()
    private val navigationParseDiagnosticGate = NavigationParseDiagnosticGate()
    private val navigationExpiryHandler = Handler(Looper.getMainLooper())
    private val navigationExpiryCallback = Runnable {
        val lease = listenerLease ?: return@Runnable
        if (!listenerState.isCurrent(lease)) return@Runnable
        applyNavigationDecision(
            lease,
            navigationCoordinator.onGraceExpired(SystemClock.elapsedRealtime())
        )
    }
    private var listenerLease: NotificationListenerLease? = null
    private var destroying = false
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
        if (destroying) return
        super.onListenerConnected()
        val active = activeNotifications.orEmpty()
        val lease = listenerState.connect(active.associate { notification ->
            notification.key to notification.packageName
        })
        listenerLease = lease
        applyNavigationDecision(
            lease,
            navigationCoordinator.onNotificationsInitialized(
                active.filter { notification ->
                    NavigationNotificationRouter.isSupportedPackage(notification.packageName)
                }.map(::toNavigationPayload),
                SystemClock.elapsedRealtime()
            )
        )
        registerScreenOnReceiver()
    }

    override fun onListenerDisconnected() {
        limpiarEstadoServicio()
        if (!destroying && !listenerState.snapshot().connected) requestRebindIfSupported()
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        sbn ?: return
        val lease = listenerLease ?: return
        if (!listenerState.onNotificationPosted(lease, sbn.key, sbn.packageName)) return
        if (!NavigationNotificationRouter.isSupportedPackage(sbn.packageName)) return
        processNavigationNotification(sbn, lease)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        sbn ?: return
        val lease = listenerLease ?: return
        if (!listenerState.onNotificationRemoved(lease, sbn.key)) return
        applyNavigationDecision(lease, navigationCoordinator.onNotificationRemoved(sbn.key))
    }

    override fun onDestroy() {
        destroying = true
        limpiarEstadoServicio()
        super.onDestroy()
    }

    private fun limpiarEstadoServicio() {
        val lease = listenerLease
        cancelNavigationExpiry()
        unregisterScreenOnReceiver()
        navigationParseDiagnosticGate.reset()
        navigationCoordinator.clear()
        if (lease != null) {
            if (listenerState.disconnect(lease)) {
                NavigationState.clear()
            }
        }
        listenerLease = null
    }

    private fun processNavigationNotification(
        sbn: StatusBarNotification,
        lease: NotificationListenerLease
    ) {
        if (!NavigationNotificationRouter.isSupportedPackage(sbn.packageName)) return
        if (!listenerState.isCurrent(lease)) return
        applyNavigationDecision(
            lease,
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
            title = boundedNavigationPayloadText(
                extras?.getCharSequence(Notification.EXTRA_TITLE)
            ),
            text = boundedNavigationPayloadText(
                extras?.getCharSequence(Notification.EXTRA_TEXT)
            ),
            sub = boundedNavigationPayloadText(
                extras?.getCharSequence(Notification.EXTRA_SUB_TEXT)
            ),
            big = boundedNavigationPayloadText(
                extras?.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ),
            postedAtMillis = sbn.postTime
        )
    }

    private fun applyNavigationDecision(
        lease: NotificationListenerLease,
        decision: NavigationCoordinatorDecision
    ) {
        if (!listenerState.isCurrent(lease)) return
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
        val lease = listenerLease ?: return
        if (!listenerState.isCurrent(lease)) return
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
