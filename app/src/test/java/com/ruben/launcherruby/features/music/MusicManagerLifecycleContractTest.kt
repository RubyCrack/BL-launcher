package com.ruben.launcherruby.features.music

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicManagerLifecycleContractTest {
    private val source = File(
        "src/main/java/com/ruben/launcherruby/features/music/MusicManager.kt"
    ).readText()

    @Test
    fun `release invalidates async work and clears every external owner`() {
        val release = source.substringAfter("fun liberar()")
            .substringBefore("fun togglePlayPause()")

        assertInOrder(
            release,
            "lifecycleGeneration.incrementAndGet()",
            "packageMetadataResolver.clear()",
            "nativeSourceCoordinator.stop()",
            "onAutoResumeReady = null",
            "sessionConnectionController.stop()",
            "scope.cancel()"
        )
    }

    @Test
    fun `passive OEM observers start even when MediaSession cannot start`() {
        val start = source.substringAfter("fun iniciar()")
            .substringBefore("fun liberar()")
        val sessionAttempt = start.indexOf("MusicSessionStartGuard.run")
        val nativeStart = start.indexOf("nativeSourceCoordinator.start(generation)")
        val outcomeHandling = start.indexOf("when (result)")

        assertTrue("MediaSession result must be known first", sessionAttempt >= 0)
        assertTrue("OEM observers must start independently of the result", nativeStart > sessionAttempt)
        assertTrue("OEM observers must start before result-specific branches", nativeStart < outcomeHandling)
    }

    private fun assertInOrder(source: String, vararg fragments: String) {
        var previous = -1
        fragments.forEach { fragment ->
            val current = source.indexOf(fragment)
            assertTrue("Missing or out-of-order fragment: $fragment", current > previous)
            previous = current
        }
    }
}
