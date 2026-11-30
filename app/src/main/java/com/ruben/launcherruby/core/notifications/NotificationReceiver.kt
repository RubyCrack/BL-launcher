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
import android.provider.Settings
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
import java.lang.ref.WeakReference
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

internal const val NAVIGATION_PAYLOAD_FIELD_MAX_CHARS = 512
internal const val NAVIGATION_RESYNC_MAX_EVENTS = 256

internal fun boundedNavigationPayloadText(value: CharSequence?): String? =
    value?.take(NAVIGATION_PAYLOAD_FIELD_MAX_CHARS)?.toString()

class NotificationReceiver : NotificationListenerService() {

    private val navigationCoordinator = NavigationNotificationCoordinator()
    private val navigationParseDiagnosticGate = NavigationParseDiagnosticGate()
    private val navigationExpiryHandler = Handler(Looper.getMainLooper())
    private val navigationExpiryCallback = Runnable {
        synchronized(navigationStateLock) {
            val lease = listenerLease ?: return@Runnable
            if (!listenerState.isCurrent(lease)) return@Runnable
            applyNavigationDecision(
                lease,
                navigationCoordinator.onGraceExpired(SystemClock.elapsedRealtime())
            )
        }
    }
    internal var activeNotificationsProvider: (() -> Array<StatusBarNotification>?)? = null
    private var listenerLease: NotificationListenerLease? = null
    private val resyncEngine = NavigationResyncEngine(navigationStateLock)
    internal var retryDispatcher: CoroutineDispatcher = Dispatchers.IO
    internal var retryBusyObserver: (() -> Unit)? = null
    internal var retryRead: suspend (() -> Array<StatusBarNotification>?) -> Array<StatusBarNotification>? = { read ->
        resyncEngine.defaultRetryRead(read)
    }

    @Volatile
    private var destroying = false
    private var pendingNavigationExpiryAtMs: Long? = null
    private var screenOnReceiverRegistered = false
    private val screenOnReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != Intent.ACTION_SCREEN_ON) return
            if (!reconcileNavigationExpiryOnScreenOn()) {
                resyncActiveNavigationNotifications()
            }
        }
    }

    companion object {
        private val listenerState = NotificationListenerState()
        private val navigationStateLock = Any()
        private var powerAwake = true

        @Volatile
        private var activeReceiver: WeakReference<NotificationReceiver>? = null

        fun notificationSnapshot(): NotificationListenerSnapshot = listenerState.snapshot()

        fun isAccessGranted(context: Context): Boolean = runCatching {
            val enabledListeners = Settings.Secure.getString(
                context.contentResolver,
                "enabled_notification_listeners"
            )
            NotificationAccessPolicy.isComponentEnabled(
                enabledListeners = enabledListeners,
                packageName = context.packageName,
                listenerClass = NotificationReceiver::class.java.name
            )
        }.getOrDefault(false)

        fun onPowerChanged(awake: Boolean) {
            synchronized(navigationStateLock) {
                powerAwake = awake
                if (!awake) {
                    activeReceiver?.get()?.resetNavigationForPowerOff()
                    NavigationState.clear()
                    return
                }
            }
            activeReceiver?.get()?.let { receiver ->
                if (!receiver.reconcileNavigationExpiryOnScreenOn()) {
                    receiver.resyncActiveNavigationNotifications()
                }
            }
        }
    }

    override fun onListenerConnected() {
        if (destroying) return
        super.onListenerConnected()
        val active = runCatching {
            activeNotificationsProvider?.invoke() ?: activeNotifications.orEmpty()
        }.getOrElse { emptyArray() }
        synchronized(navigationStateLock) {
            if (destroying) return
            activeReceiver = WeakReference(this)
            val lease = listenerState.connect(active.associate { notification ->
                notification.key to notification.packageName
            })
            listenerLease = lease
            if (powerAwake) {
                applyNavigationDecision(
                    lease,
                    navigationCoordinator.onNotificationsInitialized(
                        active.filter { notification ->
                            NavigationNotificationRouter.isSupportedPackage(notification.packageName)
                        }.map(::toNavigationPayload)
                    )
                )
            }
            registerScreenOnReceiver()
        }
    }

    override fun onListenerDisconnected() {
        limpiarEstadoServicio()
        if (!destroying && !listenerState.snapshot().connected) requestRebindIfSupported()
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        sbn ?: return
        synchronized(navigationStateLock) {
            val lease = listenerLease ?: return
            if (!listenerState.onNotificationPosted(lease, sbn.key, sbn.packageName)) return
            if (!powerAwake || !NavigationNotificationRouter.isSupportedPackage(sbn.packageName)) return
            val nowMs = SystemClock.elapsedRealtime()
            val payload = toNavigationPayload(sbn)
            resyncEngine.record(NavigationResyncEngine.Event(sbn.key, payload, nowMs))
            processNavigationNotification(payload, lease, nowMs)
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        sbn ?: return
        synchronized(navigationStateLock) {
            val lease = listenerLease ?: return
            if (!listenerState.onNotificationRemoved(lease, sbn.key)) return
            if (!powerAwake) return
            if (NavigationNotificationRouter.isSupportedPackage(sbn.packageName)) {
                resyncEngine.record(NavigationResyncEngine.Event(sbn.key, null, 0L))
            }
            applyNavigationDecision(lease, navigationCoordinator.onNotificationRemoved(sbn.key))
        }
    }

    override fun onDestroy() {
        destroying = true
        limpiarEstadoServicio()
        resyncEngine.destroy()
        super.onDestroy()
    }

    private fun limpiarEstadoServicio() {
        synchronized(navigationStateLock) {
            val lease = listenerLease
            cancelNavigationExpiry()
            unregisterScreenOnReceiver()
            navigationParseDiagnosticGate.reset()
            navigationCoordinator.clear()
            resyncEngine.cancelRetry()
            if (activeReceiver?.get() === this) {
                activeReceiver = null
            }
            if (lease != null) {
                if (listenerState.disconnect(lease)) {
                    NavigationState.clear()
                }
            }
            listenerLease = null
        }
    }

    private fun processNavigationNotification(
        payload: NavigationNotificationPayload,
        lease: NotificationListenerLease,
        nowMs: Long
    ) {
        if (!listenerState.isCurrent(lease)) return
        applyNavigationDecision(
            lease,
            navigationCoordinator.onNotificationUpdated(
                payload,
                nowMs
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

    private fun reconcileNavigationExpiryOnScreenOn(): Boolean = synchronized(navigationStateLock) {
        if (!powerAwake || destroying) return false
        val lease = listenerLease ?: return false
        if (!listenerState.isCurrent(lease)) return false
        if (pendingNavigationExpiryAtMs == null) return false
        navigationExpiryHandler.removeCallbacks(navigationExpiryCallback)
        navigationExpiryHandler.post(navigationExpiryCallback)
        true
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

    private fun resetNavigationForPowerOff() {
        resyncEngine.cancelRetry()
        cancelNavigationExpiry()
        navigationParseDiagnosticGate.reset()
        navigationCoordinator.clear()
    }

    private fun resyncActiveNavigationNotifications() {
        val lease = synchronized(navigationStateLock) {
            listenerLease?.takeIf { powerAwake && !destroying && listenerState.isCurrent(it) }
        } ?: return
        resyncEngine.runResync(
            canProceed = { powerAwake && !destroying && listenerLease === lease && listenerState.isCurrent(lease) },
            readSnapshot = { runCatching { activeNotificationsProvider?.invoke() ?: activeNotifications }.getOrNull() },
            retryDispatcher = retryDispatcher,
            retryBusyObserver = { retryBusyObserver?.invoke() },
            retryRead = retryRead,
            applySnapshot = { active, events ->
                applyNavigationDecision(
                    lease,
                    navigationCoordinator.onNotificationsResynced(
                        active.filter { notification ->
                            NavigationNotificationRouter.isSupportedPackage(notification.packageName)
                        }.map(::toNavigationPayload)
                    )
                )
                // Reapply callbacks delivered while the snapshot was being read.
                for (event in events) {
                    if (event.payload != null) {
                        processNavigationNotification(event.payload, lease, event.atMs)
                    } else {
                        applyNavigationDecision(lease, navigationCoordinator.onNotificationRemoved(event.key))
                    }
                }
            }
        )
    }
}
