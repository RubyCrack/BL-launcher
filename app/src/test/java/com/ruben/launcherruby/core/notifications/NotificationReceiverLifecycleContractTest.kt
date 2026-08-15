package com.ruben.launcherruby.core.notifications

import java.io.File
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
                "navigationCoordinator.onNotificationsInitialized(active.map(::toNavigationPayload))"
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
}
