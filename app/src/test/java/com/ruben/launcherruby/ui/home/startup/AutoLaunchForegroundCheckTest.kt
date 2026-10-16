package com.ruben.launcherruby.ui.home.startup

import org.junit.Assert.*
import org.junit.Test

class AutoLaunchForegroundCheckTest {
    private fun permits(vararg packages: String) =
        AutoLaunchForegroundCheck.permitsContinuation("home", "player", packages.asSequence())

    @Test fun expectedFirstAppCanKeepTheSequence() {
        assertTrue(permits("home", "player"))
        assertTrue(permits("player", "player"))
    }

    @Test fun missingOrInterveningAppsCancelTheSequence() {
        assertFalse(permits())
        assertFalse(permits("home"))
        assertFalse(permits("home", "player", "browser"))
        assertFalse(permits("player", "browser", "player"))
        assertFalse(permits("player", "home"))
    }
}
