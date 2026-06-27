package com.ruben.launcherruby.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class AutoReturnSettingPolicyTest {

    @Test
    fun supportedModesRoundTripWithoutChangingOneMinute() {
        assertEquals("never", AutoReturnSettingPolicy.normalize("never"))
        assertEquals("30s", AutoReturnSettingPolicy.normalize("30s"))
        assertEquals("1m", AutoReturnSettingPolicy.normalize("1m"))
    }

    @Test
    fun unknownModeUsesThirtySeconds() {
        assertEquals("30s", AutoReturnSettingPolicy.normalize("unexpected"))
        assertEquals("30s", AutoReturnSettingPolicy.normalize(null))
    }
}
