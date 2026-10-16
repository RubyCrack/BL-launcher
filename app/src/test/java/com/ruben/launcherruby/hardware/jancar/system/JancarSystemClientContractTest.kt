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

        val binderIndex = connected.indexOf("binder = service")
        val captureIndex = connected.indexOf("captureMemoryAppPackage {")
        assertTrue(binderIndex >= 0)
        assertTrue(captureIndex > binderIndex)
    }

    @Test
    fun staleBinderResultCannotReplaceCurrentMemoryPackage() {
        val capture = source.substringAfter("fun captureMemoryAppPackage")
            .substringBefore("private suspend fun deliverResult")

        assertTrue(capture.contains("val capturedBinder = binder"))
        assertTrue(capture.contains("binder === capturedBinder"))
    }
}
