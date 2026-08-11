package com.ruben.launcherruby.ui.home.startup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HomePendingProfileRefreshStateTest {
    @Test
    fun warmResumeReusesExistingPreferenceAndThemeRefreshThenNotifiesOnce() {
        val state = HomePendingProfileRefreshState()
        state.markPending()

        assertEquals(
            HomePendingProfileRefreshPlan(
                refreshPreferences = false,
                applyTheme = false,
                notifyAlbumController = true
            ),
            state.consume(HomeStartupResumeMode.WARM)
        )
        assertNull(state.consume(HomeStartupResumeMode.WARM))
    }

    @Test
    fun initialResumeRefreshesPreferencesAndThemeBeforeNotification() {
        val state = HomePendingProfileRefreshState()
        state.markPending()

        assertEquals(
            HomePendingProfileRefreshPlan(
                refreshPreferences = true,
                applyTheme = true,
                notifyAlbumController = true
            ),
            state.consume(HomeStartupResumeMode.INITIAL)
        )
    }
}
