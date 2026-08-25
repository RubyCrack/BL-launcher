package com.ruben.launcherruby.ui.common

import org.junit.Assert.assertFalse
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
}
