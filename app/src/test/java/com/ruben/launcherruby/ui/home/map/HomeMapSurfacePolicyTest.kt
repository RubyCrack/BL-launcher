package com.ruben.launcherruby.ui.home.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeMapSurfacePolicyTest {

    @Test
    fun onlyCardRequiresMap() {
        assertFalse(HomeMapSurfacePolicy.requiresMap("classic"))
        assertTrue(HomeMapSurfacePolicy.requiresMap("card"))
        assertFalse(HomeMapSurfacePolicy.requiresMap("performance"))
        assertFalse(HomeMapSurfacePolicy.requiresMap("unknown"))
        assertFalse(HomeMapSurfacePolicy.requiresMap(null))
    }

    @Test fun unknownStoredTypeKeepsTheClassicFallbackWithoutRecreating() {
        assertFalse(HomeMapSurfacePolicy.requiresRecreation("classic", "unknown", true, true))
        assertFalse(HomeMapSurfacePolicy.requiresRecreation("classic", null, true, true))
        assertTrue(HomeMapSurfacePolicy.requiresRecreation("card", "unknown", true, true))
    }

    @Test fun disabledCardNeverRequiresMapAndDoesNotChangeOtherDashboards() {
        assertFalse(HomeMapSurfacePolicy.requiresMap("card", false))
        for (dashboard in listOf("classic", "performance", "unknown", null)) {
            assertFalse(HomeMapSurfacePolicy.requiresMap(dashboard, true))
            assertFalse(HomeMapSurfacePolicy.requiresMap(dashboard, false))
        }
    }

    @Test fun returningFromSettingsRecreatesCardOnlyWhenItsSurfaceChoiceChanges() {
        assertTrue(HomeMapSurfacePolicy.requiresRecreation("card", "card", true, false))
        assertTrue(HomeMapSurfacePolicy.requiresRecreation("card", "card", false, true))
        assertFalse(HomeMapSurfacePolicy.requiresRecreation("card", "card", true, true))
        assertFalse(HomeMapSurfacePolicy.requiresRecreation("card", "card", false, false))
        for (dashboard in listOf("classic", "performance")) {
            assertFalse(HomeMapSurfacePolicy.requiresRecreation(dashboard, dashboard, true, false))
            assertFalse(HomeMapSurfacePolicy.requiresRecreation(dashboard, dashboard, false, true))
        }
        assertTrue(HomeMapSurfacePolicy.requiresRecreation("classic", "card", true, false))
        assertTrue(HomeMapSurfacePolicy.requiresRecreation("card", "classic", false, false))
    }

    @Test fun cardMapModeDistinguishesIntegratedFreeformDisabledAndNonCard() {
        assertEquals(
            HomeMapSurfacePolicy.CardMapMode.INTEGRATED,
            HomeMapSurfacePolicy.cardMapMode("card", cardMapEnabled = true, freeformEnabled = true)
        )
        assertEquals(
            HomeMapSurfacePolicy.CardMapMode.FREEFORM,
            HomeMapSurfacePolicy.cardMapMode("card", cardMapEnabled = false, freeformEnabled = true)
        )
        assertEquals(
            HomeMapSurfacePolicy.CardMapMode.DISABLED,
            HomeMapSurfacePolicy.cardMapMode(
                "card",
                cardMapEnabled = false,
                freeformEnabled = true,
                freeformSupported = false
            )
        )
        assertEquals(
            HomeMapSurfacePolicy.CardMapMode.DISABLED,
            HomeMapSurfacePolicy.cardMapMode("card", cardMapEnabled = false, freeformEnabled = false)
        )
        assertEquals(
            HomeMapSurfacePolicy.CardMapMode.NOT_APPLICABLE,
            HomeMapSurfacePolicy.cardMapMode("classic", cardMapEnabled = false, freeformEnabled = true)
        )
    }
}
