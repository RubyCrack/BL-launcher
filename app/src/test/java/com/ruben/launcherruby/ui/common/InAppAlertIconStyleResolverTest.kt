package com.ruben.launcherruby.ui.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class InAppAlertIconStyleResolverTest {

    @Test
    fun keepsTheOriginalColorsOfACallerProvidedIcon() {
        val style = InAppAlertIconStyleResolver.resolve(
            iconRes = 123,
            priority = InAppAlertPriority.WARNING
        )

        assertEquals(123, style.iconRes)
        assertNull(style.iconTint)
    }

    @Test
    fun givesTheDefaultWarningIconItsSemanticTint() {
        val style = InAppAlertIconStyleResolver.resolve(
            iconRes = 0,
            priority = InAppAlertPriority.WARNING
        )

        assertEquals(com.ruben.launcherruby.R.drawable.ic_warning, style.iconRes)
        assertEquals(0xFFFFB300.toInt(), style.iconTint)
    }
}
