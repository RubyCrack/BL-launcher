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
            capture(state, HomeStartupResumeMode.WARM)
        )
        assertNull(capture(state, HomeStartupResumeMode.WARM))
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
            capture(state, HomeStartupResumeMode.INITIAL)
        )
    }

    private fun capture(
        state: HomePendingProfileRefreshState,
        mode: HomeStartupResumeMode
    ): HomePendingProfileRefreshPlan? {
        var result: HomePendingProfileRefreshPlan? = null
        state.consume(mode) { result = it }
        return result
    }
}
