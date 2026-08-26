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
            "appLabelLoadGate.clear()",
            "fallbackLookupGate.clear()",
            "nativeSourceCoordinator.stop()",
            "onAutoResumeReady = null",
            "sessionConnectionController.stop()",
            "scope.cancel()"
        )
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
