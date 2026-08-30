package com.ruben.launcherruby.ui.common

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StartupAlertQueuePolicyTest {
    @Test
    fun equalOrHigherPriorityReplacesPendingStartupAlert() {
        assertTrue(
            StartupAlertQueuePolicy.shouldReplace(
                InAppAlertPriority.WARNING,
                InAppAlertPriority.WARNING
            )
        )
        assertTrue(
            StartupAlertQueuePolicy.shouldReplace(
                InAppAlertPriority.INFO,
                InAppAlertPriority.WARNING
            )
        )
    }

    @Test
    fun lowerPriorityDoesNotReplacePendingStartupAlert() {
        assertFalse(
            StartupAlertQueuePolicy.shouldReplace(
                InAppAlertPriority.ERROR,
                InAppAlertPriority.INFO
            )
        )
    }
}
