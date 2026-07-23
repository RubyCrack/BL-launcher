package com.ruben.launcherruby.ui.home.startup

import org.junit.Assert.assertEquals
import org.junit.Test

class HomeShellPresentationControllerTest {

    @Test
    fun appliesStaticShellInStableOrder() {
        val calls = mutableListOf<String>()
        val controller = HomeShellPresentationController(
            refreshPreferences = { calls += "preferences" },
            rebuildAccentViews = { calls += "accents" },
            applyStaticTheme = { calls += "theme" },
            applyStaticProfile = { calls += "profile" }
        )

        controller.apply()

        assertEquals(
            listOf("preferences", "accents", "theme", "profile"),
            calls
        )
    }
}
