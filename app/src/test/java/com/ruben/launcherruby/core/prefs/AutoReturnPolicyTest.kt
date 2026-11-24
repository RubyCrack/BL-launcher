package com.ruben.launcherruby.core.prefs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AutoReturnPolicyTest {

    @Test
    fun supportedModesRoundTripWithoutChangingOneMinute() {
        assertEquals(AutoReturnPolicy.NEVER, AutoReturnPolicy.normalize("never"))
        assertEquals(AutoReturnPolicy.THIRTY_SECONDS, AutoReturnPolicy.normalize("30s"))
        assertEquals(AutoReturnPolicy.ONE_MINUTE, AutoReturnPolicy.normalize("1m"))
    }

    @Test
    fun unknownStoredPreferenceNormalizesToThirtySeconds() {
        assertEquals(AutoReturnPolicy.THIRTY_SECONDS, AutoReturnPolicy.normalize("unexpected"))
        assertEquals(AutoReturnPolicy.THIRTY_SECONDS, AutoReturnPolicy.normalize(null))
    }

    @Test
    fun neverAndUnknownRuntimeModesDoNotScheduleReturn() {
        // Runtime delayMs fails closed (returns null) for unknown values instead of silently scheduling a return.
        assertNull(AutoReturnPolicy.delayMs("never"))
        assertNull(AutoReturnPolicy.delayMs("unknown"))
        assertNull(AutoReturnPolicy.delayMs(null))
    }

    @Test
    fun configuredDelaysAndDefaultReturnDelayArePreserved() {
        assertEquals(30_000L, AutoReturnPolicy.delayMs("30s"))
        assertEquals(60_000L, AutoReturnPolicy.delayMs("1m"))
        assertEquals(3_000L, AutoReturnPolicy.RETURN_HOME_DELAY_MS)
    }
}
