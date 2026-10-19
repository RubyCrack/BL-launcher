package com.ruben.launcherruby.features.music.policy

import org.junit.Assert.*
import org.junit.Test

class AutoResumeReturnPolicyTest {
    @Test fun neverAndUnknownModesDoNotScheduleReturn() {
        assertNull(AutoResumeReturnPolicy.delayMs("never"))
        assertNull(AutoResumeReturnPolicy.delayMs("unknown"))
    }

    @Test fun configuredDelaysArePreserved() {
        assertEquals(30_000L, AutoResumeReturnPolicy.delayMs("30s"))
        assertEquals(60_000L, AutoResumeReturnPolicy.delayMs("1m"))
    }
}
