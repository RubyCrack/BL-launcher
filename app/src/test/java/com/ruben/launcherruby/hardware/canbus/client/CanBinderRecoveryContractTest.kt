package com.ruben.launcherruby.hardware.canbus.client

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class CanBinderRecoveryContractTest {

    @Test
    fun `native CAN rejects stale setup and reconnects after binder death`() {
        val source = source("hardware/canbus/connection/JancarCanBusConnectionController.kt")

        assertTrue(source.contains("generation.isCurrent(setupGeneration)"))
        assertTrue(source.contains("scheduleReconnect(\"binder_died\")"))
        assertTrue(onServiceConnected(source).contains("reconnect.cancelPending()"))
        assertTrue(source.contains("scheduleReconnect(\"bind_failed\")"))
    }

    @Test
    fun `ICar reconnects after its active binder dies`() {
        val source = source("hardware/canbus/client/JancarCarServiceClient.kt")

        assertTrue(source.contains("installBinder(service)"))
        assertTrue(source.contains("scheduleReconnect(\"binder_died\")"))
        assertTrue(onServiceConnected(source).contains("reconnect.cancelPending()"))
        assertTrue(source.contains("scheduleReconnect(\"bind_failed\")"))
    }

    @Test
    fun `Extern CAN rejects stale setup and reconnects after binder death`() {
        val source = source("hardware/canbus/client/JancarExternCanClient.kt")

        assertTrue(source.contains("generation.isCurrent(setupGeneration)"))
        assertTrue(source.substringAfter("IBinder.DeathRecipient {").substringBefore("private fun disconnect")
            .contains("reconnect.schedule()"))
        assertTrue(onServiceConnected(source).contains("reconnect.cancelPending()"))
        assertTrue(source.contains("if (!bound) reconnect.schedule()"))
    }

    private fun source(relativePath: String): String =
        File("src/main/java/com/ruben/launcherruby/$relativePath").readText()

    private fun onServiceConnected(source: String): String =
        source.substringAfter("override fun onServiceConnected")
            .substringBefore("override fun onServiceDisconnected")
}
