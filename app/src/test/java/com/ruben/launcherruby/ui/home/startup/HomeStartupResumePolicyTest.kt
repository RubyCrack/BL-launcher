package com.ruben.launcherruby.ui.home.startup

import org.junit.Assert.assertEquals
import org.junit.Test

class HomeStartupResumePolicyTest {
    @Test
    fun `initial resume does not restore stages that never completed`() {
        assertEquals(
            HomeStartupResumeMode.INITIAL,
            HomeStartupResumePolicy.resolve(
                isSettled = false,
                essentialsCompleted = false,
                secondaryCompleted = false
            )
        )
    }

    @Test
    fun `interrupted resume restores only completed startup stages`() {
        assertEquals(
            HomeStartupResumeMode.RESTORE_ESSENTIALS,
            HomeStartupResumePolicy.resolve(
                isSettled = false,
                essentialsCompleted = true,
                secondaryCompleted = false
            )
        )
        assertEquals(
            HomeStartupResumeMode.RESTORE_SECONDARY,
            HomeStartupResumePolicy.resolve(
                isSettled = false,
                essentialsCompleted = true,
                secondaryCompleted = true
            )
        )
    }

    @Test
    fun `settled startup keeps the full warm resume path`() {
        assertEquals(
            HomeStartupResumeMode.WARM,
            HomeStartupResumePolicy.resolve(
                isSettled = true,
                essentialsCompleted = true,
                secondaryCompleted = true
            )
        )
    }
}
