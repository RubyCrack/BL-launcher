package com.ruben.launcherruby.core.diagnostics.performance

import org.junit.Assert.assertEquals
import org.junit.Test

class FrameSectionPolicyTest {

    @Test fun phoneCardOverlayWinsOverHomeMode() {
        assertEquals(
            FrameSectionPolicy.SECTION_PHONE_CARD,
            FrameSectionPolicy.resolve(phoneCardVisible = true, homeSection = FrameSectionPolicy.SECTION_DASHBOARD)
        )
        assertEquals(
            FrameSectionPolicy.SECTION_PHONE_CARD,
            FrameSectionPolicy.resolve(phoneCardVisible = true, homeSection = FrameSectionPolicy.SECTION_PERFORMANCE)
        )
    }

    @Test fun homeModeUsedWhenNoPhoneCard() {
        assertEquals(
            FrameSectionPolicy.SECTION_DASHBOARD,
            FrameSectionPolicy.resolve(phoneCardVisible = false, homeSection = FrameSectionPolicy.SECTION_DASHBOARD)
        )
        assertEquals(
            FrameSectionPolicy.SECTION_DASHBOARD_FREEFORM,
            FrameSectionPolicy.resolve(phoneCardVisible = false, homeSection = FrameSectionPolicy.SECTION_DASHBOARD_FREEFORM)
        )
        assertEquals(
            FrameSectionPolicy.SECTION_PHONE_CARD,
            FrameSectionPolicy.resolve(phoneCardVisible = true, homeSection = FrameSectionPolicy.SECTION_DASHBOARD_FREEFORM)
        )
        assertEquals(
            FrameSectionPolicy.SECTION_CLASSIC,
            FrameSectionPolicy.resolve(phoneCardVisible = false, homeSection = FrameSectionPolicy.SECTION_CLASSIC)
        )
        assertEquals(
            FrameSectionPolicy.SECTION_PERFORMANCE,
            FrameSectionPolicy.resolve(phoneCardVisible = false, homeSection = FrameSectionPolicy.SECTION_PERFORMANCE)
        )
    }
}
