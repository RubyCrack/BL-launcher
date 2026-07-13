package com.ruben.launcherruby.features.music.policy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoResumeReturnPolicyTest {

    @Test fun noAutoResume_noFastReturn() {
        assertFalse(AutoResumeReturnPolicy.shouldReturnHome(autoResumeTriggered = false, packageName = "com.spotify.music"))
    }

    @Test fun autoResumeWithoutPackage_noFastReturn() {
        assertFalse(AutoResumeReturnPolicy.shouldReturnHome(autoResumeTriggered = true, packageName = ""))
    }

    @Test fun autoResumeWithPackage_schedulesFastReturn() {
        assertTrue(AutoResumeReturnPolicy.shouldReturnHome(autoResumeTriggered = true, packageName = "com.spotify.music"))
        assertEquals(3_000L, AutoResumeReturnPolicy.RETURN_HOME_DELAY_MS)
    }

    @Test fun readinessReturnReplacesGeneralReturn() {
        assertTrue(
            AutoResumeReturnPolicy.shouldReplace(
                current = AutoResumeReturnPolicy.Priority.GENERAL,
                incoming = AutoResumeReturnPolicy.Priority.READINESS
            )
        )
    }

    @Test fun generalReturnCannotReplaceReadinessReturn() {
        assertFalse(
            AutoResumeReturnPolicy.shouldReplace(
                current = AutoResumeReturnPolicy.Priority.READINESS,
                incoming = AutoResumeReturnPolicy.Priority.GENERAL
            )
        )
    }

    @Test fun returnCanBeScheduledWhenNoTimerExists() {
        assertTrue(
            AutoResumeReturnPolicy.shouldReplace(
                current = null,
                incoming = AutoResumeReturnPolicy.Priority.GENERAL
            )
        )
    }
}
