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
    fun listenerDisconnectionAlsoClearsOwnedState() {
        val disconnected = source.substringAfter("override fun onListenerDisconnected()")
            .substringBefore("override fun onNotificationPosted")

        assertTrue(disconnected.contains("super.onListenerDisconnected()"))
        assertTrue(disconnected.contains("limpiarEstadoServicio()"))
    }
}
