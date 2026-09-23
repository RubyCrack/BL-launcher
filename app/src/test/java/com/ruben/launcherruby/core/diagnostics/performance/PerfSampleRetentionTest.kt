package com.ruben.launcherruby.core.diagnostics.performance

import org.junit.Assert.assertEquals
import org.junit.Test

class PerfSampleRetentionTest {

    @Test
    fun `long session retains first sample and latest samples within capacity`() {
        val samples = mutableListOf<Int>()
        var omitted = 0
        repeat(240) { index ->
            if (addRetainingFirstAndLatest(samples, index, limit = 3)) omitted++
        }

        assertEquals(listOf(0, 238, 239), samples)
        assertEquals(237, omitted)
    }
}
