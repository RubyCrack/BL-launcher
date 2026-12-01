package com.ruben.launcherruby.hardware.jancar.system

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class JancarSystemClientContractTest {
    private val source = File(
        "src/main/java/com/ruben/launcherruby/hardware/jancar/system/JancarSystemClient.kt"
    ).readText()

    @Test
    fun serviceConnectionCapturesOemMemoryPackageAfterPublishingBinder() {
        val connected = source.substringAfter("override fun onServiceConnected")
            .substringBefore("override fun onServiceDisconnected")

        val sessionIndex = connected.indexOf("binderSession.attach(service)")
        val captureIndex = connected.indexOf("captureMemoryAppPackage {")
        assertTrue(sessionIndex >= 0)
        assertTrue(captureIndex > sessionIndex)
    }

}
