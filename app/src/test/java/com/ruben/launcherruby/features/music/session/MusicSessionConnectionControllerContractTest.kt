package com.ruben.launcherruby.features.music.session

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicSessionConnectionControllerContractTest {
    private val source = File(
        "src/main/java/com/ruben/launcherruby/features/music/session/MusicSessionConnectionController.kt"
    ).readText()

    @Test
    fun connectionPublishesInitialAndSubsequentQueueChanges() {
        assertTrue(source.contains("private val onQueueChanged: (MediaController?) -> Unit"))
        assertTrue(source.contains("override fun onQueueChanged"))
        assertTrue(source.contains("onQueueChanged(controller)"))
        assertTrue(source.contains("callbackLeaseGate.isCurrent(lease, controller.sessionToken)"))

        val connect = source.substringAfter("private fun connect")
        assertTrue(connect.contains("onQueueChanged(next)"))
    }
}
