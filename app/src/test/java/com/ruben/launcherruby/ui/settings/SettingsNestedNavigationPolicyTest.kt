package com.ruben.launcherruby.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SettingsNestedNavigationPolicyTest {
    @Test
    fun validNestedTabsAreRestoredForTheirOwner() {
        assertEquals(
            "splash",
            SettingsNestedNavigationPolicy.restore(
                SettingsSection.APPEARANCE,
                "backgrounds",
                "splash"
            )
        )
        assertEquals(
            "units",
            SettingsNestedNavigationPolicy.restore(
                SettingsSection.FUNCTIONS,
                "driving",
                "units"
            )
        )
    }

    @Test
    fun unrelatedOrUnknownNestedTabsAreDiscarded() {
        assertNull(
            SettingsNestedNavigationPolicy.restore(
                SettingsSection.APPEARANCE,
                "backgrounds",
                "units"
            )
        )
        assertNull(
            SettingsNestedNavigationPolicy.restore(
                SettingsSection.SYSTEM,
                "about",
                "unknown"
            )
        )
    }
}
