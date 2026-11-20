package com.ruben.launcherruby.core.notifications

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationReceiverLifecycleContractTest {
    private val source = File(
        "src/main/java/com/ruben/launcherruby/core/notifications/NotificationReceiver.kt"
    ).readText()

    @Test
    fun destroyCleansOwnedStateWithoutRequestingAnotherUnbind() {
        val destroy = source.substringAfter("override fun onDestroy()")
            .substringBefore("private fun limpiarEstadoServicio")

        assertTrue(destroy.contains("destroying = true"))
        assertTrue(destroy.contains("limpiarEstadoServicio()"))
        assertTrue(destroy.contains("super.onDestroy()"))
        assertTrue(destroy.indexOf("destroying = true") < destroy.indexOf("limpiarEstadoServicio()"))
        assertTrue(
            destroy.indexOf("limpiarEstadoServicio()") < destroy.indexOf("super.onDestroy()")
        )
        assertFalse(destroy.contains("requestUnbind()"))
    }

    @Test
    fun listenerDisconnectionPublishesFailClosedBeforeFrameworkCallback() {
        val disconnected = source.substringAfter("override fun onListenerDisconnected()")
            .substringBefore("override fun onNotificationPosted")

        val cleanupIndex = disconnected.indexOf("limpiarEstadoServicio()")
        val superIndex = disconnected.indexOf("super.onListenerDisconnected()")

        assertTrue(cleanupIndex >= 0)
        assertTrue(superIndex >= 0)
        assertTrue(cleanupIndex < superIndex)
    }

    @Test
    fun listenerConnectionBuildsSnapshotFromActiveNotificationsBeforePublishingConnected() {
        val connected = source.substringAfter("override fun onListenerConnected()")
            .substringBefore("override fun onListenerDisconnected()")

        assertTrue(connected.contains("activeNotifications.orEmpty()"))
        assertTrue(connected.contains("listenerState.connect"))
        assertTrue(connected.contains("listenerLease = lease"))
        assertTrue(
            connected.contains(
                "navigationCoordinator.onNotificationsInitialized("
            )
        )
        assertTrue(
            connected.indexOf("listenerState.connect") <
                connected.indexOf("navigationCoordinator.onNotificationsInitialized")
        )
        assertTrue(connected.contains("NavigationNotificationRouter.isSupportedPackage"))
    }

    @Test
    fun listenerDisconnectionRequestsExactComponentRebindAfterCleanup() {
        val disconnected = source.substringAfter("override fun onListenerDisconnected()")
            .substringBefore("override fun onNotificationPosted")

        assertTrue(disconnected.contains("limpiarEstadoServicio()"))
        assertTrue(disconnected.contains("requestRebindIfSupported()"))
        assertTrue(
            disconnected.indexOf("limpiarEstadoServicio()") <
                disconnected.indexOf("requestRebindIfSupported()")
        )
        assertTrue(disconnected.contains("!destroying"))
        assertTrue(source.contains("Build.VERSION.SDK_INT >= Build.VERSION_CODES.N"))
        assertTrue(source.contains("NotificationListenerService.requestRebind("))
        assertTrue(source.contains("ComponentName(this, NotificationReceiver::class.java)"))
        assertTrue(source.contains("runCatching"))
    }

    @Test
    fun listenerDisconnectionSkipsRebindWhenAnotherOwnerRemainsConnected() {
        val disconnected = source.substringAfter("override fun onListenerDisconnected()")
            .substringBefore("override fun onNotificationPosted")

        assertTrue(disconnected.contains("!listenerState.snapshot().connected"))
    }

    @Test
    fun memoryBackendUsesTheSnapshotInsteadOfTheServiceInstance() {
        val backendSource = File(
            "src/main/java/com/ruben/launcherruby/ui/home/memory/HomeMemoryOptimizer.kt"
        ).readText()
        val activePackages = backendSource.substringAfter("override fun activeNotificationPackages()")
            .substringBefore("override fun nowEpochMs()")

        assertTrue(activePackages.contains("NotificationReceiver.notificationSnapshot()"))
        assertFalse(activePackages.contains("NotificationReceiver.getInstance()"))
        assertFalse(activePackages.contains("NotificationReceiver.isConnected()"))
    }

    @Test
    fun navigationCallbacksRunOnlyWhenListenerStateAcceptsTheEvent() {
        val posted = source.substringAfter("override fun onNotificationPosted")
            .substringBefore("override fun onNotificationRemoved")
        val removed = source.substringAfter("override fun onNotificationRemoved")
            .substringBefore("override fun onDestroy")

        assertTrue(posted.contains("if (!listenerState.onNotificationPosted"))
        assertTrue(removed.contains("if (!listenerState.onNotificationRemoved"))
        assertTrue(posted.contains("val lease = listenerLease ?: return"))
        assertTrue(removed.contains("val lease = listenerLease ?: return"))
        assertTrue(posted.contains("listenerState.onNotificationPosted(lease"))
        assertTrue(removed.contains("listenerState.onNotificationRemoved(lease"))
    }

    @Test
    fun navigationPayloadBoundsEveryAndroidTextFieldBeforeCoordinatorUse() {
        val payload = source.substringAfter("private fun toNavigationPayload")
            .substringBefore("private fun applyNavigationDecision")

        assertTrue(source.contains("NAVIGATION_PAYLOAD_FIELD_MAX_CHARS = 512"))
        assertTrue(payload.contains("title = boundedNavigationPayloadText("))
        assertTrue(payload.contains("text = boundedNavigationPayloadText("))
        assertTrue(payload.contains("sub = boundedNavigationPayloadText("))
        assertTrue(payload.contains("big = boundedNavigationPayloadText("))
    }

    @Test
    fun navigationGraceUsesOneReplaceableMainLooperCallbackAndMonotonicClock() {
        assertEquals(1, Regex("Handler\\(Looper\\.getMainLooper\\(\\)\\)").findAll(source).count())
        assertTrue(source.contains("private val navigationExpiryCallback = Runnable"))
        assertTrue(source.contains("SystemClock.elapsedRealtime()"))

        val schedule = source.substringAfter("private fun scheduleNavigationExpiry")
            .substringBefore("private fun cancelNavigationExpiry")

        assertTrue(schedule.contains("removeCallbacks(navigationExpiryCallback)"))
        assertTrue(schedule.contains("pendingNavigationExpiryAtMs = expiresAtMs"))
        assertTrue(schedule.contains("expiresAtMs - SystemClock.elapsedRealtime()"))
        assertTrue(schedule.contains("postDelayed(navigationExpiryCallback"))
        assertTrue(
            schedule.indexOf("removeCallbacks(navigationExpiryCallback)") <
                schedule.indexOf("postDelayed(navigationExpiryCallback")
        )
    }

    @Test
    fun applyingDecisionCancelsOldExpiryAndSchedulesOnlyAbsoluteDeadline() {
        val apply = source.substringAfter("private fun applyNavigationDecision")
            .substringBefore("private fun scheduleNavigationExpiry")

        assertTrue(apply.contains("if (decision.cancelExpiry)"))
        assertTrue(apply.contains("cancelNavigationExpiry()"))
        assertTrue(apply.contains("decision.expiresAtMs?.let(::scheduleNavigationExpiry)"))
    }

    @Test
    fun malformedDiagnosticsAreActiveGatedAndUseOnlySafeMetadata() {
        val apply = source.substringAfter("private fun applyNavigationDecision")
            .substringBefore("private fun scheduleNavigationExpiry")
        val diagnostic = source.substringAfter("private fun logMalformedNavigationDiagnostic")
            .substringBefore("private fun scheduleNavigationExpiry")

        assertTrue(apply.contains("decision.malformedMetadata?.let(::logMalformedNavigationDiagnostic)"))
        assertTrue(diagnostic.contains("if (!CanBusDiagnosticLogger.isAcceptingEvents) return"))
        assertTrue(diagnostic.contains("navigationParseDiagnosticGate.accept("))
        assertTrue(diagnostic.contains("CanBusDiagnosticLogger.log(diagnostic)"))
        assertTrue(diagnostic.contains("metadata.provider"))
        assertTrue(diagnostic.contains("metadata.reason"))
        assertTrue(diagnostic.contains("metadata.fieldShape"))
        assertTrue(
            diagnostic.indexOf("if (!CanBusDiagnosticLogger.isAcceptingEvents) return") <
                diagnostic.indexOf("navigationParseDiagnosticGate.accept(")
        )
        assertTrue(
            diagnostic.indexOf("navigationParseDiagnosticGate.accept(") <
                diagnostic.indexOf("CanBusDiagnosticLogger.log(diagnostic)")
        )
        assertFalse(diagnostic.contains("metadata.packageName"))
        assertFalse(diagnostic.contains("metadata.key"))
        assertFalse(diagnostic.contains("metadata.title"))
        assertFalse(diagnostic.contains("metadata.text"))
        assertFalse(diagnostic.contains("metadata.sub"))
        assertFalse(diagnostic.contains("metadata.big"))
    }

    @Test
    fun expiryCallbackReentersCoordinatorWithFreshMonotonicTime() {
        val callback = source.substringAfter("private val navigationExpiryCallback = Runnable")
            .substringBefore("companion object")

        assertTrue(callback.contains("listenerState.isCurrent(lease)"))
        assertTrue(callback.contains("navigationCoordinator.onGraceExpired("))
        assertTrue(callback.contains("SystemClock.elapsedRealtime()"))
        assertTrue(callback.contains("applyNavigationDecision"))
    }

    @Test
    fun screenOnReceiverRegistersIdempotentlyAfterListenerConnection() {
        val connected = source.substringAfter("override fun onListenerConnected()")
            .substringBefore("override fun onListenerDisconnected()")
        val register = source.substringAfter("private fun registerScreenOnReceiver()")
            .substringBefore("private fun unregisterScreenOnReceiver()")

        assertTrue(connected.contains("registerScreenOnReceiver()"))
        assertTrue(
            connected.indexOf("listenerState.connect") <
                connected.indexOf("registerScreenOnReceiver()")
        )
        assertTrue(register.contains("if (screenOnReceiverRegistered) return"))
        assertTrue(register.contains("IntentFilter(Intent.ACTION_SCREEN_ON)"))
        assertTrue(register.contains("screenOnReceiverRegistered = true"))
    }

    @Test
    fun screenOnWithPendingDeadlineImmediatelyPostsSameExpiryRunnable() {
        val receiver = source.substringAfter("private val screenOnReceiver = object")
            .substringBefore("companion object")
        val reconcile = source.substringAfter("private fun reconcileNavigationExpiryOnScreenOn()")
            .substringBefore("private fun registerScreenOnReceiver()")

        assertTrue(receiver.contains("Intent.ACTION_SCREEN_ON"))
        assertTrue(receiver.contains("reconcileNavigationExpiryOnScreenOn()"))
        assertTrue(reconcile.contains("if (pendingNavigationExpiryAtMs == null) return"))
        assertTrue(reconcile.contains("removeCallbacks(navigationExpiryCallback)"))
        assertTrue(reconcile.contains("post(navigationExpiryCallback)"))
        assertTrue(
            reconcile.indexOf("removeCallbacks(navigationExpiryCallback)") <
                reconcile.indexOf("post(navigationExpiryCallback)")
        )
        assertEquals(1, Regex("navigationExpiryCallback = Runnable").findAll(source).count())
        assertTrue(reconcile.contains("listenerState.isCurrent(lease)"))
    }

    @Test
    fun teardownCancelsAndUnregistersBeforeCoordinatorAndPublishedStateReset() {
        val cleanup = source.substringAfter("private fun limpiarEstadoServicio()")
            .substringBefore("private fun processNavigationNotification")

        val cancelIndex = cleanup.indexOf("cancelNavigationExpiry()")
        val unregisterIndex = cleanup.indexOf("unregisterScreenOnReceiver()")
        val diagnosticGateIndex = cleanup.indexOf("navigationParseDiagnosticGate.reset()")
        val coordinatorIndex = cleanup.indexOf("navigationCoordinator.clear()")
        val navigationStateIndex = cleanup.indexOf("NavigationState.clear()")
        val disconnectIndex = cleanup.indexOf("listenerState.disconnect(lease)")

        assertTrue(cancelIndex >= 0)
        assertTrue(cancelIndex < unregisterIndex)
        assertTrue(unregisterIndex < diagnosticGateIndex)
        assertTrue(diagnosticGateIndex < coordinatorIndex)
        assertTrue(unregisterIndex < coordinatorIndex)
        assertTrue(coordinatorIndex < disconnectIndex)
        assertTrue(disconnectIndex < navigationStateIndex)
        assertTrue(cleanup.contains("if (listenerState.disconnect(lease))"))
    }

    @Test
    fun screenOnReceiverUnregisterIsSafeAndIdempotent() {
        val unregister = source.substringAfter("private fun unregisterScreenOnReceiver()")
            .substringBefore("private fun requestRebindIfSupported()")

        assertTrue(unregister.contains("if (!screenOnReceiverRegistered) return"))
        assertTrue(unregister.contains("screenOnReceiverRegistered = false"))
        assertTrue(unregister.contains("runCatching"))
        assertTrue(unregister.contains("unregisterReceiver(screenOnReceiver)"))
        assertTrue(
            unregister.indexOf("screenOnReceiverRegistered = false") <
                unregister.indexOf("unregisterReceiver(screenOnReceiver)")
        )
    }

    @Test
    fun expiryCancellationAlsoClearsPendingAbsoluteDeadline() {
        val cancel = source.substringAfter("private fun cancelNavigationExpiry()")
            .substringBefore("private fun reconcileNavigationExpiryOnScreenOn()")

        assertTrue(cancel.contains("removeCallbacks(navigationExpiryCallback)"))
        assertTrue(cancel.contains("pendingNavigationExpiryAtMs = null"))
    }

    @Test
    fun powerChangeHookIsWiredFromApplicationAndSerializedWithNavigationStateLock() {
        val appSource = File(
            "src/main/java/com/ruben/launcherruby/BlackBirdApplication.kt"
        ).readText()
        assertTrue(appSource.contains("NotificationReceiver.onPowerChanged(awake)"))

        val onPowerChanged = source.substringAfter("fun onPowerChanged(awake: Boolean)")
            .substringBefore("override fun onListenerConnected()")
        assertTrue(onPowerChanged.contains("synchronized(navigationStateLock)"))
        assertTrue(onPowerChanged.contains("resetNavigationForPowerOff()"))
        assertTrue(onPowerChanged.contains("NavigationState.clear()"))
        assertTrue(onPowerChanged.contains("resyncActiveNavigationNotifications()"))

        val resync = source.substringAfter("private fun resyncActiveNavigationNotifications()")
        assertTrue(resync.contains("runCatching"))
        assertTrue(resync.contains("synchronized(navigationStateLock)"))
    }
}
