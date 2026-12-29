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
    @Volatile
    internal var activeNotificationsProvider: (() -> Array<StatusBarNotification>?)? = null
    private var listenerLease: NotificationListenerLease? = null
    private val resyncEngine = NavigationResyncEngine(navigationStateLock)
    internal var snapshotDispatcher: CoroutineDispatcher = Dispatchers.IO
    internal var snapshotRead: suspend (() -> Array<StatusBarNotification>?) -> Array<StatusBarNotification>? =
        resyncEngine::read

    @Volatile
    private var destroying = false
    private var pendingNavigationExpiryAtMs: Long? = null
    private var screenOnReceiverRegistered = false
    private val screenOnReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != Intent.ACTION_SCREEN_ON) return
            val reconciled = reconcileNavigationExpiryOnScreenOn()
            if (!reconciled || !listenerState.snapshot().inventoryReady) {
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
                    activeReceiver?.get()?.resetNotificationSession()
                    NavigationState.clear()
                    return
                }
            }
            activeReceiver?.get()?.let { receiver ->
                receiver.reconcileNavigationExpiryOnScreenOn()
                receiver.resyncActiveNavigationNotifications()
            }
        }
    }

    override fun onListenerConnected() {
        if (destroying) return
        super.onListenerConnected()
        synchronized(navigationStateLock) {
            if (destroying) return
            resetNotificationSession()
            NavigationState.clear()
            activeReceiver = WeakReference(this)
            listenerLease = listenerState.connect()
            registerScreenOnReceiver()
        }
        resyncActiveNavigationNotifications()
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
            if (!powerAwake) return
            if (!NavigationNotificationRouter.isSupportedPackage(sbn.packageName)) {
                resyncEngine.record(sbn.key, sbn.packageName, null)
                return
            }
            val nowMs = SystemClock.elapsedRealtime()
            val payload = toNavigationPayload(sbn)
            resyncEngine.record(sbn.key, sbn.packageName, NavigationResyncEngine.Event(sbn.key, payload, nowMs))
            processNavigationNotification(payload, lease, nowMs)
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        sbn ?: return
        synchronized(navigationStateLock) {
            val lease = listenerLease ?: return
            if (!listenerState.onNotificationRemoved(lease, sbn.key)) return
            if (!powerAwake) return
            val navigation = NavigationNotificationRouter.isSupportedPackage(sbn.packageName)
            resyncEngine.record(sbn.key, null, if (navigation) NavigationResyncEngine.Event(sbn.key, null, 0L) else null)
            if (!navigation) return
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
            resyncEngine.cancelResync()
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
        val registered = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(screenOnReceiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                registerReceiver(screenOnReceiver, filter)
            }
        }.isSuccess
        if (registered) screenOnReceiverRegistered = true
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

    private fun resetNotificationSession() {
        listenerLease?.let { listenerState.replace(it, null) }
        resyncEngine.cancelResync()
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
            dispatcher = snapshotDispatcher,
            readSnapshot = {
                snapshotRead {
                    runCatching {
                        val provider = activeNotificationsProvider
                        if (provider != null) provider() else activeNotifications
                    }.onFailure { if (it is Error) throw it }.getOrNull()
                }
            },
            onReadFailed = { listenerState.replace(lease, null) },
            applySnapshot = { active, session ->
                val packages = active.associateTo(mutableMapOf()) { it.key to it.packageName }
                for ((key, name) in session.packages) {
                    if (name == null) packages.remove(key) else packages[key] = name
                }
                listenerState.replace(lease, packages)
                var decision = navigationCoordinator.onNotificationsResynced(
                    active.filter { NavigationNotificationRouter.isSupportedPackage(it.packageName) }
                        .map(::toNavigationPayload)
                )
                // Publish only the final decision so a stale snapshot cannot flash over live guidance.
                for (event in session.events) {
                    val next = if (event.payload != null) {
                        navigationCoordinator.onNotificationUpdated(event.payload, event.atMs)
                    } else {
                        navigationCoordinator.onNotificationRemoved(event.key)
                    }
                    if (next.update != NavigationNotificationUpdate.Ignore) {
                        decision = next
                    } else if (next.expiresAtMs != null) {
                        decision = next.copy(update = decision.update)
                    }
                }
                applyNavigationDecision(lease, decision)
            }
        )
    }
}
