package com.ruben.launcherruby.ui.common

import com.ruben.launcherruby.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InAppAlertPolicyTest {

    @Test
    fun replacesAnActiveInfoAlertWithAnotherInfoAlert() {
        assertTrue(
            InAppAlertPolicy.shouldReplace(
                activePriority = InAppAlertPriority.INFO,
                incomingPriority = InAppAlertPriority.INFO
            )
        )
    }

    @Test
    fun preservesAnActiveWarningWhenAWeakerInfoArrives() {
        assertFalse(
            InAppAlertPolicy.shouldReplace(
                activePriority = InAppAlertPriority.WARNING,
                incomingPriority = InAppAlertPriority.INFO
            )
        )
    }

    @Test
    fun replacesAnActiveInfoAlertWithAnError() {
        assertTrue(
            InAppAlertPolicy.shouldReplace(
                activePriority = InAppAlertPriority.INFO,
                incomingPriority = InAppAlertPriority.ERROR
            )
        )
    }

    @Test
    fun keepsTheOriginalColorsOfACallerProvidedIcon() {
        val style = InAppAlertPolicy.resolveIconStyle(
            iconRes = 123,
            priority = InAppAlertPriority.WARNING
        )

        assertEquals(123, style.iconRes)
        assertNull(style.iconTint)
    }

    @Test
    fun givesTheDefaultWarningIconItsSemanticTint() {
        val style = InAppAlertPolicy.resolveIconStyle(
            iconRes = 0,
            priority = InAppAlertPriority.WARNING
        )

        assertEquals(R.drawable.ic_warning, style.iconRes)
        assertEquals(0xFFFFB300.toInt(), style.iconTint)
    }
}
