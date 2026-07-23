package com.ruben.launcherruby.ui.home.startup

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeStartupPresentationPolicyTest {
    @Test
    fun `shell and essentials are static while decorative owns motion`() {
        assertFalse(
            HomeStartupPresentationPolicy.allowsMotion(
                HomeStartupPresentationOwner.SHELL
            )
        )
        assertFalse(
            HomeStartupPresentationPolicy.allowsMotion(
                HomeStartupPresentationOwner.ESSENTIALS
            )
        )
        assertTrue(
            HomeStartupPresentationPolicy.allowsMotion(
                HomeStartupPresentationOwner.DECORATIVE
            )
        )
    }

    @Test
    fun `only cold decorative theme reapply skips wallpaper rendering`() {
        assertTrue(
            HomeStartupPresentationPolicy.shouldRenderWallpaper(
                HomeThemeApplyReason.COLD_SHELL
            )
        )
        assertFalse(
            HomeStartupPresentationPolicy.shouldRenderWallpaper(
                HomeThemeApplyReason.COLD_DECORATIVE
            )
        )
        assertTrue(
            HomeStartupPresentationPolicy.shouldRenderWallpaper(
                HomeThemeApplyReason.REGULAR
            )
        )
    }
}
