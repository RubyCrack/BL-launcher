package com.ruben.launcherruby.features.maps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class BestEffortCleanupRunnerTest {
    @Test
    fun `runs later steps and suppresses later failures onto the first`() {
        val attempted = mutableListOf<String>()
        val first = IllegalStateException("first")
        val third = IllegalArgumentException("third")

        val failure = BestEffortCleanupRunner.run(
            { attempted += "first"; throw first },
            { attempted += "second" },
            { attempted += "third"; throw third }
        )

        assertEquals(listOf("first", "second", "third"), attempted)
        assertSame(first, failure)
        assertEquals(listOf(third), failure?.suppressed?.toList())
    }
}
