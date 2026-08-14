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
}
