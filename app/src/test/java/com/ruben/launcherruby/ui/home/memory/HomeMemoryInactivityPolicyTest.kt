package com.ruben.launcherruby.ui.home.memory

import org.junit.Assert.assertEquals
import org.junit.Test

class HomeMemoryInactivityPolicyTest {

    @Test fun supportedDurationsAreExact() {
        assertEquals(listOf("1m", "5m", "15m", "30m", "1h", "2h", "4h"),
            HomeMemoryInactivityPolicy.options.map { it.id })
        assertEquals(60_000L, HomeMemoryInactivityPolicy.durationMs("1m"))
        assertEquals(300_000L, HomeMemoryInactivityPolicy.durationMs("5m"))
        assertEquals(3_600_000L, HomeMemoryInactivityPolicy.durationMs("1h"))
    }

    @Test fun invalidValueFallsBackToFiveMinutesAndValidPreferenceIsPreserved() {
        assertEquals("5m", HomeMemoryInactivityPolicy.normalize("broken"))
        assertEquals("1h", HomeMemoryInactivityPolicy.normalize("1h"))
    }
}
