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

        assertTrue(destroy.contains("limpiarEstadoServicio()"))
        assertTrue(destroy.contains("super.onDestroy()"))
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
        assertTrue(
            connected.contains(
                "navigationCoordinator.onNotificationsInitialized("
            )
        )
        assertTrue(
            connected.indexOf("listenerState.connect") <
                connected.indexOf("navigationCoordinator.onNotificationsInitialized")
        )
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
        assertTrue(source.contains("Build.VERSION.SDK_INT >= Build.VERSION_CODES.N"))
        assertTrue(source.contains("NotificationListenerService.requestRebind("))
        assertTrue(source.contains("ComponentName(this, NotificationReceiver::class.java)"))
        assertTrue(source.contains("runCatching"))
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
    }

    @Test
    fun navigationGraceUsesOneReplaceableMainLooperCallbackAndMonotonicClock() {
        assertEquals(1, Regex("Handler\\(Looper\\.getMainLooper\\(\\)\\)").findAll(source).count())
        assertTrue(source.contains("private val navigationExpiryCallback = Runnable"))
        assertTrue(source.contains("SystemClock.elapsedRealtime()"))

        val schedule = source.substringAfter("private fun scheduleNavigationExpiry")
            .substringBefore("private fun cancelNavigationExpiry")

        assertTrue(schedule.contains("removeCallbacks(navigationExpiryCallback)"))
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
    fun expiryCallbackReentersCoordinatorWithFreshMonotonicTime() {
        val callback = source.substringAfter("private val navigationExpiryCallback = Runnable")
            .substringBefore("companion object")

        assertTrue(callback.contains("navigationCoordinator.onGraceExpired("))
        assertTrue(callback.contains("SystemClock.elapsedRealtime()"))
        assertTrue(callback.contains("applyNavigationDecision"))
    }

    @Test
    fun teardownCancelsExpiryBeforeCoordinatorStateAndPublishedState() {
        val cleanup = source.substringAfter("private fun limpiarEstadoServicio()")
            .substringBefore("private fun processNavigationNotification")

        val cancelIndex = cleanup.indexOf("cancelNavigationExpiry()")
        val coordinatorIndex = cleanup.indexOf("navigationCoordinator.clear()")
        val navigationStateIndex = cleanup.indexOf("NavigationState.clear()")
        val disconnectIndex = cleanup.indexOf("listenerState.disconnect()")

        assertTrue(cancelIndex >= 0)
        assertTrue(cancelIndex < coordinatorIndex)
        assertTrue(coordinatorIndex < navigationStateIndex)
        assertTrue(navigationStateIndex < disconnectIndex)
    }
}
